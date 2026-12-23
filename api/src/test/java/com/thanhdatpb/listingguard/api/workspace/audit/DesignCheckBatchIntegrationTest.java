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
import com.thanhdatpb.listingguard.api.workspace.assets.ListingAssets;
import com.thanhdatpb.listingguard.api.workspace.look.PictureLooks;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.ProjectRole;
import com.thanhdatpb.listingguard.api.workspace.takedown.TakenDownDesigns;
import com.thanhdatpb.listingguard.image.look.LookReading;
import com.thanhdatpb.listingguard.image.look.PictureLooker;
import java.awt.Color;
import java.nio.charset.StandardCharsets;
import java.util.List;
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
 * ADR-120 and ADR-123, the list of "Kiểm thiết kế" with every part of the check turned on: the counts of what is to fix, to answer and still being checked, the
 * newest two hundred, and the budgets of a request, also of the pictures of a listing (ADR-119). Every picture is drawn here.
 */
@Import(CountingDataSourceConfig.class)
@TestPropertySource(properties = {"listing-guard.app.nav.enabled=true", "listing-guard.app.web.enabled=true", "listing-guard.console.mode=workspace",
        "listing-guard.workspace.assets.enabled=true", "listing-guard.ai.sidecar.base-url=http://127.0.0.1:9",
        "listing-guard.workspace.image-text.auto-start=false", "listing-guard.workspace.design-check.enabled=true",
        "listing-guard.workspace.design-objects.enabled=true", "listing-guard.workspace.design-objects.auto-start=false",
        "listing-guard.workspace.logo-gallery.enabled=true", "listing-guard.workspace.takedowns.enabled=true",
        "listing-guard.workspace.takedowns.auto-start=false"})
class DesignCheckBatchIntegrationTest extends VariationsBase {

    private static final String FOLDER = ImageTextFixtures.folder();
    private static final String LIST = "/app-api/design-checks";

    @DynamicPropertySource
    static void directory(DynamicPropertyRegistry registry) {
        registry.add("listing-guard.workspace.assets.directory", () -> FOLDER);
    }

    @Autowired
    private ObjectMapper json;
    @Autowired
    private PictureLooks looks;
    @Autowired
    private TakenDownDesigns takenDown;
    @Autowired
    private ListingAssets assets;
    @MockitoBean
    private PictureLooker looker;

    private World w;
    private ConsoleAccount designer;

    @BeforeEach
    void people() {
        w = world();
        designer = console.saveAndFlush(new ConsoleAccount("batch-" + UUID.randomUUID() + "@example.test", w.client(), ConsoleRole.MEMBER));
        projectStore.putMember(w.client(), w.alpha().id(), designer.getId(), ProjectRole.DESIGNER, null);
        LookReading nothing = new LookReading(LookReading.Status.DONE, "fake@1", List.of(new LookReading.Found("guitar", 0.01, 0, 0, 60, 40)));
        when(looker.look(any())).thenReturn(nothing);
        when(looker.lookWithVectors(any())).thenReturn(nothing);
    }

    private MockHttpServletResponse call(ConsoleAccount who, AbstractMockHttpServletRequestBuilder<?> request) throws Exception {
        org.springframework.web.context.request.RequestContextHolder.resetRequestAttributes();
        return mvc.perform(request.param("lang", "vi").with(signedIn(userOf(who))).with(csrf().asHeader())).andReturn().getResponse();
    }

    private JsonNode data(ConsoleAccount who, AbstractMockHttpServletRequestBuilder<?> request) throws Exception {
        MockHttpServletResponse response = call(who, request);
        assertThat(response.getStatus()).isEqualTo(200);
        return json.readTree(response.getContentAsString(StandardCharsets.UTF_8)).path("data");
    }

    private String upload(String name, Color color) throws Exception {
        var request = multipart(LIST).file(new MockMultipartFile("file", "design", "image/png", ImageTextFixtures.picture(color)));
        request.param("project", w.alpha().id().toString()).param("name", name).param("marketplace", "ETSY");
        return data(designer, request).path("id").asText();
    }

    /** As the reading job and the trademark part leave a design with nothing in it. */
    private void readInFull(String id) {
        jdbc.update("UPDATE workspace_design_check SET ocr_status = 'EMPTY', complete = TRUE, level = 'OK', findings = '[]'::jsonb WHERE id = ?", UUID.fromString(id));
    }

    private static int count(JsonNode list, String code) {
        for (JsonNode filter : list.path("filters")) {
            if (filter.path("code").asText().equals(code)) {
                return filter.path("count").asInt();
            }
        }
        throw new AssertionError(code + " is no choice of " + list.path("filters"));
    }

    @Test
    void aDesignIsBeingCheckedUntilEachPartRanAndIsThenCountedWhereItStands() throws Exception {
        String first = upload("Thiết kế 1", Color.RED);
        String second = upload("Thiết kế 2", Color.BLUE);
        JsonNode list = data(designer, get(LIST));
        assertThat(list.path("batchMax").asInt()).isEqualTo(20);
        assertThat(list.path("cut").asBoolean()).isFalse();
        assertThat(list.path("filters").findValuesAsText("code")).containsExactly("FIX", "ANSWER", "CHECKING", "OK", "ALL");
        assertThat(list.path("filters").findValuesAsText("label")).containsExactly("Cần sửa", "Cần trả lời", "Đang kiểm", "Ổn", "Tất cả");
        assertThat(count(list, "ALL")).isEqualTo(2);
        assertThat(count(list, "CHECKING")).isEqualTo(2);
        assertThat(list.path("items").get(0).path("why").asText()).isEqualTo("Máy đang đọc chữ trên ảnh");

        // the text is read, but nobody looked at the picture yet
        readInFull(first);
        readInFull(second);
        list = data(designer, get(LIST));
        assertThat(count(list, "OK")).as("not before the picture was looked at").isZero();
        jdbc.update("UPDATE workspace_design_check SET ocr_status = 'DONE', ocr_text = 'HELLO THERE' WHERE id = ?", UUID.fromString(second));
        assertThat(data(designer, get(LIST + "/" + second)).path("clear").path("label").asText()).as("nothing is without a problem while a part is at work")
                .doesNotContain("dòng chữ");
        assertThat(count(list, "CHECKING")).isEqualTo(2);
        assertThat(list.path("items").get(0).path("why").asText()).isEqualTo("Máy đang tìm đồ vật và nhân vật trong hình");
        assertThat(list.path("pending").asBoolean()).as("the list is asked for again until the job came to it").isTrue();
        for (int i = 0; i < 1000 && looks.lookNext(); i++) {
            // one picture a turn
        }
        list = data(designer, get(LIST));
        assertThat(count(list, "OK")).isEqualTo(2);
        assertThat(count(list, "CHECKING")).isZero();
        assertThat(list.path("pending").asBoolean()).isFalse();
        assertThat(data(designer, get(LIST + "/" + second)).path("clear").path("label").asText()).isEqualTo("Không thấy vấn đề: 1 dòng chữ trên ảnh");
        assertThat(list.path("items").get(0).path("why").asText()).as("says nothing is safe").isEqualTo("Máy không thấy gì phải sửa, nhưng có thể bỏ sót");
        assertThat(list.path("items").get(0).path("next").asText()).isEqualTo("Tự xem ảnh");

        // a design is taken down: the other one is not finished until it was compared
        assertThat(data(w.lead(), post(LIST + "/" + first + "/takedowns").contentType(MediaType.APPLICATION_JSON)
                .content("{\"reason\":\"TRADEMARK\",\"date\":\"2026-12-01\"}")).path("outcome").asText()).isEqualTo("DONE");
        list = data(designer, get(LIST));
        assertThat(count(list, "FIX")).as("the design itself").isEqualTo(1);
        assertThat(count(list, "CHECKING")).isEqualTo(1);
        for (JsonNode item : list.path("items")) {
            boolean itself = item.path("id").asText().equals(first);
            assertThat(item.path("why").asText()).isEqualTo(itself ? "Giống một thiết kế đã bị gỡ" : "Máy đang so với các thiết kế đã bị gỡ");
            assertThat(item.path("next").asText()).isEqualTo(itself ? "Xem chỗ cần sửa" : "Mở");
        }
        for (int i = 0; i < 1000 && takenDown.hashNext(); i++) {
            // one picture a turn
        }
        assertThat(count(data(designer, get(LIST)), "CHECKING")).isZero();
    }

    /** ADR-123: an answer a person owes stands apart from what is to fix, with the number of questions; the page counts the same things. */
    @Test
    void aDesignWithAQuestionIsAskedAboutAndThePageCountsTheSame() throws Exception {
        when(looker.look(any())).thenReturn(new LookReading(LookReading.Status.DONE, "fake@1", List.of(new LookReading.Found("pikachu", 0.5, 10, 5, 50, 35))));
        String id = upload("Thiết kế 1", Color.ORANGE);
        readInFull(id);
        for (int i = 0; i < 1000 && (looks.lookNext() || takenDown.hashNext()); i++) {
            // one picture a turn
        }
        JsonNode list = data(designer, get(LIST));
        assertThat(count(list, "ANSWER")).isEqualTo(1);
        assertThat(list.path("items").get(0).path("level").asText()).isEqualTo("WATCH");
        assertThat(list.path("items").get(0).path("why").asText()).isEqualTo("Có thể là nhân vật Pikachu");
        assertThat(list.path("items").get(0).path("next").asText()).isEqualTo("Trả lời 1 câu");
        JsonNode page = data(designer, get(LIST + "/" + id));
        assertThat(page.path("heading").asText()).isEqualTo("Trả lời 1 câu hỏi");
        assertThat(page.path("tasks").get(0).path("question").asBoolean()).isTrue();
        assertThat(page.path("marks").get(0).path("label").asText()).startsWith("1: ").endsWith("Nên xem");

        assertThat(data(designer, post(LIST + "/" + id + "/objects/pikachu").contentType(MediaType.APPLICATION_JSON).content("{\"answers\":{\"is_character\":true}}"))
                .path("outcome").asText()).isEqualTo("DONE");
        assertThat(count(data(designer, get(LIST)), "FIX")).isEqualTo(1);
        page = data(designer, get(LIST + "/" + id));
        assertThat(page.path("heading").asText()).isEqualTo("Sửa 1 chỗ");
        assertThat(page.path("tasks").get(0).path("reasons").get(0).path("suggestion").asText()).isNotBlank();

        assertThat(data(designer, post(LIST + "/" + id + "/objects/pikachu").contentType(MediaType.APPLICATION_JSON).content("{\"answers\":{\"is_character\":false}}"))
                .path("outcome").asText()).isEqualTo("DONE");
        page = data(designer, get(LIST + "/" + id));
        assertThat(page.path("heading").asText()).isEqualTo("Máy không thấy gì phải sửa");
        assertThat(page.path("tasks")).isEmpty();
        assertThat(page.path("marks")).isEmpty();
        assertThat(page.path("clear").path("label").asText()).isEqualTo("Không thấy vấn đề: 1 hình đã trả lời");
        assertThat(page.path("clear").path("objects").get(0).asText()).isEqualTo("pikachu");
        assertThat(count(data(designer, get(LIST)), "OK")).isEqualTo(1);
    }

    @Test
    void theNewestTwoHundredAreShownAndCountedWithinTheBudgetOfARequest() throws Exception {
        String one = upload("One", Color.RED);
        assertThat(data(w.lead(), post(LIST + "/" + one + "/takedowns").contentType(MediaType.APPLICATION_JSON)
                .content("{\"reason\":\"OTHER\",\"date\":\"2026-12-01\"}")).path("outcome").asText()).isEqualTo("DONE");
        // half of them hold two marks, one of a name longer than the list shows
        String marks = "[{\"pack\":\"trademark\",\"ruleId\":\"exact_mark\",\"level\":\"%s\",\"source\":\"CATALOG\",\"field\":\"design_text\",\"mark\":\"Quorra Vale and the Friends of "
                + "the Teld Brin Society\",\"message\":\"m\"},{\"pack\":\"trademark\",\"ruleId\":\"exact_mark\",\"level\":\"%s\",\"source\":\"CATALOG\",\"field\":\"image_ocr\","
                + "\"mark\":\"Zorvex Quilt\",\"message\":\"m\"}]";
        jdbc.update("INSERT INTO workspace_design_check (id, client_id, project_id, uploaded_by, name, marketplace, storage, object_key, sha256, mime, bytes, width, "
                + "height, ocr_status, findings, level, complete, checked_at, created_at) SELECT gen_random_uuid(), ?, ?, ?, rpad('Tên thiết kế dài ' || n || ' ', 120, 'ế'), "
                + "'ETSY', 'LOCAL', 'none/' || n, encode(sha256(('batch' || n)::bytea), 'hex'), 'image/png', 1, 1, 1, 'DONE', "
                + "CASE WHEN n % 4 = 0 THEN ?::jsonb WHEN n % 4 = 1 THEN ?::jsonb ELSE '[]'::jsonb END, "
                + "CASE WHEN n % 4 = 0 THEN 'FIX' WHEN n % 4 = 1 THEN 'WATCH' ELSE 'OK' END, TRUE, now(), now() - n * interval '1 minute' "
                + "FROM generate_series(1, 204) n", w.client(), w.alpha().id(), designer.getId(), marks.formatted("high", "high"), marks.formatted("medium", "medium"));

        var counted = QueryCounter.count(() -> call(w.lead(), get(LIST)));

        assertThat(counted.result().getStatus()).isEqualTo(200);
        assertThat(counted.count()).as(counted.describe()).isLessThanOrEqualTo(15);
        byte[] body = counted.result().getContentAsByteArray();
        assertThat(body.length).as("bytes of the list").isLessThan(150_000);
        JsonNode list = json.readTree(new String(body, StandardCharsets.UTF_8)).path("data");
        assertThat(list.path("items")).hasSize(200);
        assertThat(list.path("cut").asBoolean()).isTrue();
        assertThat(list.path("newest").asInt()).isEqualTo(200);
        assertThat(count(list, "ALL")).isEqualTo(200);
        assertThat(count(list, "FIX")).isEqualTo(50);
        assertThat(count(list, "FIX") + count(list, "ANSWER") + count(list, "CHECKING") + count(list, "OK")).isEqualTo(200);
        int most = 0;
        String shown = list.path("items").get(1).path("id").asText();
        for (var request : List.of(get(LIST + "/" + one), get(LIST + "/" + shown))) {
            var page = QueryCounter.count(() -> call(w.lead(), request));
            assertThat(page.result().getStatus()).isEqualTo(200);
            assertThat(page.count()).as(page.describe()).isLessThanOrEqualTo(15);
            most = Math.max(most, page.count());
        }
        var sent = QueryCounter.count(() -> {
            var request = multipart(LIST).file(new MockMultipartFile("file", "design", "image/png", ImageTextFixtures.picture(Color.GREEN)));
            request.param("project", w.alpha().id().toString()).param("name", "Thiết kế 1").param("marketplace", "ETSY");
            return call(designer, request);
        });
        assertThat(sent.result().getContentAsString(StandardCharsets.UTF_8)).contains("DONE");
        assertThat(sent.count()).as(sent.describe()).isLessThanOrEqualTo(15);
        System.out.printf("Design checks, every part on: list of 200 %d statements and %d bytes, one check at most %d statements, sending one %d%n",
                counted.count(), body.length, most, sent.count());
    }

    @Test
    void thePicturesOfAListingStayWithinTheBudgetOfARequestToo() throws Exception {
        Listing gone = etsyListing(w, w.owner(), w.alphaShop(), "BT-1", "Plain mug", "A plain mug.", "gift");
        Listing shown = etsyListing(w, w.owner(), w.alphaShop(), "BT-2", "Plain mug", "A plain mug.", "gift");
        String design = upload("Thiết kế 1", Color.BLUE);
        assets.add(actorOf(w.owner()), gone.id(), ListingAssets.Kind.DESIGN, ImageTextFixtures.picture(Color.RED));
        assets.add(actorOf(w.owner()), gone.id(), ListingAssets.Kind.MOCKUP, ImageTextFixtures.picture(Color.GREEN));
        for (Color color : List.of(Color.RED, Color.BLUE, Color.GREEN)) {
            assets.add(actorOf(w.owner()), shown.id(), ListingAssets.Kind.MOCKUP, ImageTextFixtures.picture(color));
        }
        // one picture is of a listing that was taken down, one of a design: the way to each is looked up
        for (String subject : List.of("/app-api/listings/" + gone.id(), LIST + "/" + design)) {
            assertThat(data(w.lead(), post(subject + "/takedowns").contentType(MediaType.APPLICATION_JSON).content("{\"reason\":\"OTHER\",\"date\":\"2026-12-01\"}"))
                    .path("outcome").asText()).isEqualTo("DONE");
        }
        // the model saw a guitar on every picture, and somebody answered about the third one
        when(looker.look(any())).thenReturn(new LookReading(LookReading.Status.DONE, "fake@1", List.of(new LookReading.Found("guitar", 0.6, 0, 0, 60, 40))));
        for (int i = 0; i < 1000 && (looks.lookNext() || takenDown.hashNext()); i++) {
            // one picture a turn
        }
        audit();
        String third = assets.list(actorOf(w.owner()), shown.id()).get(2).id().toString();
        assertThat(data(w.lead(), post("/app-api/listings/" + shown.id() + "/images/" + third + "/objects/guitar").contentType(MediaType.APPLICATION_JSON)
                .content("{\"answers\":{\"logo\":false,\"brand_word\":false,\"distinct_shape\":false}}")).path("outcome").asText()).isEqualTo("DONE");
        assertThat(data(w.lead(), post("/app-api/listings/" + shown.id() + "/takedowns").contentType(MediaType.APPLICATION_JSON)
                .content("{\"reason\":\"OTHER\",\"date\":\"2026-12-02\",\"pictures\":[\"" + third + "\"]}")).path("outcome").asText()).isEqualTo("DONE");

        for (ConsoleAccount who : List.of(w.lead(), w.owner())) {
            var counted = QueryCounter.count(() -> call(who, get("/app-api/listings/" + shown.id() + "/images")));
            JsonNode page = json.readTree(counted.result().getContentAsString(StandardCharsets.UTF_8)).path("data");
            assertThat(page.path("items").get(0).path("takenDown").path("href").asText()).isEqualTo("/listings/" + gone.id());
            assertThat(page.path("items").get(1).path("takenDown").path("href").asText()).isEqualTo("/design-check/" + design);
            assertThat(page.path("items").get(2).path("elsewhere").asText()).isEqualTo("Ảnh này đang có ở 1 listing khác");
            assertThat(page.path("items").get(2).path("objects").path("objects").get(0).path("answeredBy").asText()).isEqualTo(w.lead().getEmail());
            assertThat(page.path("items").get(0).path("marks").get(0).path("number").asInt()).isEqualTo(1);
            assertThat(page.path("items").get(2).path("marks")).as("answered, and nothing is left of it").isEmpty();
            assertThat(page.path("takedowns").path("entries").get(0).path("recorded").asText()).contains(w.lead().getEmail());
            System.out.printf("Pictures of a listing, every part on: %d statements%n", counted.count());
            assertThat(counted.count()).as(counted.describe()).isLessThanOrEqualTo(15);
        }
    }
}
