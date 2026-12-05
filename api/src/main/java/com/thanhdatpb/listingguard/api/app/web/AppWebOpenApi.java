package com.thanhdatpb.listingguard.api.app.web;

import io.swagger.v3.oas.models.info.Info;
import java.util.List;
import org.springdoc.core.models.GroupedOpenApi;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "listing-guard.app.web.export-openapi", havingValue = "true")
class AppWebOpenApi {

    @Bean
    GroupedOpenApi appApi() {
        return GroupedOpenApi.builder().group("app-api").pathsToMatch("/app-api/**")
                .addOpenApiCustomizer(spec -> {
                    spec.setInfo(new Info().title("Listing Guard App API").version("internal"));
                    spec.setSecurity(List.of());
                    spec.getComponents().setSecuritySchemes(null);
                    spec.setServers(null);
                }).build();
    }
}
