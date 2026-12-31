package com.thanhdatpb.listingguard.api.app;

import static com.thanhdatpb.listingguard.api.console.ConsoleTestSupport.signedIn;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.fasterxml.jackson.databind.JsonNode;
import com.thanhdatpb.listingguard.api.rewrite.RewriteTestConfig;
import com.thanhdatpb.listingguard.api.rewrite.StubLlm;
import com.thanhdatpb.listingguard.api.trademark.PilotCatalogTestConfig;
import com.thanhdatpb.listingguard.api.trademark.watchlist.WatchlistModels.EntryInput;
import com.thanhdatpb.listingguard.api.trademark.watchlist.WatchlistService;
import java.util.List;
import java.util.stream.Stream;
import java.util.stream.StreamSupport;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MvcResult;

/** The rewrite branch of the Quick Check preview, with a stub model (ADR-037): what was offered is judged again when previewed. */
@Import({com.thanhdatpb.listingguard.api.TestcontainersConfig.class, PilotCatalogTestConfig.class, RewriteTestConfig.class})
@TestPropertySource(properties = {
        "listing-guard.app.web.enabled=true",
        "listing-guard.app.quick-check.enabled=true",
        "listing-guard.trademark.ruleset=classpath:rulesets/trademark-risk-2026-12.yaml",
        // the opt-in rules of ADR-039 warn about a tag, which the default Etsy ruleset does not do for a changed one
        "listing-guard.rulesets.locations[0]=classpath:rulesets/etsy-2026-12b.yaml",
        "listing-guard.rulesets.locations[1]=classpath:rulesets/amazon-2026-12c.yaml",
        "listing-guard.llm.rewrite.enabled=true"
})
class ListingCheckRewriteIntegrationTest extends AppApiTestBase {

    private static final String MARK = "Zorvexquill";
    private static final String LATER_MARK = "Brindlewick";

    @Autowired
    StubLlm llm;
    @Autowired
    WatchlistService watchlists;

    @Test
    void anOfferedRewriteIsShownOnlyWhileTheChecksStillPassIt() throws Exception {
        watch(MARK);
        // the third one passes the rewriter but adds a warning, which no preview would show: it is not offered
        llm.reply(StubLlm.answer(StubLlm.candidate("Ceramic mug"), StubLlm.candidate(LATER_MARK + " mug"),
                StubLlm.candidate("Ceramic mug sale")));
        try {
            var session = new MockHttpSession();
            String csrf = body(mvc.perform(get("/app-api/nav").session(session).with(signedIn(user("seller"))))
                    .andReturn()).path("csrfToken").asText();
            String data = "SKU\tTitle\tDescription\tTags\tPrice\tQuantity\tCategory\tWho made\tWhen made\n"
                    + "R-1\t" + MARK + " ceramic mug\tA ceramic mug.\tmug,ceramic\t19.99\t5\tHome & Living\ti_did\tmade_to_order\n";
            MvcResult scanned = send(session, csrf, "/app-api/check/listings/scan",
                    json.createObjectNode().put("marketplace", "ETSY").put("productType", "mug").put("data", data).toString());
            JsonNode scan = body(scanned).path("data");
            List<JsonNode> offered = stream(scan.path("rows").get(0).path("fixes"))
                    .filter(fix -> fix.path("code").asText().startsWith("ADR037-")).toList();
            assertThat(offered).as(scanned.getResponse().getContentAsString()).hasSize(2);

            MvcResult shown = preview(session, csrf, scan.path("id").asText(), offered.get(0));
            assertThat(shown.getResponse().getStatus()).as(shown.getResponse().getContentAsString()).isEqualTo(200);
            JsonNode preview = body(shown).path("data");
            assertThat(preview.path("verification").asText()).isEqualTo("RECHECKED");
            assertThat(preview.path("levelBefore").asText()).isEqualTo("BLOCKED");
            assertThat(preview.path("levelAfter").asText()).isNotEqualTo("BLOCKED");
            assertThat(preview.path("resolved").toString()).containsIgnoringCase(MARK);
            assertThat(preview.path("remaining").toString()).doesNotContain("trademark-risk");

            // the second proposal passed at the scan; a mark watched since then is in it, so it is not shown any more
            watch(MARK, LATER_MARK);
            MvcResult refused = preview(session, csrf, scan.path("id").asText(), offered.get(1));
            assertThat(refused.getResponse().getStatus()).isEqualTo(422);
            assertThat(body(refused).path("code").asText()).isEqualTo("fix-not-safe");
        } finally {
            llm.reset();
            watch();
        }
    }

    /** A rewrite can change a tag and leave a warning on it: the warning is still there, so it is not resolved. */
    @Test
    void aWarningThatStaysOnARewrittenTagIsNotCalledResolved() throws Exception {
        watch(MARK);
        llm.reply(StubLlm.answer(StubLlm.candidate("Ceramic mug", StubLlm.tag(1, "blue  mug", "mug  blue"))));
        try {
            var session = new MockHttpSession();
            String csrf = body(mvc.perform(get("/app-api/nav").session(session).with(signedIn(user("seller"))))
                    .andReturn()).path("csrfToken").asText();
            String data = "SKU\tTitle\tDescription\tTags\tPrice\tQuantity\tCategory\tWho made\tWhen made\n"
                    + "R-2\t" + MARK + " ceramic mug\tA ceramic mug.\tmug,blue  mug\t19.99\t5\tHome & Living\ti_did\tmade_to_order\n";
            JsonNode scan = body(send(session, csrf, "/app-api/check/listings/scan",
                    json.createObjectNode().put("marketplace", "ETSY").put("productType", "mug").put("data", data).toString()))
                    .path("data");
            JsonNode offered = stream(scan.path("rows").get(0).path("fixes"))
                    .filter(fix -> fix.path("code").asText().startsWith("ADR037-"))
                    .findFirst().orElseThrow(() -> new AssertionError(scan.toString()));

            MvcResult shown = preview(session, csrf, scan.path("id").asText(), offered);

            assertThat(shown.getResponse().getStatus()).as(shown.getResponse().getContentAsString()).isEqualTo(200);
            JsonNode preview = body(shown).path("data");
            assertThat(preview.path("resolved").findValuesAsText("ruleId")).doesNotContain("whitespace");
            assertThat(preview.path("remaining").findValuesAsText("ruleId")).contains("whitespace");
        } finally {
            llm.reset();
            watch();
        }
    }

    private void watch(String... marks) {
        watchlists.replace(CLIENT, Stream.of(marks).map(mark -> new EntryInput(mark, List.of(), List.of(), null, null, true)).toList(),
                "api-key:test", null);
    }

    private MvcResult preview(MockHttpSession session, String csrf, String id, JsonNode fix) throws Exception {
        return send(session, csrf, "/app-api/check/listings/preview-fix",
                json.createObjectNode().put("id", id).put("row", 1).put("fixCode", fix.path("code").asText()).toString());
    }

    private MvcResult send(MockHttpSession session, String csrf, String path, String body) throws Exception {
        return mvc.perform(post(path).session(session).with(signedIn(user("seller")))
                .header("X-XSRF-TOKEN", csrf).contentType("application/json").content(body)).andReturn();
    }

    private static Stream<JsonNode> stream(JsonNode array) {
        return StreamSupport.stream(array.spliterator(), false);
    }
}
