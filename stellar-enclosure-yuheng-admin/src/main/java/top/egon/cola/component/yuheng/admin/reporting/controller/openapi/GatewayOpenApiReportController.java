package top.egon.cola.component.yuheng.admin.reporting.controller.openapi;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import top.egon.cola.component.yuheng.admin.openapi.service.GatewayOpenApiReportService;
import top.egon.cola.component.yuheng.admin.reporting.service.GatewayReportAuthentication;
import top.egon.cola.component.yuheng.contract.reporting.openapi.GatewayOpenApiPushReportDTO;
import top.egon.cola.component.yuheng.contract.reporting.openapi.GatewayOpenApiPushReportResultDTO;
import top.egon.cola.component.yuheng.openapi.annotation.EgonApiCatalog;
import top.egon.cola.component.yuheng.openapi.annotation.EgonGatewayPolicy;

/**
 * Receives HMAC-signed OpenAPI 3.1 push reports submitted by Provider services
 * at startup.
 */
@Validated
@RequiredArgsConstructor
@RestController("gatewayOpenApiReportController")
@RequestMapping(GatewayOpenApiPushReportDTO.REPORT_PATH)
@Tag(name = "yuheng-admin")
@EgonApiCatalog(
        businessDomainCode = "xingyuan",
        businessDomainName = "平台治理域",
        entityDomainCode = "yuheng-admin",
        entityDomainName = "Gateway Admin 管理实体域",
        interfaceGroupCode = "yuheng-admin"
)
public class GatewayOpenApiReportController {

    private final GatewayOpenApiReportService reports;

    @Operation(operationId = "admin.gatewayOpenApiReportController.report")
    @EgonGatewayPolicy(exposure = EgonGatewayPolicy.Exposure.EXTERNAL)
    @PostMapping
    @ResponseStatus(HttpStatus.ACCEPTED)
    public GatewayOpenApiPushReportResultDTO report(
            @Valid @RequestBody GatewayOpenApiPushReportDTO report,
            @RequestHeader("X-Yuheng-Report-Id") String reportId,
            @RequestHeader("X-Yuheng-Contract-Version") String contractVersion,
            HttpServletRequest request) {
        return reports.accept(
                authentication(request),
                report,
                reportId,
                contractVersion
        );
    }

    private GatewayReportAuthentication authentication(
            HttpServletRequest request) {
        Object value = request.getAttribute(
                GatewayReportAuthentication.REQUEST_ATTRIBUTE
        );
        if (value instanceof GatewayReportAuthentication authentication) {
            return authentication;
        }
        throw new IllegalStateException(
                "YUHENG_REPORT_AUTHENTICATION_REQUIRED"
        );
    }
}
