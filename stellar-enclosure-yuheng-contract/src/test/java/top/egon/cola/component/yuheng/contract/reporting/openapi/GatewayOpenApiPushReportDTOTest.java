package top.egon.cola.component.yuheng.contract.reporting.openapi;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class GatewayOpenApiPushReportDTOTest {

    private static final Instant NOW = Instant.parse("2026-12-14T00:00:00Z");

    @Test
    void normalizesAndSortsGroupDocumentsDeterministically() {
        GatewayOpenApiPushReportDTO report = new GatewayOpenApiPushReportDTO(
                "v1",
                "report-1",
                NOW,
                "xingyuan",
                "tianshu-admin",
                "Tianshu Admin",
                "test",
                "ziwei-test",
                "0.0.1",
                "build-1",
                "pod-1",
                Map.of(
                        "orders", "{\"openapi\":\"3.1.0\"}",
                        "inventory", "{\"openapi\":\"3.1.0\"}"
                )
        );

        assertEquals(
                List.of("inventory", "orders"),
                List.copyOf(report.groupDocuments().keySet())
        );
    }

    @Test
    void rejectsInvalidGroupCodesOrEmptyDocuments() {
        assertThrows(
                IllegalArgumentException.class,
                () -> new GatewayOpenApiPushReportDTO(
                        "v1",
                        "report-1",
                        NOW,
                        "xingyuan",
                        "tianshu-admin",
                        "Tianshu Admin",
                        "test",
                        "ziwei-test",
                        "0.0.1",
                        "build-1",
                        "pod-1",
                        Map.of("Orders", "{\"openapi\":\"3.1.0\"}")
                )
        );
        assertThrows(
                IllegalArgumentException.class,
                () -> new GatewayOpenApiPushReportDTO(
                        "v1",
                        "report-1",
                        NOW,
                        "xingyuan",
                        "tianshu-admin",
                        "Tianshu Admin",
                        "test",
                        "ziwei-test",
                        "0.0.1",
                        "build-1",
                        "pod-1",
                        Map.of()
                )
        );
    }
}
