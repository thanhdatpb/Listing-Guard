package com.thanhdatpb.listingguard.api.app;

import static com.thanhdatpb.listingguard.api.console.ConsoleTestSupport.signedIn;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;
import org.springframework.web.context.request.RequestContextHolder;

@TestPropertySource(properties = {"listing-guard.app.web.enabled=true", "listing-guard.workspace.alerts.mode=project",
        "listing-guard.app.trademark.enabled=false"})
class TrademarkOffIntegrationTest extends AppApiTestBase {
    @Test
    void onlyTheOwnerHasAnEntryAndItExplainsTheDisabledScreen() throws Exception {
        for (String who : new String[]{"owner", "lead", "seller"}) {
            RequestContextHolder.resetRequestAttributes();
            JsonNode nav = body(mvc.perform(get("/app-api/nav").with(signedIn(user(who))))
                    .andExpect(status().isOk()).andReturn()).path("nav");
            assertThat(nav.path("screens").path("TRADEMARK_OFF").asBoolean()).as(who).isEqualTo(who.equals("owner"));
            boolean present = nav.path("groups").findValuesAsText("href").stream().anyMatch(link -> link.startsWith("/app/trademark"));
            assertThat(present).as(who).isEqualTo(who.equals("owner"));
            RequestContextHolder.resetRequestAttributes();
            mvc.perform(get("/app-api/trademark").with(signedIn(user(who)))).andExpect(status().isNotFound());
        }
    }
}
