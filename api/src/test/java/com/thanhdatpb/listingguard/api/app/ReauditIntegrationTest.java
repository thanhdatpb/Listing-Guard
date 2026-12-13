package com.thanhdatpb.listingguard.api.app;

import static com.thanhdatpb.listingguard.api.console.ConsoleTestSupport.signedIn;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.thanhdatpb.listingguard.api.trademark.PilotCatalogTestConfig;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Import;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.request.MockMultipartHttpServletRequestBuilder;

@Import({com.thanhdatpb.listingguard.api.TestcontainersConfig.class, PilotCatalogTestConfig.class})
@TestPropertySource(properties = {
        "listing-guard.app.web.enabled=true",
        "listing-guard.app.quick-check.enabled=true",
        "listing-guard.trademark.ruleset=classpath:rulesets/trademark-risk-2026-12.yaml"
})
class ReauditIntegrationTest extends AppApiTestBase {

    private static final String FILE = "SKU,TITLE,DESCRIPTION,PRICE,QUANTITY,TAGS,MATERIALS\n"
            + "S-1,Handmade ceramic mug,A synthetic mug.,19.99,5,\"mug,ceramic\",clay\n"
            + "S-2,Linen cushion cover,A synthetic cover.,24.00,3,\"cushion,linen\",linen\n";

    private String token(MockHttpSession session) throws Exception {
        return body(mvc.perform(get("/app-api/nav").session(session).with(signedIn(user("seller")))).andReturn()).path("csrfToken").asText();
    }

    private JsonNode run(MockHttpSession session, String csrf, String marketplace, String name, String text) throws Exception {
        MockMultipartHttpServletRequestBuilder request = multipart("/app-api/check/reaudit/run").session(session).with(signedIn(user("seller")))
                .header("X-XSRF-TOKEN", csrf);
        request.file(new MockMultipartFile("file", name, "text/csv", text.getBytes(StandardCharsets.UTF_8))).param("marketplace", marketplace).param("account", "Shop A");
        return body(mvc.perform(request).andExpect(status().isOk()).andReturn()).path("data");
    }

    @Test
    void aFileIsRunAndTheRunIsListedAmongTheRecentOnes() throws Exception {
        var session = new MockHttpSession();
        String csrf = token(session);
        JsonNode done = run(session, csrf, "ETSY", "export.csv", FILE);
        assertThat(done.path("problem").isNull()).as(done.toString()).isTrue();
        JsonNode result = done.path("result");
        assertThat(result.path("rowsTotal").asInt()).isEqualTo(2);
        assertThat(result.path("account").asText()).isEqualTo("Shop A");
        JsonNode form = body(mvc.perform(get("/app-api/check/reaudit").param("marketplace", "ETSY").with(signedIn(user("seller"))))
                .andExpect(status().isOk()).andReturn()).path("data");
        assertThat(form.path("labels").toString()).contains("Shop A");
        assertThat(form.path("recent").size()).isGreaterThanOrEqualTo(1);
    }

    @Test
    void aFileThatCannotBeUsedComesBackAsAProblemAndNothingIsChecked() throws Exception {
        var session = new MockHttpSession();
        JsonNode refused = run(session, token(session), "ETSY", "export.pdf", FILE);
        assertThat(refused.path("problem").asText()).isNotBlank();
        assertThat(refused.path("result").isNull()).isTrue();
    }
}
