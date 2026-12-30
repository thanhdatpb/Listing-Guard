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
import com.thanhdatpb.listingguard.api.trademark.AuditCatalogFixtures;
import com.thanhdatpb.listingguard.api.trademark.CatalogActivations;
import com.thanhdatpb.listingguard.api.workspace.ListingEditor;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.assets.ImageTextReader;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.ProjectRole;
import com.thanhdatpb.listingguard.image.ocr.OcrReader;
import com.thanhdatpb.listingguard.image.ocr.OcrReading;
import com.thanhdatpb.listingguard.image.sidecar.SidecarState;
import java.awt.Color;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.request.MockMultipartHttpServletRequestBuilder;

/**
 * ADR-111, "Kiểm thiết kế": a designer checks a picture before any listing exists. Who sees which check, the token of every write, a picture not read in full
 * that is never "Ổn", the same findings as the printed text of a listing, and a design kept on a listing later. Every picture is drawn here and every mark is made up.
 * What is between a designer and a seller is in {@link DesignHandoffIntegrationTest}.
 */
@TestPropertySource(properties = {"listing-guard.app.nav.enabled=true", "listing-guard.app.web.enabled=true", "listing-guard.console.mode=workspace",
        "listing-guard.workspace.assets.enabled=true", "listing-guard.ai.sidecar.base-url=http://127.0.0.1:9",
        "listing-guard.workspace.image-text.auto-start=false", "listing-guard.workspace.design-check.enabled=true"})
class DesignCheckIntegrationTest extends VariationsBase {

    private static final String FOLDER = ImageTextFixtures.folder();

    @DynamicPropertySource
    static void directory(DynamicPropertyRegistry registry) {
        registry.add("listing-guard.workspace.assets.directory", () -> FOLDER);
    }

    @Autowired
    private ObjectMapper json;
    @Autowired
    private ImageTextReader reader;
    @Autowired
    private ListingEditor listingEditor;
    @MockitoBean
    private OcrReader ocr;

    private static void nextRequest() {
        org.springframework.web.context.request.RequestContextHolder.resetRequestAttributes();
    }

    private ConsoleAccount designer(World w, String prefix) {
        ConsoleAccount account = console.saveAndFlush(new ConsoleAccount(prefix + "-" + UUID.randomUUID() + "@example.test", w.client(), ConsoleRole.MEMBER));
        projectStore.putMember(w.client(), w.alpha().id(), account.getId(), ProjectRole.DESIGNER, null);
        return account;
    }

    private MockHttpServletResponse call(ConsoleAccount who, String path) throws Exception {
        nextRequest();
        return mvc.perform(get(path).with(signedIn(userOf(who)))).andReturn().getResponse();
    }

    private JsonNode data(ConsoleAccount who, String path) throws Exception {
        MockHttpServletResponse response = call(who, path);
        assertThat(response.getStatus()).as(path).isEqualTo(200);
        return json.readTree(response.getContentAsString(StandardCharsets.UTF_8)).path("data");
    }

    private MockMultipartHttpServletRequestBuilder send(UUID project, String name, String text, Color color) {
        MockMultipartHttpServletRequestBuilder request = multipart("/app-api/design-checks")
                .file(new MockMultipartFile("file", "a.png", "image/png", ImageTextFixtures.picture(color)));
        request.param("project", project.toString()).param("name", name).param("marketplace", "ETSY");
        if (text != null) {
            request.param("text", text);
        }
        return request;
    }

    private MockHttpServletResponse upload(ConsoleAccount who, UUID project, String name, String text, Color color) throws Exception {
        nextRequest();
        return mvc.perform(send(project, name, text, color).with(signedIn(userOf(who))).with(csrf().asHeader())).andReturn().getResponse();
    }

    /** Sends a design and returns the id of the check. */
    private String check(ConsoleAccount who, World w, String name, String text, Color color) throws Exception {
        MockHttpServletResponse response = upload(who, w.alpha().id(), name, text, color);
        assertThat(response.getStatus()).isEqualTo(200);
        JsonNode answer = json.readTree(response.getContentAsString(StandardCharsets.UTF_8)).path("data");
        assertThat(answer.path("outcome").asText()).as(answer.toString()).isEqualTo("DONE");
        return answer.path("id").asText();
    }

    private MockHttpServletResponse write(ConsoleAccount who, String path) throws Exception {
        nextRequest();
        return mvc.perform(post(path).with(signedIn(userOf(who))).with(csrf().asHeader())).andReturn().getResponse();
    }

    private static List<String> ids(JsonNode list) {
        List<String> ids = new ArrayList<>();
        list.path("items").forEach(item -> ids.add(item.path("id").asText()));
        return ids;
    }

    private Map<String, Object> row(String id) {
        return jdbc.queryForMap("SELECT level, complete, ocr_status, ocr_text FROM workspace_design_check WHERE id = ?", UUID.fromString(id));
    }

    /** Works the reading job until this check was read: the database is shared, so pictures of other tests may stand in front of it. */
    private void readUntilDone(String id) {
        for (int i = 0; i < 500 && row(id).get("ocr_status") == null; i++) {
            if (!reader.readNext()) {
                break;
            }
        }
        assertThat(row(id).get("ocr_status")).as("the reading job read the design").isNotNull();
    }

    @Test
    void aDesignerSeesOnlyTheirChecksAndOnlyThisScreenWhileALeadAnOwnerAndAnAdminSeeEveryCheck() throws Exception {
        World w = world();
        ConsoleAccount first = designer(w, "dz1");
        ConsoleAccount second = designer(w, "dz2");
        String mine = check(first, w, "Spring mug", null, Color.RED);
        String theirs = check(second, w, "Autumn mug", null, Color.BLUE);

        assertThat(ids(data(first, "/app-api/design-checks"))).containsExactly(mine);
        assertThat(ids(data(second, "/app-api/design-checks"))).containsExactly(theirs);
        assertThat(data(first, "/app-api/design-checks").path("items").get(0).has("uploader")).as("a designer sees only their own").isFalse();
        for (ConsoleAccount everyone : List.of(w.lead(), w.owner(), w.team().adminAccount())) {
            JsonNode list = data(everyone, "/app-api/design-checks");
            assertThat(ids(list)).as(everyone.getEmail()).contains(mine, theirs);
            assertThat(list.path("items").findValuesAsText("uploader")).contains(first.getEmail(), second.getEmail());
        }
        assertThat(call(first, "/app-api/design-checks/" + theirs).getStatus()).isEqualTo(404);
        assertThat(call(first, "/app-api/design-checks/" + theirs + "/file").getStatus()).isEqualTo(404);
        assertThat(write(first, "/app-api/design-checks/" + theirs + "/check").getStatus()).isEqualTo(404);
        MockHttpServletResponse picture = call(first, "/app-api/design-checks/" + mine + "/file");
        assertThat(picture.getStatus()).isEqualTo(200);
        assertThat(picture.getContentType()).isEqualTo("image/png");
        assertThat(picture.getHeader("Cache-Control")).isEqualTo("no-store");
        // ADR-123: the list shows a small copy, under the rule of the picture itself
        assertThat(call(first, "/app-api/design-checks/" + theirs + "/small").getStatus()).isEqualTo(404);
        for (ConsoleAccount who : List.of(first, w.lead(), first)) {
            MockHttpServletResponse small = call(who, "/app-api/design-checks/" + mine + "/small");
            assertThat(small.getStatus()).as(who.getEmail()).isEqualTo(200);
            assertThat(small.getContentType()).isEqualTo("image/jpeg");
            assertThat(small.getHeader("Cache-Control")).isEqualTo("no-store");
            assertThat(small.getHeader("X-Content-Type-Options")).isEqualTo("nosniff");
            assertThat(small.getContentAsByteArray()).isNotEmpty();
        }
        assertThat(data(w.lead(), "/app-api/design-checks/" + theirs).path("name").asText()).isEqualTo("Autumn mug");

        for (ConsoleAccount other : List.of(w.reviewer(), w.outsider())) {
            assertThat(call(other, "/app-api/design-checks").getStatus()).as(other.getEmail()).isEqualTo(403);
            assertThat(call(other, "/app-api/design-checks/" + mine).getStatus()).as(other.getEmail()).isEqualTo(403);
            assertThat(call(other, "/app-api/design-checks/" + mine + "/small").getStatus()).as(other.getEmail()).isEqualTo(403);
        }
        // ADR-124: the screen is open to a seller, who sees the designs that were given to them and no other
        assertThat(ids(data(w.seller(), "/app-api/design-checks"))).isEmpty();
        for (String part : List.of("", "/file", "/small")) {
            assertThat(call(w.seller(), "/app-api/design-checks/" + mine + part).getStatus()).as(part).isEqualTo(404);
        }
        assertThat(upload(first, w.beta().id(), "Beta mug", null, Color.GREEN).getStatus()).as("not in project Beta").isEqualTo(404);

        World elsewhere = world();
        assertThat(call(elsewhere.owner(), "/app-api/design-checks/" + mine).getStatus()).as("another client").isEqualTo(404);
        assertThat(call(elsewhere.owner(), "/app-api/design-checks/" + mine + "/file").getStatus()).as("another client").isEqualTo(404);
        assertThat(call(elsewhere.owner(), "/app-api/design-checks/" + mine + "/small").getStatus()).as("another client").isEqualTo(404);
        assertThat(ids(data(elsewhere.owner(), "/app-api/design-checks"))).doesNotContain(mine, theirs);

        // a person who only checks designs reaches nothing else, whatever the menu shows
        assertThat(call(first, "/app-api/listings").getStatus()).isEqualTo(403);
        assertThat(call(first, "/app-api/overview").getStatus()).isEqualTo(403);
        assertThat(call(first, "/app/listings").getStatus()).isEqualTo(403);
        assertThat(call(first, "/console/workspace").getStatus()).as("the old console is only a way to /app").isIn(301, 403);
        assertThat(call(first, "/app/design-check").getStatus()).isEqualTo(200);
        JsonNode nav = json.readTree(call(first, "/app-api/nav").getContentAsString(StandardCharsets.UTF_8)).path("nav");
        assertThat(nav.path("screens").path("DESIGN_ONLY").asBoolean()).isTrue();
        assertThat(nav.findValuesAsText("href").stream().filter(href -> href.startsWith("/app/")).distinct().toList()).containsExactly("/app/design-check");
        assertThat(json.readTree(call(w.lead(), "/app-api/nav").getContentAsString(StandardCharsets.UTF_8)).path("nav").findValuesAsText("href"))
                .contains("/app/design-check");
        assertThat(json.readTree(call(w.reviewer(), "/app-api/nav").getContentAsString(StandardCharsets.UTF_8)).path("nav").findValuesAsText("href"))
                .doesNotContain("/app/design-check");
    }

    @Test
    void everyWriteNeedsTheTokenOfTheSession() throws Exception {
        World w = world();
        ConsoleAccount designer = designer(w, "dz3");
        int before = jdbc.queryForObject("SELECT count(*) FROM workspace_design_check WHERE client_id = ?", Integer.class, w.client());
        nextRequest();
        assertThat(mvc.perform(send(w.alpha().id(), "No token", null, Color.RED).with(signedIn(userOf(designer)))).andReturn().getResponse().getStatus())
                .isEqualTo(403);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM workspace_design_check WHERE client_id = ?", Integer.class, w.client())).isEqualTo(before);
        String id = check(designer, w, "With token", null, Color.RED);
        for (String action : List.of("/check", "/read")) {
            nextRequest();
            assertThat(mvc.perform(post("/app-api/design-checks/" + id + action).with(signedIn(userOf(designer)))).andReturn().getResponse().getStatus())
                    .as(action).isEqualTo(403);
        }
        nextRequest();
        assertThat(mvc.perform(post("/app-api/design-checks/" + id + "/attach").contentType(MediaType.APPLICATION_JSON)
                .content("{\"listingId\":\"" + UUID.randomUUID() + "\"}").with(signedIn(userOf(w.lead())))).andReturn().getResponse().getStatus())
                .isEqualTo(403);
    }

    @Test
    void aPictureThatWasNotReadInFullIsNeverOk() throws Exception {
        when(ocr.state()).thenReturn(SidecarState.READY);
        serve("design-check", "quorra vale");
        World w = world();
        ConsoleAccount designer = designer(w, "dz4");
        String id = check(designer, w, "Plain mug", null, Color.ORANGE);
        String page = "/app-api/design-checks/" + id;

        JsonNode unread = data(designer, page);
        assertThat(unread.path("level").asText()).as("not read yet").isEqualTo("WATCH");
        assertThat(unread.path("readFull").asBoolean()).isFalse();
        assertThat(unread.path("notes").size()).as("says why it is not OK").isPositive();
        assertThat(jdbc.queryForList("SELECT f->>'ruleId' FROM workspace_design_check, jsonb_array_elements(findings) f WHERE id = ? AND f->>'field' = 'image_ocr'",
                String.class, UUID.fromString(id))).containsExactly("image_text_unread");
        assertThat(row(id).get("complete")).isEqualTo(false);

        when(ocr.read(any())).thenReturn(new OcrReading(OcrReading.Status.REFUSED, "fake", List.of(), false));
        readUntilDone(id);
        assertThat(row(id).get("ocr_status")).isEqualTo("FAILED");
        assertThat(data(designer, page).path("level").asText()).as("the reading failed").isEqualTo("WATCH");
        assertThat(data(designer, page).path("canReadAgain").asBoolean()).isTrue();

        assertThat(write(designer, page + "/read").getStatus()).isEqualTo(200);
        assertThat(row(id).get("ocr_status")).isNull();
        when(ocr.read(any())).thenReturn(new OcrReading(OcrReading.Status.DONE, "fake",
                List.of(new OcrReading.Line("PLAIN WORDS", 0.98, 0, 0, 100, 10)), true));
        readUntilDone(id);
        assertThat(row(id).get("ocr_status")).isEqualTo("INCOMPLETE");
        assertThat(data(designer, page).path("level").asText()).as("read in part").isEqualTo("WATCH");

        assertThat(write(designer, page + "/read").getStatus()).isEqualTo(200);
        when(ocr.read(any())).thenReturn(ImageTextFixtures.reading("PLAIN WORDS"));
        readUntilDone(id);
        JsonNode read = data(designer, page);
        assertThat(row(id).get("ocr_status")).isEqualTo("DONE");
        assertThat(read.path("readFull").asBoolean()).isTrue();
        assertThat(read.path("lines").get(0).path("text").asText()).isEqualTo("PLAIN WORDS");
        assertThat(read.path("level").asText()).as("read in full, nothing found, a catalog served").isEqualTo("OK");

        // the database refuses an OK that was not complete, whatever the code says
        assertThat(org.assertj.core.api.Assertions.catchThrowable(() -> jdbc.update(
                "UPDATE workspace_design_check SET complete = false, level = 'OK' WHERE id = ?", UUID.fromString(id)))).isNotNull();
    }

    @Test
    void emptyOcrForLightPrintCannotMakeTheDesignComplete() throws Exception {
        serve("light-print", "quorra vale");
        when(ocr.state()).thenReturn(SidecarState.READY);
        when(ocr.read(any())).thenReturn(ImageTextFixtures.reading());
        World w = world();
        ConsoleAccount designer = designer(w, "light-print");
        var request = multipart("/app-api/design-checks")
                .file(new MockMultipartFile("file", "light.png", "image/png", ImageTextFixtures.lightPrint()));
        request.param("project", w.alpha().id().toString()).param("name", "Light print").param("marketplace", "ETSY");
        nextRequest();
        var response = mvc.perform(request.with(signedIn(userOf(designer))).with(csrf().asHeader())).andReturn().getResponse();
        assertThat(response.getStatus()).isEqualTo(200);
        JsonNode answer = json.readTree(response.getContentAsString(StandardCharsets.UTF_8)).path("data");
        assertThat(answer.path("outcome").asText()).isEqualTo("DONE");
        String id = answer.path("id").asText();
        readUntilDone(id);

        assertThat(row(id)).containsEntry("ocr_status", "EMPTY").containsEntry("complete", false).containsEntry("level", "WATCH");
        String page = "/app-api/design-checks/" + id;
        JsonNode empty = data(designer, page);
        assertThat(empty.path("readFull").asBoolean()).isFalse();
        assertThat(empty.path("handoff").path("canConfirm").asBoolean()).isTrue();
        assertThat(empty.path("handoff").path("left").asText()).contains("confirm the text");

        // Rows written before AI-MM02 must also show the correct standing without a migration.
        jdbc.update("UPDATE workspace_design_check SET complete = true, level = 'OK' WHERE id = ?", UUID.fromString(id));
        JsonNode legacy = data(designer, page);
        assertThat(legacy.path("complete").asBoolean()).isFalse();
        assertThat(legacy.path("level").asText()).isEqualTo("WATCH");

        nextRequest();
        var confirmation = mvc.perform(post(page + "/confirm").contentType(MediaType.APPLICATION_JSON)
                .content("{\"text\":\"MOONLIT OTTER\"}").with(signedIn(userOf(designer))).with(csrf().asHeader())).andReturn().getResponse();
        assertThat(confirmation.getStatus()).isEqualTo(200);
        assertThat(json.readTree(confirmation.getContentAsString(StandardCharsets.UTF_8)).at("/data/outcome").asText()).isEqualTo("DONE");
        JsonNode confirmed = data(designer, page);
        assertThat(confirmed.path("handoff").path("left").isNull()).isTrue();
        assertThat(confirmed.path("complete").asBoolean()).isFalse();
        assertThat(confirmed.path("typedText").asText()).isEqualTo("MOONLIT OTTER");
    }

    @Test
    void unsureOcrKeepsHighFindingsWhileRequiringTextReview() throws Exception {
        serve("low-confidence", "quorra vale");
        when(ocr.state()).thenReturn(SidecarState.READY);
        when(ocr.read(any())).thenReturn(new OcrReading(OcrReading.Status.DONE, "fake",
                List.of(new OcrReading.Line("QUORRA VALE", 0.55, 2, 2, 58, 12)), false));
        World w = world();
        ConsoleAccount designer = designer(w, "unsure");
        String id = check(designer, w, "Unsure ink", null, Color.WHITE);
        readUntilDone(id);

        assertThat(row(id)).containsEntry("ocr_status", "DONE").containsEntry("complete", false).containsEntry("level", "FIX");
        JsonNode page = data(designer, "/app-api/design-checks/" + id);
        assertThat(page.path("lines").get(0).path("unsure").asBoolean()).isTrue();
        assertThat(page.path("handoff").path("canConfirm").asBoolean()).isTrue();
        assertThat(page.path("canReadAgain").asBoolean()).isTrue();
    }

    @Test
    void theTypedTextAndThePictureTextGiveTheFindingsOfThePrintedTextOfAListing() throws Exception {
        when(ocr.state()).thenReturn(SidecarState.READY);
        serve("design-same", "quorra vale");
        World w = world();
        watch(w.team(), "Zorvex Quilt");
        String printed = "Zorvex Quilt\nsince forever";
        Listing listing = etsyListing(w, w.seller(), w.alphaShop(), "DC-1", "Blue mug", "Plain.", "gift");
        listingEditor.save(actorOf(w.seller()), listing.id(), listings.find(w.client(), listing.id()).orElseThrow().version(), Map.of(), printed, null, true);
        audit();
        List<Map<String, Object>> expected = jdbc.queryForList("SELECT level, mark, message FROM workspace_listing_finding "
                + "WHERE listing_id = ? AND field = 'design_text' ORDER BY position", listing.id());
        assertThat(expected).isNotEmpty();

        ConsoleAccount designer = designer(w, "dz5");
        String id = check(designer, w, "Quilt mug", printed, Color.MAGENTA);
        List<Map<String, Object>> found = jdbc.queryForList("SELECT f->>'level' AS level, f->>'mark' AS mark, f->>'message' AS message "
                + "FROM workspace_design_check, jsonb_array_elements(findings) WITH ORDINALITY AS t(f, n) WHERE id = ? AND f->>'field' = 'design_text' "
                + "ORDER BY n", UUID.fromString(id));
        assertThat(found).isEqualTo(expected);
        assertThat(row(id).get("level")).isEqualTo("FIX".equals(levelOf(expected)) ? "FIX" : "WATCH");

        // the same words read on the picture go through the path of image_ocr, as on a listing
        when(ocr.read(any())).thenReturn(ImageTextFixtures.reading("ZORVEX QUILT"));
        String pictured = check(designer, w, "Pictured mug", null, Color.CYAN);
        readUntilDone(pictured);
        JsonNode page = data(designer, "/app-api/design-checks/" + pictured);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM workspace_design_check, jsonb_array_elements(findings) f WHERE id = ? AND f->>'field' = 'image_ocr' "
                + "AND f->>'mark' IS NOT NULL", Integer.class, UUID.fromString(pictured))).isEqualTo(1);
        assertThat(page.path("level").asText()).isNotEqualTo("OK");

        // one mark is one thing to do, and its number stands on the line of the picture (ADR-123)
        assertThat(page.path("tasks")).hasSize(1);
        JsonNode task = page.path("tasks").get(0);
        assertThat(task.path("number").asInt()).isEqualTo(1);
        assertThat(task.path("kind").asText()).isEqualTo("WORDS");
        assertThat(task.path("title").asText()).isEqualToIgnoringCase("Zorvex Quilt");
        assertThat(task.path("reasons")).hasSize(1);
        assertThat(task.path("reasons").get(0).path("date").asText()).as("how old the source is").isNotBlank();
        assertThat(page.path("marks")).hasSize(1);
        assertThat(box(page.path("marks").get(0))).containsExactly(1, 0, 0, 100, 10);
        assertThat(page.path("marks").get(0).path("level").asText()).isEqualTo(task.path("level").asText());

        // the typed text holds the same mark and has no place: one thing to do for both
        String both = check(designer, w, "Both mug", printed, Color.GRAY);
        readUntilDone(both);
        JsonNode together = data(designer, "/app-api/design-checks/" + both);
        assertThat(together.path("tasks")).hasSize(1);
        assertThat(together.path("tasks").get(0).path("where").asText()).contains(",");
        assertThat(together.path("marks")).hasSize(1);
        JsonNode row = data(designer, "/app-api/design-checks").path("items").get(0);
        assertThat(row.path("id").asText()).isEqualTo(both);
        assertThat(row.path("why").asText()).containsIgnoringCase("Zorvex Quilt");
        assertThat(row.path("next").asText()).isNotBlank();

        // a mark on fifteen lines has twelve frames, and none of its lines is counted as one without a problem
        List<String> repeated = new ArrayList<>(java.util.Collections.nCopies(15, "ZORVEX QUILT"));
        repeated.add("HELLO THERE");
        when(ocr.read(any())).thenReturn(ImageTextFixtures.reading(repeated.toArray(String[]::new)));
        String often = check(designer, w, "Wrapping paper", null, Color.LIGHT_GRAY);
        readUntilDone(often);
        JsonNode wrapped = data(designer, "/app-api/design-checks/" + often);
        assertThat(wrapped.path("tasks")).hasSize(1);
        assertThat(wrapped.path("marks")).hasSize(12);
        assertThat(wrapped.path("clear").path("label").asText()).isEqualTo("No problem found: lines of text on the picture: 1");
    }

    /** The number of a mark and its box: left, top, right, bottom. */
    private static List<Integer> box(JsonNode mark) {
        return List.of(mark.path("number").asInt(), mark.path("left").asInt(), mark.path("top").asInt(), mark.path("right").asInt(), mark.path("bottom").asInt());
    }

    /** ADR-123: a picture read before the places of its lines were kept has no marks and says why, until it is read again. */
    @Test
    void aDesignReadBeforeItsPlacesWereKeptGetsItsMarksWhenItIsReadAgain() throws Exception {
        when(ocr.state()).thenReturn(SidecarState.READY);
        when(ocr.read(any())).thenReturn(ImageTextFixtures.reading("HELLO THERE", "ZORVEX", "QUILT"));
        serve("design-places", "quorra vale");
        World w = world();
        watch(w.team(), "Zorvex Quilt");
        ConsoleAccount designer = designer(w, "dz8");
        String id = check(designer, w, "Old mug", null, Color.DARK_GRAY);
        readUntilDone(id);
        String base = "/app-api/design-checks/" + id;
        JsonNode placed = data(designer, base);
        assertThat(placed.path("marks")).as("a mark over two lines stands on both").hasSize(2);
        assertThat(box(placed.path("marks").get(0))).containsExactly(1, 0, 20, 100, 30);
        assertThat(box(placed.path("marks").get(1))).containsExactly(1, 0, 40, 100, 50);
        assertThat(placed.path("canReadAgain").asBoolean()).isFalse();
        assertThat(write(designer, base + "/read").getStatus()).isEqualTo(200);
        assertThat(row(id).get("ocr_status")).as("read in full, with its places: nothing to read again").isEqualTo("DONE");
        int notes = placed.path("notes").size();

        jdbc.update("UPDATE workspace_design_check SET ocr_boxes = NULL WHERE id = ?", UUID.fromString(id));
        JsonNode old = data(designer, base);
        assertThat(old.path("tasks")).as("what was found is still there").hasSize(1);
        assertThat(old.path("marks")).isEmpty();
        assertThat(old.path("notes").size()).as("says why there is no number").isEqualTo(notes + 1);
        assertThat(old.path("clear").path("label").asText()).as("nobody can say which line holds the mark").isEqualTo("The text that was read and typed");
        assertThat(old.path("canReadAgain").asBoolean()).isTrue();

        assertThat(write(designer, base + "/read").getStatus()).isEqualTo(200);
        assertThat(row(id).get("ocr_status")).isNull();
        readUntilDone(id);
        assertThat(data(designer, base).path("marks")).hasSize(2);
        assertThat(data(designer, base).path("notes").size()).isEqualTo(notes);
    }

    /** The check of a filing at the USPTO (ADR-113) is off here, as by default: the answers hold nothing of it, and asking finds nothing. */
    @Test
    void withTheUsptoCheckOffNothingIsOfferedAndNothingIsAsked() throws Exception {
        String serial = "9" + String.format("%07d", ThreadLocalRandom.current().nextInt(10_000_000));
        activations.activate(AuditCatalogFixtures.importCatalog(importer, trademarkRulesets, "uspto-off-" + serial,
                AuditCatalogFixtures.registered("Zorvane Lantern", "uspto:" + serial)), CatalogActivations.Reason.MANUAL, null, "test");
        runtime.refreshActivation();
        World w = world();
        Listing listing = etsyListing(w, w.seller(), w.alphaShop(), "DC-OFF", "Zorvane Lantern mug", "Plain.", "gift");
        audit();
        ConsoleAccount designer = designer(w, "dz7");
        String findings = "/app-api/listings/" + listing.id() + "/findings/" + listing.id();
        String design = "/app-api/design-checks/" + check(designer, w, "Lantern mug", "Zorvane Lantern", Color.PINK);

        for (var page : Map.of(findings, w.seller(), design, designer).entrySet()) {
            JsonNode answer = data(page.getValue(), page.getKey());
            assertThat(answer.toString()).as(page.getKey()).contains("Zorvane Lantern");
            assertThat(answer.findValues("uspto")).as(page.getKey()).isEmpty();
            nextRequest();
            assertThat(mvc.perform(post(page.getKey() + "/uspto-check").contentType(MediaType.APPLICATION_JSON).content("{\"serial\":\"" + serial + "\"}")
                    .with(signedIn(userOf(page.getValue()))).with(csrf().asHeader())).andReturn().getResponse().getStatus()).as(page.getKey()).isEqualTo(404);
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM workspace_tsdr_request WHERE serial_number = ?", Integer.class, serial)).isZero();
    }

    /** What was taken down (ADR-119) is off here, as by default: the answers hold nothing of it and nothing can be recorded. */
    @Test
    void withTheTakedownsOffNothingIsSaidAndNothingIsRecorded() throws Exception {
        World w = world();
        String id = check(w.lead(), w, "Plain mug", null, Color.PINK);
        JsonNode page = data(w.lead(), "/app-api/design-checks/" + id);
        assertThat(page.path("takedowns").isNull()).isTrue();
        assertThat(page.path("takenDown").isNull()).isTrue();
        nextRequest();
        assertThat(mvc.perform(post("/app-api/design-checks/" + id + "/takedowns").contentType(MediaType.APPLICATION_JSON)
                .content("{\"reason\":\"OTHER\",\"date\":\"2026-12-01\"}").with(signedIn(userOf(w.lead()))).with(csrf().asHeader())).andReturn().getResponse().getStatus())
                .isEqualTo(404);
    }

    /** The typed evidence of a check (AI-MM01) is off here, as by default: there is no such page, for reading or for explaining. */
    @Test
    void withTheEvidenceOffThereIsNoSuchPage() throws Exception {
        World w = world();
        String evidence = "/app-api/design-checks/" + check(w.lead(), w, "Plain mug", null, Color.PINK) + "/evidence";
        assertThat(call(w.lead(), evidence).getStatus()).isEqualTo(404);
        assertThat(write(w.lead(), evidence).getStatus()).isEqualTo(404);
    }

    private static String levelOf(List<Map<String, Object>> findings) {
        return findings.stream().map(f -> AuditTypes.Level.of(String.valueOf(f.get("level"))).map(AuditTypes.Level::weight).orElse(2)).anyMatch(weight -> weight >= 3)
                ? "FIX" : "WATCH";
    }

    @Test
    void aCheckedDesignIsKeptOnAListingWithWhatWasReadAndTheListingIsAuditedByItself() throws Exception {
        when(ocr.state()).thenReturn(SidecarState.READY);
        when(ocr.read(any())).thenReturn(ImageTextFixtures.reading("HAPPY DAYS"));
        World w = world();
        ConsoleAccount designer = designer(w, "dz6");
        String id = check(designer, w, "Happy mug", null, Color.YELLOW);
        readUntilDone(id);
        Listing listing = etsyListing(w, w.seller(), w.alphaShop(), "DC-2", "Yellow mug", "Plain.", "gift");
        String base = "/app-api/design-checks/" + id;

        assertThat(data(designer, base).path("canAttach").asBoolean()).as("a designer edits no listing").isFalse();
        assertThat(data(designer, base + "/listings?sku=DC-2").path("items").size()).isZero();
        assertThat(data(w.lead(), base).path("canAttach").asBoolean()).isTrue();
        JsonNode candidates = data(w.lead(), base + "/listings?sku=DC-2");
        assertThat(candidates.path("items").findValuesAsText("listingId")).containsExactly(listing.id().toString());

        nextRequest();
        MockHttpServletResponse attached = mvc.perform(post(base + "/attach").contentType(MediaType.APPLICATION_JSON)
                .content("{\"listingId\":\"" + listing.id() + "\"}").with(signedIn(userOf(w.lead()))).with(csrf().asHeader())).andReturn().getResponse();
        assertThat(attached.getStatus()).isEqualTo(200);
        assertThat(json.readTree(attached.getContentAsString(StandardCharsets.UTF_8)).path("data").path("outcome").asText()).isEqualTo("DONE");
        Map<String, Object> asset = jdbc.queryForMap("SELECT kind, ocr_status, ocr_text, ocr_boxes::text AS places, sha256 FROM workspace_listing_asset "
                + "WHERE listing_id = ? AND deleted_at IS NULL", listing.id());
        assertThat(asset.get("places")).as("where the lines stand comes along").isEqualTo("[[0, 0, 100, 10]]");
        assertThat(asset.get("kind")).isEqualTo("DESIGN");
        assertThat(asset.get("ocr_status")).isEqualTo("DONE");
        assertThat(asset.get("ocr_text")).isEqualTo(row(id).get("ocr_text"));
        assertThat(asset.get("sha256")).isEqualTo(jdbc.queryForObject("SELECT sha256 FROM workspace_design_check WHERE id = ?", String.class, UUID.fromString(id)));

        // the listing is audited by itself: its own run reads its own picture
        audit();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM workspace_listing_finding WHERE listing_id = ? AND field = 'image_ocr' AND rule_id LIKE 'image_text_%'",
                Integer.class, listing.id())).as("the copied reading is complete, nothing to warn of").isZero();
        assertThat(stateOf(listing)).isNotEqualTo("NONE");

        // attached twice is the same picture
        nextRequest();
        MockHttpServletResponse again = mvc.perform(post(base + "/attach").contentType(MediaType.APPLICATION_JSON)
                .content("{\"listingId\":\"" + listing.id() + "\"}").with(signedIn(userOf(w.lead()))).with(csrf().asHeader())).andReturn().getResponse();
        assertThat(again.getStatus()).isEqualTo(200);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM workspace_listing_asset WHERE listing_id = ? AND deleted_at IS NULL", Integer.class, listing.id()))
                .isEqualTo(1);
    }
}
