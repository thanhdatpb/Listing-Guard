package com.thanhdatpb.listingguard.api.app;

import static com.thanhdatpb.listingguard.api.console.ConsoleTestSupport.signedIn;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.thanhdatpb.listingguard.api.console.ConsoleLocaleResolver;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;
import org.springframework.web.context.request.RequestContextHolder;

/**
 * With the flags of the Trademark screen and of "Kiểm nhanh" off (their default, ADR-086) the old Console pages run as before: the menu keeps its old
 * entries and names, the new addresses lead back to the old pages and the new endpoints are not there.
 */
@Import(com.thanhdatpb.listingguard.api.TestcontainersConfig.class)
@TestPropertySource(properties = {
        "listing-guard.app.web.enabled=true",
        "listing-guard.workspace.alerts.mode=project",
        "listing-guard.phrase-screening.enabled=true"
})
class QuickCheckFlagsOffIntegrationTest extends AppApiTestBase {

    @Test
    void theNewEndpointsAreNotThere() throws Exception {
        for (String path : new String[] {"/app-api/trademark", "/app-api/check/keywords"}) {
            RequestContextHolder.resetRequestAttributes();
            mvc.perform(get(path).with(signedIn(user("seller")))).andExpect(status().isNotFound());
        }
    }

    @Test
    void theNewAddressesLeadBackToTheOldPagesAndKeepTheProject() throws Exception {
        RequestContextHolder.resetRequestAttributes();
        mvc.perform(get("/app/trademark").with(signedIn(user("seller")))).andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/console/workspace?check=NEW_RISK"));
        mvc.perform(get("/app/trademark?project=" + ALPHA).with(signedIn(user("seller")))).andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/console/workspace?check=NEW_RISK&project=" + ALPHA));
        mvc.perform(get("/app/check/keywords").with(signedIn(user("seller")))).andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/console/phrase-screening"));
        mvc.perform(get("/app/check").with(signedIn(user("seller")))).andExpect(status().is3xxRedirection()).andExpect(redirectedUrl("/console/phrase-screening"));
    }

    @Test
    void theMenuKeepsTheOldNamesAndThePagesOfTheConsole() throws Exception {
        RequestContextHolder.resetRequestAttributes();
        JsonNode frame = body(mvc.perform(get("/app-api/nav").with(signedIn(user("seller"))).cookie(new Cookie(ConsoleLocaleResolver.COOKIE, "vi"))).andReturn());
        String label = null;
        String check = null;
        String trademark = null;
        for (JsonNode group : frame.path("nav").path("groups")) {
            String code = group.path("item").path("code").asText();
            if (code.equals("PHRASES")) {
                label = group.path("item").path("label").asText();
                check = group.path("tabs").get(0).path("href").asText();
            }
            if (code.equals("TRADEMARK")) {
                trademark = group.path("tabs").get(0).path("href").asText();
            }
        }
        assertThat(label).isEqualTo("Kiểm từ khóa");
        assertThat(check).isEqualTo("/console/phrase-screening");
        assertThat(trademark).startsWith("/console/");
        assertThat(frame.path("nav").path("screens").path("TRADEMARK").asBoolean()).isFalse();
        assertThat(frame.path("nav").path("screens").path("CHECK").asBoolean()).isFalse();
    }

    @Test
    void theOldPagesAnswerAsBefore() throws Exception {
        RequestContextHolder.resetRequestAttributes();
        mvc.perform(get("/console/phrase-screening").with(signedIn(user("seller")))).andExpect(status().isOk());
        mvc.perform(get("/console/workspace?check=NEW_RISK").with(signedIn(user("seller")))).andExpect(status().isOk());
    }
}
