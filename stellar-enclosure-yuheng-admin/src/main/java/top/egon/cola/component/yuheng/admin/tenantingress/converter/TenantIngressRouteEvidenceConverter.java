package top.egon.cola.component.yuheng.admin.tenantingress.converter;

import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.ReportingPolicy;
import top.egon.cola.component.common.core.converter.BaseForwardConverter;
import top.egon.cola.component.yuheng.admin.tenantingress.domain.dto.TenantIngressPublicationDTO.RouteEvidenceDTO;
import top.egon.cola.component.yuheng.admin.tenantingress.service.TenantIngressKubernetesService.RouteEvidenceBO;

/** One-way protocol projection; an unobserved or inconsistent controller generation stays absent. */
@Mapper(unmappedTargetPolicy = ReportingPolicy.ERROR)
public interface TenantIngressRouteEvidenceConverter extends BaseForwardConverter<RouteEvidenceBO, RouteEvidenceDTO> {
    @Override
    @Mapping(target = "observedGeneration", expression = "java(source.observedGeneration())")
    RouteEvidenceDTO toTarget(RouteEvidenceBO source);
}
