package com.thanhdatpb.listingguard.api.app;

import static com.thanhdatpb.listingguard.api.console.ConsoleTestSupport.signedIn;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.fasterxml.jackson.databind.JsonNode;
import com.thanhdatpb.listingguard.api.client.ClientProvisioning;
import com.thanhdatpb.listingguard.api.console.ConsoleUser;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

/**
 * The edge of {@code /app-api} (ADR-080 §1.2, §2): it runs on the console's session and nothing else, a request that changes something needs the CSRF token, who
 * is refused a page is offered no way to it by the JSON, and both languages answer with words.
 */
class AppApiBoundaryTest extends AppApiTestBase {

    @Autowired
    @Qualifier("requestMappingHandlerMapping")
    RequestMappingHandlerMapping mappings;
    @Autowired
    ClientProvisioning provisioning;

    private Set<String> endpoints() {
        Set<String> found = new LinkedHashSet<>();
        mappings.getHandlerMethods().keySet().forEach(info -> info.getPatternValues().stream().filter(p -> p.startsWith("/app-api")).forEach(found::add));
        return found;
    }

    private void refused(MockHttpServletRequestBuilder request, int status, String code) throws Exception {
        RequestContextHolder.resetRequestAttributes();
        MvcResult result = mvc.perform(request).andReturn();
        assertThat(result.getResponse().getStatus()).isEqualTo(status);
        assertThat(result.getResponse().getContentType()).startsWith("application/problem+json");
        JsonNode problem = body(result);
        assertThat(problem.get("code").asText()).isEqualTo(code);
        assertThat(problem.get("type").asText()).isEqualTo("urn:listing-guard:problem:" + code);
        assertThat(result.getResponse().getRedirectedUrl()).as("no redirect to the sign-in page").isNull();
    }

    @Test
    void everyEndpointNeedsASession() throws Exception {
        assertThat(endpoints()).contains("/app-api/me");
        Set<String> paths = new LinkedHashSet<>(endpoints());
        paths.add("/app-api");
        paths.add("/app-api/nothing-here");
        String key = provisioning.createKey("appapicontract", "boundary").secret();
        for (String path : paths) {
            String address = path.replaceAll("\\{[^}]+}", UUID.randomUUID().toString());
            refused(get(address), 401, "unauthorized");
            refused(post(address), 401, "unauthorized");
            refused(post(address).with(csrf()), 401, "unauthorized");
            // a key of the API opens nothing here
            refused(get(address).header("X-API-Key", key), 401, "unauthorized");
        }
    }

    @Test
    void aRequestThatChangesSomethingNeedsTheCsrfToken() throws Exception {
        refused(post("/app-api/me").with(signedIn(user("owner"))), 403, "csrf");
        refused(post("/app-api/me").with(signedIn(user("owner"))).with(csrf().useInvalidToken()), 403, "csrf");
        RequestContextHolder.resetRequestAttributes();
        assertThat(mvc.perform(post("/app-api/me").with(signedIn(user("owner"))).with(csrf())).andReturn().getResponse().getStatus())
                .as("with the token the request reaches the endpoint, which only reads").isEqualTo(405);
        refused(get("/app-api/nothing-here").with(signedIn(user("owner"))), 404, "not-found");
    }

    @Test
    void aSessionWhoseAccountIsNoLongerOfItsClientSeesNothing() throws Exception {
        refused(get("/app-api/me").with(signedIn(new ConsoleUser("contract-gone@example.test", CLIENT))), 403, "forbidden");
        UUID other = provisioning.createClient("other" + UUID.randomUUID().toString().replace("-", "").substring(0, 12)).getId();
        ConsoleUser moved = new ConsoleUser(user("owner").email(), other);
        refused(get("/app-api/me").with(signedIn(moved)), 403, "forbidden");
        RequestContextHolder.resetRequestAttributes();
        assertThat(mvc.perform(get("/console/workspace").with(signedIn(moved))).andReturn().getResponse().getStatus()).as("as the page answers").isEqualTo(403);
    }

    @Test
    void theMenuOfTheJsonOffersNoPageThatRefusesThePerson() throws Exception {
        for (String who : PEOPLE.keySet()) {
            JsonNode groups = body(me(user(who), "en")).at("/data/nav/groups");
            assertThat(groups.size()).as(who).isPositive();
            Set<String> addresses = new LinkedHashSet<>();
            for (JsonNode group : groups) {
                addresses.add(group.get("href").asText());
                group.get("tabs").forEach(tab -> addresses.add(tab.get("href").asText()));
                group.get("badges").forEach(badge -> {
                    if (!badge.get("countPath").isNull()) {
                        addresses.add(badge.get("countPath").asText());
                    }
                });
            }
            for (String address : addresses) {
                RequestContextHolder.resetRequestAttributes();
                assertThat(mvc.perform(get(address).with(signedIn(user(who)))).andReturn().getResponse().getStatus()).as(who + " " + address).isLessThan(400);
            }
        }
    }

    @Test
    void bothLanguagesAnswerWithWords() throws Exception {
        for (String who : PEOPLE.keySet()) {
            String english = me(user(who), "en").getResponse().getContentAsString(StandardCharsets.UTF_8);
            String vietnamese = me(user(who), "vi").getResponse().getContentAsString(StandardCharsets.UTF_8);
            assertThat(english).as(who).doesNotContain("??", "app.nav.", "app.role.", "nav.ws.").contains("\"locale\":\"en\"");
            assertThat(vietnamese).as(who).doesNotContain("??", "app.nav.", "app.role.", "nav.ws.").contains("\"locale\":\"vi\"").isNotEqualTo(english);
        }
    }

    @Test
    void aChosenProjectStaysInTheWorkPagesAndAnythingElseIsDropped() throws Exception {
        RequestContextHolder.resetRequestAttributes();
        String with = mvc.perform(get("/app-api/me?project=" + ALPHA).with(signedIn(user("lead")))).andReturn().getResponse().getContentAsString();
        assertThat(with).contains("/console/workspace/queue?project=" + ALPHA).doesNotContain("/console/workspace/export?project=");
        RequestContextHolder.resetRequestAttributes();
        String junk = mvc.perform(get("/app-api/me?project=%22%3Cx%3E").with(signedIn(user("lead")))).andReturn().getResponse().getContentAsString();
        assertThat(junk).doesNotContain("<x>", "?project=");
    }
}
