package top.egon.cola.component.yuheng.admin.bootstrap;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.WebApplicationType;
import top.egon.cola.component.yuheng.admin.tenantingress.config.TenantIngressPublisherConfiguration;
import top.egon.cola.component.yuheng.admin.tenantingress.service.TenantIngressReconciler;

import java.util.Map;

/** Entry point for the publisher process with its own non-web application context. */
public final class TenantIngressPublisherApplication {
    public static final String COMMAND = TenantIngressPublisherConfiguration.PROFILE;

    private TenantIngressPublisherApplication() { }

    public static void run(String... arguments) {
        var application = new SpringApplication(TenantIngressPublisherConfiguration.class);
        application.setWebApplicationType(WebApplicationType.NONE);
        application.setAdditionalProfiles(TenantIngressPublisherConfiguration.PROFILE);
        application.setDefaultProperties(Map.of("spring.config.name", COMMAND));
        var context = application.run(arguments);
        try {
            context.getBean(TenantIngressReconciler.class).start();
        } catch (RuntimeException failure) {
            context.close();
            throw failure;
        }
    }
}
