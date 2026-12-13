package com.thanhdatpb.listingguard.api.app;

import static com.thanhdatpb.listingguard.api.console.ConsoleTestSupport.signedIn;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;

@Import({com.thanhdatpb.listingguard.api.TestcontainersConfig.class})
@TestPropertySource(properties = {
        "listing-guard.app.web.enabled=true",
        "listing-guard.app.quick-check.enabled=true"
})
class CheckHistoryIntegrationTest extends AppApiTestBase {

    @Test
    void thePageIsFilteredAndCounted() throws Exception {
        JsonNode page = body(mvc.perform(get("/app-api/check/history").param("period", "30").param("marketplace", "ETSY").param("sku", "S-1")
                .with(signedIn(user("seller")))).andExpect(status().isOk()).andReturn()).path("data");
        assertThat(page.path("rows").isArray()).isTrue();
        assertThat(page.path("pages").asInt()).isGreaterThanOrEqualTo(1);
        assertThat(page.path("filters").path("period").asText()).isEqualTo("30");
        assertThat(page.path("filters").path("active").asBoolean()).isTrue();
        JsonNode plain = body(mvc.perform(get("/app-api/check/history").param("period", "nonsense").with(signedIn(user("seller"))))
                .andExpect(status().isOk()).andReturn()).path("data");
        assertThat(plain.path("filters").path("period").asText()).isEqualTo("all");
        assertThat(plain.path("filters").path("active").asBoolean()).isFalse();
    }

    @Test
    void anUnknownPackIsNotFound() throws Exception {
        mvc.perform(get("/app-api/check/history/nothing/" + UUID.randomUUID()).with(signedIn(user("seller")))).andExpect(status().isNotFound());
    }
}
