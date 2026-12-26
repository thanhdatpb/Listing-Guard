package com.thanhdatpb.listingguard.api.workspace.audit;

import static com.thanhdatpb.listingguard.api.console.ConsoleTestSupport.signedIn;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.thanhdatpb.listingguard.api.console.ConsoleAccount;
import com.thanhdatpb.listingguard.api.console.ConsoleRole;
import com.thanhdatpb.listingguard.api.perf.CountingDataSourceConfig;
import com.thanhdatpb.listingguard.api.perf.QueryCounter;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.SellerAccount;
import com.thanhdatpb.listingguard.api.workspace.assets.ImageTextReader;
import com.thanhdatpb.listingguard.api.workspace.look.PictureLooks;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.ProjectRole;
import com.thanhdatpb.listingguard.api.workspace.requirements.TemplateRequirementService;
import com.thanhdatpb.listingguard.api.workspace.takedown.TakenDownDesigns;
import com.thanhdatpb.listingguard.image.look.LookReading;
import com.thanhdatpb.listingguard.image.look.PictureLooker;
import com.thanhdatpb.listingguard.image.ocr.OcrReader;
import com.thanhdatpb.listingguard.image.sidecar.SidecarState;
import com.thanhdatpb.listingguard.workspace.sheets.TemplateRequirements;
import java.awt.Color;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;

/**
 * ADR-125: what is left to do on the page of a listing or a set, by cause. One card for a mark, a missing column or a rule across every row and picture; replacing and
 * filling are worked out for the grid and save nothing; a warning is left with a reason; a design goes back to its designer; who may see and do what; the budget.
 * Every listing, mark, picture and person is invented, and no server is asked to read or to look at anything.
 */
@Import(CountingDataSourceConfig.class)
@TestPropertySource(properties = {"listing-guard.app.nav.enabled=true", "listing-guard.app.web.enabled=true", "listing-guard.console.mode=workspace",
        "listing-guard.workspace.assets.enabled=true", "listing-guard.ai.sidecar.base-url=http://127.0.0.1:9",
        "listing-guard.workspace.image-text.auto-start=false", "listing-guard.workspace.design-check.enabled=true",
        "listing-guard.workspace.design-objects.enabled=true", "listing-guard.workspace.design-objects.auto-start=false",
        "listing-guard.workspace.takedowns.enabled=true", "listing-guard.workspace.takedowns.auto-start=false",
        "listing-guard.workspace.template-requirements.enabled=true"})
class AppListingCausesIntegrationTest extends VariationsBase {

    private static final String FOLDER = ImageTextFixtures.folder();
    private static final String DESIGNS = "/app-api/design-checks";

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
    private TakenDownDesigns takedowns;
    @Autowired
    private TemplateRequirementService requirements;
    @MockitoBean
    private OcrReader ocr;
    @MockitoBean
    private PictureLooker looker;

    private World w;
    private SellerAccount shop;

    @BeforeEach
    void peopleAndMachines() {
        w = world();
        shop = amazonShop(w, "Amazon Alpha");
        serve("listing-causes", "quorra vale");
        when(ocr.state()).thenReturn(SidecarState.READY);
        when(ocr.read(any())).thenReturn(ImageTextFixtures.reading("HAPPY DAYS"));
        sees("guitar", 0.01);
    }

    private void sees(String object, double score) {
        when(looker.look(any())).thenReturn(new LookReading(LookReading.Status.DONE, "fake@1", List.of(new LookReading.Found(object, score, 0, 0, 60, 40))));
    }

    /** What the jobs of the server do with pictures, also those other tests left in the shared database. */
    private void work() {
        for (int i = 0; i < 2000 && (reader.readNext() | looks.lookNext() | takedowns.tellNext() | takedowns.hashNext()); i++) {
            // one picture a turn
        }
    }

    // ------------------------------------------------------------------ requests

    private MockHttpServletResponse call(ConsoleAccount who, AbstractMockHttpServletRequestBuilder<?> request) throws Exception {
        org.springframework.web.context.request.RequestContextHolder.resetRequestAttributes();
        return mvc.perform(request.with(signedIn(userOf(who))).with(csrf().asHeader())).andReturn().getResponse();
    }

    private JsonNode body(MockHttpServletResponse response) throws Exception {
        String body = response.getContentAsString(StandardCharsets.UTF_8);
        assertThat(response.getStatus()).as(body).isEqualTo(200);
        assertThat(response.getHeader("Cache-Control")).contains("no-store");
        return json.readTree(body).path("data");
    }

    private AbstractMockHttpServletRequestBuilder<?> written(String path, Object body) throws Exception {
        return post(path).contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body));
    }

    private static String at(Listing listing, String action) {
        return "/app-api/listings/" + listing.id() + "/" + action;
    }

    private JsonNode causes(ConsoleAccount who, Listing listing) throws Exception {
        return body(call(who, get(at(listing, "causes"))));
    }

    private static JsonNode cause(JsonNode view, String id) {
        for (JsonNode cause : view.path("causes")) {
            if (cause.path("id").asText().equals(id)) {
                return cause;
            }
        }
        throw new AssertionError("no cause " + id + " in " + view.path("causes").findValuesAsText("id") + " " + view);
    }

    private static List<String> ids(JsonNode view) {
        List<String> ids = new ArrayList<>();
        view.path("causes").forEach(cause -> ids.add(cause.path("id").asText()));
        return ids;
    }

    private static List<String> codes(JsonNode cause) {
        List<String> codes = new ArrayList<>();
        cause.path("actions").forEach(action -> codes.add(action.path("code").asText()));
        return codes;
    }

    private static List<Integer> rows(JsonNode cause) {
        List<Integer> rows = new ArrayList<>();
        cause.path("rows").forEach(row -> rows.add(row.asInt()));
        return rows;
    }

    private JsonNode operation(ConsoleAccount who, Listing listing, String op, String cause, String value, List<Map<String, Object>> typed) throws Exception {
        return body(call(who, written(at(listing, "operation"), Map.of("op", op, "cause", cause, "value", value, "edit", Map.of("rows", typed)))));
    }

    private JsonNode keep(ConsoleAccount who, Listing listing, String cause, String verdict, String note) throws Exception {
        return body(call(who, written(at(listing, "causes/keep"), Map.of("cause", cause, "verdict", verdict, "note", note))));
    }

    private static List<String> after(JsonNode operated) {
        List<String> after = new ArrayList<>();
        operated.path("changes").forEach(change -> after.add(change.path("after").asText()));
        return after;
    }

    private long saves(List<Listing> set) {
        return set.stream().mapToLong(listing -> fresh(listing).version()).sum();
    }

    // ------------------------------------------------------------------ one card for a cause

    @Test
    void aMarkInManyRowsIsOneCardAndIsReplacedInEveryPlaceWithNothingSaved() throws Exception {
        List<Listing> set = family(w, shop, "MUG-P", 3);
        watch(w.team(), "Zetamark");
        for (int i = 1; i <= 3; i++) {
            edit(w, set.get(i), Map.of("item_name", "Zetamark mug " + i));
        }
        edit(w, set.get(1), Map.of("bullet_point2", "A ZETAMARK classic"));
        audit();

        JsonNode view = causes(w.seller(), set.get(2));
        assertThat(view.path("rows")).as("the rows of the page, the parent first").hasSize(4);
        assertThat(view.path("rows").get(0).asText()).isEqualTo(set.get(0).id().toString());
        JsonNode first = view.path("causes").get(0);
        assertThat(first.path("id").asText()).isEqualTo("m:zetamark");
        assertThat(first.path("title").asText()).startsWith("“Zetamark” matches ").contains(" in ");
        assertThat(first.path("level").asText()).isEqualTo("FIX");
        assertThat(first.path("levelLabel").asText()).isEqualTo("Fix now");
        assertThat(first.path("where").asText()).isEqualTo("4 places in 3 rows");
        assertThat(rows(first)).containsExactly(1, 2, 3);
        assertThat(first.path("places")).hasSize(4);
        JsonNode place = first.path("places").get(0);
        assertThat(place.path("label").asText()).isEqualTo("Red / S1 · Title");
        assertThat(place.path("column").asText()).isEqualTo("item_name");
        assertThat(place.path("start").asInt()).isZero();
        assertThat(place.path("end").asInt()).isEqualTo("Zetamark".length());
        assertThat(first.path("reasons")).hasSize(1);
        assertThat(first.path("reasons").get(0).path("source").asText()).contains("watchlist");
        assertThat(first.path("reasons").get(0).path("date").asText()).startsWith("checked on");
        assertThat(codes(first)).containsExactly("REPLACE");
        assertThat(first.path("actions").get(0).path("hint").asText()).contains("“Zetamark”");
        assertThat(view.path("left").asInt()).isPositive();
        assertThat(view.path("title").asText()).startsWith("To do before the export: " + view.path("left").asInt());
        assertThat(view.path("notes").toString()).contains("can miss logos");

        long before = saves(set);
        JsonNode replaced = operation(w.seller(), set.get(0), "replace", "m:zetamark", "Sunny", List.of());
        assertThat(replaced.path("outcome").asText()).isEqualTo("PREVIEW");
        assertThat(after(replaced)).containsExactlyInAnyOrder("Sunny mug 1", "A Sunny classic", "Sunny mug 2", "Sunny mug 3");
        assertThat(replaced.path("notice").asText()).contains("4").contains("Nothing is saved");
        // what was typed and not saved is what the change is made to, and a place that was corrected by hand is left alone
        Listing one = fresh(set.get(1));
        Listing two = fresh(set.get(2));
        JsonNode typed = operation(w.seller(), set.get(0), "replace", "m:zetamark", "", List.of(
                Map.of("id", one.id().toString(), "version", one.version(), "values", Map.of("item_name", "Big Zetamark, mug")),
                Map.of("id", two.id().toString(), "version", two.version(), "values", Map.of("item_name", "Plain mug two"))));
        assertThat(after(typed)).containsExactlyInAnyOrder("Big, mug", "A classic", "mug 3");
        assertThat(saves(set)).as("nothing is saved").isEqualTo(before);
        assertThat(call(w.seller(), written(at(set.get(0), "operation"), Map.of("op", "replace", "cause", "m:zetamark", "value", "x".repeat(501)))).getStatus()).isEqualTo(400);
        assertThat(call(w.seller(), written(at(set.get(0), "operation"), Map.of("op", "replace", "value", "x"))).getStatus()).isEqualTo(400);

        for (int i = 1; i <= 3; i++) {
            edit(w, set.get(i), Map.of("item_name", "Sunny mug " + i));
        }
        edit(w, set.get(1), Map.of("bullet_point2", "A Sunny classic"));
        audit();
        assertThat(ids(causes(w.seller(), set.get(0)))).doesNotContain("m:zetamark");
        JsonNode gone = operation(w.seller(), set.get(0), "replace", "m:zetamark", "Sunny", List.of());
        assertThat(gone.path("outcome").asText()).isEqualTo("REJECTED");
        assertThat(gone.path("notice").asText()).contains("has changed");
    }

    @Test
    void aColumnThatSomeRowsMissIsFilledLikeTheOthersWhenTheyAllAgree() throws Exception {
        List<Listing> set = family(w, shop, "MUG-P", 4);
        requirements.mark(actorOf(w.lead()), set.get(0).templateId(), "product_description", TemplateRequirements.Level.REQUIRED, false, "Every mug has a description");
        edit(w, set.get(1), Map.of("product_description", ""));
        edit(w, set.get(3), Map.of("product_description", ""));
        audit();
        JsonNode missing = cause(causes(w.seller(), set.get(0)), "c:product_description");
        assertThat(missing.path("title").asText()).endsWith("is missing");
        assertThat(missing.path("where").asText()).isEqualTo("2 places in 2 rows");
        assertThat(rows(missing)).containsExactly(1, 3);
        assertThat(codes(missing)).containsExactly("FILL");
        assertThat(missing.path("actions").get(0).path("value").asText()).isEqualTo("A plain mug for everyday use.");
        JsonNode filled = operation(w.seller(), set.get(0), "fill", "c:product_description", "A plain mug for everyday use.", List.of());
        assertThat(filled.path("changes").findValuesAsText("sku")).containsExactly("MUG-P-01", "MUG-P-03");
        assertThat(filled.path("changes").findValuesAsText("before")).containsOnly("");
        // a cell typed meanwhile is not empty any more
        Listing one = fresh(set.get(1));
        assertThat(operation(w.seller(), set.get(0), "fill", "c:product_description", "Text", List.of(Map.of("id", one.id().toString(), "version", one.version(),
                "values", Map.of("product_description", "Mine")))).path("changes").findValuesAsText("sku")).containsExactly("MUG-P-03");
        assertThat(operation(w.seller(), set.get(0), "replace", "c:product_description", "Text", List.of()).path("outcome").asText()).as("nothing to replace")
                .isEqualTo("REJECTED");

        // the others say two things: the person goes to the place
        edit(w, set.get(2), Map.of("product_description", "Another text."));
        audit();
        assertThat(codes(cause(causes(w.seller(), set.get(0)), "c:product_description"))).containsExactly("GOTO");
        // nobody has one: it is typed once
        for (int row : new int[] {0, 2, 4}) {
            edit(w, set.get(row), Map.of("product_description", ""));
        }
        audit();
        JsonNode none = cause(causes(w.seller(), set.get(0)), "c:product_description");
        assertThat(codes(none)).containsExactly("FILL");
        assertThat(none.path("actions").get(0).path("value").asText()).isEmpty();
    }

    // ------------------------------------------------------------------ a reason for what stays

    private static final String LONG = "Plain mug for coffee, tea and cocoa with a wide handle and a flat base for every kitchen shelf";
    private static final String TOO_LONG = "r:listing-rules:title_length";

    @Test
    void aWarningIsLeftWithAReasonThatCountsUntilItsWordsChange() throws Exception {
        List<Listing> set = family(w, shop, "MUG-P", 3);
        edit(w, set.get(1), Map.of("item_name", LONG + " in red"));
        edit(w, set.get(2), Map.of("item_name", LONG + " in blue"));
        audit();
        JsonNode view = causes(w.seller(), set.get(0));
        JsonNode open = cause(view, TOO_LONG);
        assertThat(open.path("level").asText()).isEqualTo("WATCH");
        assertThat(open.path("levelLabel").asText()).isEqualTo("Worth a look");
        assertThat(rows(open)).containsExactly(1, 2);
        assertThat(codes(open)).containsExactly("KEEP", "GOTO");
        assertThat(open.path("actions").get(0).path("max").asInt()).isEqualTo(280);
        assertThat(open.path("done").asBoolean()).isFalse();
        int left = view.path("left").asInt();

        assertThat(keep(w.seller(), set.get(0), TOO_LONG, "CORRECT", "  ").path("outcome").asText()).isEqualTo("REJECTED");
        assertThat(keep(w.seller(), set.get(0), TOO_LONG, "CORRECT", "x".repeat(281)).path("outcome").asText()).isEqualTo("REJECTED");
        assertThat(call(w.seller(), written(at(set.get(0), "causes/keep"), Map.of("cause", TOO_LONG, "verdict", "UNSURE", "note", "x"))).getStatus()).isEqualTo(400);
        assertThat(cause(causes(w.seller(), set.get(0)), TOO_LONG).path("done").asBoolean()).isFalse();

        JsonNode said = keep(w.seller(), set.get(2), TOO_LONG, "CORRECT", " The shop sells it under this name ");
        assertThat(said.path("outcome").asText()).isEqualTo("DONE");
        view = causes(w.lead(), set.get(0));
        assertThat(view.path("left").asInt()).isEqualTo(left - 1);
        JsonNode done = cause(view, TOO_LONG);
        assertThat(done.path("done").asBoolean()).isTrue();
        assertThat(done.path("level").asText()).as("a reason repairs nothing").isEqualTo("WATCH");
        assertThat(done.path("state").asText()).isEqualTo("Left as it is, with a reason");
        assertThat(done.path("kept")).as("one reason for both rows is said once").hasSize(1);
        assertThat(done.path("kept").get(0).path("text").asText()).isEqualTo("The shop sells it under this name");
        assertThat(done.path("kept").get(0).path("line").asText()).startsWith(w.seller().getEmail()).endsWith("the finding is right, left as it is");
        assertThat(done.path("actions").get(0).path("label").asText()).isEqualTo("Change the reason");
        assertThat(view.path("causes").get(view.path("causes").size() - 1).path("id").asText()).as("what is settled comes last").isEqualTo(TOO_LONG);

        // somebody else says something else, and the first person changes what they said
        assertThat(keep(w.lead(), set.get(0), TOO_LONG, "FALSE_POSITIVE", "Only a guideline").path("outcome").asText()).isEqualTo("DONE");
        assertThat(keep(w.seller(), set.get(0), TOO_LONG, "CORRECT", "The name of the series").path("outcome").asText()).isEqualTo("DONE");
        JsonNode kept = cause(causes(w.seller(), set.get(0)), TOO_LONG).path("kept");
        assertThat(kept.findValuesAsText("text")).containsExactly("The name of the series", "Only a guideline");
        assertThat(kept.get(1).path("line").asText()).startsWith(w.lead().getEmail()).endsWith("the finding is wrong");

        // the reason is one for the title it was given for: not for the other fields, and not for one version of the catalog (ADR-127)
        edit(w, set.get(1), Map.of("bullet_point2", "Easy to clean"));
        serve("listing-causes-later", "quorra vale", "aardlo quem");
        audit();
        JsonNode still = cause(causes(w.seller(), set.get(0)), TOO_LONG);
        assertThat(still.path("done").asBoolean()).as("another field, another catalog").isTrue();
        assertThat(still.path("kept").get(0).path("line").asText()).as("by whom and when").isEqualTo(kept.get(0).path("line").asText());
        edit(w, set.get(1), Map.of("item_name", LONG + " in green"));
        audit();
        JsonNode again = cause(causes(w.seller(), set.get(0)), TOO_LONG);
        assertThat(again.path("done").asBoolean()).as("one of the two rows has another title now").isFalse();
        assertThat(again.path("state").isNull()).isTrue();
        assertThat(again.path("kept").findValuesAsText("text")).containsExactly("The name of the series", "Only a guideline");

        // what has to be corrected is not left with a reason, and what is gone has none
        watch(w.team(), "Zetamark");
        edit(w, set.get(3), Map.of("item_name", "Zetamark mug"));
        audit();
        assertThat(codes(cause(causes(w.seller(), set.get(0)), "m:zetamark"))).doesNotContain("KEEP");
        assertThat(keep(w.seller(), set.get(0), "m:zetamark", "CORRECT", "x").path("outcome").asText()).isEqualTo("CONFLICT");
        assertThat(keep(w.seller(), set.get(0), "r:listing-rules:no_such_rule", "CORRECT", "x").path("outcome").asText()).isEqualTo("CONFLICT");
    }

    // ------------------------------------------------------------------ who may do what, and what was not checked

    @Test
    void whoSeesAListingSeesWhatIsLeftAndOnlyWhoMayChangeItIsOfferedAChange() throws Exception {
        List<Listing> set = family(w, shop, "MUG-P", 2);
        watch(w.team(), "Zetamark");
        for (int i = 1; i <= 2; i++) {
            edit(w, set.get(i), Map.of("item_name", "Zetamark mug " + i));
        }
        audit();
        assertThat(codes(cause(causes(w.lead(), set.get(0)), "m:zetamark"))).containsExactly("REPLACE");
        assertThat(codes(cause(causes(w.reviewer(), set.get(0)), "m:zetamark"))).as("a reviewer only looks").containsExactly("GOTO");
        assertThat(call(w.outsider(), get(at(set.get(0), "causes"))).getStatus()).isEqualTo(404);
        assertThat(call(w.outsider(), written(at(set.get(0), "causes/keep"), Map.of("cause", "m:zetamark", "verdict", "CORRECT", "note", "x"))).getStatus()).isEqualTo(404);
        assertThat(call(w.reviewer(), written(at(set.get(0), "causes/keep"), Map.of("cause", "m:zetamark", "verdict", "CORRECT", "note", "x"))).getStatus()).isEqualTo(403);
        assertThat(call(w.reviewer(), written(at(set.get(0), "operation"), Map.of("op", "replace", "cause", "m:zetamark", "value", "x"))).getStatus()).isEqualTo(403);
        World other = world();
        assertThat(call(other.lead(), get(at(set.get(0), "causes"))).getStatus()).as("a lead of another client").isEqualTo(404);
        org.springframework.web.context.request.RequestContextHolder.resetRequestAttributes();
        assertThat(mvc.perform(written(at(set.get(0), "causes/keep"), Map.of("cause", "m:zetamark", "verdict", "CORRECT", "note", "x")).with(signedIn(userOf(w.seller()))))
                .andReturn().getResponse().getStatus()).as("without the token of the session").isEqualTo(403);
    }

    @Test
    void aRowThatWasNotCheckedWithItsTextIsSaidAndNeverReadsAsDone() throws Exception {
        List<Listing> set = family(w, shop, "MUG-P", 2);
        jdbc.update("DELETE FROM workspace_audit_run WHERE client_id = ?", w.client());
        jdbc.update("DELETE FROM workspace_listing_audit WHERE client_id = ?", w.client());
        JsonNode view = causes(w.seller(), set.get(0));
        assertThat(view.path("title").asText()).isEqualTo("Not fully checked yet");
        assertThat(view.path("left").asInt()).isZero();
        assertThat(view.path("notes").get(0).asText()).contains("not checked").contains("3");
        assertThat(view.path("canRecheck").asBoolean()).isTrue();
        assertThat(view.path("pending").asBoolean()).isFalse();
        assertThat(causes(w.reviewer(), set.get(0)).path("canRecheck").asBoolean()).isFalse();
        // while the check runs the page asks again
        assertThat(body(call(w.seller(), written("/app-api/listings/recheck", Map.of("ids", List.of(set.get(0).id()))))).path("done").asInt()).isEqualTo(1);
        JsonNode running = causes(w.seller(), set.get(0));
        assertThat(running.path("pending").asBoolean()).isTrue();
        assertThat(running.path("canRecheck").asBoolean()).isFalse();
        assertThat(running.path("notes").get(0).asText()).startsWith("A check is running");
    }

    // ------------------------------------------------------------------ what is on the product

    private String design(ConsoleAccount who, Color color) throws Exception {
        return body(call(who, multipart(DESIGNS).file(new MockMultipartFile("file", "a.png", "image/png", ImageTextFixtures.picture(color)))
                .param("project", w.alpha().id().toString()).param("name", "Spring mug").param("marketplace", "AMAZON"))).path("id").asText();
    }

    private void done(ConsoleAccount who, String path, Map<String, ?> given) throws Exception {
        JsonNode answer = body(call(who, written(path, given)));
        assertThat(answer.path("outcome").asText()).as(answer.toString()).isEqualTo("DONE");
    }

    @Test
    void aMarkOnTheDesignGoesBackToItsDesignerWhoSendsANewVersion() throws Exception {
        ConsoleAccount designer = console.saveAndFlush(new ConsoleAccount("dz-" + UUID.randomUUID() + "@example.test", w.client(), ConsoleRole.MEMBER));
        projectStore.putMember(w.client(), w.alpha().id(), designer.getId(), ProjectRole.DESIGNER, null);
        List<Listing> set = family(w, shop, "MUG-P", 2);
        when(ocr.read(any())).thenReturn(ImageTextFixtures.reading("ZETAMARK DAYS"));
        String id = design(designer, Color.RED);
        work();
        done(designer, DESIGNS + "/" + id + "/give", Map.of("sellerId", w.seller().getId()));
        done(w.seller(), DESIGNS + "/" + id + "/attach", Map.of("listingId", set.get(0).id()));
        work();
        // the name is put on the list after the design was given
        watch(w.team(), "Zetamark");
        edit(w, set.get(1), Map.of("item_name", "Zetamark mug"));
        audit();

        JsonNode mark = cause(causes(w.seller(), set.get(0)), "m:zetamark");
        assertThat(mark.path("where").asText()).isEqualTo("2 places in 2 rows");
        assertThat(mark.path("places").get(0).path("label").asText()).as("the text the person can correct comes first").isEqualTo("Red / S1 · Title");
        assertThat(mark.path("places").get(1).path("label").asText()).isEqualTo("MUG-P · Picture 1");
        assertThat(mark.path("places").get(1).path("picture").asText()).isNotBlank();
        assertThat(codes(mark)).as("the text can be corrected here and now").containsExactly("GOTO", "ASK");
        JsonNode ask = mark.path("actions").get(1);
        assertThat(ask.path("design").asText()).isEqualTo(id);
        assertThat(ask.path("hint").asText()).isEqualTo("Design “Spring mug”, version 1");
        assertThat(ask.path("value").asText()).contains("the text “Zetamark”");
        assertThat(codes(cause(causes(w.lead(), set.get(0)), "m:zetamark"))).as("a lead works on designs, and has not been given this one").containsExactly("GOTO", "DESIGN");

        done(w.seller(), DESIGNS + "/" + id + "/return", Map.of("note", ask.path("value").asText()));
        JsonNode asked = cause(causes(w.seller(), set.get(0)), "m:zetamark");
        assertThat(asked.path("state").asText()).startsWith("The designer was asked");
        assertThat(asked.path("done").asBoolean()).as("the mark is still there").isFalse();
        assertThat(codes(asked)).containsExactly("GOTO", "PICTURE");

        when(ocr.read(any())).thenReturn(ImageTextFixtures.reading("HAPPY DAYS"));
        String next = body(call(designer, multipart(DESIGNS + "/" + id + "/versions").file(new MockMultipartFile("file", "b.png", "image/png",
                ImageTextFixtures.picture(Color.BLUE))))).path("id").asText();
        work();
        done(designer, DESIGNS + "/" + next + "/give", Map.of("sellerId", w.seller().getId()));
        JsonNode newer = cause(causes(w.seller(), set.get(0)), "m:zetamark");
        assertThat(codes(newer)).containsExactly("GOTO", "DESIGN");
        assertThat(newer.path("actions").get(1).path("design").asText()).isEqualTo(next);
        assertThat(newer.path("actions").get(1).path("label").asText()).isEqualTo("Open the new version of the design");
    }

    private String picture(ConsoleAccount who, Listing listing, Color color) throws Exception {
        assertThat(body(call(who, multipart(at(listing, "images")).file(new MockMultipartFile("file", "a.png", "image/png", ImageTextFixtures.picture(color)))
                .param("kind", "DESIGN"))).path("outcome").asText()).isEqualTo("DONE");
        return body(call(who, get(at(listing, "images")))).path("items").get(0).path("id").asText();
    }

    private static Map<String, Boolean> phone(String yes) {
        Map<String, Boolean> answers = new LinkedHashMap<>();
        for (String question : List.of("apple_logo", "camera_cluster", "notch_island", "ios_screen", "brand_word")) {
            answers.put(question, question.equals(yes));
        }
        return answers;
    }

    @Test
    void whatIsDrawnOnAPictureIsAskedOnThePictureAndTheAnswerSettlesItOrNamesTheWork() throws Exception {
        sees("smartphone", 0.6);
        List<Listing> set = family(w, shop, "MUG-P", 2);
        String asset = picture(w.seller(), set.get(1), Color.RED);
        assertThat(causes(w.seller(), set.get(0)).path("notes").toString()).as("a picture nobody read is said").contains("was not read yet").contains("not looked at");
        work();
        audit();
        JsonNode asked = cause(causes(w.seller(), set.get(0)), "o:smartphone");
        assertThat(asked.path("level").asText()).isEqualTo("WATCH");
        assertThat(codes(asked)).as("a question wants an answer, not a reason").containsExactly("PICTURE");
        assertThat(asked.path("actions").get(0).path("label").asText()).isEqualTo("Answer on the picture");
        assertThat(asked.path("places").get(0).path("label").asText()).isEqualTo("Red / S1 · Picture 1");
        assertThat(asked.path("places").get(0).path("picture").asText()).isEqualTo(asset);
        assertThat(asked.path("done").asBoolean()).isFalse();
        assertThat(keep(w.seller(), set.get(0), "o:smartphone", "CORRECT", "x").path("outcome").asText()).as("answered on the picture, not kept here").isEqualTo("CONFLICT");

        String answers = at(set.get(1), "images/" + asset + "/objects/smartphone");
        done(w.seller(), answers, Map.of("answers", phone("ios_screen")));
        JsonNode seen = cause(causes(w.seller(), set.get(0)), "o:smartphone");
        assertThat(seen.path("level").asText()).isEqualTo("WATCH");
        assertThat(seen.path("done").asBoolean()).as("a person looked and answered").isTrue();
        assertThat(seen.path("state").asText()).isEqualTo("The questions on the picture are answered");
        // and may say why it stays, which counts as long as the picture is there
        assertThat(codes(seen)).contains("KEEP");
        assertThat(keep(w.seller(), set.get(0), "o:smartphone", "CORRECT", "Our own drawing of a phone").path("outcome").asText()).isEqualTo("DONE");
        edit(w, set.get(1), Map.of("bullet_point2", "Easy to clean"));
        audit();
        seen = cause(causes(w.lead(), set.get(0)), "o:smartphone");
        assertThat(seen.path("state").asText()).isEqualTo("Left as it is, with a reason");
        assertThat(seen.path("kept").findValuesAsText("text")).containsExactly("Our own drawing of a phone");
        assertThat(seen.path("level").asText()).as("a reason repairs nothing").isEqualTo("WATCH");
        done(w.seller(), answers, Map.of("answers", phone("apple_logo")));
        JsonNode logo = cause(causes(w.seller(), set.get(0)), "o:smartphone");
        assertThat(logo.path("level").asText()).isEqualTo("FIX");
        assertThat(logo.path("done").asBoolean()).as("the reason was for something to look at").isFalse();
        assertThat(codes(logo)).doesNotContain("KEEP");
        assertThat(keep(w.seller(), set.get(0), "o:smartphone", "CORRECT", "x").path("outcome").asText()).isEqualTo("CONFLICT");
        assertThat(logo.path("actions").get(0).path("label").asText()).as("no designer stands behind this picture").isEqualTo("Open the picture");
        done(w.seller(), answers, Map.of("answers", phone("none")));
        assertThat(ids(causes(w.seller(), set.get(0)))).doesNotContain("o:smartphone");
    }

    @Test
    void aPictureLikeOneThatWasTakenDownIsOneCauseOfItsOwn() throws Exception {
        List<Listing> gone = family(w, shop, "OLD-P", 1);
        List<Listing> set = family(w, shop, "MUG-P", 2);
        picture(w.lead(), gone.get(0), Color.GREEN);
        picture(w.seller(), set.get(0), Color.GREEN);
        work();
        done(w.lead(), at(gone.get(0), "takedowns"), Map.of("reason", "COPYRIGHT", "date", "2026-12-01"));
        work();
        audit();
        JsonNode like = cause(causes(w.seller(), set.get(0)), "d:taken_down_same");
        assertThat(like.path("level").asText()).isEqualTo("FIX");
        assertThat(like.path("where").asText()).isEqualTo("1 place in 1 row");
        assertThat(like.path("reasons").get(0).path("message").asText()).isNotBlank();
        assertThat(codes(like)).doesNotContain("KEEP", "REPLACE").isNotEmpty();
    }

    /** A picture of the same drawing at another size: like one that was taken down, not the same. */
    private static byte[] drawing(int seed, double scale) {
        java.awt.image.BufferedImage image = new java.awt.image.BufferedImage((int) (300 * scale), (int) (360 * scale), java.awt.image.BufferedImage.TYPE_INT_RGB);
        java.awt.Graphics2D g = image.createGraphics();
        g.setRenderingHint(java.awt.RenderingHints.KEY_ANTIALIASING, java.awt.RenderingHints.VALUE_ANTIALIAS_ON);
        g.setColor(Color.WHITE);
        g.fillRect(0, 0, image.getWidth(), image.getHeight());
        g.scale(scale, scale);
        java.util.Random random = new java.util.Random(seed * 7919L);
        for (int i = 0; i < 12; i++) {
            g.setColor(new Color(random.nextInt(140), random.nextInt(140), random.nextInt(140)));
            g.fillRect(20 + random.nextInt(180), 20 + random.nextInt(240), 20 + random.nextInt(80), 15 + random.nextInt(70));
        }
        g.dispose();
        try (var out = new java.io.ByteArrayOutputStream()) {
            javax.imageio.ImageIO.write(image, "png", out);
            return out.toByteArray();
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    private void send(ConsoleAccount who, Listing listing, byte[] picture) throws Exception {
        assertThat(body(call(who, multipart(at(listing, "images")).file(new MockMultipartFile("file", "a.png", "image/png", picture)).param("kind", "DESIGN")))
                .path("outcome").asText()).isEqualTo("DONE");
    }

    @Test
    void aPictureLikeOneThatWasTakenDownStaysWithAReasonForThatVeryLikeness() throws Exception {
        List<Listing> gone = family(w, shop, "OLD-P", 1);
        List<Listing> set = family(w, shop, "MUG-P", 1);
        send(w.lead(), gone.get(0), drawing(5, 1));
        send(w.seller(), set.get(0), drawing(5, 0.5));
        work();
        done(w.lead(), at(gone.get(0), "takedowns"), Map.of("reason", "COPYRIGHT", "date", "2026-12-01"));
        work();
        audit();
        JsonNode near = cause(causes(w.seller(), set.get(0)), "d:taken_down_near");
        assertThat(near.path("level").asText()).isEqualTo("WATCH");
        assertThat(codes(near)).contains("KEEP");
        assertThat(keep(w.seller(), set.get(0), "d:taken_down_near", "FALSE_POSITIVE", "Another drawing, compared by hand").path("outcome").asText()).isEqualTo("DONE");
        serve("listing-causes-near", "aardlo quem");
        edit(w, set.get(0), Map.of("bullet_point2", "Easy to clean"));
        audit();
        near = cause(causes(w.seller(), set.get(0)), "d:taken_down_near");
        assertThat(near.path("done").asBoolean()).isTrue();
        assertThat(near.path("kept").findValuesAsText("text")).containsExactly("Another drawing, compared by hand");

        // like a second design that was taken down, and not like the first any more: nobody wrote about that one
        send(w.lead(), gone.get(1), drawing(5, 0.8));
        work();
        body(call(w.lead(), post(at(gone.get(0), "takedowns/" + body(call(w.lead(), get(at(gone.get(0), "images")))).path("takedowns").path("entries").get(0).path("id")
                .asText() + "/undo"))));
        done(w.lead(), at(gone.get(1), "takedowns"), Map.of("reason", "COPYRIGHT", "date", "2026-12-02"));
        work();
        audit();
        near = cause(causes(w.seller(), set.get(0)), "d:taken_down_near");
        assertThat(near.path("done").asBoolean()).isFalse();
        assertThat(near.path("kept")).isEmpty();
    }

    @Test
    void aCellTheTemplateAsksToLookAtStaysWithAReason() throws Exception {
        String cell = "r:template-requirements:template_conditional_review:generic_keywords";
        List<Listing> set = family(w, shop, "MUG-P", 2);
        requirements.mark(actorOf(w.lead()), set.get(0).templateId(), "generic_keywords", TemplateRequirements.Level.CONDITIONAL, false, "synthetic");
        profileService.setLevel(actorOf(w.lead()), w.alpha().id(), "template-requirements:AMAZON:template_conditional_review", "WARNING", "synthetic");
        edit(w, set.get(1), Map.of("generic_keywords", ""));
        audit();
        JsonNode asked = cause(causes(w.seller(), set.get(0)), cell);
        assertThat(asked.path("level").asText()).isEqualTo("WATCH");
        assertThat(codes(asked)).contains("KEEP");
        assertThat(keep(w.seller(), set.get(0), cell, "CORRECT", "This row sells without them").path("outcome").asText()).isEqualTo("DONE");
        serve("listing-causes-cell", "aardlo quem");
        edit(w, set.get(1), Map.of("item_name", "Plain red mug"));
        audit();
        JsonNode kept = cause(causes(w.lead(), set.get(0)), cell);
        assertThat(kept.path("done").asBoolean()).isTrue();
        assertThat(kept.path("kept").findValuesAsText("text")).containsExactly("This row sells without them");
    }

    // ------------------------------------------------------------------ the budget

    @Test
    void aLargeSetWithPicturesStaysWithinTheStatementsAndTheSizeOfAPage() throws Exception {
        List<Listing> set = family(w, shop, "MUG-P", 60);
        watch(w.team(), "Zetamark");
        jdbc.update("UPDATE workspace_listing SET data = data || '{\"item_name\": \"Zetamark mug\"}'::jsonb, fields = fields || '{\"title\": \"Zetamark mug\"}'::jsonb "
                + "WHERE client_id = ?", w.client());
        when(ocr.read(any())).thenReturn(ImageTextFixtures.reading("ZETAMARK DAYS"));
        for (int i = 0; i < 3; i++) {
            body(call(w.seller(), multipart(at(set.get(i), "images")).file(new MockMultipartFile("file", "a.png", "image/png",
                    ImageTextFixtures.picture(new Color(10 * i, 0, 0)))).param("kind", "DESIGN")));
        }
        sees("guitar", 0.9);
        work();
        audit();
        causes(w.seller(), set.get(0));
        var counted = QueryCounter.count(() -> call(w.seller(), get(at(set.get(0), "causes"))));
        assertThat(counted.result().getStatus()).isEqualTo(200);
        System.out.println("query budget: causes " + counted.count() + " statements, " + counted.result().getContentAsByteArray().length + " bytes");
        assertThat(counted.count()).as("statements of /causes%n%s", counted.describe()).isLessThanOrEqualTo(15);
        assertThat(counted.result().getContentAsByteArray().length).isLessThan(150_000);
    }
}
