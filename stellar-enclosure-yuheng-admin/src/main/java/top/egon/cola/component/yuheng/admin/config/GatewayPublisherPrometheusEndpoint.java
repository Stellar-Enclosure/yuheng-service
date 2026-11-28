package top.egon.cola.component.yuheng.admin.config;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.micrometer.prometheusmetrics.PrometheusMeterRegistry;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.Properties;
import org.springframework.boot.micrometer.metrics.autoconfigure.export.prometheus.PrometheusOutputFormat;
import org.springframework.boot.micrometer.metrics.autoconfigure.export.prometheus.PrometheusScrapeEndpoint;

/** Serves the publisher's existing application metrics without starting an Admin web context. */
final class GatewayPublisherPrometheusEndpoint implements AutoCloseable {
    private static final String PATH = "/actuator/prometheus";

    private final HttpServer server;
    private final PrometheusScrapeEndpoint endpoint;

    GatewayPublisherPrometheusEndpoint(PrometheusMeterRegistry registry, InetSocketAddress address)
            throws IOException {
        endpoint = new PrometheusScrapeEndpoint(registry.getPrometheusRegistry(), new Properties());
        server = HttpServer.create(address, 0);
        server.createContext(PATH, this::scrape);
        server.start();
    }

    private void scrape(HttpExchange exchange) throws IOException {
        try (exchange) {
            if (!PATH.equals(exchange.getRequestURI().getRawPath())) {
                exchange.sendResponseHeaders(404, -1);
                return;
            }
            if (!"GET".equals(exchange.getRequestMethod())) {
                exchange.getResponseHeaders().set("Allow", "GET");
                exchange.sendResponseHeaders(405, -1);
                return;
            }
            var response = endpoint.scrape(PrometheusOutputFormat.CONTENT_TYPE_004, null);
            byte[] body = response.getBody();
            if (body == null) {
                exchange.sendResponseHeaders(response.getStatus(), -1);
                return;
            }
            exchange.getResponseHeaders().set("Content-Type", response.getContentType().toString());
            exchange.sendResponseHeaders(response.getStatus(), body.length);
            exchange.getResponseBody().write(body);
        }
    }

    int port() {
        return server.getAddress().getPort();
    }

    @Override
    public void close() {
        server.stop(0);
    }
}
