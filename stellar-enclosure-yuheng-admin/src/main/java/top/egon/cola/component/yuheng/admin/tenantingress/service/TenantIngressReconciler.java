package top.egon.cola.component.yuheng.admin.tenantingress.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.mapstruct.factory.Mappers;
import top.egon.cola.component.yuheng.admin.tenantingress.config.TenantIngressPublisherProperties;
import top.egon.cola.component.yuheng.admin.tenantingress.converter.TenantIngressRouteEvidenceConverter;
import top.egon.cola.component.yuheng.admin.tenantingress.domain.dto.TenantIngressPublicationDTO.*;
import top.egon.cola.component.yuheng.admin.tenantingress.service.TenantIngressEndpointService.EndpointInventoryBO;
import top.egon.cola.component.yuheng.admin.tenantingress.service.TenantIngressKubernetesService.*;
import top.egon.cola.component.yuheng.admin.tenantingress.service.TenantIngressReplicaAckService.AckObservationBO;
import top.egon.cola.component.yuheng.admin.tenantingress.service.TenantIngressRouteRenderer.ReleaseBO;
import top.egon.cola.component.yuheng.admin.tenantingress.service.TenantIngressRouteRenderer.RenderedReleaseBO;

import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.LongSupplier;

/** One bounded publication pipeline. Only the remote owner can commit SERVING/SUCCESS. */
@Slf4j
@RequiredArgsConstructor(onConstructor_ = @Autowired)
public final class TenantIngressReconciler implements AutoCloseable {
    private static final Duration DRAIN = Duration.ofSeconds(18);
    private static final Duration AUTHORITY_BUDGET = Duration.ofSeconds(5);
    private static final Duration ROUTE_EVIDENCE_AGE = Duration.ofSeconds(10);
    private static final TenantIngressRouteEvidenceConverter ROUTE_EVIDENCE = Mappers.getMapper(TenantIngressRouteEvidenceConverter.class);
    private static final int MAX_HISTORY = 1000;
    private static final int MAX_HISTORY_ACTIONS = 32;
    private static final String PUBLISHING = "PUBLISHING";
    private static final String SUCCESS = "SUCCESS";
    private static final String FAILED = "FAILED";
    @Qualifier("tenantIngressPublisherProperties") private final TenantIngressPublisherProperties properties;
    @Qualifier("tenantIngressAuthorityClient") private final TenantIngressAuthorityClient authority;
    @Qualifier("tenantIngressRouteRenderer") private final TenantIngressRouteRenderer renderer;
    @Qualifier("tenantIngressKubernetesService") private final TenantIngressKubernetesService routes;
    @Qualifier("tenantIngressEndpointService") private final TenantIngressEndpointService endpoints;
    @Qualifier("tenantIngressReplicaAckService") private final TenantIngressReplicaAckService acknowledgements;
    @Qualifier("tenantIngressProbeService") private final TenantIngressProbeService probes;
    @Qualifier("tenantIngressPublisherClock") private final Clock clock;
    @Qualifier("tenantIngressPublisherNanoTime") private final LongSupplier nanoTime;
    @Qualifier("tenantIngressPublisherScheduler") private final ScheduledExecutorService scheduler;
    @Qualifier("tenantIngressPublisherProbeExecutor") private final ExecutorService probeExecutor;
    private final AtomicBoolean inFlight = new AtomicBoolean();
    private final AtomicBoolean closed = new AtomicBoolean();
    private final Map<HistoryKeyBO, Long> drainStarts = new HashMap<>();
    private final Map<String, Long> highestFences = new HashMap<>();
    private final Map<String, String> currentDigests = new HashMap<>();
    private long highestRevision;
    private int highestAttempt;
    private HeadScopeBO highestScope;
    private ScheduledFuture<?> scheduled;

    public ReconcileResult reconcile() {
        if (closed.get()) return pending("TENANT_INGRESS_RECONCILE_STOPPED");
        if (!inFlight.compareAndSet(false, true)) return pending("TENANT_INGRESS_RECONCILE_BUSY");
        try {
            long deadline = nanoTime.getAsLong() + properties.getBatchBudget().toNanos();
            return run(deadline);
        } catch (ReconcileException waiting) {
            log.debug("Tenant ingress reconciliation awaits fresh evidence. code={}", waiting.code);
            return pending(waiting.code);
        } catch (RuntimeException unavailable) {
            log.debug("Tenant ingress reconciliation unavailable: {}", unavailable.getClass().getSimpleName());
            return pending("TENANT_INGRESS_RECONCILE_UNAVAILABLE");
        } finally {
            inFlight.set(false);
        }
    }

    /** Called only by the explicit standalone process after its narrow context has started. */
    public synchronized void start() {
        if (closed.get() || scheduled != null) return;
        long delay = Math.max(1, properties.getPollInterval().toMillis());
        scheduled = scheduler.scheduleWithFixedDelay(this::reconcile, 0, delay, TimeUnit.MILLISECONDS);
        log.info("Tenant ingress publisher reconciliation started for environment {}", properties.getEnvironment());
    }

    @Override public synchronized void close() {
        closed.set(true);
        if (scheduled != null) scheduled.cancel(true);
    }

    private ReconcileResult run(long deadline) {
        ResolveResult head = read(deadline);
        if (head.revision() == null) return new ReconcileResult("IDLE", null);
        if (FAILED.equals(head.state())) return new ReconcileResult(FAILED, "TENANT_INGRESS_EXPLICIT_RETRY_REQUIRED");
        List<RenderedReleaseBO> rendered = render(head);
        long initialRouteObservedAt = nanoTime.getAsLong();
        Map<String, RouteObservationBO> observations = observe(rendered, deadline);
        if (observations.values().stream().anyMatch(TenantIngressReconciler::terminalRouteFailure)) {
            return routeFailure(head, deadline);
        }
        if (SUCCESS.equals(head.state()) && observations.values().stream().anyMatch(view -> !view.converged())) {
            return awaiting(head, "TENANT_INGRESS_ROUTE_DRIFT", observations, deadline, initialRouteObservedAt);
        }
        head = maintainHistory(head, observations, deadline);

        EndpointInventoryBO before = endpoints.inventory(rendered);
        remaining(deadline);
        Map<String, AckObservationBO> initial = null;
        String missing = before.ready() ? "TENANT_INGRESS_ACK_PENDING" : "TENANT_INGRESS_ENDPOINTS_PENDING";
        if (before.ready()) {
            try { initial = acknowledge(rendered, before, deadline); }
            catch (RuntimeException unavailable) {
                log.debug("Initial tenant ingress ACK gate is incomplete: {}", unavailable.getClass().getSimpleName());
            }
        }
        remaining(deadline);
        if (SUCCESS.equals(head.state()) && initial == null) return awaiting(head, missing, observations, deadline);

        final ResolveResult expected = head;
        final Map<String, AckObservationBO> initialProof = initial;
        long reconciledObservedAt = nanoTime.getAsLong();
        observations = new LinkedHashMap<>();
        for (RenderedReleaseBO release : rendered) {
            remaining(deadline);
            var target = target(expected, release.release().bindingCode());
            RouteObservationBO view = routes.reconcile(release, () -> {
                var current = fresh(expected, deadline);
                boolean drained = drainReady(current, target(current, target.code()));
                boolean ackReady = initialProof != null && freshAcks(initialProof);
                return new RoutePermitBO(release.release(), ackReady && drained, drained);
            });
            remaining(deadline);
            observations.put(target.code(), view);
        }
        if (observations.values().stream().anyMatch(TenantIngressReconciler::terminalRouteFailure)) {
            return routeFailure(head, deadline);
        }
        if (initial == null) return awaiting(head, missing, observations, deadline);
        if (observations.values().stream().anyMatch(view -> !view.converged())
                || PUBLISHING.equals(head.state()) && head.targets().stream().anyMatch(target -> !finalDrainReady(expected, target))) {
            return awaiting(head, "TENANT_INGRESS_ROUTE_OR_DRAIN_PENDING", observations, deadline, reconciledObservedAt);
        }

        Map<String, ProbeResultBO> results = probe(head, deadline);
        EndpointInventoryBO after = endpoints.inventory(rendered);
        remaining(deadline);
        if (!before.equals(after) || !after.ready()) return awaiting(head, "TENANT_INGRESS_ENDPOINTS_CHANGED", observations, deadline);
        head = fresh(head, deadline);
        long finalRouteObservedAt = nanoTime.getAsLong();
        Map<String, RouteObservationBO> afterRoutes = observe(rendered, deadline);
        for (var target : head.targets()) {
            var latest = afterRoutes.get(target.code());
            if (!latest.converged() || !latest.routes().equals(observations.get(target.code()).routes())) {
                return awaiting(head, "TENANT_INGRESS_ROUTES_CHANGED", afterRoutes, deadline, finalRouteObservedAt);
            }
        }
        final Map<String, AckObservationBO> finalAcks;
        try { finalAcks = acknowledge(rendered, after, deadline); }
        catch (RuntimeException unavailable) { return awaiting(head, "TENANT_INGRESS_ACK_PENDING", afterRoutes, deadline); }
        if (!sameProcesses(initial, finalAcks)) return awaiting(head, "TENANT_INGRESS_PROCESS_CHANGED", afterRoutes, deadline);
        head = fresh(head, deadline);
        if (!freshAcks(finalAcks)) return awaiting(head, "TENANT_INGRESS_ACK_EXPIRED", afterRoutes, deadline);
        requireRecentRoutes(finalRouteObservedAt);
        boolean passed = results.values().stream().allMatch(result -> result.reasonCode() == null);
        if (SUCCESS.equals(head.state()) && passed) return new ReconcileResult(SUCCESS, null);

        var targets = new ArrayList<TargetReportDTO>();
        for (var target : head.targets()) {
            var result = results.get(target.code());
            targets.add(proof(target, result.reasonCode(), afterRoutes.get(target.code()),
                    finalAcks.get(target.code()).services(), result.evidence()));
        }
        // Expiry is checked again after projection, immediately before the remote atomic decision.
        remaining(deadline);
        if (!freshAcks(finalAcks)) return awaiting(head, "TENANT_INGRESS_ACK_EXPIRED", afterRoutes, deadline);
        return report(head, SUCCESS.equals(head.state()) ? ActionEnum.OBSERVE : ActionEnum.FINALIZE, targets, null, deadline, () -> {
            requireRecentRoutes(finalRouteObservedAt);
            if (!freshAcks(finalAcks)) throw pause("TENANT_INGRESS_ACK_EXPIRED");
        });
    }

    private Map<String, ProbeResultBO> probe(ResolveResult head, long deadline) {
        var calls = head.targets().stream().<Callable<ProbeResultBO>>map(target -> () -> {
            try { return new ProbeResultBO(target.code(), probes.probe(head.revision(), target, remaining(deadline)), null); }
            catch (RuntimeException unavailable) {
                return new ProbeResultBO(target.code(), List.of(), "TENANT_INGRESS_PROBE_INVALID");
            }
        }).toList();
        var results = new LinkedHashMap<String, ProbeResultBO>();
        try {
            for (var future : probeExecutor.invokeAll(calls, remaining(deadline).toNanos(), TimeUnit.NANOSECONDS)) {
                var result = future.get();
                results.put(result.code(), result);
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw pause("TENANT_INGRESS_RECONCILE_STOPPED");
        } catch (Exception incomplete) {
            throw pause("TENANT_INGRESS_PROBE_BATCH_INCOMPLETE");
        }
        remaining(deadline);
        return Map.copyOf(results);
    }

    private Map<String, AckObservationBO> acknowledge(List<RenderedReleaseBO> rendered, EndpointInventoryBO inventory, long deadline) {
        var byCode = new LinkedHashMap<String, EndpointInventoryBO>();
        rendered.forEach(release -> byCode.put(release.release().bindingCode(), inventory));
        var proof = acknowledgements.acknowledgeAll(rendered, byCode, remaining(deadline));
        remaining(deadline);
        if (!proof.keySet().equals(byCode.keySet()) || !freshAcks(proof)) throw pause("TENANT_INGRESS_ACK_INVALID");
        return proof;
    }

    private Map<String, RouteObservationBO> observe(List<RenderedReleaseBO> rendered, long deadline) {
        var result = new LinkedHashMap<String, RouteObservationBO>();
        for (var release : rendered) {
            remaining(deadline);
            result.put(release.release().bindingCode(), routes.observe(release));
        }
        remaining(deadline);
        return result;
    }

    private List<RenderedReleaseBO> render(ResolveResult head) {
        var result = new ArrayList<RenderedReleaseBO>();
        for (var target : head.targets()) {
            var snapshot = target.snapshot();
            if (target.enabled() && (snapshot == null || !Set.of("PREPARED", "SERVING").contains(snapshot.state()))) {
                throw pause("TENANT_INGRESS_OWNER_NOT_READY");
            }
            result.add(renderOne(head, target));
        }
        return List.copyOf(result);
    }

    private ResolveResult maintainHistory(ResolveResult head, Map<String, RouteObservationBO> observations, long deadline) {
        ResolveResult current = head;
        int actions = 0;
        for (var target : head.targets()) {
            var view = observations.get(target.code());
            if (!strongInventory(view, target.code())) continue;
            for (var old : target.prior()) {
                if (actions >= MAX_HISTORY_ACTIONS) return current;
                var activeTarget = target(current, target.code());
                var activePrior = activeTarget.prior().stream().filter(prior -> historyKey(target, prior).equals(historyKey(target, old)))
                        .findFirst().orElse(null);
                if (activePrior == null) continue;
                if (historyAction(current, activeTarget, activePrior, view) == null) continue;
                current = fresh(current, deadline);
                // Every history side effect owns a new six-slot observation. Never restamp the first batch LIST.
                activeTarget = target(current, target.code());
                long observedAt = nanoTime.getAsLong();
                RouteObservationBO latest = routes.observe(renderOne(current, activeTarget));
                remaining(deadline);
                if (!strongInventory(latest, target.code())) continue;
                ActionEnum action = historyAction(current, activeTarget, activePrior, latest);
                if (action == null) continue;
                var evidence = proof(activeTarget, "TENANT_INGRESS_HISTORY_DRAIN_PENDING", latest, List.of(), List.of());
                var history = new HistoryDTO(target.code(), target.host(), activePrior.revision(), activePrior.fence(), activePrior.digest());
                report(current, action, List.of(evidence), history, deadline, () -> requireRecentRoutes(observedAt));
                actions++;
                current = fresh(current, deadline);
            }
        }
        return current;
    }

    private boolean drainReady(ResolveResult head, CurrentTargetResult target) {
        return target.prior().stream().filter(prior -> revokedByHead(target, prior)).allMatch(prior -> drained(head, target, prior));
    }

    private boolean finalDrainReady(ResolveResult head, CurrentTargetResult target) {
        return target.prior().stream().filter(prior -> revokedByHead(target, prior) || "REVOKED".equals(prior.state()))
                .allMatch(prior -> drained(head, target, prior));
    }

    private ActionEnum historyAction(ResolveResult head, CurrentTargetResult target, PriorRevisionResult prior, RouteObservationBO view) {
        if ("REVOKED".equals(prior.state()) && prior.drainNotBefore() != null) {
            return !references(view, prior.revision()) && drained(head, target, prior) ? ActionEnum.RETIRE : null;
        }
        // Already-committed revocation may acquire its drain origin even while a later compatible R is PUBLISHING.
        if ("REVOKED".equals(prior.state()) || revokedByHead(target, prior)) return ActionEnum.STOP_RENEWAL;
        return SUCCESS.equals(head.state()) && !references(view, prior.revision()) ? ActionEnum.STOP_RENEWAL : null;
    }

    private RenderedReleaseBO renderOne(ResolveResult head, CurrentTargetResult target) {
        return renderer.render(new ReleaseBO(head.environment(), target.code(), target.snapshot() == null ? null
                : target.snapshot().material().path("identityTenantId").textValue(), Long.parseLong(head.revision()),
                Long.parseLong(target.fence()), target.snapshot() == null ? null : target.snapshot().digest(), target.enabled(),
                target.enabled() ? Set.copyOf(target.applications()) : Set.of()));
    }

    private boolean drained(ResolveResult head, CurrentTargetResult target, PriorRevisionResult prior) {
        Long first = drainStarts.get(historyKey(target, prior));
        return "REVOKED".equals(prior.state()) && first != null && nanoTime.getAsLong() - first >= DRAIN.toNanos()
                && prior.drainNotBefore() != null && !head.issuedAt().isBefore(prior.drainNotBefore());
    }

    private static boolean revokedByHead(CurrentTargetResult target, PriorRevisionResult prior) {
        return !target.enabled() || Long.parseLong(prior.fence()) < Long.parseLong(target.fence());
    }

    private ResolveResult read(long deadline) {
        var current = authority.resolve(remaining(deadline).compareTo(AUTHORITY_BUDGET) > 0 ? AUTHORITY_BUDGET : remaining(deadline));
        remaining(deadline);
        if (current.revision() == null) return current;
        long revision = Long.parseLong(current.revision());
        var scope = scope(current);
        if (revision < highestRevision || revision == highestRevision && (current.attempt() < highestAttempt || !scope.equals(highestScope))) {
            throw pause("TENANT_INGRESS_AUTHORITY_REPLAY");
        }
        var liveHistory = new HashSet<HistoryKeyBO>();
        if (!current.targets().stream().map(CurrentTargetResult::code).toList().containsAll(highestFences.keySet())) {
            throw pause("TENANT_INGRESS_AUTHORITY_REPLAY");
        }
        for (var target : current.targets()) {
            long fence = Long.parseLong(target.fence());
            Long previous = highestFences.get(target.code());
            if (previous != null && fence < previous) throw pause("TENANT_INGRESS_AUTHORITY_REPLAY");
            if (revision == highestRevision && target.snapshot() != null) {
                String digest = currentDigests.get(target.code());
                if (digest != null && !digest.equals(target.snapshot().digest())) throw pause("TENANT_INGRESS_AUTHORITY_REPLAY");
            }
            target.prior().forEach(prior -> liveHistory.add(historyKey(target, prior)));
        }
        if (liveHistory.size() > MAX_HISTORY || current.targets().size() > 100) throw pause("TENANT_INGRESS_HISTORY_CAPACITY_INVALID");
        if (revision > highestRevision) {
            highestRevision = revision;
            highestScope = scope;
            currentDigests.clear();
            highestAttempt = 0;
        }
        highestAttempt = Math.max(highestAttempt, current.attempt());
        drainStarts.keySet().retainAll(liveHistory);
        for (var target : current.targets()) {
            highestFences.put(target.code(), Long.parseLong(target.fence()));
            if (target.snapshot() != null) currentDigests.putIfAbsent(target.code(), target.snapshot().digest());
            for (var prior : target.prior()) if ("REVOKED".equals(prior.state())) {
                drainStarts.putIfAbsent(historyKey(target, prior), nanoTime.getAsLong());
            }
        }
        return current;
    }

    private ResolveResult fresh(ResolveResult expected, long deadline) {
        var current = read(deadline);
        if (!sameHead(expected, current)) throw pause("TENANT_INGRESS_AUTHORITY_CHANGED");
        return current;
    }

    private ReconcileResult awaiting(ResolveResult head, String reason, Map<String, RouteObservationBO> views, long deadline) {
        return awaiting(head, reason, views, deadline, nanoTime.getAsLong());
    }

    private ReconcileResult awaiting(ResolveResult head, String reason, Map<String, RouteObservationBO> views,
            long deadline, long observedAt) {
        if (!SUCCESS.equals(head.state())) return pending(reason);
        head = fresh(head, deadline);
        var failed = new ArrayList<TargetReportDTO>();
        for (var target : head.targets()) failed.add(proof(target, reason, views.get(target.code()), List.of(), List.of()));
        return report(head, ActionEnum.OBSERVE, failed, null, deadline, () -> requireRecentRoutes(observedAt));
    }

    private ReconcileResult report(ResolveResult head, ActionEnum action, List<TargetReportDTO> targets, HistoryDTO history,
            long deadline, Runnable finalGate) {
        fresh(head, deadline);
        finalGate.run();
        remaining(deadline);
        var command = new ReportCommand(UUID.randomUUID().toString(), head.changeId(), head.revision(), head.attempt(),
                clock.instant(), action, targets, history);
        var result = authority.report(command, remaining(deadline).compareTo(AUTHORITY_BUDGET) > 0 ? AUTHORITY_BUDGET : remaining(deadline));
        remaining(deadline);
        return new ReconcileResult(result.state(), targets.stream().filter(target -> target.outcome() == OutcomeEnum.FAILED)
                .map(TargetReportDTO::reasonCode).findFirst().orElse(null));
    }

    private static TargetReportDTO proof(CurrentTargetResult target, String reason, RouteObservationBO observation,
            List<ServiceEvidenceDTO> services, List<ProbeEvidenceDTO> probes) {
        var routeProof = strongInventory(observation, target.code()) ? observation.routes().stream()
                .map(ROUTE_EVIDENCE::toTarget).toList() : List.<RouteEvidenceDTO>of();
        return new TargetReportDTO(target.code(), target.host(), target.fence(), target.snapshot() == null ? null : target.snapshot().digest(),
                reason == null ? OutcomeEnum.PASSED : OutcomeEnum.FAILED, reason, routeProof, services, probes);
    }

    private static boolean strongInventory(RouteObservationBO view, String code) {
        if (view == null || view.reasonCode() != null && !Set.of("TENANT_INGRESS_ROUTE_PENDING", "TENANT_INGRESS_ROUTE_ACK_PENDING",
                "TENANT_INGRESS_ROUTE_DRAIN_PENDING").contains(view.reasonCode())) return false;
        var names = new HashSet<String>();
        for (var route : view.routes()) if (!names.add(route.name())) return false;
        return names.equals(new HashSet<>(TenantIngressRouteRenderer.ROUTE_SUFFIXES.stream().map(suffix -> code + "-" + suffix).toList()));
    }

    private static boolean terminalRouteFailure(RouteObservationBO observation) {
        return observation != null && Set.of("TENANT_INGRESS_ROUTE_OWNERSHIP_CONFLICT", "TENANT_INGRESS_ROUTE_OBSERVATION_INVALID")
                .contains(observation.reasonCode() == null ? "" : observation.reasonCode());
    }

    private ReconcileResult routeFailure(ResolveResult head, long deadline) {
        head = fresh(head, deadline);
        long observedAt = nanoTime.getAsLong();
        var observations = observe(render(head), deadline);
        if (observations.values().stream().noneMatch(TenantIngressReconciler::terminalRouteFailure)) {
            return pending("TENANT_INGRESS_ROUTE_EVIDENCE_CHANGED");
        }
        var failures = new ArrayList<TargetReportDTO>();
        for (var target : head.targets()) {
            var view = observations.get(target.code());
            failures.add(proof(target, terminalRouteFailure(view) ? view.reasonCode() : "TENANT_INGRESS_BATCH_INCOMPLETE", view,
                    List.of(), List.of()));
        }
        return report(head, SUCCESS.equals(head.state()) ? ActionEnum.OBSERVE : ActionEnum.FINALIZE, failures, null, deadline,
                () -> requireRecentRoutes(observedAt));
    }

    private void requireRecentRoutes(long observedAt) {
        if (nanoTime.getAsLong() - observedAt >= ROUTE_EVIDENCE_AGE.toNanos()) throw pause("TENANT_INGRESS_ROUTE_EVIDENCE_EXPIRED");
    }

    private static boolean references(RouteObservationBO view, String revision) {
        long value = Long.parseLong(revision);
        return view.referencedRevisions().contains(value) || view.routes().stream().anyMatch(route -> route.present()
                && Objects.equals(route.revision(), value));
    }

    private static boolean freshAcks(Map<String, AckObservationBO> values) {
        return values != null && values.values().stream().allMatch(value -> value != null && value.isFresh());
    }

    private static boolean sameProcesses(Map<String, AckObservationBO> before, Map<String, AckObservationBO> after) {
        return before.keySet().equals(after.keySet()) && before.entrySet().stream().allMatch(entry ->
                entry.getValue().instanceIdsByPodUid().equals(after.get(entry.getKey()).instanceIdsByPodUid()));
    }

    private static boolean sameHead(ResolveResult before, ResolveResult after) {
        return after.revision() != null && scope(before).equals(scope(after)) && Objects.equals(before.attempt(), after.attempt())
                && Objects.equals(before.state(), after.state()) && before.targets().stream().map(TenantIngressReconciler::snapshotKey).toList()
                .equals(after.targets().stream().map(TenantIngressReconciler::snapshotKey).toList());
    }

    private static HeadScopeBO scope(ResolveResult head) {
        return new HeadScopeBO(head.environment(), head.changeId(), head.revision(), head.requestDigest(), head.targets().stream().map(target ->
                new TargetScopeBO(target.code(), target.host(), target.authHost(), target.enabled(), target.fence(), target.applications())).toList());
    }

    private static SnapshotKeyBO snapshotKey(CurrentTargetResult target) {
        return new SnapshotKeyBO(target.code(), target.snapshot() == null ? null : target.snapshot().revision(),
                target.snapshot() == null ? null : target.snapshot().digest());
    }

    private static CurrentTargetResult target(ResolveResult head, String code) {
        return head.targets().stream().filter(target -> target.code().equals(code)).findFirst()
                .orElseThrow(() -> pause("TENANT_INGRESS_AUTHORITY_CHANGED"));
    }

    private static HistoryKeyBO historyKey(CurrentTargetResult target, PriorRevisionResult prior) {
        return new HistoryKeyBO(target.code(), target.host(), prior.revision(), prior.fence(), prior.digest());
    }

    private Duration remaining(long deadline) {
        long left = deadline - nanoTime.getAsLong();
        if (closed.get() || Thread.currentThread().isInterrupted() || left <= 0) throw pause("TENANT_INGRESS_RECONCILE_BUDGET_EXHAUSTED");
        return Duration.ofNanos(left);
    }

    private static ReconcileResult pending(String reason) { return new ReconcileResult(PUBLISHING, reason); }
    private static ReconcileException pause(String code) { return new ReconcileException(code); }
    public record ReconcileResult(String state, String reasonCode) { }
    private record HeadScopeBO(String environment, String changeId, String revision, String digest, List<TargetScopeBO> targets) {
        private HeadScopeBO { targets = List.copyOf(targets); }
    }
    private record TargetScopeBO(String code, String host, String authHost, boolean enabled, String fence, List<String> applications) {
        private TargetScopeBO { applications = List.copyOf(applications); }
    }
    private record SnapshotKeyBO(String code, String revision, String digest) { }
    private record HistoryKeyBO(String code, String host, String revision, String fence, String digest) { }
    private record ProbeResultBO(String code, List<ProbeEvidenceDTO> evidence, String reasonCode) {
        private ProbeResultBO { evidence = List.copyOf(evidence); }
    }
    private static final class ReconcileException extends RuntimeException {
        private final String code;
        private ReconcileException(String code) { super(code); this.code = code; }
    }
}
