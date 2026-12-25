package com.thanhdatpb.listingguard.api.workspace.audit;

import static com.thanhdatpb.listingguard.api.console.ConsoleTestSupport.signedIn;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.thanhdatpb.listingguard.api.console.ConsoleAccount;
import com.thanhdatpb.listingguard.api.console.ConsoleRole;
import com.thanhdatpb.listingguard.api.trademark.TrademarkCheckService;
import com.thanhdatpb.listingguard.api.trademark.TrademarkUnavailableException;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ExportFormat;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.Marketplace;
import com.thanhdatpb.listingguard.api.workspace.assets.ImageTextReader;
import com.thanhdatpb.listingguard.api.workspace.designcheck.DesignMail;
import com.thanhdatpb.listingguard.api.workspace.look.PictureLooks;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.Project;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.ProjectRole;
import com.thanhdatpb.listingguard.api.workspace.review.ReviewModels.Preference;
import com.thanhdatpb.listingguard.api.workspace.review.ReviewStore;
import com.thanhdatpb.listingguard.image.look.LookReading;
import com.thanhdatpb.listingguard.image.look.PictureLooker;
import com.thanhdatpb.listingguard.image.ocr.OcrReader;
import com.thanhdatpb.listingguard.image.ocr.OcrReading;
import com.thanhdatpb.listingguard.image.sidecar.SidecarState;
import java.awt.Color;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.mail.MailSendException;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;

/**
 * ADR-124: a checked design goes from the designer to a seller of the project, with nobody in between, and only when nothing is left to fix, to answer or to give a
 * reason for. The versions of a design, the gate, a person's word where no machine read the picture, who sees what at each step, the way into a listing and the way
 * back, the log and the e-mail. Every picture is drawn here, every mark and person is made up, and no server is asked to read or to look at anything.
 */
@TestPropertySource(properties = {"listing-guard.app.nav.enabled=true", "listing-guard.app.web.enabled=true", "listing-guard.console.mode=workspace",
        "listing-guard.workspace.assets.enabled=true", "listing-guard.ai.sidecar.base-url=http://127.0.0.1:9",
        "listing-guard.workspace.image-text.auto-start=false", "listing-guard.workspace.design-check.enabled=true",
        "listing-guard.workspace.design-objects.enabled=true", "listing-guard.workspace.design-objects.auto-start=false",
        "listing-guard.workspace.review.email.enabled=true", "listing-guard.workspace.review.email.batch-delay=PT0S",
        "listing-guard.workspace.review.email.check-every=P1D", "listing-guard.workspace.review.email.digest-cron=-"})
class DesignHandoffIntegrationTest extends VariationsBase {

    private static final String FOLDER = ImageTextFixtures.folder();
    private static final String LIST = "/app-api/design-checks";
    private static final String GIVEN = LIST + "/given";

    @DynamicPropertySource
    static void directory(DynamicPropertyRegistry registry) {
        registry.add("listing-guard.workspace.assets.directory", () -> FOLDER);
    }

    @Autowired
    private ObjectMapper json;
    @Autowired
    private ImageTextReader reader;
    @Autowired
    private PictureLooks looks;
    @Autowired
    private DesignMail mail;
    @Autowired
    private ReviewStore preferences;
    @MockitoBean
    private OcrReader ocr;
    @MockitoBean
    private PictureLooker looker;
    @MockitoSpyBean
    private TrademarkCheckService trademarks;

    private World w;
    private ConsoleAccount designer;

    @BeforeEach
    void peopleAndMachines() {
        w = world();
        designer = member(w.alpha(), "dz", ProjectRole.DESIGNER);
        serve("design-handoff", "quorra vale");
        when(ocr.state()).thenReturn(SidecarState.READY);
        when(ocr.read(any())).thenReturn(ImageTextFixtures.reading("HAPPY DAYS"));
        sees("guitar", 0.01);
    }

    private void sees(String object, double score) {
        when(looker.look(any())).thenReturn(new LookReading(LookReading.Status.DONE, "fake@1", List.of(new LookReading.Found(object, score, 0, 0, 60, 40))));
    }

    private ConsoleAccount member(Project project, String prefix, ProjectRole role) {
        ConsoleAccount account = console.saveAndFlush(new ConsoleAccount(prefix + "-" + UUID.randomUUID() + "@example.test", w.client(), ConsoleRole.MEMBER));
        projectStore.putMember(w.client(), project.id(), account.getId(), role, null);
        return account;
    }

    // ------------------------------------------------------------------ requests

    private MockHttpServletResponse call(ConsoleAccount who, AbstractMockHttpServletRequestBuilder<?> request) throws Exception {
        org.springframework.web.context.request.RequestContextHolder.resetRequestAttributes();
        return mvc.perform(request.with(signedIn(userOf(who))).with(csrf().asHeader())).andReturn().getResponse();
    }

    private JsonNode body(MockHttpServletResponse response) throws Exception {
        String body = response.getContentAsString(StandardCharsets.UTF_8);
        assertThat(response.getStatus()).as(body).isEqualTo(200);
        return json.readTree(body).path("data");
    }

    private JsonNode read(ConsoleAccount who, String path) throws Exception {
        return body(call(who, get(path)));
    }

    private AbstractMockHttpServletRequestBuilder<?> written(String path, Map<String, ?> body) throws Exception {
        return post(path).contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body));
    }

    private int status(ConsoleAccount who, String path, Map<String, ?> body) throws Exception {
        return call(who, written(path, body)).getStatus();
    }

    /** What an action that went well says. */
    private String done(ConsoleAccount who, String path, Map<String, ?> body) throws Exception {
        JsonNode answer = body(call(who, written(path, body)));
        assertThat(answer.path("outcome").asText()).as(answer.toString()).isEqualTo("DONE");
        return answer.path("notice").asText();
    }

    /** Why an action was refused. */
    private String refused(ConsoleAccount who, String path, Map<String, ?> body) throws Exception {
        JsonNode answer = body(call(who, written(path, body)));
        assertThat(answer.path("outcome").asText()).as(answer.toString()).isEqualTo("REJECTED");
        return answer.path("notice").asText();
    }

    private static AbstractMockHttpServletRequestBuilder<?> picture(String path, String text, Color color, Map<String, String> more) {
        var request = multipart(path).file(new MockMultipartFile("file", "a.png", "image/png", ImageTextFixtures.picture(color)));
        more.forEach(request::param);
        if (text != null) {
            request.param("text", text);
        }
        return request;
    }

    private String send(ConsoleAccount who, String name, String text, Color color) throws Exception {
        return made(call(who, picture(LIST, text, color, Map.of("project", w.alpha().id().toString(), "name", name, "marketplace", "ETSY"))));
    }

    private String made(MockHttpServletResponse response) throws Exception {
        JsonNode answer = body(response);
        assertThat(answer.path("outcome").asText()).as(answer.toString()).isEqualTo("DONE");
        return answer.path("id").asText();
    }

    private String revise(ConsoleAccount who, String id, String text, Color color) throws Exception {
        return made(call(who, picture(LIST + "/" + id + "/versions", text, color, Map.of())));
    }

    /** What the jobs of the server do: every picture that waits is read and looked at, also those other tests left in the shared database. */
    private void work() {
        for (int i = 0; i < 2000 && (reader.readNext() | looks.lookNext()); i++) {
            // one picture a turn
        }
    }

    /** A design with nothing in it, read and looked at. */
    private String clean(String name, Color color) throws Exception {
        String id = send(designer, name, null, color);
        work();
        assertThat(design(designer, id).path("level").asText()).isEqualTo("OK");
        return id;
    }

    private String given(String name, Color color) throws Exception {
        String id = clean(name, color);
        done(designer, at(id, "give"), Map.of("sellerId", w.seller().getId()));
        return id;
    }

    private static String at(String id, String action) {
        return LIST + "/" + id + "/" + action;
    }

    private JsonNode design(ConsoleAccount who, String id) throws Exception {
        return read(who, LIST + "/" + id);
    }

    private JsonNode handoff(ConsoleAccount who, String id) throws Exception {
        return design(who, id).path("handoff");
    }

    private static List<String> ids(JsonNode list) {
        List<String> ids = new ArrayList<>();
        list.path("items").forEach(item -> ids.add(item.path("id").asText()));
        return ids;
    }

    private JsonNode row(ConsoleAccount who, String id) throws Exception {
        for (JsonNode item : read(who, LIST).path("items")) {
            if (item.path("id").asText().equals(id)) {
                return item;
            }
        }
        throw new AssertionError(id + " is not in the list of " + who.getEmail());
    }

    /** As if the trademark part had found these marks, all of this level, and everything had run. */
    private void found(String id, String level, String findingLevel, String... marks) {
        String findings = Arrays.stream(marks).map(mark -> "{\"pack\":\"trademark\",\"ruleId\":\"exact_mark\",\"level\":\"" + findingLevel
                + "\",\"source\":\"CATALOG\",\"field\":\"design_text\",\"mark\":\"" + mark + "\",\"message\":\"m\"}").collect(Collectors.joining(",", "[", "]"));
        jdbc.update("UPDATE workspace_design_check SET findings = ?::jsonb, level = ? WHERE id = ?", findings, level, UUID.fromString(id));
    }

    private List<String> steps(String firstId) {
        return jdbc.queryForList("SELECT kind FROM workspace_design_step WHERE design_id = ? ORDER BY id", String.class, UUID.fromString(firstId));
    }

    private Map<String, Object> stored(String id) {
        return jdbc.queryForMap("SELECT handoff, given_to, version, newest, design_id FROM workspace_design_check WHERE id = ?", UUID.fromString(id));
    }

    // ------------------------------------------------------------------ the versions of a design

    @Test
    void aNewVersionIsACheckOfItsOwnAndTheOlderOnesAreOnlyRead() throws Exception {
        String first = send(designer, "Spring mug", "Quorra Vale", Color.RED);
        work();
        assertThat(row(designer, first).path("step").asText()).isEqualTo("FIX");
        assertThat(row(designer, first).has("version")).as("a design with one version has no number").isFalse();
        assertThat(handoff(designer, first).path("canRevise").asBoolean()).isTrue();

        // a lead may send it as well: the design stays the designer's, with its name and its marketplace
        String second = revise(w.lead(), first, null, Color.BLUE);
        assertThat(ids(read(designer, LIST))).as("the list shows the newest version").containsExactly(second);
        JsonNode row = row(designer, second);
        assertThat(row.path("name").asText()).isEqualTo("Spring mug");
        assertThat(row.path("version").asText()).isEqualTo("Version 2");
        assertThat(row.path("step").asText()).as("it is read and looked at anew").isEqualTo("CHECKING");
        work();
        JsonNode page = design(designer, second);
        assertThat(page.path("marketplace").asText()).isEqualTo("ETSY");
        assertThat(page.path("level").asText()).isEqualTo("OK");
        assertThat(page.path("handoff").path("label").asText()).isEqualTo("Version 2");
        assertThat(page.path("handoff").path("versions").findValuesAsText("id")).containsExactly(second, first);
        assertThat(page.path("handoff").path("steps").get(0).asText()).startsWith("Version 1: sent by " + designer.getEmail());
        assertThat(page.path("handoff").path("steps").get(1).asText()).startsWith("Version 2: sent by " + w.lead().getEmail());

        JsonNode old = design(designer, first);
        assertThat(old.path("level").asText()).as("the older version stays as it was").isEqualTo("FIX");
        assertThat(old.path("handoff").path("newest").asBoolean()).isFalse();
        for (String right : List.of("canRevise", "canGive", "canKeep", "canConfirm", "canTakeBack")) {
            assertThat(old.path("handoff").path(right).asBoolean()).as(right).isFalse();
        }
        assertThat(old.path("canRecheck").asBoolean()).isFalse();
        assertThat(call(designer, get(LIST + "/" + first + "/file")).getStatus()).isEqualTo(200);
        for (String action : List.of("check", "read")) {
            assertThat(status(designer, at(first, action), Map.of())).as(action).isEqualTo(403);
        }
        assertThat(refused(designer, at(first, "give"), Map.of("sellerId", w.seller().getId()))).contains("newer version");
        assertThat(body(call(designer, picture(LIST + "/" + first + "/versions", null, Color.GREEN, Map.of()))).path("notice").asText()).contains("newer version");
        assertThat(steps(first)).containsExactly("VERSION");
        assertThat(stored(second)).containsEntry("version", 2).containsEntry("newest", true).containsEntry("design_id", UUID.fromString(first));
        assertThat(stored(first)).containsEntry("newest", false);

        // what no picture can be is refused with the same words as a design sent first, and no version is made
        assertThat(body(call(designer, multipart(LIST + "/" + second + "/versions"))).path("outcome").asText()).isEqualTo("REJECTED");
        assertThat(handoff(designer, second).path("versions")).hasSize(2);
    }

    // ------------------------------------------------------------------ the gate

    @Test
    void aDesignIsGivenOnlyWhenNothingIsLeftToFixToAnswerOrToExplain() throws Exception {
        Map<String, Object> toSeller = Map.of("sellerId", w.seller().getId());
        String id = send(designer, "Spring mug", "Quorra Vale", Color.RED);
        assertThat(handoff(designer, id).path("canGive").asBoolean()).as("the page shows what is left").isTrue();
        assertThat(handoff(designer, id).path("sellers")).as("nobody to choose from yet").isEmpty();
        assertThat(refused(designer, at(id, "give"), toSeller)).isEqualTo("Before a seller can have it: to fix: 1, wait until the machine has finished");
        work();
        assertThat(refused(designer, at(id, "give"), toSeller)).isEqualTo("Before a seller can have it: to fix: 1");

        // something to look at stays only with a reason
        found(id, "WATCH", "medium", "Zorvex Quilt", "Teld Brin");
        assertThat(refused(designer, at(id, "give"), toSeller)).isEqualTo("Before a seller can have it: reasons to write: 2");
        assertThat(row(designer, id).path("next").asText()).isEqualTo("See what to look at (2)");
        JsonNode tasks = design(designer, id).path("tasks");
        assertThat(tasks.get(0).path("keep").path("reason").isNull()).isTrue();
        String subject = tasks.get(0).path("keep").path("subject").asText();
        assertThat(refused(designer, at(id, "reasons"), Map.of("subject", subject, "reason", "  "))).isEqualTo("Write a few words first.");
        assertThat(refused(designer, at(id, "reasons"), Map.of("subject", subject, "reason", "x".repeat(501)))).contains("500");
        assertThat(refused(designer, at(id, "reasons"), Map.of("subject", "words:nothing of it", "reason", "why"))).contains("changed");
        done(designer, at(id, "reasons"), Map.of("subject", subject, "reason", "An old word\nof ours"));
        assertThat(refused(designer, at(id, "give"), toSeller)).isEqualTo("Before a seller can have it: reasons to write: 1");
        done(designer, at(id, "reasons"), Map.of("subject", tasks.get(1).path("keep").path("subject").asText(), "reason", "The name of the street"));
        // the later reason counts
        done(w.lead(), at(id, "reasons"), Map.of("subject", subject, "reason", "A word of the dictionary"));
        JsonNode kept = design(designer, id);
        assertThat(kept.path("tasks").get(0).path("keep").path("reason").asText()).isEqualTo("A word of the dictionary");
        assertThat(kept.path("tasks").get(0).path("keep").path("by").asText()).startsWith(w.lead().getEmail());
        assertThat(kept.path("handoff").path("left").isNull()).isTrue();
        assertThat(kept.path("handoff").path("sellers").findValuesAsText("id")).as("the sellers of the project, nobody else")
                .containsExactlyInAnyOrder(w.seller().getId().toString(), w.otherSeller().getId().toString());
        assertThat(row(designer, id).path("why").asText()).isEqualTo("Everything to look at has a reason");
        assertThat(row(designer, id).path("next").asText()).isEqualTo("Give it to a seller");
        done(designer, at(id, "give"), toSeller);
        JsonNode seen = design(w.seller(), id);
        assertThat(seen.path("level").asText()).as("a reason lowers no level").isEqualTo("WATCH");
        assertThat(seen.path("tasks").get(0).path("keep").path("reason").asText()).as("the seller reads why it stays").isEqualTo("A word of the dictionary");
        assertThat(seen.path("handoff").path("canKeep").asBoolean()).isFalse();
        assertThat(steps(id)).containsExactly("REASON", "REASON", "REASON", "GIVEN");
    }

    @Test
    void aQuestionIsAnsweredBeforeTheDesignIsGivenAndWhatTheAnswerLeavesNeedsAReason() throws Exception {
        Map<String, Object> toSeller = Map.of("sellerId", w.seller().getId());
        sees("guitar", 0.6);
        String id = send(designer, "Guitar mug", null, Color.CYAN);
        work();
        assertThat(refused(designer, at(id, "give"), toSeller)).isEqualTo("Before a seller can have it: questions to answer: 3");
        assertThat(design(designer, id).path("tasks").get(0).path("keep").isNull()).as("a question wants an answer, not a reason").isTrue();
        assertThat(refused(designer, at(id, "reasons"), Map.of("subject", "object:guitar", "reason", "why"))).contains("changed");
        done(designer, at(id, "objects/guitar"), Map.of("answers", Map.of("logo", false, "brand_word", false, "distinct_shape", true)));
        assertThat(refused(designer, at(id, "give"), toSeller)).isEqualTo("Before a seller can have it: reasons to write: 1");
        done(designer, at(id, "reasons"), Map.of("subject", "object:guitar", "reason", "Drawn by us"));
        done(designer, at(id, "give"), toSeller);
        assertThat(status(w.seller(), at(id, "objects/guitar"), Map.of("answers", Map.of("logo", false, "brand_word", false, "distinct_shape", false))))
                .as("a seller reads the answers").isEqualTo(403);
    }

    private String reasonFor(String id, String mark) throws Exception {
        for (JsonNode task : design(designer, id).path("tasks")) {
            if (task.path("title").asText().equalsIgnoreCase(mark)) {
                return task.path("keep").path("reason").textValue();
            }
        }
        throw new AssertionError("nothing to do about " + mark + " in " + design(designer, id).path("tasks"));
    }

    private void again(String id) throws Exception {
        done(designer, at(id, "check"), Map.of());
    }

    /** ADR-127, as for the reasons of a listing: another catalog, ruleset or watchlist asks nobody again; other words, another mark or a higher level do. */
    @Test
    void aReasonOfADesignIsForItsWordsAndItsMarkAndNotForOneVersionOfTheCheck() throws Exception {
        serve("design-reasons", "quorra vale", "zorvex lumen");
        when(ocr.state()).thenReturn(SidecarState.NOT_READY);
        String id = send(designer, "Street mug", "Quorra Valle", Color.ORANGE);
        assertThat(design(designer, id).path("tasks").get(0).path("level").asText()).isEqualTo("WATCH");
        String subject = design(designer, id).path("tasks").get(0).path("keep").path("subject").asText();
        assertThat(subject).startsWith("words:quorra vale").as("the words of the design are never stored").doesNotContainIgnoringCase("valle");
        done(designer, at(id, "reasons"), Map.of("subject", subject, "reason", "The street of the studio"));
        assertThat(reasonFor(id, "quorra vale")).isEqualTo("The street of the studio");
        String wrote = design(designer, id).path("tasks").get(0).path("keep").path("by").asText();
        assertThat(wrote).startsWith(designer.getEmail());

        serve("design-reasons-later", "aardlo quem", "quorra vale", "zorvex lumen");
        again(id);
        assertThat(reasonFor(id, "quorra vale")).as("a new catalog").isEqualTo("The street of the studio");
        watch(w.team(), "Teld Brin");
        again(id);
        assertThat(reasonFor(id, "quorra vale")).as("a new entry of the watchlist").isEqualTo("The street of the studio");
        assertThat(design(designer, id).path("tasks").get(0).path("keep").path("by").asText()).isEqualTo(wrote);

        // more text around the words, and two findings that swap places; the picture has waited so long that a person may say what is on it
        jdbc.update("UPDATE workspace_design_check SET checked_at = now() - interval '11 minutes' WHERE id = ?", UUID.fromString(id));
        done(designer, at(id, "confirm"), Map.of("text", "Zorvex Lumenn\nof QUORRA VALLE"));
        assertThat(reasonFor(id, "quorra vale")).isEqualTo("The street of the studio");
        assertThat(reasonFor(id, "zorvex lumen")).as("another mark").isNull();
        // other words near the same mark: asked again, with what was written before to begin with
        done(designer, at(id, "confirm"), Map.of("text", "Quorra Valley"));
        assertThat(reasonFor(id, "quorra vale")).isNull();
        assertThat(design(designer, id).path("tasks").get(0).path("keep").path("earlier").asText()).isEqualTo("The street of the studio");

        // the level rises: no reason counts, and it counts again when the level is what it was
        done(designer, at(id, "confirm"), Map.of("text", "Quorra Valle"));
        assertThat(reasonFor(id, "quorra vale")).isEqualTo("The street of the studio");
        watch(w.team(), "Quorra Valle");
        again(id);
        assertThat(design(designer, id).path("level").asText()).isEqualTo("FIX");
        assertThat(refused(designer, at(id, "give"), Map.of("sellerId", w.seller().getId()))).contains("to fix: 1");
        watch(w.team(), "Teld Brin");
        again(id);
        assertThat(design(designer, id).path("level").asText()).isEqualTo("WATCH");
        assertThat(reasonFor(id, "quorra vale")).isEqualTo("The street of the studio");

        // a reason written before the words were part of its address counts for the mark, as it did
        jdbc.update("UPDATE workspace_design_step SET subject = 'words:quorra vale' WHERE check_id = ? AND kind = 'REASON'", UUID.fromString(id));
        assertThat(reasonFor(id, "quorra vale")).isEqualTo("The street of the studio");

        // another design has none, in this project, in another one and at another client, who does not see this one either
        String other = send(designer, "Street mug again", "Quorra Valle", Color.PINK);
        assertThat(reasonFor(other, "quorra vale")).isNull();
        String beta = made(call(w.owner(), picture(LIST, "Quorra Valle", Color.GRAY, Map.of("project", w.beta().id().toString(), "name", "Beta", "marketplace", "ETSY"))));
        assertThat(design(w.owner(), beta).path("tasks").get(0).path("keep").path("reason").isNull()).isTrue();
        World stranger = world();
        assertThat(call(stranger.owner(), get(LIST + "/" + id)).getStatus()).isEqualTo(404);
        assertThat(status(stranger.owner(), at(id, "reasons"), Map.of("subject", subject, "reason", "x"))).isEqualTo(404);
    }

    /** A part of the check that did not run is no answer: without a catalog, or when the scan failed, the design needs a reason to go on (never "OK"). */
    @Test
    void aPartOfTheCheckThatDidNotRunWantsAReasonToo() throws Exception {
        Map<String, Object> toSeller = Map.of("sellerId", w.seller().getId());
        doThrow(new TrademarkUnavailableException("synthetic")).when(trademarks).designScan(any(), any(), any());
        doThrow(new TrademarkUnavailableException("synthetic")).when(trademarks).evaluatePrinted(any(), any(), any(), any(), any());
        String id = send(designer, "Broken scan", "Hello there", Color.PINK);
        work();
        assertThat(jdbc.queryForMap("SELECT level, trademark_ran, complete FROM workspace_design_check WHERE id = ?", UUID.fromString(id)))
                .as("a scan that failed is not a clean one").containsEntry("level", "WATCH").containsEntry("trademark_ran", false).containsEntry("complete", false);
        JsonNode handoff = handoff(designer, id);
        assertThat(handoff.path("left").asText()).isEqualTo("Before a seller can have it: reasons to write: 1");
        assertThat(handoff.path("parts")).hasSize(1);
        assertThat(handoff.path("parts").get(0).path("label").asText()).isEqualTo("The trademark check did not run in full");
        done(designer, at(id, "reasons"), Map.of("subject", handoff.path("parts").get(0).path("subject").asText(), "reason", "Looked up by hand"));
        done(designer, at(id, "give"), toSeller);
        assertThat(handoff(w.seller(), id).path("parts").get(0).path("reason").asText()).isEqualTo("Looked up by hand");
        reset(trademarks);
    }

    /** Whoever holds the design first is heard, and the other one decides by what is then: a second version, whose row is not the one of the design. */
    @Test
    void whatComesInWhileADesignIsBeingGivenCounts() throws Exception {
        String first = clean("Spring mug", Color.RED);
        String id = revise(designer, first, null, Color.BLUE);
        work();
        CountDownLatch held = new CountDownLatch(1);
        CompletableFuture<Void> somebody = CompletableFuture.runAsync(() -> transactions.executeWithoutResult(tx -> {
            jdbc.queryForList("SELECT id FROM workspace_design_check WHERE id = ? FOR UPDATE", UUID.class, UUID.fromString(id));
            held.countDown();
            for (int i = 0; i < 500 && jdbc.queryForObject("SELECT count(*) FROM pg_locks WHERE NOT granted", Integer.class) == 0; i++) {
                LockSupport.parkNanos(Duration.ofMillis(20).toNanos());
            }
            // what is found, and not a word about when it was checked
            found(id, "FIX", "high", "Zorvex Quilt");
        }));
        assertThat(held.await(10, TimeUnit.SECONDS)).isTrue();
        assertThat(refused(designer, at(id, "give"), Map.of("sellerId", w.seller().getId()))).isEqualTo("Before a seller can have it: to fix: 1");
        somebody.join();
        assertThat(stored(id).get("handoff")).isNull();
        assertThat(steps(first)).containsExactly("VERSION");
    }

    // ------------------------------------------------------------------ a person's word where no machine read

    @Test
    void aPersonVouchesForTheTextWhenTheMachineDoesNotReadItAndTheSellerSeesThat() throws Exception {
        Map<String, Object> toSeller = Map.of("sellerId", w.seller().getId());
        String id = send(designer, "Quiet mug", null, Color.MAGENTA);
        while (looks.lookNext()) {
            // only the text is not read
        }
        assertThat(handoff(designer, id).path("canConfirm").asBoolean()).as("the machine is about to read it").isFalse();
        assertThat(refused(designer, at(id, "confirm"), Map.of("text", ""))).contains("still reading");

        // nothing seems to read pictures: ten minutes have passed
        jdbc.update("UPDATE workspace_design_check SET checked_at = now() - interval '11 minutes' WHERE id = ?", UUID.fromString(id));
        assertThat(handoff(designer, id).path("canConfirm").asBoolean()).isTrue();
        assertThat(handoff(designer, id).path("left").asText()).isEqualTo("Before a seller can have it: confirm the text on the picture");
        assertThat(row(designer, id).path("next").asText()).isEqualTo("Confirm the text on the picture");
        done(designer, at(id, "confirm"), Map.of("text", "Quorra Vale"));
        assertThat(design(designer, id).path("level").asText()).as("what a person types is checked").isEqualTo("FIX");
        assertThat(refused(designer, at(id, "give"), toSeller)).isEqualTo("Before a seller can have it: to fix: 1");
        assertThat(handoff(designer, id).path("canConfirm").asBoolean()).as("a wrong text is corrected at once, not ten minutes later").isTrue();
        assertThat(refused(designer, at(id, "confirm"), Map.of("text", "x".repeat(2001)))).contains("2000");
        done(designer, at(id, "confirm"), Map.of("text", "Hello there"));
        JsonNode page = design(designer, id);
        assertThat(page.path("level").asText()).as("never OK: no machine read the picture").isEqualTo("WATCH");
        assertThat(row(designer, id).path("why").asText()).isEqualTo("A person confirmed the text, the machine has not read it");
        assertThat(page.path("handoff").path("left").isNull()).isTrue();
        done(designer, at(id, "give"), toSeller);
        JsonNode seen = handoff(w.seller(), id);
        assertThat(seen.path("confirmed").asText()).startsWith("Confirmed by a person, not read by the machine: " + designer.getEmail());
        assertThat(design(w.seller(), id).path("notes").toString()).as("nobody asks a seller to type anything").doesNotContain("type the printed text");
        assertThat(seen.path("canConfirm").asBoolean()).isFalse();

        // the machine reads it after all, and finds what the person did not type: the seller can only give it back
        when(ocr.read(any())).thenReturn(ImageTextFixtures.reading("QUORRA VALE"));
        work();
        JsonNode late = design(w.seller(), id);
        assertThat(late.path("level").asText()).isEqualTo("FIX");
        assertThat(late.path("handoff").path("confirmed").isNull()).as("it is read now").isTrue();
        assertThat(late.path("handoff").path("left").asText()).contains("Give it back to the designer");
        assertThat(late.path("canAttach").asBoolean()).isFalse();
        assertThat(late.path("handoff").path("canCreate").asBoolean()).isFalse();
        assertThat(row(w.seller(), id).path("next").asText()).isEqualTo("Give it back");
        assertThat(row(designer, id).path("step").asText()).as("the designer sees it among what is to fix").isEqualTo("FIX");
        assertThat(read(w.seller(), GIVEN).path("items").get(0).path("canUse").asBoolean()).isFalse();
        Listing listing = etsyListing(w, w.seller(), w.alphaShop(), "HO-LATE", "Plain mug", "Plain.", "gift");
        assertThat(refused(w.seller(), at(id, "attach"), Map.of("listingId", listing.id()))).contains("Give it back to the designer");
        assertThat(read(w.seller(), "/app-api/listings/new?design=" + id).path("problem").asText()).contains("Give it back to the designer");
        assertThat(steps(id)).containsExactly("CONFIRMED", "CONFIRMED", "GIVEN");
    }

    @Test
    void aPictureTheMachineReadIsNotVouchedForAndOneItCouldNotReadIs() throws Exception {
        String read = clean("Read mug", Color.GREEN);
        assertThat(handoff(designer, read).path("canConfirm").asBoolean()).isFalse();
        assertThat(refused(designer, at(read, "confirm"), Map.of("text", ""))).contains("nothing to confirm");

        when(ocr.read(any())).thenReturn(new OcrReading(OcrReading.Status.REFUSED, "fake", List.of(), false));
        String failed = send(designer, "Unread mug", null, Color.BLUE);
        work();
        assertThat(handoff(designer, failed).path("canConfirm").asBoolean()).as("the reading failed").isTrue();
        assertThat(refused(designer, at(failed, "give"), Map.of("sellerId", w.seller().getId()))).isEqualTo("Before a seller can have it: confirm the text on the picture");
        done(designer, at(failed, "confirm"), Map.of("text", ""));
        done(designer, at(failed, "give"), Map.of("sellerId", w.seller().getId()));
    }

    @Test
    void aDesignDoesNotWaitForeverForAServerThatIsGone() throws Exception {
        String id = send(designer, "Waiting mug", null, Color.ORANGE);
        assertThat(row(designer, id).path("step").asText()).isEqualTo("CHECKING");
        assertThat(design(designer, id).path("pending").asBoolean()).isTrue();

        // the sidecar is named in the settings and does not answer: after ten minutes the design is in the hands of a person
        jdbc.update("UPDATE workspace_design_check SET checked_at = now() - interval '11 minutes' WHERE id = ?", UUID.fromString(id));
        JsonNode row = row(designer, id);
        assertThat(row.path("step").asText()).isEqualTo("ANSWER");
        assertThat(row.path("next").asText()).isEqualTo("Confirm the text on the picture");
        assertThat(row.path("level").asText()).as("nobody looked at it yet").isEqualTo("WATCH");
        JsonNode page = design(designer, id);
        assertThat(page.path("pending").asBoolean()).as("a late answer of the machine is still picked up").isTrue();
        assertThat(page.path("notes").get(0).asText()).startsWith("This picture has waited more than 10 minutes");
        assertThat(design(w.lead(), id).path("notes").get(0).asText()).as("a lead may type it too").startsWith("This picture has waited");
        Map<String, Object> toSeller = Map.of("sellerId", w.seller().getId());
        assertThat(refused(designer, at(id, "give"), toSeller)).isEqualTo("Before a seller can have it: reasons to write: 1, confirm the text on the picture");
        done(designer, at(id, "confirm"), Map.of("text", ""));

        // confirming checks the design again and gives the machine its ten minutes once more
        assertThat(row(designer, id).path("step").asText()).isEqualTo("CHECKING");
        jdbc.update("UPDATE workspace_design_check SET checked_at = now() - interval '11 minutes' WHERE id = ?", UUID.fromString(id));
        assertThat(row(designer, id).path("step").asText()).isEqualTo("ANSWER");
        done(designer, at(id, "reasons"), Map.of("subject", "part:looked", "reason", "I looked at it myself"));
        done(designer, at(id, "give"), toSeller);

        // the machine is back: what it finds counts
        work();
        assertThat(design(designer, id).path("level").asText()).isEqualTo("OK");
        assertThat(design(designer, id).path("pending").asBoolean()).isFalse();
    }

    // ------------------------------------------------------------------ who sees what

    @Test
    void onlyTheSellerItIsWithSeesItAndOnlyAsLongAsItIs() throws Exception {
        ConsoleAccount second = member(w.alpha(), "dz2", ProjectRole.DESIGNER);
        ConsoleAccount betaSeller = member(w.beta(), "bs", ProjectRole.SELLER);
        World elsewhere = world();
        String id = clean("Spring mug", Color.RED);
        String base = LIST + "/" + id;
        for (ConsoleAccount nobody : List.of(w.seller(), w.otherSeller(), betaSeller, second, elsewhere.seller(), elsewhere.owner())) {
            assertThat(call(nobody, get(base)).getStatus()).as("before it is given: " + nobody.getEmail()).isEqualTo(404);
            assertThat(ids(read(nobody, LIST))).as(nobody.getEmail()).doesNotContain(id);
        }

        // who may give it, and to whom
        Map<String, Object> toSeller = Map.of("sellerId", w.seller().getId());
        assertThat(status(second, at(id, "give"), toSeller)).as("another designer").isEqualTo(404);
        assertThat(status(w.seller(), at(id, "give"), toSeller)).as("a seller").isEqualTo(404);
        assertThat(status(elsewhere.owner(), at(id, "give"), toSeller)).as("another client").isEqualTo(404);
        assertThat(status(w.reviewer(), at(id, "give"), toSeller)).as("a reviewer").isEqualTo(403);
        assertThat(status(w.outsider(), at(id, "give"), toSeller)).as("a person in no project").isEqualTo(403);
        for (ConsoleAccount none : List.of(betaSeller, second, w.lead(), w.reviewer(), w.outsider(), elsewhere.seller())) {
            assertThat(refused(designer, at(id, "give"), Map.of("sellerId", none.getId()))).as(none.getEmail()).isEqualTo("Choose a seller of this project.");
        }
        assertThat(refused(designer, at(id, "give"), Map.of())).isEqualTo("Choose a seller of this project.");
        done(designer, at(id, "give"), toSeller);

        JsonNode seen = design(w.seller(), id);
        assertThat(seen.path("uploader").isNull()).isTrue();
        assertThat(seen.path("project").asText()).isEqualTo("Alpha");
        assertThat(seen.path("canAttach").asBoolean()).isTrue();
        assertThat(seen.path("canRecheck").asBoolean()).isFalse();
        JsonNode handoff = seen.path("handoff");
        assertThat(handoff.path("state").asText()).isEqualTo("GIVEN");
        assertThat(handoff.path("line").asText()).startsWith("Given to you by " + designer.getEmail());
        assertThat(handoff.path("canReturn").asBoolean()).isTrue();
        assertThat(handoff.path("canCreate").asBoolean()).isTrue();
        assertThat(handoff.path("steps")).as("what happened before is the designer's").isEmpty();
        for (String picture : List.of("/file", "/small")) {
            assertThat(call(w.seller(), get(base + picture)).getStatus()).as(picture).isEqualTo(200);
            assertThat(call(w.otherSeller(), get(base + picture)).getStatus()).as(picture).isEqualTo(404);
            assertThat(call(second, get(base + picture)).getStatus()).as(picture).isEqualTo(404);
        }
        JsonNode list = read(w.seller(), LIST);
        assertThat(ids(list)).containsExactly(id);
        assertThat(list.path("projects")).as("a seller sends no design").isEmpty();
        assertThat(list.path("canUpload").asBoolean()).isFalse();
        assertThat(list.path("filters").findValuesAsText("code")).containsExactly("RECEIVED", "USED", "ALL");
        assertThat(list.path("items").get(0).path("step").asText()).isEqualTo("RECEIVED");
        assertThat(list.path("items").get(0).path("next").asText()).isEqualTo("Use it in a listing");
        assertThat(call(w.seller(), picture(LIST, null, Color.BLUE, Map.of("project", w.alpha().id().toString(), "name", "Mine"))).getStatus()).isEqualTo(404);
        for (ConsoleAccount nobody : List.of(w.otherSeller(), betaSeller, second, elsewhere.owner())) {
            assertThat(call(nobody, get(base)).getStatus()).as(nobody.getEmail()).isEqualTo(404);
            assertThat(status(nobody, at(id, "return"), Map.of("note", "x"))).as(nobody.getEmail()).isEqualTo(404);
        }
        assertThat(row(w.lead(), id).path("why").asText()).as("a lead sees the designs of the project").startsWith("Given to " + w.seller().getEmail());
        assertThat(row(designer, id).path("step").asText()).isEqualTo("GIVEN");

        // while it is with the seller nobody changes it, and the seller never does
        for (ConsoleAccount who : List.of(w.seller(), designer, w.lead())) {
            assertThat(status(who, at(id, "check"), Map.of())).as(who.getEmail()).isEqualTo(403);
            assertThat(status(who, at(id, "read"), Map.of())).as(who.getEmail()).isEqualTo(403);
            assertThat(status(who, at(id, "reasons"), Map.of("subject", "like", "reason", "x"))).as(who.getEmail()).isEqualTo(403);
            assertThat(status(who, at(id, "confirm"), Map.of("text", ""))).as(who.getEmail()).isEqualTo(403);
        }
        assertThat(call(w.seller(), picture(LIST + "/" + id + "/versions", null, Color.BLUE, Map.of())).getStatus()).isEqualTo(403);
        assertThat(status(w.seller(), at(id, "take-back"), Map.of())).isEqualTo(403);
        assertThat(status(w.seller(), at(id, "give"), toSeller)).isEqualTo(403);
        assertThat(status(designer, at(id, "return"), Map.of("note", "x"))).as("only the seller gives it back").isEqualTo(403);
        assertThat(body(call(designer, picture(LIST + "/" + id + "/versions", null, Color.BLUE, Map.of()))).path("notice").asText()).contains("Take it back first");
        assertThat(refused(designer, at(id, "give"), Map.of("sellerId", w.otherSeller().getId()))).contains("Take it back first");

        // a seller who is taken off the project sees it no more
        projectStore.removeMember(w.client(), w.alpha().id(), w.seller().getId());
        assertThat(call(w.seller(), get(base)).getStatus()).isEqualTo(403);
        projectStore.putMember(w.client(), w.beta().id(), w.seller().getId(), ProjectRole.SELLER, null);
        assertThat(call(w.seller(), get(base)).getStatus()).as("a seller of another project now").isEqualTo(404);
        assertThat(read(w.seller(), LIST).path("items")).isEmpty();
        assertThat(read(w.seller(), GIVEN).path("count").asInt()).isZero();
    }

    @Test
    void theMenuCountsWhatWaitsForEachAndListingShowsTheSellerWhatIsNew() throws Exception {
        assertThat(entry(w.seller())).as("nothing given yet").isEqualTo("Designs for you 0");
        assertThat(read(w.seller(), GIVEN).path("items")).isEmpty();
        List<String> ids = new ArrayList<>();
        for (Color color : List.of(Color.RED, Color.GREEN, Color.BLUE, Color.PINK)) {
            ids.add(given("Mug " + ids.size(), color));
        }
        assertThat(entry(w.seller())).isEqualTo("Designs for you 4");
        assertThat(entry(w.otherSeller())).isEqualTo("Designs for you 0");
        assertThat(entry(designer)).as("nothing came back").isEqualTo("Design check 0");
        JsonNode strip = read(w.seller(), GIVEN);
        assertThat(strip.path("count").asInt()).isEqualTo(4);
        assertThat(strip.path("label").asText()).isEqualTo("New designs for you (4)");
        assertThat(ids(strip)).as("the latest three").containsExactly(ids.get(3), ids.get(2), ids.get(1));
        assertThat(strip.path("items").get(0).path("line").asText()).startsWith("Given to you by " + designer.getEmail());
        assertThat(strip.path("items").get(0).path("canUse").asBoolean()).isTrue();

        done(w.seller(), at(ids.get(0), "return"), Map.of("note", "Too dark"));
        assertThat(entry(w.seller())).isEqualTo("Designs for you 3");
        assertThat(entry(designer)).as("one came back").isEqualTo("Design check 1");
        assertThat(entry(w.lead())).as("it is the designer's to do").isEqualTo("Design check 0");

        JsonNode screens = nav(w.seller()).path("screens");
        assertThat(screens.path("DESIGNS_GIVEN").asBoolean()).as("Listing asks for the line").isTrue();
        assertThat(nav(designer).path("screens").path("DESIGNS_GIVEN").asBoolean()).isFalse();
        assertThat(nav(w.reviewer()).path("screens").path("DESIGNS_GIVEN").asBoolean()).isFalse();
        assertThat(nav(w.reviewer()).findValuesAsText("href")).doesNotContain("/app/design-check");
        assertThat(call(w.reviewer(), get(GIVEN)).getStatus()).isEqualTo(403);
        assertThat(call(w.outsider(), get(GIVEN)).getStatus()).isEqualTo(403);
    }

    private JsonNode nav(ConsoleAccount who) throws Exception {
        return json.readTree(call(who, get("/app-api/nav")).getContentAsString(StandardCharsets.UTF_8)).path("nav");
    }

    /** The entry of the menu that leads to the designs: its word and its number. */
    private String entry(ConsoleAccount who) throws Exception {
        JsonNode nav = nav(who);
        for (JsonNode group : nav.findParents("counts")) {
            if (group.findValuesAsText("href").contains("/app/design-check")) {
                assertThat(group.path("counts")).hasSize(1);
                return group.path("item").path("label").asText() + " " + group.path("counts").get(0).asText();
            }
        }
        throw new AssertionError("no entry for the designs in the menu of " + who.getEmail() + ": " + nav);
    }

    // ------------------------------------------------------------------ into a listing

    @Test
    void theSellerPutsItIntoAListingByItsSkuAndThenItIsNotTakenBack() throws Exception {
        String id = given("Spring mug", Color.RED);
        Listing mine = etsyListing(w, w.seller(), w.alphaShop(), "HO-1", "Plain mug", "Plain.", "gift");
        Listing other = etsyListing(w, w.otherSeller(), w.alphaShop(), "HO-2", "Plain mug", "Plain.", "gift");
        assertThat(read(w.seller(), LIST + "/" + id + "/listings?sku=HO-1").path("items").findValuesAsText("listingId")).containsExactly(mine.id().toString());
        assertThat(read(w.seller(), LIST + "/" + id + "/listings?sku=HO-2").path("items")).as("the listing of another seller").isEmpty();
        assertThat(status(w.seller(), at(id, "attach"), Map.of("listingId", other.id()))).isIn(403, 404);
        assertThat(steps(id)).as("nothing happened").containsExactly("GIVEN");
        done(w.seller(), at(id, "attach"), Map.of("listingId", mine.id()));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM workspace_listing_asset a JOIN workspace_design_check c ON c.sha256 = a.sha256 WHERE a.listing_id = ? "
                + "AND a.kind = 'DESIGN' AND a.deleted_at IS NULL AND c.id = ?", Integer.class, mine.id(), UUID.fromString(id))).isEqualTo(1);
        assertThat(stored(id)).containsEntry("handoff", "USED").containsEntry("given_to", w.seller().getId());
        assertThat(jdbc.queryForObject("SELECT listing_id FROM workspace_design_step WHERE check_id = ? AND kind = 'USED'", UUID.class, UUID.fromString(id)))
                .isEqualTo(mine.id());
        assertThat(row(w.seller(), id).path("step").asText()).isEqualTo("USED");
        assertThat(read(w.seller(), GIVEN).path("count").asInt()).as("it is not new any more").isZero();
        // the same design on the same listing again is no new step, on another one it is
        done(w.seller(), at(id, "attach"), Map.of("listingId", mine.id()));
        Listing second = etsyListing(w, w.seller(), w.alphaShop(), "HO-3", "Plain mug", "Plain.", "gift");
        done(w.seller(), at(id, "attach"), Map.of("listingId", second.id()));
        assertThat(steps(id)).containsExactly("GIVEN", "USED", "USED");

        assertThat(handoff(designer, id).path("canTakeBack").asBoolean()).isFalse();
        assertThat(refused(designer, at(id, "take-back"), Map.of())).isEqualTo("A listing uses this design, so it cannot be taken back.");
        assertThat(handoff(designer, id).path("steps").toString()).as("a designer reads no SKU").contains("attached it to a listing").doesNotContain("HO-1");

        // the seller gives it back all the same; the listing keeps its picture, and the next version says what is still there
        done(w.seller(), at(id, "return"), Map.of("note", "The word is cut off"));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM workspace_listing_asset WHERE listing_id = ? AND deleted_at IS NULL", Integer.class, mine.id())).isEqualTo(1);
        String next = revise(designer, id, null, Color.BLUE);
        work();
        done(designer, at(next, "give"), Map.of("sellerId", w.seller().getId()));
        assertThat(done(w.seller(), at(next, "attach"), Map.of("listingId", mine.id()))).contains("The listing still has Version 1 of this design");
        assertThat(steps(id)).containsExactly("GIVEN", "USED", "USED", "RETURNED", "VERSION", "GIVEN", "USED");
    }

    private Map<String, Object> listing(UUID id) {
        return jdbc.queryForMap("SELECT design_text, version, status FROM workspace_listing WHERE id = ?", id);
    }

    private JsonNode printed(ConsoleAccount who, Listing listing) throws Exception {
        return read(who, "/app-api/listings/" + listing.id() + "/design").path("selected");
    }

    /** A design no machine could read, whose text the designer typed and confirmed; it is with the seller. */
    private String vouched(String name, Color color, String text) throws Exception {
        when(ocr.read(any())).thenReturn(new OcrReading(OcrReading.Status.REFUSED, "fake", List.of(), false));
        String id = send(designer, name, null, color);
        work();
        done(designer, at(id, "confirm"), Map.of("text", text));
        done(designer, at(id, "give"), Map.of("sellerId", w.seller().getId()));
        return id;
    }

    @Test
    void theTextAPersonConfirmedGoesIntoTheEmptyFieldOfTheListingAndNeverOverAnother() throws Exception {
        String id = vouched("Hello mug", Color.RED, "Hello there");
        Listing empty = etsyListing(w, w.seller(), w.alphaShop(), "TX-1", "Plain mug", "Plain.", "gift");
        long before = (long) listing(empty.id()).get("version");
        assertThat(done(w.seller(), at(id, "attach"), Map.of("listingId", empty.id()))).contains("The text a person confirmed is now the \"Text on the design\"")
                .doesNotContain("draft again");
        assertThat(listing(empty.id())).containsEntry("design_text", "Hello there").containsEntry("version", before + 1);
        assertThat(jdbc.queryForObject("SELECT change_kind FROM workspace_listing_history WHERE listing_id = ? ORDER BY version DESC LIMIT 1", String.class, empty.id()))
                .as("an edit like any other, with its history").isEqualTo("EDIT");
        assertThat(printed(w.seller(), empty).path("text").asText()).isEqualTo("Hello there");
        assertThat(printed(w.seller(), empty).path("textConfirmed").asText()).startsWith(designer.getEmail() + " typed this text and confirmed");
        assertThat(printed(w.seller(), empty).path("state").path("code").asText()).as("that is no confirmation of the design by a reviewer").isEqualTo("NOT_REVIEWED");
        audit();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM workspace_listing_audit WHERE listing_id = ?", Integer.class, empty.id())).as("it is checked again").isEqualTo(1);

        // the same design once more changes nothing
        assertThat(done(w.seller(), at(id, "attach"), Map.of("listingId", empty.id()))).doesNotContain("Text on the design");
        assertThat(listing(empty.id())).containsEntry("version", before + 1);

        // a text that is there stays, whoever wrote it, and is not called confirmed
        Listing typed = etsyListing(w, w.seller(), w.alphaShop(), "TX-2", "Plain mug", "Plain.", "gift");
        editor.save(actorOf(w.seller()), typed.id(), (long) listing(typed.id()).get("version"), Map.of(), "Other words", null, true);
        assertThat(done(w.seller(), at(id, "attach"), Map.of("listingId", typed.id()))).contains("The listing has another \"Text on the design\", which was kept");
        assertThat(listing(typed.id())).containsEntry("design_text", "Other words");
        assertThat(printed(w.seller(), typed).path("textConfirmed").isNull()).isTrue();

        // changed by hand it is not the confirmed text any more, and the word of a design of another project says nothing here
        jdbc.update("UPDATE workspace_design_check SET project_id = ? WHERE id = ?", w.beta().id(), UUID.fromString(id));
        assertThat(printed(w.seller(), empty).path("textConfirmed").isNull()).isTrue();
        jdbc.update("UPDATE workspace_design_check SET project_id = ? WHERE id = ?", w.alpha().id(), UUID.fromString(id));
        assertThat(printed(w.seller(), empty).path("textConfirmed").isNull()).isFalse();
        editor.save(actorOf(w.seller()), empty.id(), before + 1, Map.of(), "Hello there, friend", null, true);
        assertThat(printed(w.seller(), empty).path("textConfirmed").isNull()).isTrue();
    }

    @Test
    void aListingThatWasReadyGoesBackToADraftAndATextNobodyConfirmedIsNotCopied() throws Exception {
        String id = vouched("Hello mug", Color.RED, "Hello there");
        Listing ready = etsyListing(w, w.seller(), w.alphaShop(), "TX-3", "Plain mug", "Plain.", "gift");
        jdbc.update("UPDATE workspace_listing SET status = 'READY_TO_EXPORT' WHERE id = ?", ready.id());
        assertThat(done(w.seller(), at(id, "attach"), Map.of("listingId", ready.id()))).contains("is now the \"Text on the design\"").contains("is a draft again");
        assertThat(listing(ready.id())).containsEntry("design_text", "Hello there").containsEntry("status", "DRAFT");

        // typed beside the picture, but the machine read it all and nobody was asked to confirm
        when(ocr.read(any())).thenReturn(ImageTextFixtures.reading("HAPPY DAYS"));
        String read = send(designer, "Read mug", "Hello there", Color.BLUE);
        work();
        done(designer, at(read, "give"), Map.of("sellerId", w.seller().getId()));
        Listing plain = etsyListing(w, w.seller(), w.alphaShop(), "TX-4", "Plain mug", "Plain.", "gift");
        assertThat(done(w.seller(), at(read, "attach"), Map.of("listingId", plain.id()))).doesNotContain("Text on the design");
        assertThat(listing(plain.id())).containsEntry("design_text", null);

        // a new listing of a design gets the text as well
        String next = vouched("Second mug", Color.GREEN, "Good morning");
        JsonNode answer = body(call(w.seller(), written("/app-api/listings/new", Map.of("account", w.alphaShop().id().toString(), "design", next, "values", values("TX-5")))));
        assertThat(answer.path("notice").asText()).startsWith("The listing was created with the design as its design picture. The text a person confirmed is now");
        assertThat(listing(UUID.fromString(answer.path("open").asText()))).containsEntry("design_text", "Good morning");
    }

    @Test
    void aNewListingIsMadeOfTheDesignInTheProjectOfTheDesign() throws Exception {
        String id = given("Spring mug", Color.RED);
        projectStore.putMember(w.client(), w.beta().id(), w.seller().getId(), ProjectRole.SELLER, null);
        JsonNode form = read(w.seller(), "/app-api/listings/new?design=" + id);
        assertThat(form.path("account").path("code").asText()).as("the only account of the design's project").isEqualTo(w.alphaShop().id().toString());
        assertThat(form.path("design").path("name").asText()).isEqualTo("Spring mug");
        assertThat(read(w.seller(), "/app-api/listings/new").path("accounts")).as("without a design every account is there").hasSize(2);
        assertThat(call(w.seller(), get("/app-api/listings/new?design=" + id + "&account=" + w.betaShop().id())).getStatus()).isEqualTo(404);
        assertThat(call(w.otherSeller(), get("/app-api/listings/new?design=" + id)).getStatus()).as("not given to them").isEqualTo(404);
        assertThat(call(w.lead(), get("/app-api/listings/new?design=" + id)).getStatus()).as("a lead attaches it by SKU").isEqualTo(404);
        assertThat(call(w.seller(), get("/app-api/listings/new?design=nonsense")).getStatus()).isEqualTo(404);
        accounts.create(w.client(), Marketplace.ETSY, "Alpha Two", null, ExportFormat.XLSM, w.alpha().id(), w.brand().id());
        assertThat(read(w.seller(), "/app-api/listings/new?design=" + id).path("accounts").findValuesAsText("label")).as("two to choose from")
                .containsExactlyInAnyOrder("Alpha Shop", "Alpha Two");

        Map<String, Object> made = new LinkedHashMap<>(Map.of("account", w.alphaShop().id().toString(), "design", id, "values", values("HO-NEW")));
        assertThat(status(w.otherSeller(), "/app-api/listings/new", made)).isEqualTo(404);
        Map<String, Object> elsewhere = new LinkedHashMap<>(made);
        elsewhere.put("account", w.betaShop().id().toString());
        assertThat(status(w.seller(), "/app-api/listings/new", elsewhere)).isEqualTo(404);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM workspace_listing WHERE client_id = ?", Integer.class, w.client())).as("nothing was made").isZero();

        JsonNode answer = body(call(w.seller(), written("/app-api/listings/new", made)));
        assertThat(answer.path("outcome").asText()).isEqualTo("DONE");
        assertThat(answer.path("notice").asText()).isEqualTo("The listing was created with the design as its design picture.");
        UUID listing = UUID.fromString(answer.path("open").asText());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM workspace_listing_asset WHERE listing_id = ? AND kind = 'DESIGN' AND deleted_at IS NULL", Integer.class, listing))
                .isEqualTo(1);
        assertThat(stored(id)).containsEntry("handoff", "USED");
        assertThat(steps(id)).containsExactly("GIVEN", "USED");
        // a SKU that is taken makes no listing, and changes nothing of the design
        assertThat(body(call(w.seller(), written("/app-api/listings/new", made))).path("outcome").asText()).isEqualTo("REJECTED");
        assertThat(steps(id)).hasSize(2);
    }

    private static Map<String, String> values(String sku) {
        Map<String, String> values = new LinkedHashMap<>();
        values.put("sku", sku);
        values.put("title", "Plain mug");
        values.put("description", "Plain.");
        values.put("tags", "gift");
        values.put("price", "19.99");
        values.put("quantity", "5");
        values.put("category", "Mugs");
        values.put("who_made", "i_did");
        values.put("when_made", "made_to_order");
        return values;
    }

    // ------------------------------------------------------------------ the way back

    @Test
    void theDesignerTakesItBackAndTheSellerGivesItBackWithANote() throws Exception {
        String id = given("Spring mug", Color.RED);
        assertThat(handoff(designer, id).path("canTakeBack").asBoolean()).isTrue();
        done(designer, at(id, "take-back"), Map.of());
        assertThat(call(w.seller(), get(LIST + "/" + id)).getStatus()).isEqualTo(404);
        assertThat(handoff(designer, id).path("line").asText()).startsWith("Taken back from " + w.seller().getEmail());
        assertThat(status(designer, at(id, "take-back"), Map.of())).as("it is with nobody").isEqualTo(403);
        assertThat(row(designer, id).path("next").asText()).as("the same version can go to somebody else").isEqualTo("Give it to a seller");
        done(w.lead(), at(id, "give"), Map.of("sellerId", w.otherSeller().getId()));

        String note = "The second line is cut off.\nPlease move it up.";
        assertThat(refused(w.otherSeller(), at(id, "return"), Map.of("note", " "))).isEqualTo("Write a few words first.");
        done(w.otherSeller(), at(id, "return"), Map.of("note", note));
        assertThat(call(w.otherSeller(), get(LIST + "/" + id)).getStatus()).as("it is not theirs any more").isEqualTo(404);
        JsonNode row = row(designer, id);
        assertThat(row.path("step").asText()).isEqualTo("FIX");
        assertThat(row.path("why").asText()).as("the page has all of the note").isEqualTo("Given back by " + w.otherSeller().getEmail()
                + ": The second line is cut off. Plea…");
        assertThat(row.path("next").asText()).isEqualTo("Send a new version");
        JsonNode handoff = handoff(designer, id);
        assertThat(handoff.path("note").asText()).isEqualTo(note);
        assertThat(handoff.path("canGive").asBoolean()).isFalse();
        assertThat(refused(designer, at(id, "give"), Map.of("sellerId", w.seller().getId()))).contains("Send a new version first");

        found(id, "WATCH", "medium", "Zorvex Quilt");
        done(designer, at(id, "reasons"), Map.of("subject", "words:zorvex quilt", "reason", "Our own word"));
        String next = revise(designer, id, null, Color.BLUE);
        work();
        found(next, "WATCH", "medium", "Zorvex Quilt");
        JsonNode keep = design(designer, next).path("tasks").get(0).path("keep");
        assertThat(keep.path("reason").isNull()).as("a new version is looked at anew").isTrue();
        assertThat(keep.path("earlier").asText()).as("and the words can be taken over").isEqualTo("Our own word");
        done(designer, at(next, "reasons"), Map.of("subject", keep.path("subject").asText(), "reason", "A word of the town"));
        done(designer, at(next, "give"), Map.of("sellerId", w.seller().getId()));
        jdbc.update("UPDATE workspace_design_step SET subject = 'words:another' WHERE check_id = ? AND kind = 'REASON'", UUID.fromString(next));
        assertThat(design(w.seller(), next).path("tasks").get(0).path("keep").path("earlier").isNull()).as("a seller hears nothing of a version they never had").isTrue();
        done(designer, at(next, "take-back"), Map.of());
        assertThat(row(designer, next).path("step").asText()).isEqualTo("ANSWER");
        assertThat(steps(id)).containsExactly("GIVEN", "TAKEN_BACK", "GIVEN", "RETURNED", "REASON", "VERSION", "REASON", "GIVEN", "TAKEN_BACK");
        assertThat(jdbc.queryForList("SELECT actor_id FROM workspace_design_step WHERE design_id = ? ORDER BY id LIMIT 6", UUID.class, UUID.fromString(id)))
                .containsExactly(designer.getId(), designer.getId(), w.lead().getId(), w.otherSeller().getId(), designer.getId(), designer.getId());
        // the history of the design is for the people who work on it, without the reasons, which stand beside what they are about
        JsonNode history = handoff(designer, next).path("steps");
        assertThat(history).hasSize(8);
        assertThat(history.get(4).asText()).startsWith("Version 1: " + w.otherSeller().getEmail() + " gave it back").endsWith("Please move it up.");
    }

    @Test
    void everyStepNeedsTheTokenOfTheSessionAndAProjectThatIsOn() throws Exception {
        String id = clean("Spring mug", Color.RED);
        Map<String, Map<String, Object>> bodies = Map.of("reasons", Map.of("subject", "like", "reason", "x"), "confirm", Map.of("text", "x"),
                "give", Map.of("sellerId", w.seller().getId()), "take-back", Map.of(), "return", Map.of("note", "x"));
        for (var request : bodies.entrySet()) {
            org.springframework.web.context.request.RequestContextHolder.resetRequestAttributes();
            assertThat(mvc.perform(written(at(id, request.getKey()), request.getValue()).with(signedIn(userOf(designer)))).andReturn().getResponse().getStatus())
                    .as(request.getKey()).isEqualTo(403);
        }
        org.springframework.web.context.request.RequestContextHolder.resetRequestAttributes();
        assertThat(mvc.perform(picture(LIST + "/" + id + "/versions", null, Color.BLUE, Map.of()).with(signedIn(userOf(designer)))).andReturn().getResponse().getStatus())
                .isEqualTo(403);
        assertThat(steps(id)).isEmpty();
        assertThat(stored(id).get("handoff")).isNull();

        // nothing is given in a project that is switched off
        String with = given("With a seller", Color.GREEN);
        Listing listing = etsyListing(w, w.seller(), w.alphaShop(), "HO-OFF", "Plain mug", "Plain.", "gift");
        jdbc.update("UPDATE workspace_project SET enabled = FALSE WHERE id = ?", w.alpha().id());
        assertThat(status(designer, at(id, "give"), Map.of("sellerId", w.seller().getId()))).isEqualTo(403);
        assertThat(handoff(designer, id).path("canGive").asBoolean()).isFalse();
        // and what a seller has is only read: nothing asks for it on "Listing" or in the menu
        assertThat(ids(read(w.seller(), LIST))).containsExactly(with);
        assertThat(read(w.seller(), GIVEN).path("count").asInt()).isZero();
        assertThat(entry(w.seller())).isEqualTo("Designs for you 0");
        assertThat(handoff(w.seller(), with).path("canCreate").asBoolean()).isFalse();
        assertThat(status(w.seller(), at(with, "attach"), Map.of("listingId", listing.id()))).isEqualTo(403);
        assertThat(status(w.seller(), at(with, "return"), Map.of("note", "x"))).isEqualTo(403);
    }

    // ------------------------------------------------------------------ the e-mail

    @Test
    void oneEmailTellsAPersonHowManyDesignsWaitAndNothingOfThem() throws Exception {
        given("SECRET-DESIGN-NAME", Color.RED);
        String back = given("Another", Color.GREEN);
        String taken = given("Third", Color.BLUE);
        done(designer, at(taken, "take-back"), Map.of());
        mail.send();
        ArgumentCaptor<String> body = ArgumentCaptor.forClass(String.class);
        verify(mailer, times(1)).send(eq(w.seller().getEmail()), anyString(), body.capture());
        assertThat(body.getValue()).contains("2").contains("https://console.example.test/app/design-check").doesNotContain("SECRET-DESIGN-NAME")
                .doesNotContain(designer.getEmail());
        verify(mailer, never()).send(eq(designer.getEmail()), anyString(), anyString());

        reset(mailer);
        done(w.seller(), at(back, "return"), Map.of("note", "SECRET-NOTE"));
        mail.send();
        verify(mailer, never()).send(eq(w.seller().getEmail()), anyString(), anyString());
        verify(mailer, times(1)).send(eq(designer.getEmail()), anyString(), body.capture());
        assertThat(body.getValue()).contains("1").doesNotContain("SECRET-NOTE");
        reset(mailer);
        mail.send();
        verify(mailer, never()).send(eq(designer.getEmail()), anyString(), anyString());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM workspace_design_step WHERE client_id = ? AND kind IN ('GIVEN', 'RETURNED') AND mailed_at IS NULL", Integer.class,
                w.client())).isZero();
    }

    @Test
    void whoWantsNoEmailOrLeftTheProjectGetsNoneAndAFailedOneIsTriedAgain() throws Exception {
        preferences.putPreference(w.client(), w.seller().getId(), new Preference(false, false));
        given("Mug one", Color.RED);
        mail.send();
        verify(mailer, never()).send(eq(w.seller().getEmail()), anyString(), anyString());

        String id = clean("Mug two", Color.GREEN);
        done(designer, at(id, "give"), Map.of("sellerId", w.otherSeller().getId()));
        doThrow(new MailSendException("synthetic")).when(mailer).send(eq(w.otherSeller().getEmail()), anyString(), anyString());
        mail.send();
        doNothing().when(mailer).send(eq(w.otherSeller().getEmail()), anyString(), anyString());
        mail.send();
        verify(mailer, times(2)).send(eq(w.otherSeller().getEmail()), anyString(), anyString());

        String gone = clean("Mug three", Color.BLUE);
        ConsoleAccount leaver = member(w.alpha(), "lv", ProjectRole.SELLER);
        done(designer, at(gone, "give"), Map.of("sellerId", leaver.getId()));
        projectStore.removeMember(w.client(), w.alpha().id(), leaver.getId());
        mail.send();
        verify(mailer, never()).send(eq(leaver.getEmail()), anyString(), anyString());
    }
}
