package top.egon.cola.component.yuheng.admin.tenantingress.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.validation.Validation;
import jakarta.validation.ValidatorFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mapstruct.factory.Mappers;
import top.egon.cola.component.common.core.validation.ValidationUtils;
import top.egon.cola.component.yuheng.admin.tenantingress.config.TenantIngressPublisherProperties;
import top.egon.cola.component.yuheng.admin.tenantingress.converter.TenantIngressRouteEvidenceConverter;
import top.egon.cola.component.yuheng.admin.tenantingress.domain.dto.TenantIngressPublicationDTO.*;
import top.egon.cola.component.yuheng.admin.tenantingress.service.TenantIngressEndpointService.EndpointInventoryBO;
import top.egon.cola.component.yuheng.admin.tenantingress.service.TenantIngressKubernetesService.*;
import top.egon.cola.component.yuheng.admin.tenantingress.service.TenantIngressReplicaAckService.AckObservationBO;
import top.egon.cola.component.yuheng.admin.tenantingress.service.TenantIngressRouteRenderer.*;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Control-flow tests use the real sealed renderer; IO ports have separately executed TLS/K8s/PG suites. */
class TenantIngressReconcilerTest {
    private static final ObjectMapper JSON = new ObjectMapper().findAndRegisterModules();
    private static final ValidatorFactory VALIDATOR = Validation.buildDefaultValidatorFactory();
    private static final Instant NOW = Instant.parse("2026-12-02T16:00:00Z");
    private static final String DIGEST = "a".repeat(64);
    private static final String OLD_DIGEST = "b".repeat(64);
    private static final String EPOCH = "11111111-1111-4111-8111-111111111111";
    private final TenantIngressPublisherProperties props = new TenantIngressPublisherProperties()
            .setEnabled(true).setEnvironment("test").setRouteNamespace("stellar-tenant-entry-test");
    private final TenantIngressAuthorityClient authority = mock(TenantIngressAuthorityClient.class);
    private final TenantIngressKubernetesService routes = mock(TenantIngressKubernetesService.class);
    private final TenantIngressEndpointService endpoints = mock(TenantIngressEndpointService.class);
    private final TenantIngressReplicaAckService acks = mock(TenantIngressReplicaAckService.class);
    private final TenantIngressProbeService probes = mock(TenantIngressProbeService.class);
    private final TenantIngressRouteRenderer renderer = new TenantIngressRouteRenderer(JSON,
            new ValidationUtils(VALIDATOR.getValidator()), "stellar-tenant-entry-test");
    private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor();
    private final ExecutorService probePool = Executors.newFixedThreadPool(4, Thread.ofVirtual().factory());
    private final AtomicLong nanos = new AtomicLong();
    private final AtomicReference<Instant> wall = new AtomicReference<>(NOW);
    private final Clock clock = mock(Clock.class);
    private final AtomicReference<ResolveResult> head = new AtomicReference<>();
    private final List<ReportCommand> reports = new ArrayList<>();
    private final Map<String, List<RoutePermitBO>> permits = new HashMap<>();
    private final EndpointInventoryBO stable = new EndpointInventoryBO("c".repeat(64), true, Map.of(), Map.of());
    private TenantIngressReconciler reconciler;

    @BeforeEach void prepare() {
        when(clock.instant()).thenAnswer(ignored -> wall.get());
        when(clock.getZone()).thenReturn(ZoneOffset.UTC);
        head.set(head("PUBLISHING", 1, List.of(target("test1", true), target("test2", true))));
        when(authority.resolve(any())).thenAnswer(ignored -> head.get());
        when(authority.report(any(), any())).thenAnswer(call -> receive(call.getArgument(0)));
        when(endpoints.inventory(org.mockito.ArgumentMatchers.<Collection<RenderedReleaseBO>>any())).thenReturn(stable);
        when(acks.acknowledgeAll(anyList(), anyMap(), any())).thenAnswer(call -> acknowledgements(call.getArgument(0), EPOCH, Long.MAX_VALUE));
        when(routes.observe(any())).thenAnswer(call -> observed(call.getArgument(0), true));
        when(routes.reconcile(any(), any())).thenAnswer(call -> {
            RenderedReleaseBO rendered = call.getArgument(0);
            RoutePermitBO permit = call.<Supplier<RoutePermitBO>>getArgument(1).get();
            permits.computeIfAbsent(rendered.release().bindingCode(), ignored -> new ArrayList<>()).add(permit);
            boolean allowed = permit != null && rendered.release().equals(permit.release())
                    && (rendered.release().enabled() ? permit.attachAllowed() : permit.withdrawAllowed());
            return observed(rendered, allowed);
        });
        when(probes.probe(anyString(), any(), any())).thenAnswer(call -> proof(call.getArgument(0), call.getArgument(1)));
        reconciler = instance();
    }

    @AfterEach void close() { reconciler.close(); scheduler.shutdownNow(); probePool.shutdownNow(); }
    @AfterAll static void closeValidator() { VALIDATOR.close(); }

    @Test void allTenantsNeedBothAckPassesRoutesAndProbesBeforeOneAtomicSuccessReport() {
        assertThat(reconciler.reconcile().state()).isEqualTo("SUCCESS");
        assertThat(reports).hasSize(1);
        var report = reports.getFirst();
        assertThat(report.action()).isEqualTo(ActionEnum.FINALIZE);
        assertThat(report.targets()).hasSize(2).allSatisfy(target -> {
            assertThat(target.outcome()).isEqualTo(OutcomeEnum.PASSED);
            assertThat(target.routes()).hasSize(6);
            assertThat(target.services()).hasSize(4);
            assertThat(target.probes()).hasSize(10);
        });
        verify(acks, times(2)).acknowledgeAll(anyList(), anyMap(), any());
        verify(endpoints, times(2)).inventory(org.mockito.ArgumentMatchers.<Collection<RenderedReleaseBO>>any());
        var order = inOrder(acks, probes, authority);
        order.verify(acks).acknowledgeAll(anyList(), anyMap(), any());
        order.verify(probes, times(2)).probe(anyString(), any(), any());
        order.verify(acks).acknowledgeAll(anyList(), anyMap(), any());
        order.verify(authority).report(any(), any());
    }

    @Test void missingReplicaAckNeverAttachesAndRemainsPublishing() {
        when(acks.acknowledgeAll(anyList(), anyMap(), any())).thenThrow(new IllegalStateException("TENANT_INGRESS_ACK_INVALID"));
        assertThat(reconciler.reconcile().state()).isEqualTo("PUBLISHING");
        assertThat(permits.values()).hasSize(2).allSatisfy(values -> assertThat(values).allSatisfy(permit ->
                assertThat(permit.attachAllowed()).isFalse()));
        verifyNoInteractions(probes);
        assertThat(reports).isEmpty();
    }

    @Test void oneFailedRealProbeRecordsAllTargetOutcomesAndRequiresExplicitRetry() {
        doThrow(new IllegalStateException("TENANT_INGRESS_PROBE_INVALID")).when(probes)
                .probe(anyString(), argThat(target -> target != null && "test2".equals(target.code())), any());
        assertThat(reconciler.reconcile().state()).isEqualTo("FAILED");
        assertThat(reports.getFirst().targets()).extracting(TargetReportDTO::outcome)
                .containsExactly(OutcomeEnum.PASSED, OutcomeEnum.FAILED);
        assertThat(reports.getFirst().targets().getLast().reasonCode()).isEqualTo("TENANT_INGRESS_PROBE_INVALID");
        clearInvocations(routes, acks, probes);
        assertThat(reconciler.reconcile().state()).isEqualTo("FAILED");
        verifyNoInteractions(routes, acks, probes);
        head.set(head("PUBLISHING", 2, List.of(target("test1", true), target("test2", true))));
        doAnswer(call -> proof(call.getArgument(0), call.getArgument(1))).when(probes).probe(anyString(), any(), any());
        assertThat(reconciler.reconcile().state()).isEqualTo("SUCCESS");
        assertThat(reports.getLast().attempt()).isEqualTo(2);
    }

    @Test void inventoryChangeOrContainerRestartAfterProbesInvalidatesEvidence() {
        when(endpoints.inventory(org.mockito.ArgumentMatchers.<Collection<RenderedReleaseBO>>any())).thenReturn(stable,
                new EndpointInventoryBO("d".repeat(64), true, Map.of(), Map.of()));
        assertThat(reconciler.reconcile().state()).isEqualTo("PUBLISHING");
        assertThat(reports).isEmpty();
        verify(acks, times(1)).acknowledgeAll(anyList(), anyMap(), any());
    }

    @Test void samePodNewStartupUuidCannotReuseOldPublicProbes() {
        var calls = new AtomicInteger();
        when(acks.acknowledgeAll(anyList(), anyMap(), any())).thenAnswer(call -> acknowledgements(call.getArgument(0),
                calls.getAndIncrement() == 0 ? EPOCH : "22222222-2222-4222-8222-222222222222", Long.MAX_VALUE));
        assertThat(reconciler.reconcile().state()).isEqualTo("PUBLISHING");
        assertThat(reports).isEmpty();
    }

    @Test void finalAckMustStillBeFreshImmediatelyBeforeReport() {
        var calls = new AtomicInteger();
        when(acks.acknowledgeAll(anyList(), anyMap(), any())).thenAnswer(call -> acknowledgements(call.getArgument(0), EPOCH,
                calls.getAndIncrement() == 0 ? Long.MAX_VALUE : System.nanoTime() - 1));
        assertThat(reconciler.reconcile().state()).isEqualTo("PUBLISHING");
        assertThat(reports).isEmpty();
    }

    @Test void finalAuthorityReadCannotOutliveTheFinalMonotonicAckGate() {
        var calls = new AtomicInteger();
        var finalReturned = new AtomicBoolean();
        var finalFresh = new AtomicBoolean(true);
        var finalReads = new AtomicInteger();
        doAnswer(call -> {
            Map<String, AckObservationBO> values = acknowledgements(call.getArgument(0), EPOCH, Long.MAX_VALUE);
            if (calls.incrementAndGet() == 2) {
                finalReturned.set(true);
                var controlled = new LinkedHashMap<String, AckObservationBO>();
                values.forEach((code, value) -> {
                    var spy = spy(value);
                    doAnswer(ignored -> finalFresh.get()).when(spy).isFresh();
                    controlled.put(code, spy);
                });
                return controlled;
            }
            return values;
        }).when(acks).acknowledgeAll(anyList(), anyMap(), any());
        when(authority.resolve(any())).thenAnswer(call -> {
            if (finalReturned.get() && finalReads.incrementAndGet() == 2) finalFresh.set(false);
            return head.get();
        });
        assertThat(reconciler.reconcile().state()).isEqualTo("PUBLISHING");
        assertThat(reports).isEmpty();
    }

    @Test void changedHeadDuringProbeCannotReceiveLateReport() {
        doAnswer(call -> {
            head.set(new ResolveResult(NOW, "test", "200", "21", 1, "PUBLISHING", DIGEST, head.get().targets()));
            return proof(call.getArgument(0), call.getArgument(1));
        }).when(probes).probe(anyString(), any(), any());
        assertThat(reconciler.reconcile().state()).isEqualTo("PUBLISHING");
        assertThat(reports).isEmpty();
    }

    @Test void olderQueryOrFenceCannotAuthorizeARouteWrite() {
        ResolveResult old = new ResolveResult(NOW, "test", "90", "19", 1, "PUBLISHING", DIGEST, head.get().targets());
        when(authority.resolve(any())).thenReturn(head.get(), old);
        reconciler.reconcile();
        assertThat(permits.values()).allSatisfy(values -> assertThat(values).allSatisfy(permit ->
                assertThat(permit != null && permit.attachAllowed()).isFalse()));
        assertThat(reports).isEmpty();
    }

    @Test void successfulHeadIsContinuouslyObservedWithoutRepeatedSuccessAndDriftUsesObserve() {
        head.set(head("SUCCESS", 1, List.of(target("test1", true))));
        assertThat(reconciler.reconcile().state()).isEqualTo("SUCCESS");
        assertThat(reports).isEmpty();
        doThrow(new IllegalStateException("TENANT_INGRESS_PROBE_INVALID")).when(probes).probe(anyString(), any(), any());
        assertThat(reconciler.reconcile().state()).isEqualTo("FAILED");
        assertThat(reports.getFirst().action()).isEqualTo(ActionEnum.OBSERVE);
    }

    @Test void appRemovalGatesEntryAndPopupUntilBothDrainsButCanWithdrawWithoutNewAck() {
        head.set(withPrior(head("PUBLISHING", 1, List.of(target("test1", true))),
                new PriorRevisionResult("19", "1", OLD_DIGEST, "REVOKED", NOW.minusSeconds(18), NOW)));
        var old = renderer.render(new ReleaseBO("test", "test1", "99", 19, 1, OLD_DIGEST, true, Set.of("portal", "tianshu")));
        doReturn(observed(old, false)).when(routes).observe(any());
        reconciler.reconcile();
        assertThat(lastPermit().attachAllowed()).isFalse();
        assertThat(lastPermit().withdrawAllowed()).isFalse();
        nanos.set(Duration.ofSeconds(17).toNanos());
        reconciler.reconcile();
        assertThat(lastPermit().attachAllowed()).isFalse();
        assertThat(lastPermit().withdrawAllowed()).isFalse();
        nanos.set(Duration.ofSeconds(18).toNanos());
        when(acks.acknowledgeAll(anyList(), anyMap(), any())).thenThrow(new IllegalStateException("TENANT_INGRESS_ACK_INVALID"));
        reconciler.reconcile();
        assertThat(lastPermit().attachAllowed()).isFalse();
        assertThat(lastPermit().withdrawAllowed()).isTrue();
        assertThat(reports).isEmpty();
    }

    @Test void publisherWallClockCannotShortenPrimaryDrainAndRestartWaitsAgain() {
        head.set(withPrior(head("PUBLISHING", 1, List.of(target("test1", true))),
                new PriorRevisionResult("19", "1", OLD_DIGEST, "REVOKED", NOW, NOW.plusSeconds(18))));
        reconciler.reconcile();
        nanos.set(Duration.ofSeconds(18).toNanos());
        wall.set(NOW.plusSeconds(3600));
        reconciler.reconcile();
        assertThat(lastPermit().withdrawAllowed()).isFalse();
        var current = head.get();
        head.set(new ResolveResult(NOW.plusSeconds(18), current.environment(), current.changeId(), current.revision(),
                current.attempt(), current.state(), current.requestDigest(), current.targets()));
        reconciler.close();
        reconciler = instance();
        reconciler.reconcile();
        assertThat(lastPermit().withdrawAllowed()).isFalse();
    }

    @Test void disabledNeverLeasedBindingStillRequiresEmptyRoutesAndRealNegativeProbes() {
        head.set(head("PUBLISHING", 1, List.of(target("test1", false))));
        assertThat(reconciler.reconcile().state()).isEqualTo("SUCCESS");
        var proof = reports.getFirst().targets().getFirst();
        assertThat(proof.routes()).hasSize(6).allSatisfy(route -> assertThat(route.present()).isFalse());
        assertThat(proof.services()).isEmpty();
        assertThat(proof.probes()).extracting(ProbeEvidenceDTO::kind)
                .containsExactly(ProbeKindEnum.DISABLED_HOST, ProbeKindEnum.DISABLED_AUTH);
    }

    @Test void hundredTargetsShareOneUnionInventoryAndTwoBatchedAckRounds() {
        head.set(head("PUBLISHING", 1, IntStream.range(0, 100).mapToObj(i -> target("test" + i, true)).toList()));
        assertThat(reconciler.reconcile().state()).isEqualTo("SUCCESS");
        assertThat(reports.getFirst().targets()).hasSize(100);
        verify(acks, times(2)).acknowledgeAll(argThat(values -> values.size() == 100), anyMap(), any());
        verify(endpoints, times(2)).inventory(org.mockito.ArgumentMatchers.<Collection<RenderedReleaseBO>>any());
    }

    @Test void routeProjectionPreservesLargeRevisionTextAndDoesNotInventObservedGeneration() {
        var converter = Mappers.getMapper(TenantIngressRouteEvidenceConverter.class);
        var source = new RouteEvidenceBO("test1-entry", true, "uid", 9007199254740993L, 2L, DIGEST, "rv1", 4L,
                null, null, false, true, false, false);
        var result = converter.toTarget(source);
        assertThat(result.revision()).isEqualTo("9007199254740993");
        assertThat(result.fence()).isEqualTo("2");
        assertThat(result.observedGeneration()).isNull();
        var absent = converter.toTarget(new RouteEvidenceBO("test1-auth", false, null, null, null, null, null, null,
                null, null, false, false, false, false));
        assertThat(absent.present()).isFalse();
        assertThat(absent.revision()).isNull();
        assertThat(absent.uid()).isNull();
    }

    @Test void unownedOrIncompleteObservationCannotProveNoOldReference() {
        head.set(withPrior(head("SUCCESS", 1, List.of(target("test1", true))),
                new PriorRevisionResult("19", "2", OLD_DIGEST, "SERVING", null, null)));
        doReturn(new RouteObservationBO(false, "TENANT_INGRESS_ROUTE_OWNERSHIP_CONFLICT", Set.of(), List.of()))
                .when(routes).observe(any());
        reconciler.reconcile();
        assertThat(reports).noneSatisfy(report -> assertThat(report.action()).isIn(ActionEnum.STOP_RENEWAL, ActionEnum.RETIRE));
    }

    @Test void normalHistoryStopsOnlyAfterNoReferenceAndRetiresAfterCommittedObservationAndBothClocks() {
        head.set(withPrior(head("SUCCESS", 1, List.of(target("test1", true))),
                new PriorRevisionResult("19", "2", OLD_DIGEST, "SERVING", null, null)));
        reconciler.reconcile();
        assertThat(reports).extracting(ReportCommand::action).containsExactly(ActionEnum.STOP_RENEWAL);
        reconciler.reconcile();
        assertThat(reports).extracting(ReportCommand::action).containsExactly(ActionEnum.STOP_RENEWAL, ActionEnum.STOP_RENEWAL);
        nanos.set(Duration.ofSeconds(18).toNanos());
        wall.set(NOW.plusSeconds(18));
        var current = head.get();
        head.set(new ResolveResult(wall.get(), "test", current.changeId(), current.revision(), current.attempt(),
                current.state(), current.requestDigest(), current.targets()));
        reconciler.reconcile();
        assertThat(reports).extracting(ReportCommand::action)
                .containsExactly(ActionEnum.STOP_RENEWAL, ActionEnum.STOP_RENEWAL, ActionEnum.RETIRE);
    }

    @Test void historyReportReobservesRoutesRatherThanRestampingAnEarlierNoReferenceList() {
        head.set(withPrior(head("SUCCESS", 1, List.of(target("test1", true))),
                new PriorRevisionResult("19", "2", OLD_DIGEST, "SERVING", null, null)));
        var old = renderer.render(new ReleaseBO("test", "test1", "99", 19, 2, OLD_DIGEST, true, Set.of("portal")));
        var calls = new AtomicInteger();
        doAnswer(call -> calls.getAndIncrement() == 0 ? observed(call.getArgument(0), true) : observed(old, false))
                .when(routes).observe(any());
        reconciler.reconcile();
        assertThat(reports).filteredOn(report -> report.history() != null).isEmpty();
    }

    @Test void slowRouteInventoryCannotBeRelabeledAsAFreshHistoryObservation() {
        head.set(withPrior(head("SUCCESS", 1, List.of(target("test1", true))),
                new PriorRevisionResult("19", "2", OLD_DIGEST, "SERVING", null, null)));
        doAnswer(call -> {
            nanos.addAndGet(Duration.ofSeconds(11).toNanos());
            return observed(call.getArgument(0), true);
        }).when(routes).observe(any());
        reconciler.reconcile();
        assertThat(reports).filteredOn(report -> report.history() != null).isEmpty();
    }

    @Test void physicallyRevokedCompatibleHistoryGetsADrainOriginDuringTheNextPublishingRevision() {
        head.set(withPrior(head("PUBLISHING", 1, List.of(target("test1", true))),
                new PriorRevisionResult("19", "2", OLD_DIGEST, "REVOKED", null, null)));
        assertThat(reconciler.reconcile().state()).isEqualTo("PUBLISHING");
        assertThat(reports).extracting(ReportCommand::action).containsExactly(ActionEnum.STOP_RENEWAL);
        assertThat(head.get().targets().getFirst().prior().getFirst().drainNotBefore()).isEqualTo(NOW.plusSeconds(18));
    }

    @Test void foreignOwnedRouteIsARecordedFailureThatCanUseTheExistingUiRetry() {
        head.set(head("PUBLISHING", 1, List.of(target("test1", true))));
        var conflict = new RouteObservationBO(false, "TENANT_INGRESS_ROUTE_OWNERSHIP_CONFLICT", Set.of(), List.of());
        doReturn(conflict).when(routes).observe(any());
        doReturn(conflict).when(routes).reconcile(any(), any());
        assertThat(reconciler.reconcile().state()).isEqualTo("FAILED");
        assertThat(reports.getFirst().action()).isEqualTo(ActionEnum.FINALIZE);
        assertThat(reports.getFirst().targets().getFirst().reasonCode()).isEqualTo("TENANT_INGRESS_ROUTE_OWNERSHIP_CONFLICT");
        assertThat(reports.getFirst().targets().getFirst().routes()).isEmpty();
        verifyNoInteractions(probes);
    }

    @Test void conflictThatClearsDuringFinalAuthorityReadMustNotBecomePermanentFailure() {
        head.set(head("PUBLISHING", 1, List.of(target("test1", true))));
        var seen = new AtomicInteger();
        doAnswer(call -> seen.incrementAndGet() == 1
                ? new RouteObservationBO(false, "TENANT_INGRESS_ROUTE_OWNERSHIP_CONFLICT", Set.of(), List.of())
                : observed(call.getArgument(0), true)).when(routes).observe(any());
        var reads = new AtomicInteger();
        when(authority.resolve(any())).thenAnswer(call -> {
            if (reads.incrementAndGet() == 2) nanos.addAndGet(Duration.ofSeconds(11).toNanos());
            return head.get();
        });
        assertThat(reconciler.reconcile().state()).isEqualTo("PUBLISHING");
        assertThat(reports).isEmpty();
    }

    @Test void oldRouteDriftCannotBeRestampedDuringASeparateAuthorityRoundTrip() {
        head.set(head("SUCCESS", 1, List.of(target("test1", true))));
        doAnswer(call -> observed(call.getArgument(0), false)).when(routes).observe(any());
        var reads = new AtomicInteger();
        when(authority.resolve(any())).thenAnswer(call -> {
            if (reads.incrementAndGet() == 2) nanos.addAndGet(Duration.ofSeconds(11).toNanos());
            return head.get();
        });
        assertThat(reconciler.reconcile().state()).isEqualTo("PUBLISHING");
        assertThat(reports).isEmpty();
    }

    @Test void elapsedBatchBudgetCannotAuthorizeAnAttachOrAReport() {
        when(endpoints.inventory(org.mockito.ArgumentMatchers.<Collection<RenderedReleaseBO>>any())).thenAnswer(call -> {
            nanos.addAndGet(Duration.ofSeconds(31).toNanos());
            return stable;
        });
        assertThat(reconciler.reconcile().state()).isEqualTo("PUBLISHING");
        assertThat(reports).isEmpty();
        assertThat(permits).isEmpty();
    }

    @Test void oneInFlightBatchRejectsOverlappingPollRatherThanQueueing() throws Exception {
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        when(authority.resolve(any())).thenAnswer(call -> {
            entered.countDown();
            assertThat(release.await(5, TimeUnit.SECONDS)).isTrue();
            return head.get();
        });
        try (var caller = Executors.newSingleThreadExecutor()) {
            var first = caller.submit(reconciler::reconcile);
            assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue();
            assertThat(reconciler.reconcile().reasonCode()).isEqualTo("TENANT_INGRESS_RECONCILE_BUSY");
            release.countDown();
            assertThat(first.get(5, TimeUnit.SECONDS).state()).isEqualTo("SUCCESS");
        } finally { release.countDown(); }
    }

    @Test void periodicReconciliationFindsANewHeadWithoutAnyNotification() throws Exception {
        ResolveResult wanted = head.get();
        head.set(new ResolveResult(NOW, "test", null, null, null, null, null, List.of()));
        props.setPollInterval(Duration.ofMillis(10));
        var emptyRead = new CountDownLatch(1);
        var completed = new CountDownLatch(1);
        when(authority.resolve(any())).thenAnswer(call -> {
            var value = head.get();
            if (value.revision() == null) emptyRead.countDown();
            return value;
        });
        doAnswer(call -> {
            ReportCommand command = call.getArgument(0);
            var result = receive(command);
            if (command.action() == ActionEnum.FINALIZE && "SUCCESS".equals(result.state())) completed.countDown();
            return result;
        }).when(authority).report(any(), any());
        reconciler.start();
        assertThat(emptyRead.await(5, TimeUnit.SECONDS)).isTrue();
        head.set(wanted);
        assertThat(completed.await(5, TimeUnit.SECONDS)).isTrue();
        reconciler.close();
        assertThat(reports).hasSize(1);
        assertThat(head.get().state()).isEqualTo("SUCCESS");
    }

    private TenantIngressReconciler instance() {
        return new TenantIngressReconciler(props, authority, renderer, routes, endpoints, acks, probes,
                clock, nanos::get, scheduler, probePool);
    }

    private RoutePermitBO lastPermit() { return permits.get("test1").getLast(); }

    private ReportResult receive(ReportCommand command) {
        reports.add(command);
        var current = head.get();
        if (command.history() != null) {
            var old = current.targets().getFirst().prior().getFirst();
            if (command.action() == ActionEnum.RETIRE) {
                var target = current.targets().getFirst();
                head.set(head(current.state(), current.attempt(), List.of(new CurrentTargetResult(target.code(), target.host(),
                        target.authHost(), target.enabled(), target.fence(), target.applications(), target.snapshot(), List.of()))));
                return new ReportResult(command.reportId(), "RETIRED", old.drainNotBefore());
            }
            boolean seen = "REVOKED".equals(old.state());
            head.set(withPrior(current, new PriorRevisionResult(old.revision(), old.fence(), old.digest(), "REVOKED",
                    seen ? NOW : null, seen ? NOW.plusSeconds(18) : null)));
            return new ReportResult(command.reportId(), seen ? "DRAINING" : "REVOKED", seen ? NOW.plusSeconds(18) : null);
        }
        String state = command.targets().stream().allMatch(target -> target.outcome() == OutcomeEnum.PASSED) ? "SUCCESS" : "FAILED";
        head.set(new ResolveResult(current.issuedAt(), current.environment(), current.changeId(), current.revision(),
                current.attempt(), state, current.requestDigest(), current.targets()));
        return new ReportResult(command.reportId(), state, null);
    }

    private static ResolveResult head(String state, int attempt, List<CurrentTargetResult> targets) {
        return new ResolveResult(NOW, "test", "100", "20", attempt, state, DIGEST, targets);
    }

    private static ResolveResult withPrior(ResolveResult head, PriorRevisionResult prior) {
        var target = head.targets().getFirst();
        return new ResolveResult(head.issuedAt(), head.environment(), head.changeId(), head.revision(), head.attempt(), head.state(),
                head.requestDigest(), List.of(new CurrentTargetResult(target.code(), target.host(), target.authHost(), target.enabled(),
                        target.fence(), target.applications(), target.snapshot(), List.of(prior))));
    }

    private static CurrentTargetResult target(String code, boolean enabled) {
        String host = code + TenantIngressRouteRenderer.HOST_SUFFIX;
        return new CurrentTargetResult(code, host, "auth-" + host, enabled, "2", List.of("portal"),
                enabled ? new SnapshotResult("20", DIGEST, "PREPARED", JSON.createObjectNode().put("identityTenantId", "99")) : null,
                List.of());
    }

    private static RouteObservationBO observed(RenderedReleaseBO rendered, boolean converged) {
        var rows = new ArrayList<RouteEvidenceBO>();
        for (String suffix : TenantIngressRouteRenderer.ROUTE_SUFFIXES) {
            var key = rendered.release();
            String name = key.bindingCode() + "-" + suffix;
            rows.add(rendered.routes().containsKey(suffix)
                    ? new RouteEvidenceBO(name, true, "uid-" + name, key.revision(), key.fence(), key.digest(), "rv1", 1L,
                            1L, 1L, true, true, true, true)
                    : new RouteEvidenceBO(name, false, null, null, null, null, null, null, null, null, false, false, false, false));
        }
        return new RouteObservationBO(converged, converged ? null : "TENANT_INGRESS_ROUTE_PENDING",
                rendered.release().enabled() ? Set.of(rendered.release().revision()) : Set.of(), rows);
    }

    private Map<String, AckObservationBO> acknowledgements(List<RenderedReleaseBO> releases, String epoch, long expiry) {
        var result = new LinkedHashMap<String, AckObservationBO>();
        for (var rendered : releases) {
            var services = new ArrayList<ServiceEvidenceDTO>();
            var ids = new LinkedHashMap<String, String>();
            var key = rendered.release();
            for (var backend : rendered.leaseServices().stream().sorted(java.util.Comparator.comparing(BackendBO::name)).toList()) {
                String pod = backend.name() + "-pod";
                String instance = pod + ":" + epoch;
                ids.put(pod, instance);
                String receiver = switch (backend.name()) {
                    case "tianshu-admin-tenant-entry" -> "TIANSHU";
                    case "tianquan-shoubing-tenant-entry" -> "SHOUBING";
                    case "tianquan-jianshen-tenant-entry" -> "JIANSHEN";
                    case "yuheng-admin-tenant-entry" -> "YUHENG";
                    default -> "YAOGUANG";
                };
                var ack = new InstanceAckDTO(UUID.randomUUID().toString(), instance, receiver,
                        key.bindingCode() + TenantIngressRouteRenderer.HOST_SUFFIX, Long.toString(key.revision()), key.digest(),
                        Long.toString(key.fence()), 15000L, wall.get());
                services.add(new ServiceEvidenceDTO(backend.name(), "svc-" + backend.name(), "rv1", DIGEST, List.of(instance), List.of(ack)));
            }
            result.put(key.bindingCode(), new AckObservationBO(services, ids, expiry));
        }
        return Map.copyOf(result);
    }

    private List<ProbeEvidenceDTO> proof(String revision, CurrentTargetResult target) {
        var result = new ArrayList<ProbeEvidenceDTO>();
        String digest = target.snapshot() == null ? null : target.snapshot().digest();
        if (!target.enabled()) return List.of(evidence(ProbeKindEnum.DISABLED_HOST, target.host(), null, revision, digest, 404),
                evidence(ProbeKindEnum.DISABLED_AUTH, target.authHost(), null, revision, digest, 404));
        for (var kind : List.of(ProbeKindEnum.APP_DNS, ProbeKindEnum.APP_TLS)) result.add(evidence(kind, target.host(), null, revision, digest, 0));
        for (var kind : List.of(ProbeKindEnum.AUTH_DNS, ProbeKindEnum.AUTH_TLS)) result.add(evidence(kind, target.authHost(), null, revision, digest, 0));
        for (String app : List.of("portal", "tianquan-jianshen", "yuheng", "tianshu")) result.add(evidence(
                target.applications().contains(app) ? ProbeKindEnum.CONFIG : ProbeKindEnum.DISABLED_APP,
                target.host(), app, revision, digest, target.applications().contains(app) ? 200 : 404));
        for (var kind : List.of(ProbeKindEnum.OIDC_DISCOVERY, ProbeKindEnum.OIDC_JWKS)) result.add(evidence(kind,
                target.authHost(), null, revision, digest, 200));
        return List.copyOf(result);
    }

    private ProbeEvidenceDTO evidence(ProbeKindEnum kind, String host, String app, String revision, String digest, int status) {
        return new ProbeEvidenceDTO(kind, host, app, revision, digest, UUID.randomUUID().toString(), wall.get(),
                OutcomeEnum.PASSED, status, DIGEST);
    }
}
