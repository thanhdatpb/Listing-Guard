package com.thanhdatpb.listingguard.api.app.web;

import io.swagger.v3.oas.models.media.Content;
import io.swagger.v3.oas.models.media.MediaType;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.media.StringSchema;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.servers.Server;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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
                    // Keep the internal contract same-origin instead of letting Springdoc infer a request host.
                    spec.setServers(List.of(new Server().url("/")));
                    // Springdoc 3 does not resolve these two Jackson 2 record envelopes under Boot 4.
                    // Keep the published internal contract explicit until its model converter supports them.
                    restoreFixResponse(spec, "/app-api/check/listings/preview-fix", "Preview", false);
                    restoreFixResponse(spec, "/app-api/check/listings/apply-fix", "Applied", true);
                    Map<String, Schema> ordered = new LinkedHashMap<>();
                    spec.getComponents().getSchemas().forEach((name, schema) -> {
                        if (name.equals("QuickCheckListingMappingRequest")) {
                            copyFixSchemas(spec, ordered, "Preview");
                        }
                        if (name.equals("KeywordRunRequest")) {
                            copyFixSchemas(spec, ordered, "Applied");
                        }
                        if (!name.equals("QuickCheckListingPreview") && !name.equals("AppResponseQuickCheckListingPreview")
                                && !name.equals("QuickCheckListingApplied") && !name.equals("AppResponseQuickCheckListingApplied")) {
                            ordered.put(name, schema);
                        }
                    });
                    spec.getComponents().setSchemas(ordered);
                }).build();
    }

    private static void copyFixSchemas(io.swagger.v3.oas.models.OpenAPI spec, Map<String, Schema> ordered, String suffix) {
        for (String name : List.of("AppResponseQuickCheckListing" + suffix, "QuickCheckListing" + suffix)) {
            ordered.put(name, spec.getComponents().getSchemas().get(name));
        }
    }

    private static void restoreFixResponse(io.swagger.v3.oas.models.OpenAPI spec, String path,
                                           String suffix, boolean applied) {
        String dataName = "QuickCheckListing" + suffix;
        String responseName = "AppResponse" + dataName;
        Schema<?> data = typed("object");
        if (applied) {
            data.addProperty("applied", typed("boolean"));
        }
        data.addProperty("levelBefore", new StringSchema());
        data.addProperty("levelAfter", new StringSchema());
        data.addProperty("before", typed("object"));
        data.addProperty("after", typed("object"));
        if (!applied) {
            data.addProperty("applicable", typed("boolean"));
            spec.getComponents().addSchemas("QuickCheckListingOpenFinding", openFinding());
            data.addProperty("verification", new StringSchema());
            data.addProperty("resolved", arrayOf(new Schema<>().$ref("#/components/schemas/QuickCheckListingOpenFinding")));
            data.addProperty("remaining", arrayOf(new Schema<>().$ref("#/components/schemas/QuickCheckListingOpenFinding")));
            data.addProperty("newWords", arrayOf(new StringSchema()));
        }
        spec.getComponents().addSchemas(dataName, data);
        spec.getComponents().addSchemas(responseName, typed("object")
                .addProperty("data", new Schema<>().$ref("#/components/schemas/" + dataName))
                .addProperty("meta", new Schema<>().$ref("#/components/schemas/Meta")));
        spec.getPaths().get(path).getPost().getResponses().get("200")
                .setContent(new Content().addMediaType("application/json", new MediaType()
                        .schema(new Schema<>().$ref("#/components/schemas/" + responseName))));
    }

    /** {@link com.thanhdatpb.listingguard.api.app.listings.ListingCheckView.OpenFinding}; only {@code evidence} may be null. */
    private static Schema<?> openFinding() {
        Schema<?> schema = typed("object");
        for (String property : List.of("pack", "ruleId", "level", "field", "message")) {
            schema.addProperty(property, new StringSchema());
        }
        Schema<?> evidence = typed("string");
        evidence.addType("null");
        schema.addProperty("evidence", evidence);
        return schema;
    }

    private static Schema<?> arrayOf(Schema<?> items) {
        Schema<?> schema = typed("array");
        schema.setItems(items);
        return schema;
    }

    private static Schema<?> typed(String type) {
        Schema<?> schema = new Schema<>();
        schema.addType(type);
        return schema;
    }
}
