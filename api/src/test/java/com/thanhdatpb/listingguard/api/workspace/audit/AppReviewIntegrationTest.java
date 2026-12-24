package com.thanhdatpb.listingguard.api.workspace.audit;

import static com.thanhdatpb.listingguard.api.console.ConsoleTestSupport.signedIn;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.thanhdatpb.listingguard.api.console.ConsoleAccount;
import com.thanhdatpb.listingguard.api.perf.CountingDataSourceConfig;
import com.thanhdatpb.listingguard.api.perf.QueryCounter;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.SellerAccount;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * {@code /app-api/review} (ADR-072): the queue, the page of a set, the decisions of a reviewer, the comments, the notices and who is refused,
 * each checked in the database, and the size and the statements of an answer. Every client, SKU and comment is synthetic.
 */
@Import(CountingDataSourceConfig.class)
@TestPropertySource(properties = {"listing-guard.app.nav.enabled=true", "listing-guard.app.web.enabled=true",
        "listing-guard.console.mode=workspace"})
class AppReviewIntegrationTest extends ReviewBase {

    private final ObjectMapper json = new ObjectMapper();

    private MvcResult call(ConsoleAccount who, AbstractMockHttpServletRequestBuilder<?> request) throws Exception {
        nextRequest();
        return mvc.perform(request.with(signedIn(userOf(who))).with(csrf().asHeader())).andReturn();
    }

    private JsonNode data(ConsoleAccount who, AbstractMockHttpServletRequestBuilder<?> request) throws Exception {
        MvcResult result = call(who, request);
        String body = result.getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(result.getResponse().getStatus()).as(body).isEqualTo(200);
        return json.readTree(body).path("data");
    }

    private void refused(ConsoleAccount who, AbstractMockHttpServletRequestBuilder<?> request, int status, String code) throws Exception {
        MvcResult result = call(who, request);
        String body = result.getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(result.getResponse().getStatus()).as(body).isEqualTo(status);
        if (code != null) {
            assertThat(json.readTree(body).path("code").asText()).isEqualTo(code);
            assertThat(json.readTree(body).path("detail").asText()).isNotBlank().doesNotStartWith("workspace.");
        }
    }

    private MockHttpServletRequestBuilder send(String path, Object body) throws Exception {
        return post(path).contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body));
    }

    private static String path(Set_ s) {
        return "/app-api/review/" + s.parent().id();
    }

    private static Map<String, Object> map(Object... pairs) {
        Map<String, Object> found = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            found.put((String) pairs[i], pairs[i + 1]);
        }
        return found;
    }

    /** What the screen sends back: the hash of every row of the grid that has one. */
    private static Map<String, String> hashes(JsonNode set) {
        Map<String, String> found = new LinkedHashMap<>();
        set.path("grid").forEach(row -> {
            if (!row.path("hash").isNull()) {
                found.put(row.path("id").asText(), row.path("hash").asText());
            }
        });
        return found;
    }

    @Test
    void theQueueAndThePageOfASetAreForWhoReviewsAndTheApprovalTakesWhatWasShown() throws Exception {
        Set_ s = cleanSet(2);
        approved(s);
        edit(s.w(), s.child(2), Map.of("item_name", "Plain mug with a better title"));
        cleanAgain(s.shop());
        UUID round = sent(s).id();

        JsonNode queue = data(s.w().reviewer(), get("/app-api/review"));
        assertThat(queue.path("total").asInt()).isEqualTo(1);
        assertThat(queue.path("rows").get(0).path("sku").asText()).isEqualTo("MUG-P");
        assertThat(queue.path("rows").get(0).path("changed").asInt()).isEqualTo(1);
        assertThat(queue.path("rows").get(0).path("why").isNull()).isTrue();
        assertThat(queue.path("rows").get(0).path("sentBy").asText()).isEqualTo(s.w().seller().getEmail());
        assertThat(queue.path("accounts")).isNotEmpty();
        assertThat(queue.path("sellers")).hasSize(1);
        refused(s.w().seller(), get("/app-api/review"), 404, null);
        refused(s.w().outsider(), get("/app-api/review"), 404, null);
        refused(s.w().reviewer(), get("/app-api/review").param("project", s.w().beta().id().toString()), 404, null);
        refused(s.w().seller(), get(path(s)), 404, null);
        refused(s.w().outsider(), get(path(s)), 404, null);

        JsonNode set = data(s.w().reviewer(), get(path(s)));
        assertThat(set.path("id").asText()).isEqualTo(s.parent().id().toString());
        assertThat(set.path("round").asText()).isEqualTo(round.toString());
        assertThat(set.path("own").asBoolean()).isFalse();
        assertThat(set.path("unapproved").asInt()).isEqualTo(1);
        assertThat(set.path("rows")).hasSize(3);
        assertThat(set.path("next").isNull()).isTrue();
        assertThat(set.path("columns").findValuesAsText("key")).contains("item_name").doesNotContain("product_description");
        assertThat(set.path("grid").findValuesAsText("before")).contains("Plain mug Blue S1");
        assertThat(set.path("grid").findValuesAsText("value")).contains("Plain mug with a better title");
        assertThat(set.path("setHref").asText()).isEqualTo("/app/listings/" + s.parent().id());
        assertThat(data(s.w().reviewer(), get(path(s)).param("all", "true")).path("columns").findValuesAsText("key")).contains("product_description");
        // any row of the set names the page of the set
        assertThat(data(s.w().reviewer(), get("/app-api/review/" + s.child(1).id())).path("id").asText()).isEqualTo(s.parent().id().toString());
        assertThat(hashes(set)).containsEntry(s.child(2).id().toString(), fresh(s.child(2)).contentHash());

        JsonNode done = data(s.w().reviewer(), send(path(s) + "/approve", map("round", round, "seen", hashes(set))));

        assertThat(done.path("done").asBoolean()).isTrue();
        assertThat(done.path("next").isNull()).isTrue();
        assertThat(statusesOf(s)).containsOnly("APPROVED");
        assertThat(approvedHash(s.child(2))).isEqualTo(fresh(s.child(2)).contentHash());
    }

    @Test
    void aTrademarkInvestigatorCanRequestCorrectionsButCannotApproveEvenWithTheCorrectRoundAndHashes() throws Exception {
        Set_ s = cleanSet(2);
        UUID round = sent(s).id();
        var reviewer = s.w().reviewer();
        jdbc.update("UPDATE account SET role = 'TRADEMARK_REVIEWER' WHERE id = ?", reviewer.getId());
        JsonNode queue = data(reviewer, get("/app-api/review"));
        assertThat(queue.path("total").asInt()).isEqualTo(1);
        assertThat(queue.path("rows").get(0).path("why").asText()).isNotBlank();

        JsonNode set = data(reviewer, get(path(s)));
        refused(reviewer, send(path(s) + "/approve", map("round", round, "seen", hashes(set))), 403, null);
        var first = queue.path("rows").get(0);
        refused(reviewer, send("/app-api/review/approve",
                map("items", List.of(map("root", s.parent().id(), "round", round, "fingerprint", first.path("fingerprint").asText())))), 403, null);
        assertThat(statusesOf(s)).containsOnly("IN_REVIEW");
        data(reviewer, send(path(s) + "/comments", map("listing", s.child(1).id(), "column", "item_name", "body", "Check the mark on the design.")));
        data(reviewer, send(path(s) + "/changes", map("round", round, "note", "Please correct the mark.")));
        assertThat(statusesOf(s)).containsOnly("CHANGES_REQUESTED");
        assertThat(data(s.w().seller(), get(path(s) + "/panel")).path("comments")).hasSize(2);
    }

    @Test
    void theSenderSeesTheReviewOfTheSetAndTakesItBack() throws Exception {
        Set_ s = cleanSet(2);
        UUID round = sent(s).id();
        JsonNode panel = data(s.w().seller(), get(path(s) + "/panel"));
        assertThat(panel.path("waiting").asBoolean()).isTrue();
        assertThat(panel.path("canTakeBack").asBoolean()).isTrue();
        assertThat(panel.path("sentBack").asBoolean()).isFalse();
        refused(s.w().outsider(), get(path(s) + "/panel"), 404, null);
        refused(s.w().outsider(), send(path(s) + "/withdraw", map()), 404, null);

        data(s.w().reviewer(), send(path(s) + "/comments", map("listing", s.child(1).id(), "column", "item_name", "body", "Name the size")));
        JsonNode seen = data(s.w().seller(), get(path(s) + "/panel"));
        assertThat(seen.path("comments")).hasSize(1);
        assertThat(seen.path("open").asInt()).isEqualTo(1);

        JsonNode said = data(s.w().seller(), send(path(s) + "/withdraw", map()));
        assertThat(said.path("message").asText()).isNotBlank();
        assertThat(statusesOf(s)).containsOnly("DRAFT");
        assertThat(data(s.w().seller(), get(path(s) + "/panel")).path("waiting").asBoolean()).isFalse();
        assertThat(round).isNotNull();
    }

    @Test
    void aDraftOfAProjectThatReviewsIsSentFromItsOwnPageAndIsNotOfferedAsReadyToExport() throws Exception {
        Set_ s = cleanSet(2);
        String page = "/app-api/listings/" + s.parent().id();
        assertThat(data(s.w().seller(), get(page)).path("can").path("status").asBoolean()).as("ready to export would be refused").isFalse();
        JsonNode refused = data(s.w().seller(), send(page + "/status", map("to", "READY", "open", false, "reason", "")));
        assertThat(refused.path("outcome").asText()).isEqualTo("REJECTED");
        JsonNode panel = data(s.w().seller(), get(path(s) + "/panel"));
        assertThat(panel.path("canSend").asBoolean()).isTrue();
        assertThat(panel.path("resend").asBoolean()).as("nobody approved it before").isFalse();
        assertThat(data(s.w().reviewer(), get(path(s) + "/panel")).path("canSend").asBoolean()).as("who only reviews sends nothing").isFalse();

        JsonNode said = data(s.w().seller(), send(path(s) + "/resend", map()));

        assertThat(said.path("problem").isNull()).isTrue();
        assertThat(said.path("message").asText()).contains("1").contains("3");
        assertThat(statusesOf(s)).containsOnly("IN_REVIEW");
        assertThat(data(s.w().seller(), get(page)).path("can").path("status").asBoolean()).as("back to a draft is a move that works").isTrue();
    }

    @Test
    void aRowThatChangedAfterThePageWasReadIsA409AndNothingIsApproved() throws Exception {
        Set_ s = cleanSet(2);
        UUID round = sent(s).id();
        JsonNode set = data(s.w().reviewer(), get(path(s)));
        edit(s.w(), s.child(1), Map.of("item_name", "Changed under the reviewer"));

        refused(s.w().reviewer(), send(path(s) + "/approve", map("round", round, "seen", hashes(set))), 409, "review.stale");

        assertThat(jdbc.queryForObject("SELECT count(*) FROM workspace_listing WHERE client_id = ? AND approved_hash IS NOT NULL", Long.class,
                s.w().client())).isZero();
        assertThat(statusesOf(s)).containsOnly("DRAFT");
    }

    @Test
    void commentsSentencesAndSendingBack() throws Exception {
        Set_ s = cleanSet(2);
        UUID round = sent(s).id();
        // nothing to say: the set is not sent back
        refused(s.w().reviewer(), send(path(s) + "/changes", map("round", round)), 422, "review.comment.required");
        refused(s.w().seller(), send(path(s) + "/comments", map("body", "No")), 403, null);

        data(s.w().reviewer(), send(path(s) + "/sentences", map("body", "Name the size")));
        JsonNode set = data(s.w().reviewer(), get(path(s)));
        assertThat(set.path("canManageSentences").asBoolean()).isFalse();
        String sentence = set.path("sentences").get(0).path("code").asText();
        assertThat(set.path("sentences").get(0).path("label").asText()).isEqualTo("Name the size");
        refused(s.w().reviewer(), send(path(s) + "/sentences", map("id", sentence, "delete", true)), 403, null);
        assertThat(data(s.w().lead(), get(path(s))).path("canManageSentences").asBoolean()).isTrue();
        data(s.w().lead(), send(path(s) + "/sentences", map("id", sentence, "delete", true)));

        data(s.w().reviewer(), send(path(s) + "/comments", map("listing", s.child(1).id(), "column", "item_name", "body", "Say the <size>")));
        set = data(s.w().reviewer(), get(path(s)));
        assertThat(set.path("newComments").asInt()).isEqualTo(1);
        JsonNode comment = set.path("comments").get(0);
        assertThat(comment.path("body").asText()).isEqualTo("Say the <size>");
        assertThat(comment.path("row").asText()).isEqualTo(s.child(1).id().toString());
        assertThat(comment.path("column").asText()).isEqualTo("item_name");
        String id = comment.path("id").asText();
        data(s.w().reviewer(), send(path(s) + "/comments", map("body", "Like this", "replyTo", id)));
        data(s.w().reviewer(), send(path(s) + "/comments/" + id, map("resolved", true)));
        assertThat(jdbc.queryForObject("SELECT resolved_by FROM workspace_review_comment WHERE id = ?::uuid", UUID.class, id))
                .isEqualTo(s.w().reviewer().getId());
        data(s.w().reviewer(), send(path(s) + "/comments/" + id, map("resolved", false)));
        assertThat(data(s.w().reviewer(), get(path(s))).path("comments").get(0).path("replies")).hasSize(1);

        JsonNode back = data(s.w().reviewer(), send(path(s) + "/changes", map("round", round)));
        assertThat(back.path("done").asBoolean()).isTrue();
        assertThat(statusesOf(s)).containsOnly("CHANGES_REQUESTED");

        // the seller reads what they were told, marks it read and chooses the e-mails
        JsonNode notices = data(s.w().seller(), get("/app-api/review/notices"));
        assertThat(notices.path("unread").asInt()).isEqualTo(1);
        assertThat(notices.path("reviews").asBoolean()).isFalse();
        assertThat(notices.path("items").get(0).path("text").asText()).contains(s.w().reviewer().getEmail()).doesNotContain("Say the");
        assertThat(call(s.w().seller(), get("/app-api/nav")).getResponse().getContentAsString()).contains("\"NOTIFICATIONS\":true");
        data(s.w().seller(), post("/app-api/review/notices/read"));
        assertThat(data(s.w().seller(), get("/app-api/review/notices")).path("unread").asInt()).isZero();
        data(s.w().seller(), send("/app-api/review/notices/preference", map("email", false, "digest", true)));
        JsonNode chosen = data(s.w().seller(), get("/app-api/review/notices"));
        assertThat(chosen.path("email").asBoolean()).isFalse();
        assertThat(chosen.path("digest").asBoolean()).isTrue();
    }

    @Test
    void severalCleanSetsAreApprovedAtOnceAndWhatIsNotIsSaid() throws Exception {
        Set_ s = cleanSet(1);
        sent(s);
        JsonNode line = data(s.w().reviewer(), get("/app-api/review")).path("rows").get(0);

        assertThat(data(s.w().reviewer(), send("/app-api/review/approve", map("items", List.of()))).path("problem").asText()).isNotBlank();
        JsonNode said = data(s.w().reviewer(), send("/app-api/review/approve", map("items", List.of(map("root", line.path("root").asText(),
                "round", line.path("round").asText(), "fingerprint", line.path("fingerprint").asText())))));

        assertThat(said.path("message").asText()).isNotBlank();
        assertThat(said.path("problem").isNull()).isTrue();
        assertThat(statusesOf(s)).containsOnly("APPROVED");
    }

    @Test
    void aBigSetComesInPartsThatTogetherHoldEveryRowAndTheStatementsStayInBudget() throws Exception {
        World w = world();
        SellerAccount shop = amazonShop(w, "Amazon Alpha");
        List<Listing> big = family(w, shop, "BIG", 150);
        cleanAgain(shop);
        reviews.send(actorOf(w.seller()), List.of(big.get(0).id()), false, null);
        String url = "/app-api/review/" + big.get(0).id();

        MvcResult first = call(w.reviewer(), get(url).param("all", "true"));
        assertThat(first.getResponse().getContentAsByteArray().length).isLessThan(150_000);
        JsonNode set = json.readTree(first.getResponse().getContentAsString(StandardCharsets.UTF_8)).path("data");
        Map<String, String> seen = hashes(set);
        int parts = 1;
        while (!set.path("next").isNull()) {
            MvcResult more = call(w.reviewer(), get(url).param("all", "true").param("from", set.path("next").asText()));
            assertThat(more.getResponse().getContentAsByteArray().length).isLessThan(150_000);
            set = json.readTree(more.getResponse().getContentAsString(StandardCharsets.UTF_8)).path("data");
            seen.putAll(hashes(set));
            parts++;
        }
        assertThat(parts).isGreaterThan(1);
        assertThat(seen).hasSize(151);

        long queue = statements(w.reviewer(), "/app-api/review");
        long page = statements(w.reviewer(), url);
        System.out.printf("[query budget] /app-api/review: queue %d, page of a set %d, %d parts%n", queue, page, parts);
        assertThat(queue).isLessThanOrEqualTo(15);
        assertThat(page).isLessThanOrEqualTo(15);
    }

    private long statements(ConsoleAccount who, String path) throws Exception {
        call(who, get(path));
        nextRequest();
        QueryCounter.Counted<MvcResult> counted = QueryCounter.count(() -> mvc.perform(get(path).with(signedIn(userOf(who)))).andReturn());
        assertThat(counted.result().getResponse().getStatus()).as(path).isEqualTo(200);
        if (counted.count() > 15) {
            System.out.println("[query budget] " + path + "\n" + counted.describe());
        }
        return counted.count();
    }
}
