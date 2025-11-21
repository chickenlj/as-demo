package io.agentscope.runtime.mcp.provider;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.info.Contact;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class OpenApiConfig {

    @Bean
    public OpenAPI customOpenAPI() {
        return new OpenAPI()
                .info(new Info()
                        .title("Agentscope MCP Provider API")
                        .version("1.0.0")
                        .description("天气预报查询服务 API 文档")
                        .contact(new Contact()
                                .name("Agentscope Team")
                                .email("support@agentscope.io")));
    }
}

