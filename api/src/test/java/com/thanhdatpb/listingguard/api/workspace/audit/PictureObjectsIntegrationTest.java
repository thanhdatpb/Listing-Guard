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
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.look.PictureLooks;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.ProjectRole;
import com.thanhdatpb.listingguard.image.look.LookReading;
import com.thanhdatpb.listingguard.image.look.PictureLooker;
import com.thanhdatpb.listingguard.image.look.PictureThresholds;
import java.awt.Color;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * ADR-112, the listed objects drawn in a picture, with a fake model: the model alone is "Nên xem" at most, a person's answers decide and are kept with who and
 * when, a picture not looked at is never "Ổn", another company reaches nothing, and nothing of it changes where a listing stands. Every picture is drawn here.
 */
@TestPropertySource(properties = {"listing-guard.app.nav.enabled=true", "listing-guard.app.web.enabled=true", "listing-guard.console.mode=workspace",
        "listing-guard.workspace.assets.enabled=true", "listing-guard.ai.sidecar.base-url=http://127.0.0.1:9",
        "listing-guard.workspace.image-text.auto-start=false", "listing-guard.workspace.design-check.enabled=true",
        "listing-guard.workspace.design-objects.enabled=true", "listing-guard.workspace.design-objects.auto-start=false"})
class PictureObjectsIntegrationTest extends VariationsBase {

    private static final String FOLDER = ImageTextFixtures.folder();

    private static final String NONE_OF_THEM = "{\"answers\":{\"apple_logo\":false,\"camera_cluster\":false,\"notch_island\":false,"
            + "\"ios_screen\":false,\"brand_word\":false}}";

    @DynamicPropertySource
    static void directory(DynamicPropertyRegistry registry) {
        registry.add("listing-guard.workspace.assets.directory", () -> FOLDER);
    }

    @Autowired
    private ObjectMapper json;
    @Autowired
    private PictureLooks looks;
    @MockitoBean
    private PictureLooker looker;

    private static void nextRequest() {
        org.springframework.web.context.request.RequestContextHolder.resetRequestAttributes();
    }

    private ConsoleAccount designer(World w) {
        ConsoleAccount account = console.saveAndFlush(new ConsoleAccount("seen-" + UUID.randomUUID() + "@example.test", w.client(), ConsoleRole.MEMBER));
        projectStore.putMember(w.client(), w.alpha().id(), account.getId(), ProjectRole.DESIGNER, null);
        return account;
    }

    private JsonNode data(ConsoleAccount who, MockHttpServletRequestBuilder request) throws Exception {
        MockHttpServletResponse response = send(who, request);
        assertThat(response.getStatus()).isEqualTo(200);
        return json.readTree(response.getContentAsString(StandardCharsets.UTF_8)).path("data");
    }

    private MockHttpServletResponse send(ConsoleAccount who, MockHttpServletRequestBuilder request) throws Exception {
        nextRequest();
        return mvc.perform(request.with(signedIn(userOf(who))).with(csrf().asHeader())).andReturn().getResponse();
    }

    private static MockHttpServletRequestBuilder answers(String path, String body) {
        return post(path).contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private String check(ConsoleAccount who, World w, Color color) throws Exception {
        nextRequest();
        var request = multipart("/app-api/design-checks").file(new MockMultipartFile("file", "a.png", "image/png", ImageTextFixtures.picture(color)));
        request.param("project", w.alpha().id().toString()).param("name", "Desk mug").param("marketplace", "ETSY");
        MockHttpServletResponse response = mvc.perform(request.with(signedIn(userOf(who))).with(csrf().asHeader())).andReturn().getResponse();
        return json.readTree(response.getContentAsString(StandardCharsets.UTF_8)).path("data").path("id").asText();
    }

    /** Works the job until this picture was looked at: the database is shared, so pictures of other tests may stand in front of it. */
    private void lookUntilDone(String id) {
        String kept = "SELECT count(*) FROM workspace_picture_look WHERE picture_id = ?";
        for (int i = 0; i < 500 && jdbc.queryForObject(kept, Integer.class, UUID.fromString(id)) == 0; i++) {
            if (!looks.lookNext()) {
                break;
            }
        }
        assertThat(jdbc.queryForObject(kept, Integer.class, UUID.fromString(id))).as("the job looked at the picture").isEqualTo(1);
    }

    private static LookReading phone() {
        return new LookReading(LookReading.Status.DONE, "fake@1", List.of(new LookReading.Found("smartphone", 0.6, 1, 1, 30, 30),
                new LookReading.Found("guitar", 0.01, 0, 0, 60, 40)));
    }

    @Test
    void theModelAloneSaysItMayBeThereAndTheAnswersOfAPersonDecide() throws Exception {
        when(looker.look(any())).thenReturn(phone());
        World w = world();
        ConsoleAccount designer = designer(w);
        String id = check(designer, w, Color.RED);
        String page = "/app-api/design-checks/" + id;

        JsonNode waiting = data(designer, get(page)).path("objects");
        assertThat(waiting.path("status").asText()).isEqualTo("NOT_CHECKED");
        assertThat(waiting.path("level").asText()).as("not looked at is never OK").isEqualTo("WATCH");

        lookUntilDone(id);
        JsonNode seen = data(designer, get(page)).path("objects");
        assertThat(seen.path("objects")).hasSize(1);
        JsonNode phone = seen.path("objects").get(0);
        assertThat(phone.path("code").asText()).isEqualTo("smartphone");
        assertThat(phone.path("level").asText()).isEqualTo("WATCH");
        assertThat(phone.path("answered").asBoolean()).isFalse();
        // ADR-123: the question is a thing to do, and its number stands where the model saw it
        JsonNode asked = data(designer, get(page));
        JsonNode task = asked.path("tasks").get(0);
        assertThat(List.of(task.path("kind").asText(), task.path("object").asText(), task.path("level").asText())).containsExactly("OBJECT", "smartphone", "WATCH");
        assertThat(task.path("question").asBoolean()).isTrue();
        assertThat(asked.path("marks")).hasSize(1);
        JsonNode mark = asked.path("marks").get(0);
        assertThat(List.of(mark.path("number").asInt(), mark.path("left").asInt(), mark.path("top").asInt(), mark.path("right").asInt(), mark.path("bottom").asInt()))
                .containsExactly(task.path("number").asInt(), 1, 1, 30, 30);

        assertThat(data(designer, answers(page + "/objects/smartphone", "{\"answers\":{\"apple_logo\":true}}")).path("outcome").asText())
                .isEqualTo("REJECTED");
        assertThat(data(designer, answers(page + "/objects/guitar", NONE_OF_THEM)).path("outcome").asText()).as("below its threshold").isEqualTo("REJECTED");

        assertThat(data(designer, answers(page + "/objects/smartphone", NONE_OF_THEM.replace("\"apple_logo\":false", "\"apple_logo\":true")))
                .path("outcome").asText()).isEqualTo("DONE");
        JsonNode marked = data(designer, get(page));
        assertThat(marked.path("level").asText()).isEqualTo("FIX");
        assertThat(marked.path("objects").path("objects").get(0).path("answeredBy").asText()).isEqualTo(designer.getEmail());
        assertThat(marked.path("objects").path("objects").get(0).path("answeredAt").asText()).isNotBlank();

        assertThat(data(w.lead(), answers(page + "/objects/smartphone", NONE_OF_THEM)).path("outcome").asText()).isEqualTo("DONE");
        assertThat(data(designer, get(page)).path("objects").path("level").asText()).as("the latest answers count").isEqualTo("OK");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM workspace_picture_answer WHERE picture_id = ?", Integer.class, UUID.fromString(id)))
                .as("answers are appended").isEqualTo(2);

        World elsewhere = world();
        assertThat(send(elsewhere.owner(), answers(page + "/objects/smartphone", NONE_OF_THEM)).getStatus()).as("another client").isEqualTo(404);
        assertThat(send(w.seller(), answers(page + "/objects/smartphone", NONE_OF_THEM)).getStatus()).as("a design that was not given to them (ADR-124)").isEqualTo(404);
        nextRequest();
        assertThat(mvc.perform(answers(page + "/objects/smartphone", NONE_OF_THEM).with(signedIn(userOf(designer)))).andReturn().getResponse().getStatus())
                .as("no token").isEqualTo(403);
    }

    /** ADR-117: at most the three best characters are asked about, one question each. */
    @Test
    void aCharacterIsAskedAboutWithOneQuestion() throws Exception {
        when(looker.look(any())).thenReturn(new LookReading(LookReading.Status.DONE, "fake@1", List.of(new LookReading.Found("yoda", 0.3, 0, 0, 9, 9),
                new LookReading.Found("pikachu", 0.5, 0, 0, 9, 9), new LookReading.Found("tigger", 0.2, 0, 0, 9, 9),
                new LookReading.Found("naruto", 0.4, 0, 0, 9, 9))));
        World w = world();
        ConsoleAccount designer = designer(w);
        String id = check(designer, w, Color.ORANGE);
        String page = "/app-api/design-checks/" + id;
        lookUntilDone(id);

        JsonNode seen = data(designer, get(page)).path("objects");
        assertThat(seen.path("objects").findValuesAsText("code")).containsSubsequence("pikachu", "naruto", "yoda").doesNotContain("tigger");
        assertThat(seen.path("objects")).hasSize(3);
        assertThat(seen.path("level").asText()).isEqualTo("WATCH");
        JsonNode pikachu = seen.path("objects").get(0);
        assertThat(pikachu.path("headline").asText()).contains("Pikachu").doesNotContain("a Pikachu");
        assertThat(pikachu.path("questions")).hasSize(1);

        assertThat(data(designer, answers(page + "/objects/tigger", "{\"answers\":{\"is_character\":true}}")).path("outcome").asText()).isEqualTo("REJECTED");
        for (String code : List.of("pikachu", "naruto", "yoda")) {
            assertThat(data(designer, answers(page + "/objects/" + code, "{\"answers\":{\"is_character\":false}}")).path("outcome").asText()).isEqualTo("DONE");
        }
        assertThat(data(designer, get(page)).path("objects").path("level").asText()).isEqualTo("OK");
        assertThat(data(designer, answers(page + "/objects/yoda", "{\"answers\":{\"is_character\":true}}")).path("outcome").asText()).isEqualTo("DONE");
        assertThat(data(designer, get(page)).path("level").asText()).isEqualTo("FIX");
    }

    /** ADR-117: an answer given under an earlier list counts while its questions are the same; the picture itself is looked at again for the new list. */
    @Test
    void anAnswerSurvivesANewListAndAnotherThreshold() throws Exception {
        when(looker.look(any())).thenReturn(phone());
        World w = world();
        ConsoleAccount designer = designer(w);
        String id = check(designer, w, Color.PINK);
        String page = "/app-api/design-checks/" + id;
        lookUntilDone(id);
        assertThat(data(designer, answers(page + "/objects/smartphone", NONE_OF_THEM)).path("outcome").asText()).isEqualTo("DONE");

        // as if it had been looked at and answered while the first list was served
        jdbc.update("UPDATE workspace_picture_answer SET list_version = 'design-objects-2026-12' WHERE picture_id = ?", UUID.fromString(id));
        jdbc.update("UPDATE workspace_picture_look SET list_version = 'design-objects-2026-12' WHERE picture_id = ?", UUID.fromString(id));
        assertThat(data(designer, get(page)).path("objects").path("status").asText()).as("not looked at with this list yet").isEqualTo("NOT_CHECKED");
        while (looks.lookNext()) {
            // works everything that waits
        }
        JsonNode after = data(designer, get(page)).path("objects");
        assertThat(after.path("level").asText()).isEqualTo("OK");
        assertThat(after.path("objects").get(0).path("answered").asBoolean()).isTrue();

        // a threshold is compared with the kept scores: another one shows other objects without another look
        PictureLooks.Look look = looks.looks(w.client(), List.of(UUID.fromString(id))).get(UUID.fromString(id));
        assertThat(looks.objects().detected(look.found(), new PictureThresholds(Map.of(), 0.7, true))).isEmpty();
        assertThat(looks.objects().detected(look.found(), new PictureThresholds(Map.of("guitar", 0.005), 0.1, true))).hasSize(2);

        // a list this application never published asked other questions
        jdbc.update("UPDATE workspace_picture_answer SET list_version = 'design-objects-1999-01' WHERE picture_id = ?", UUID.fromString(id));
        assertThat(data(designer, get(page)).path("objects").path("level").asText()).isEqualTo("WATCH");
    }

    @Test
    void aPictureThatCouldNotBeLookedAtSaysSoAndCanBeTriedAgain() throws Exception {
        when(looker.look(any())).thenReturn(LookReading.without(LookReading.Status.REFUSED));
        World w = world();
        ConsoleAccount designer = designer(w);
        String id = check(designer, w, Color.BLUE);
        String page = "/app-api/design-checks/" + id;
        lookUntilDone(id);

        JsonNode failed = data(designer, get(page)).path("objects");
        assertThat(failed.path("status").asText()).isEqualTo("FAILED");
        assertThat(failed.path("level").asText()).isEqualTo("WATCH");
        assertThat(failed.path("canLookAgain").asBoolean()).isTrue();

        assertThat(data(designer, post(page + "/look")).path("outcome").asText()).isEqualTo("DONE");
        when(looker.look(any())).thenReturn(new LookReading(LookReading.Status.DONE, "fake@1",
                List.of(new LookReading.Found("guitar", 0.01, 0, 0, 60, 40))));
        lookUntilDone(id);
        JsonNode clean = data(designer, get(page)).path("objects");
        assertThat(clean.path("level").asText()).isEqualTo("OK");
        assertThat(clean.path("objects")).isEmpty();
        assertThat(data(designer, post(page + "/look")).path("outcome").asText()).as("nothing to try again").isEqualTo("REJECTED");
    }

    @Test
    void aPictureOfAListingIsAskedAboutTooAndWhereTheListingStandsDoesNotChange() throws Exception {
        when(looker.look(any())).thenReturn(phone());
        World w = world();
        ConsoleAccount designer = designer(w);
        String id = check(designer, w, Color.GREEN);
        Listing listing = etsyListing(w, w.seller(), w.alphaShop(), "SEEN-1", "Green mug", "Plain.", "gift");
        assertThat(data(w.lead(), answers("/app-api/design-checks/" + id + "/attach", "{\"listingId\":\"" + listing.id() + "\"}")).path("outcome").asText())
                .isEqualTo("DONE");
        UUID asset = jdbc.queryForObject("SELECT id FROM workspace_listing_asset WHERE listing_id = ?", UUID.class, listing.id());
        audit();
        String before = String.valueOf(stateOf(listing));
        String images = "/app-api/listings/" + listing.id() + "/images";

        lookUntilDone(asset.toString());
        JsonNode picture = data(w.lead(), get(images)).path("items").get(0).path("objects");
        assertThat(picture.path("objects").get(0).path("code").asText()).isEqualTo("smartphone");
        assertThat(picture.path("objects").get(0).path("number").asInt()).isEqualTo(1);
        JsonNode marks = data(w.lead(), get(images)).path("items").get(0).path("marks");
        assertThat(marks).hasSize(1);
        assertThat(marks.get(0).path("right").asInt()).isEqualTo(30);
        assertThat(data(w.lead(), answers(images + "/" + asset + "/objects/smartphone", NONE_OF_THEM.replace("\"brand_word\":false", "\"brand_word\":true")))
                .path("outcome").asText()).isEqualTo("DONE");
        assertThat(data(w.lead(), get(images)).path("items").get(0).path("objects").path("level").asText()).isEqualTo("FIX");
        assertThat(send(w.lead(), answers(images + "/" + UUID.randomUUID() + "/objects/smartphone", NONE_OF_THEM)).getStatus()).isEqualTo(404);
        assertThat(send(world().owner(), answers(images + "/" + asset + "/objects/smartphone", NONE_OF_THEM)).getStatus()).as("another client")
                .isEqualTo(404);

        audit();
        assertThat(String.valueOf(stateOf(listing))).as("it blocks nothing").isEqualTo(before);

        // other bytes under the same row: what was answered about the old picture no longer counts
        jdbc.update("UPDATE workspace_picture_look SET sha256 = ? WHERE picture_id = ?", "0".repeat(64), asset);
        assertThat(data(w.lead(), get(images)).path("items").get(0).path("objects").path("level").asText()).isEqualTo("WATCH");
    }
}
