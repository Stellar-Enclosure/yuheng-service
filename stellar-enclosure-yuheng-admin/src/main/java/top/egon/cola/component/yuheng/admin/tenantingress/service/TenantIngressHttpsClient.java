package top.egon.cola.component.yuheng.admin.tenantingress.service;

import io.netty.channel.ChannelOption;
import io.netty.channel.socket.nio.NioDatagramChannel;
import io.netty.channel.socket.nio.NioSocketChannel;
import io.netty.handler.ssl.SslContext;
import io.netty.handler.ssl.SslContextBuilder;
import io.netty.handler.ssl.SslHandler;
import io.netty.resolver.AbstractAddressResolver;
import io.netty.resolver.AddressResolver;
import io.netty.resolver.AddressResolverGroup;
import io.netty.resolver.ResolvedAddressTypes;
import io.netty.resolver.dns.DnsNameResolverBuilder;
import io.netty.util.concurrent.EventExecutor;
import io.netty.util.concurrent.Promise;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ssl.SslBundle;
import org.springframework.boot.ssl.SslBundles;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import reactor.core.publisher.Mono;
import reactor.netty.http.HttpProtocol;
import reactor.netty.http.HttpResources;
import reactor.netty.http.client.HttpClient;

import javax.net.ssl.SNIHostName;
import javax.net.ssl.SSLEngine;
import javax.net.ssl.X509ExtendedTrustManager;
import java.io.ByteArrayOutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URI;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.cert.Certificate;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;
import java.time.Duration;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Pattern;

/** Publisher-only, bounded HTTPS for configured authority and verified network peers. */
@Slf4j
@RequiredArgsConstructor
public final class TenantIngressHttpsClient {
    private static final Pattern DNS_NAME = Pattern.compile("[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?"
            + "(?:[.][a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?)*");
    private static final Duration MAX_BUDGET = Duration.ofSeconds(60);
    private static final int MAX_BYTES = 32 * 1024 * 1024;
    private static final Set<HttpMethod> METHODS = Set.of(HttpMethod.GET, HttpMethod.HEAD, HttpMethod.POST);
    private static final List<String> OWNED_REQUEST_HEADERS = List.of(HttpHeaders.HOST, HttpHeaders.CONTENT_LENGTH,
            HttpHeaders.TRANSFER_ENCODING, HttpHeaders.PROXY_AUTHORIZATION, HttpHeaders.ACCEPT_ENCODING);
    private final SslBundles bundles;

    public ResponseBO exchange(URI uri, InetAddress peer, String sslBundle, HttpMethod method, HttpHeaders headers,
            byte[] body, Duration budget, int maxBytes) {
        requireBudget(budget);
        requireRequest(uri, sslBundle, method, headers, body, maxBytes);
        String host = uri.getHost();
        var certificate = new AtomicReference<String>();
        long started = System.nanoTime();
        try (var resolver = peer == null ? null : new FixedPeerResolver(host, port(uri), peer)) {
            SslContext sslContext = clientContext(bundles.getBundle(sslBundle));
            Duration remaining = remaining(started, budget);
            HttpClient client = HttpClient.newConnection().protocol(HttpProtocol.HTTP11).noProxy()
                    .followRedirect(false).disableRetry(true).compress(false)
                    .option(ChannelOption.CONNECT_TIMEOUT_MILLIS, timeoutMillis(remaining))
                    .responseTimeout(remaining)
                    .secure(ssl -> ssl.sslContext(sslContext).serverNames(new SNIHostName(host)).handshakeTimeout(remaining)
                            .handlerConfigurator(handler -> {
                                var parameters = handler.engine().getSSLParameters();
                                parameters.setEndpointIdentificationAlgorithm("HTTPS");
                                handler.engine().setSSLParameters(parameters);
                            }))
                    .headers(outgoing -> headers.forEach((key, values) -> outgoing.add(key, values)))
                    .doOnResponse((response, connection) -> certificate.set(peerCertificate(connection.channel().pipeline()
                            .get(SslHandler.class))));
            if (resolver != null) client = client.resolver(resolver);
            byte[] requestBody = body == null ? new byte[0] : body.clone();
            return Objects.requireNonNull(client.request(io.netty.handler.codec.http.HttpMethod.valueOf(method.name()))
                    .uri(uri.toASCIIString())
                    .send((outgoing, content) -> requestBody.length == 0 ? content : content.sendByteArray(Mono.just(requestBody)))
                    .response((response, content) -> {
                        var responseHeaders = new HttpHeaders();
                        response.responseHeaders().forEach(header -> responseHeaders.add(header.getKey(), header.getValue()));
                        return content.asByteArray().reduceWith(ByteArrayOutputStream::new, (bytes, chunk) -> {
                            if (chunk.length > maxBytes - bytes.size()) throw unavailable();
                            bytes.writeBytes(chunk);
                            return bytes;
                        }).map(bytes -> new ResponseBO(response.status().code(), responseHeaders,
                                bytes.toByteArray(), certificate.get()));
                    }).single().block(remaining(started, budget)));
        } catch (Exception failure) {
            log.debug("Tenant ingress publisher HTTPS unavailable: {}", failure.getClass().getSimpleName());
            throw unavailable();
        }
    }

    static Set<InetAddress> resolveAddresses(String host, Duration budget) {
        requireBudget(budget);
        if (!isDnsName(host)) throw unavailable();
        var loop = HttpResources.get().onClient(false).next();
        try (var dns = new DnsNameResolverBuilder(loop).datagramChannelType(NioDatagramChannel.class)
                .socketChannelType(NioSocketChannel.class).queryTimeoutMillis(timeoutMillis(budget))
                .resolvedAddressTypes(ResolvedAddressTypes.IPV4_PREFERRED).completeOncePreferredResolved(false).build()) {
            var request = dns.resolveAll(host + ".");
            if (!request.await(budget.toNanos(), TimeUnit.NANOSECONDS) || !request.isSuccess()) {
                request.cancel(false);
                throw unavailable();
            }
            return Set.copyOf(request.getNow());
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw unavailable();
        }
    }

    private static void requireRequest(URI uri, String bundle, HttpMethod method, HttpHeaders headers, byte[] body, int maxBytes) {
        if (uri == null || !"https".equals(uri.getScheme()) || !isDnsName(uri.getHost()) || uri.getRawUserInfo() != null
                || uri.getRawFragment() != null || uri.getRawQuery() != null || !uri.equals(uri.normalize())
                || port(uri) < 1 || port(uri) > 65535 || bundle == null || bundle.isBlank() || !METHODS.contains(method)
                || headers == null || OWNED_REQUEST_HEADERS.stream().anyMatch(headers::containsHeader)
                || maxBytes < 1 || maxBytes > MAX_BYTES || body != null && (body.length > MAX_BYTES
                        || body.length > 0 && method != HttpMethod.POST)) {
            throw new IllegalArgumentException("TENANT_INGRESS_HTTPS_REQUEST_INVALID");
        }
    }

    private static int port(URI uri) { return uri.getPort() == -1 ? 443 : uri.getPort(); }

    static boolean isDnsName(String host) {
        return host != null && host.length() <= 253 && DNS_NAME.matcher(host).matches() && !host.matches("[0-9.]+");
    }

    private static void requireBudget(Duration budget) {
        if (budget == null || !budget.isPositive() || budget.compareTo(MAX_BUDGET) > 0) {
            throw new IllegalArgumentException("TENANT_INGRESS_HTTPS_BUDGET_INVALID");
        }
    }

    private static int timeoutMillis(Duration budget) { return (int) Math.max(1, budget.toMillis()); }

    private static Duration remaining(long started, Duration budget) {
        long nanos = budget.toNanos() - (System.nanoTime() - started);
        if (nanos <= 0) throw unavailable();
        return Duration.ofNanos(nanos);
    }

    private static SslContext clientContext(SslBundle bundle) throws Exception {
        if (bundle.getStores().getTrustStore() == null) throw unavailable();
        X509ExtendedTrustManager trust = Arrays.stream(bundle.getManagers().getTrustManagers())
                .filter(X509ExtendedTrustManager.class::isInstance).map(X509ExtendedTrustManager.class::cast)
                .findFirst().orElseThrow(TenantIngressHttpsClient::unavailable);
        var ssl = SslContextBuilder.forClient().sslProvider(io.netty.handler.ssl.SslProvider.JDK)
                .trustManager(new DnsSanTrustManager(trust));
        String[] protocols = bundle.getOptions().getEnabledProtocols();
        ssl.protocols(protocols == null ? new String[]{"TLSv1.3", "TLSv1.2"} : protocols);
        String[] ciphers = bundle.getOptions().getCiphers();
        if (ciphers != null) ssl.ciphers(List.of(ciphers));
        if (bundle.getStores().getKeyStore() != null) ssl.keyManager(bundle.getManagers().getKeyManagerFactory());
        return ssl.build();
    }

    private static String peerCertificate(SslHandler handler) {
        try {
            Certificate leaf = handler.engine().getSession().getPeerCertificates()[0];
            return sha256(leaf.getEncoded());
        } catch (Exception failure) {
            throw unavailable();
        }
    }

    static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 unavailable", impossible);
        }
    }

    private static IllegalStateException unavailable() { return new IllegalStateException("TENANT_INGRESS_HTTPS_UNAVAILABLE"); }

    public record ResponseBO(int status, HttpHeaders headers, byte[] body, String certificateDigest) {
        public ResponseBO {
            var immutableValues = new HttpHeaders();
            headers.forEach((key, values) -> immutableValues.put(key, List.copyOf(values)));
            headers = HttpHeaders.readOnlyHttpHeaders(immutableValues);
            body = body.clone();
            Objects.requireNonNull(certificateDigest);
        }
        @Override public byte[] body() { return body.clone(); }
    }

    private static final class FixedPeerResolver extends AddressResolverGroup<InetSocketAddress> {
        private final String host;
        private final InetSocketAddress resolved;

        FixedPeerResolver(String host, int port, InetAddress peer) throws Exception {
            this.host = host;
            // Preserve the DNS peer identity used by the TLS engine while connecting only to these raw bytes.
            resolved = new InetSocketAddress(InetAddress.getByAddress(host, peer.getAddress()), port);
        }

        @Override protected AddressResolver<InetSocketAddress> newResolver(EventExecutor executor) {
            return new AbstractAddressResolver<InetSocketAddress>(executor, InetSocketAddress.class) {
                @Override protected boolean doIsResolved(InetSocketAddress ignored) { return false; }

                @Override protected void doResolve(InetSocketAddress address, Promise<InetSocketAddress> result) {
                    if (matches(address)) result.setSuccess(resolved);
                    else result.setFailure(unavailable());
                }

                @Override protected void doResolveAll(InetSocketAddress address, Promise<List<InetSocketAddress>> result) {
                    if (matches(address)) result.setSuccess(List.of(resolved));
                    else result.setFailure(unavailable());
                }

                private boolean matches(InetSocketAddress address) {
                    return host.equals(address.getHostString()) && resolved.getPort() == address.getPort();
                }
            };
        }
    }

    private static final class DnsSanTrustManager extends X509ExtendedTrustManager {
        private final X509ExtendedTrustManager delegate;

        DnsSanTrustManager(X509ExtendedTrustManager delegate) { this.delegate = delegate; }

        @Override public X509Certificate[] getAcceptedIssuers() { return delegate.getAcceptedIssuers(); }

        @Override public void checkServerTrusted(X509Certificate[] chain, String authType) throws CertificateException {
            requireDnsSan(chain);
            delegate.checkServerTrusted(chain, authType);
        }
        @Override public void checkServerTrusted(X509Certificate[] chain, String authType, Socket socket) throws CertificateException {
            requireDnsSan(chain);
            delegate.checkServerTrusted(chain, authType, socket);
        }
        @Override public void checkServerTrusted(X509Certificate[] chain, String authType, SSLEngine engine) throws CertificateException {
            requireDnsSan(chain);
            delegate.checkServerTrusted(chain, authType, engine);
        }
        @Override public void checkClientTrusted(X509Certificate[] chain, String authType) throws CertificateException {
            delegate.checkClientTrusted(chain, authType);
        }
        @Override public void checkClientTrusted(X509Certificate[] chain, String authType, Socket socket) throws CertificateException {
            delegate.checkClientTrusted(chain, authType, socket);
        }
        @Override public void checkClientTrusted(X509Certificate[] chain, String authType, SSLEngine engine) throws CertificateException {
            delegate.checkClientTrusted(chain, authType, engine);
        }

        private static void requireDnsSan(X509Certificate[] chain) throws CertificateException {
            var names = chain == null || chain.length == 0 ? null : chain[0].getSubjectAlternativeNames();
            if (names == null || names.stream().noneMatch(entry -> Integer.valueOf(2).equals(entry.getFirst()))) {
                throw new CertificateException("Required DNS SAN missing");
            }
        }
    }
}
