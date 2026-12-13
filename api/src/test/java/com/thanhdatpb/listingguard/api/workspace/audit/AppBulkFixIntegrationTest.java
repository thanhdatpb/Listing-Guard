package com.thanhdatpb.listingguard.api.workspace.audit;

import static com.thanhdatpb.listingguard.api.console.ConsoleTestSupport.signedIn;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.thanhdatpb.listingguard.api.console.ConsoleAccount;
import com.thanhdatpb.listingguard.api.workspace.bulk.PreviewJobs;
import com.thanhdatpb.listingguard.api.workspace.queue.QueueModels.Group;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.TestPropertySource;

/**
 * The bulk fix of {@code /app-api/bulk-fix} (ADR-073, ADR-094 step 7h): the first step for a group and for a selection, the preview with the rows a person takes
 * out, the apply, the run and its undo, and who may not. Every client, SKU, mark and text is synthetic.
 */
@TestPropertySource(properties = {"listing-guard.app.nav.enabled=true", "listing-guard.app.web.enabled=true", "listing-guard.console.mode=workspace"})
class AppBulkFixIntegrationTest extends QueueBase {

    @Autowired
    private ObjectMapper json;

    private MockHttpServletResponse getApi(ConsoleAccount who, String path) throws Exception {
        nextRequest();
        return mvc.perform(get(path).with(signedIn(userOf(who)))).andReturn().getResponse();
    }

    private JsonNode data(MockHttpServletResponse response) throws Exception {
        assertThat(response.getStatus()).as(response.getContentAsString(StandardCharsets.UTF_8)).isEqualTo(200);
        assertThat(response.getHeader("Cache-Control")).contains("no-store");
        return json.readTree(response.getContentAsString(StandardCharsets.UTF_8)).path("data");
    }

    private MockHttpServletResponse postApi(ConsoleAccount who, String path, Object body) throws Exception {
        nextRequest();
        var request = post(path).with(signedIn(userOf(who))).with(csrf().asHeader());
        if (body != null) {
            request.contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body));
        }
        return mvc.perform(request).andReturn().getResponse();
    }

    private static String groupQuery(UUID project, Group group, String scope) {
        return "project=" + project + "&kind=" + group.kind().name() + "&key=" + group.key() + "&scope=" + scope;
    }

    private static Map<String, Object> replaceBody(UUID project, Group group, String find, String replacement) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("project", project.toString());
        body.put("kind", group.kind().name());
        body.put("key", group.key());
        body.put("scope", "all");
        body.put("operation", "REPLACE");
        body.put("find", find);
        body.put("replacement", replacement);
        body.put("wholeWord", true);
        body.put("ignoreCase", true);
        body.put("where", "cells");
        return body;
    }

    /** Starts the preview over HTTP and waits for the job the way the page does, by reading it again. */
    private String started(ConsoleAccount who, Map<String, Object> body) throws Exception {
        JsonNode answer = data(postApi(who, "/app-api/bulk-fix/preview", body));
        assertThat(answer.path("outcome").asText()).isEqualTo("STARTED");
        String token = answer.path("token").asText();
        nextRequest();
        PreviewJobs.Job job = previews.find(actorOf(who), UUID.fromString(token)).orElseThrow();
        previews.await(job, Duration.ofSeconds(60));
        return token;
    }

    @Test
    void aGroupAndASelectionOfTheListOpenTheFirstStep() throws Exception {
        Marked m = marked();
        var w = m.w();
        Group group = markGroup(w.lead(), w);

        JsonNode form = data(getApi(w.lead(), "/app-api/bulk-fix?" + groupQuery(w.alpha().id(), group, "all")));

        assertThat(form.path("kind").asText()).isEqualTo("MARK");
        assertThat(form.path("count").asInt()).isEqualTo(5);
        assertThat(form.path("tooMany").asBoolean()).isFalse();
        assertThat(form.path("defaults").path("operation").asText()).isEqualTo("DELETE");
        assertThat(form.path("defaults").path("find").asText()).isEqualToIgnoringCase(MARK);
        assertThat(form.path("columns").toString()).contains("item_name");

        JsonNode selected = data(postApi(w.lead(), "/app-api/bulk-fix/selection", Map.of("listings", List.of(m.first().get(0).id().toString()))));

        assertThat(selected.path("kind").asText()).isEmpty();
        assertThat(selected.path("count").asInt()).isEqualTo(3);
        assertThat(selected.path("defaults").path("where").asText()).isEqualTo("columns");
        assertThat(selected.path("problem").isNull()).isTrue();
        assertThat(data(postApi(w.lead(), "/app-api/bulk-fix/selection", Map.of("listings", List.of()))).path("problem").asText()).isNotBlank();
    }

    @Test
    void thePreviewTakesRowsOutAndTheApplyWritesAndTheUndoRestores() throws Exception {
        Marked m = marked();
        var w = m.w();
        Group group = markGroup(w.lead(), w);
        String token = started(w.lead(), replaceBody(w.alpha().id(), group, MARK, "Quillzeph"));

        JsonNode preview = data(getApi(w.lead(), "/app-api/bulk-fix/preview/" + token));

        assertThat(preview.path("state").asText()).isEqualTo("DONE");
        assertThat(preview.path("sets")).hasSize(2);
        assertThat(preview.path("apply").path("rows").asInt()).isEqualTo(5);
        assertThat(preview.path("apply").path("sets").asInt()).isEqualTo(2);
        assertThat(preview.path("impact").path("figures")).isNotEmpty();
        JsonNode row = preview.path("sets").get(0).path("rows").get(0);
        assertThat(row.path("cells").get(0).path("after").asText()).contains("Quillzeph").doesNotContain(MARK);
        String unit = preview.path("sets").get(0).path("unit").asText();

        assertThat(postApi(w.lead(), "/app-api/bulk-fix/preview/" + token + "/select", Map.of("set", unit, "include", false)).getStatus()).isEqualTo(200);
        JsonNode narrowed = data(getApi(w.lead(), "/app-api/bulk-fix/preview/" + token));
        assertThat(narrowed.path("apply").path("sets").asInt()).isEqualTo(1);
        assertThat(narrowed.path("sets").get(0).path("chosen").asBoolean()).isFalse();
        assertThat(postApi(w.lead(), "/app-api/bulk-fix/preview/" + token + "/select", Map.of("set", unit, "include", true)).getStatus()).isEqualTo(200);

        JsonNode applied = data(postApi(w.lead(), "/app-api/bulk-fix/preview/" + token + "/apply", null));
        assertThat(applied.path("outcome").asText()).isEqualTo("DONE");
        String run = applied.path("run").asText();
        for (var child : m.children()) {
            assertThat(title(child)).contains("Quillzeph").doesNotContain(MARK);
        }

        JsonNode runs = data(getApi(w.lead(), "/app-api/bulk-fix/runs?project=" + w.alpha().id()));
        assertThat(runs.path("lines")).hasSize(1);
        assertThat(runs.path("lines").get(0).path("id").asText()).isEqualTo(run);
        JsonNode page = data(getApi(w.lead(), "/app-api/bulk-fix/runs/" + run));
        assertThat(page.path("rows").asInt()).isEqualTo(5);
        assertThat(page.path("lines")).hasSize(5);
        assertThat(page.path("undoable").asBoolean()).isTrue();
        assertThat(data(postApi(w.lead(), "/app-api/bulk-fix/preview/" + token + "/apply", null)).path("outcome").asText()).isEqualTo("DONE");

        JsonNode undone = data(postApi(w.lead(), "/app-api/bulk-fix/runs/" + run + "/undo", null));
        assertThat(undone.path("outcome").asText()).isEqualTo("DONE");
        for (var child : m.children()) {
            assertThat(title(child)).contains(MARK);
        }
        assertThat(data(getApi(w.lead(), "/app-api/bulk-fix/runs/" + run)).path("undoable").asBoolean()).isFalse();
    }

    @Test
    void aGroupSaysWhatItTouchesBeforeAnythingIsChosen() throws Exception {
        Marked m = marked();
        var w = m.w();
        Group group = markGroup(w.lead(), w);

        JsonNode answer = data(getApi(w.lead(), "/app-api/bulk-fix/impact?" + groupQuery(w.alpha().id(), group, "all")));

        assertThat(answer.path("impact").path("figures")).isNotEmpty();
        assertThat(answer.path("impact").path("headline").asText()).isNotBlank();
        assertThat(answer.path("impact").path("sample")).isNotEmpty();
        assertThat(answer.path("impact").path("sample").get(0).path("href").asText()).startsWith("/app/listings/");
        assertThat(answer.path("fix").asText()).startsWith("/app/listings/bulk-fix?");
        assertThat(getApi(w.outsider(), "/app-api/bulk-fix/impact?" + groupQuery(w.alpha().id(), group, "all")).getStatus()).isEqualTo(404);
        assertThat(data(getApi(w.seller(), "/app-api/bulk-fix/impact?" + groupQuery(w.alpha().id(), group, "all"))).path("fix").isNull()).isTrue();
    }

    @Test
    void theHistoryOfARowWrittenByARunLinksToTheRun() throws Exception {
        var w = world();
        serve("queue", "Unrelatedmark");
        var mug = etsyListing(w, w.seller(), w.alphaShop(), "ETSY-1", MARK + " mug", "Plain description.", "mug");
        watch(w.team(), MARK);
        audit();
        nextRequest();
        Group group = markGroup(w.lead(), w);
        String token = started(w.lead(), replaceBody(w.alpha().id(), group, MARK, "Quillzeph"));
        String run = data(postApi(w.lead(), "/app-api/bulk-fix/preview/" + token + "/apply", null)).path("run").asText();

        JsonNode history = data(getApi(w.lead(), "/app-api/listings/" + mug.id() + "/history"));

        assertThat(history.path("versions").get(0).path("run").asText()).isEqualTo(run);
        assertThat(history.path("versions").get(history.path("versions").size() - 1).path("run").isNull()).isTrue();
    }

    @Test
    void theFormsOfTheRuleAndTheWatchlistPreviewWhatTheyWouldMove() throws Exception {
        Marked m = marked();
        var w = m.w();
        String project = w.alpha().id().toString();

        JsonNode watch = data(getApi(w.owner(), "/app-api/settings/watchlist?project=" + project));
        boolean offered = false;
        for (JsonNode block : watch.path("blocks")) {
            for (JsonNode form : block.path("forms")) {
                offered |= "watchlist/impact".equals(form.path("alt").asText());
            }
        }
        assertThat(offered).isTrue();

        JsonNode impact = data(postApi(w.owner(), "/app-api/settings/watchlist/impact", Map.of("values", Map.of("project", project, "mark", "Brandnewmark", "aliases", ""))));
        assertThat(impact.path("status").asText()).isEqualTo("ok");
        assertThat(impact.path("blocks").get(0).path("figures")).isNotEmpty();
        assertThat(postApi(w.outsider(), "/app-api/settings/watchlist/impact", Map.of("values", Map.of("project", project, "mark", "Brandnewmark"))).getStatus()).isNotEqualTo(500);

        JsonNode unknown = data(postApi(w.owner(), "/app-api/settings/rules/impact", Map.of("values", Map.of("project", project, "rule", "no-such-rule", "level", "ERROR"))));
        assertThat(unknown.path("status").asText()).isEqualTo("error");
        assertThat(unknown.path("error").asText()).isNotBlank();
    }

    @Test
    void aSecondPreviewWhileOneIsAtWorkAndAGonePreviewAreAnswers() throws Exception {
        Marked m = marked();
        var w = m.w();
        Group group = markGroup(w.lead(), w);

        JsonNode gone = data(getApi(w.lead(), "/app-api/bulk-fix/preview/" + UUID.randomUUID()));
        assertThat(gone.path("state").asText()).isEqualTo("GONE");
        assertThat(data(postApi(w.lead(), "/app-api/bulk-fix/preview/" + UUID.randomUUID() + "/apply", null)).path("outcome").asText()).isEqualTo("GONE");
        assertThat(getApi(w.lead(), "/app-api/bulk-fix/preview/not-a-token").getStatus()).isEqualTo(404);
        assertThat(postApi(w.lead(), "/app-api/bulk-fix/preview/" + UUID.randomUUID() + "/select", Map.of("set", "x", "include", false)).getStatus()).isEqualTo(404);

        String token = started(w.lead(), replaceBody(w.alpha().id(), group, MARK, "Quillzeph"));
        assertThat(data(postApi(w.lead(), "/app-api/bulk-fix/preview/" + token + "/cancel", null)).path("outcome").asText()).isEqualTo("DONE");
        assertThat(data(getApi(w.lead(), "/app-api/bulk-fix/preview/" + token)).path("state").asText()).isEqualTo("GONE");
    }

    @Test
    void aSellerFixesOnlyTheirOwnWorkAndWhoSeesNoProjectFindsNothing() throws Exception {
        Marked m = marked();
        var w = m.w();
        Group group = markGroup(w.lead(), w);

        assertThat(getApi(w.seller(), "/app-api/bulk-fix?" + groupQuery(w.alpha().id(), group, "all")).getStatus()).isEqualTo(403);
        assertThat(getApi(w.reviewer(), "/app-api/bulk-fix?" + groupQuery(w.alpha().id(), group, "all")).getStatus()).isEqualTo(403);
        assertThat(getApi(w.outsider(), "/app-api/bulk-fix?" + groupQuery(w.alpha().id(), group, "all")).getStatus()).isEqualTo(404);
        assertThat(postApi(w.outsider(), "/app-api/bulk-fix/preview", replaceBody(w.alpha().id(), group, MARK, "Quillzeph")).getStatus()).isEqualTo(404);
        assertThat(postApi(w.seller(), "/app-api/bulk-fix/preview", replaceBody(w.alpha().id(), group, MARK, "Quillzeph")).getStatus()).isEqualTo(403);
        assertThat(getApi(w.lead(), "/app-api/bulk-fix?project=" + w.alpha().id() + "&kind=NOPE&key=x").getStatus()).isEqualTo(404);
        assertThat(getApi(w.lead(), "/app-api/bulk-fix/runs/" + UUID.randomUUID()).getStatus()).isEqualTo(404);
        assertThat(getApi(w.outsider(), "/app-api/bulk-fix/runs?project=" + w.alpha().id()).getStatus()).isEqualTo(404);
    }
}
