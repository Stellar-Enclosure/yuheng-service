package top.egon.cola.component.yuheng.mcp.engine;

import jakarta.validation.Validator;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import top.egon.cola.component.common.core.validation.ValidationUtils;
import top.egon.cola.component.yuheng.mcp.engine.mcp.dao.McpApprovalDAO;
import top.egon.cola.component.yuheng.mcp.engine.mcp.dao.McpTaskDAO;

/** Starts the dedicated MCP protocol runtime and its scoped management actions. */
@SpringBootApplication(scanBasePackages = {
        "top.egon.cola.component.yuheng.mcp.engine.bootstrap",
        "top.egon.cola.component.yuheng.mcp.engine.config",
        "top.egon.cola.component.yuheng.mcp.engine.mcp",
        "top.egon.cola.component.yuheng.admin.mcp.controller",
        "top.egon.cola.component.yuheng.admin.mcp.service"
})
@MapperScan(basePackageClasses = {McpTaskDAO.class, McpApprovalDAO.class})
public class McpGatewayEngineApplication {

    @Bean("yuhengMcpPrimaryValidationUtils")
    @Primary
    ValidationUtils yuhengMcpPrimaryValidationUtils(Validator validator) {
        return new ValidationUtils(validator);
    }

    public static void main(String[] args) {
        SpringApplication.run(McpGatewayEngineApplication.class, args);
    }
}
