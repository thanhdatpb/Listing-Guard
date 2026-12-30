package com.thanhdatpb.listingguard.api.workspace.audit;

import static com.thanhdatpb.listingguard.api.console.ConsoleTestSupport.signedIn;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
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
import com.thanhdatpb.listingguard.api.listingreview.ContextAdvisory;
import com.thanhdatpb.listingguard.api.listingreview.ContextIntelligence;
import com.thanhdatpb.listingguard.api.perf.CountingDataSourceConfig;
import com.thanhdatpb.listingguard.api.perf.QueryCounter;
import com.thanhdatpb.listingguard.api.workspace.assets.AssetStore;
import com.thanhdatpb.listingguard.api.workspace.assets.ImageTextReader;
import com.thanhdatpb.listingguard.api.workspace.look.PictureLooks;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.ProjectRole;
import com.thanhdatpb.listingguard.image.look.LookReading;
import com.thanhdatpb.listingguard.image.look.PictureLooker;
import com.thanhdatpb.listingguard.image.ocr.OcrReader;
import com.thanhdatpb.listingguard.image.sidecar.SidecarState;
import java.awt.Color;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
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
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;

/**
 * AI-MM01, the evidence of a checked design: who may read it, what is told apart by its source, and that an older picture, a changed catalog or a check made
 * again during an explanation is never taken as current. Every picture is drawn here and every mark is made up.
 */
@Import(CountingDataSourceConfig.class)
@TestPropertySource(properties = {"listing-guard.app.nav.enabled=true", "listing-guard.app.web.enabled=true", "listing-guard.console.mode=workspace",
        "listing-guard.workspace.assets.enabled=true", "listing-guard.ai.sidecar.base-url=http://127.0.0.1:9",
        "listing-guard.workspace.image-text.auto-start=false", "listing-guard.workspace.design-check.enabled=true",
        "listing-guard.workspace.design-check.evidence.enabled=true", "listing-guard.workspace.design-objects.enabled=true",
        "listing-guard.workspace.design-objects.auto-start=false"})
class DesignEvidenceIntegrationTest extends VariationsBase {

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
    private PictureLooks looks;
    @Autowired
    private AssetStore assets;
    @MockitoBean
    private OcrReader ocr;
    @MockitoBean
    private PictureLooker looker;
    @MockitoSpyBean
    private ContextIntelligence intelligence;

    private static void nextRequest() {
        org.springframework.web.context.request.RequestContextHolder.resetRequestAttributes();
    }

    private ConsoleAccount designer(World w) {
        ConsoleAccount account = console.saveAndFlush(new ConsoleAccount("ev-" + UUID.randomUUID() + "@example.test", w.client(), ConsoleRole.MEMBER));
        projectStore.putMember(w.client(), w.alpha().id(), account.getId(), ProjectRole.DESIGNER, null);
        return account;
    }

    private MockHttpServletResponse send(ConsoleAccount who, AbstractMockHttpServletRequestBuilder<?> request) throws Exception {
        nextRequest();
        return mvc.perform(request.with(signedIn(userOf(who))).with(csrf().asHeader())).andReturn().getResponse();
    }

    private JsonNode data(MockHttpServletResponse response) throws Exception {
        assertThat(response.getStatus()).isEqualTo(200);
        return json.readTree(response.getContentAsString(StandardCharsets.UTF_8)).path("data");
    }

    private static String evidenceOf(String id) {
        return "/app-api/design-checks/" + id + "/evidence";
    }

    private JsonNode evidence(ConsoleAccount who, String id) throws Exception {
        return data(send(who, get(evidenceOf(id))));
    }

    private JsonNode explain(ConsoleAccount who, String id) throws Exception {
        return data(send(who, post(evidenceOf(id))));
    }

    private String upload(ConsoleAccount who, World w, String path, String text, Color color) throws Exception {
        var request = multipart(path).file(new MockMultipartFile("file", "a.png", "image/png", ImageTextFixtures.picture(color)));
        request.param("project", w.alpha().id().toString()).param("name", "Evidence mug").param("marketplace", "ETSY");
        if (text != null) {
            request.param("text", text);
        }
        JsonNode answer = data(send(who, request));
        assertThat(answer.path("outcome").asText()).as(answer.toString()).isEqualTo("DONE");
        return answer.path("id").asText();
    }

    private String check(ConsoleAccount who, World w, String text, Color color) throws Exception {
        return upload(who, w, "/app-api/design-checks", text, color);
    }

    /** Works the reading job until this check was read: the database is shared, so pictures of other tests may stand in front of it. */
    private void readUntilDone(String id) {
        String kept = "SELECT ocr_status FROM workspace_design_check WHERE id = ?";
        for (int i = 0; i < 500 && jdbc.queryForObject(kept, String.class, UUID.fromString(id)) == null; i++) {
            if (!reader.readNext()) {
                break;
            }
        }
        assertThat(jdbc.queryForObject(kept, String.class, UUID.fromString(id))).as("the reading job read the design").isNotNull();
    }

    private void lookUntilDone(String id) {
        String kept = "SELECT count(*) FROM workspace_picture_look WHERE picture_id = ?";
        for (int i = 0; i < 500 && jdbc.queryForObject(kept, Integer.class, UUID.fromString(id)) == 0; i++) {
            if (!looks.lookNext()) {
                break;
            }
        }
        assertThat(jdbc.queryForObject(kept, Integer.class, UUID.fromString(id))).as("the job looked at the picture").isEqualTo(1);
    }

    private static List<String> codes(JsonNode evidence) {
        List<String> codes = new ArrayList<>();
        evidence.path("gaps").forEach(gap -> {
            assertThat(gap.path("message").asText()).as(gap.toString()).isNotBlank().doesNotContain("app.designevidence");
            codes.add(gap.path("code").asText());
        });
        return codes;
    }

    /** Stands in for the model side: resolves the facts from the real catalog, as the service does, then answers. */
    private List<ContextIntelligence.Input> explaining(Runnable meanwhile) {
        List<ContextIntelligence.Input> inputs = new ArrayList<>();
        doAnswer(invocation -> {
            Supplier<ContextIntelligence.Input> facts = invocation.getArgument(2);
            ContextIntelligence.Input input = facts.get();
            inputs.add(input);
            meanwhile.run();
            return new ContextAdvisory(ContextAdvisory.Status.AVAILABLE, "listing-context-1", input.catalogVersion(), input.rulesetVersion(), List.of(), List.of(),
                    null);
        }).when(intelligence).adviseDesign(any(), any(), any());
        return inputs;
    }

    @Test
    void theEvidenceFollowsWhoMaySeeTheCheck() throws Exception {
        World w = world();
        ConsoleAccount designer = designer(w);
        String id = check(designer, w, null, Color.RED);

        for (ConsoleAccount sees : List.of(designer, w.lead(), w.owner())) {
            assertThat(send(sees, get(evidenceOf(id))).getStatus()).as(sees.getEmail()).isEqualTo(200);
        }
        assertThat(send(designer(w), get(evidenceOf(id))).getStatus()).as("another designer").isEqualTo(404);
        assertThat(send(designer(w), post(evidenceOf(id))).getStatus()).as("another designer").isEqualTo(404);
        assertThat(send(w.seller(), get(evidenceOf(id))).getStatus()).as("a seller it was not given to").isEqualTo(404);
        assertThat(send(w.reviewer(), get(evidenceOf(id))).getStatus()).isEqualTo(403);
        projectStore.putMember(w.client(), w.beta().id(), w.outsider().getId(), ProjectRole.DESIGNER, null);
        assertThat(send(w.outsider(), get(evidenceOf(id))).getStatus()).as("designer in another project").isEqualTo(404);
        assertThat(send(w.outsider(), post(evidenceOf(id))).getStatus()).as("designer in another project").isEqualTo(404);
        assertThat(send(designer, get(evidenceOf(UUID.randomUUID().toString()))).getStatus()).isEqualTo(404);
        World elsewhere = world();
        assertThat(send(elsewhere.owner(), get(evidenceOf(id))).getStatus()).as("another client").isEqualTo(404);
        assertThat(send(elsewhere.owner(), post(evidenceOf(id))).getStatus()).as("another client").isEqualTo(404);
        nextRequest();
        assertThat(mvc.perform(post(evidenceOf(id)).with(signedIn(userOf(designer)))).andReturn().getResponse().getStatus()).as("no token").isEqualTo(403);
        verify(intelligence, never()).adviseDesign(any(), any(), any());

        projectStore.removeMember(w.client(), w.alpha().id(), designer.getId());
        assertThat(send(designer, get(evidenceOf(id))).getStatus()).as("membership revoked").isIn(403, 404);
        assertThat(send(designer, post(evidenceOf(id))).getStatus()).as("membership revoked").isIn(403, 404);
    }

    @Test
    void whatIsKnownOfAPictureIsToldApartByItsSource() throws Exception {
        when(ocr.state()).thenReturn(SidecarState.READY);
        serve("design-evidence", "quorra vale");
        World w = world();
        watch(w.team(), "Zorvex Quilt");
        ConsoleAccount designer = designer(w);
        String id = check(designer, w, "Quorra Vale", Color.MAGENTA);

        JsonNode unread = evidence(designer, id);
        assertThat(unread.path("schema").asText()).isEqualTo("design-evidence-1");
        assertThat(codes(unread)).containsExactly("TEXT_NOT_READ", "VISUAL_NOT_CHECKED");
        assertThat(unread.path("state").asText()).isEqualTo("PARTIAL");
        assertThat(unread.path("reading").path("status").asText()).isEqualTo("NOT_READ");
        assertThat(unread.path("visual").path("status").asText()).isEqualTo("NOT_LOOKED");

        when(ocr.read(any())).thenReturn(ImageTextFixtures.reading("ZORVEX QUILT", "zorvex quilt"));
        readUntilDone(id);
        when(looker.look(any())).thenReturn(new LookReading(LookReading.Status.DONE, "fake@1",
                List.of(new LookReading.Found("smartphone", 0.6, 1, 1, 30, 30))));
        lookUntilDone(id);
        String kept = "SELECT level || ' ' || complete || ' ' || checked_at FROM workspace_design_check WHERE id = ?";
        String before = jdbc.queryForObject(kept, String.class, UUID.fromString(id));

        var counted = QueryCounter.count(() -> send(designer, get(evidenceOf(id))));
        assertThat(counted.statements()).as(counted.describe()).hasSizeLessThanOrEqualTo(15);
        JsonNode read = data(counted.result());
        assertThat(read.path("designId").asText()).isEqualTo(id);
        assertThat(read.path("revision").asInt()).isEqualTo(1);
        assertThat(read.path("current").asBoolean()).isTrue();
        assertThat(read.path("asset").path("sha256").asText())
                .isEqualTo(jdbc.queryForObject("SELECT sha256 FROM workspace_design_check WHERE id = ?", String.class, UUID.fromString(id)));
        assertThat(read.path("typedText").asText()).isEqualTo("Quorra Vale");
        assertThat(read.path("reading").path("kind").asText()).isEqualTo("OCR_OBSERVATION");
        assertThat(read.path("reading").path("lines")).hasSize(1);
        assertThat(read.path("reading").path("lines").get(0).path("times").asInt()).isEqualTo(2);
        assertThat(read.path("reading").path("lines").get(0).path("regions")).hasSize(2);
        assertThat(read.path("findings").findValuesAsText("kind")).containsOnly("TRADEMARK_FINDING");
        assertThat(read.path("findings").findValuesAsText("mark")).anyMatch("Zorvex Quilt"::equalsIgnoreCase);
        assertThat(read.path("comparison").path("catalogVersion").asText()).isNotBlank();
        assertThat(read.path("visual").path("status").asText()).isEqualTo("DONE");
        assertThat(read.path("visual").path("model").asText()).isEqualTo("fake@1");
        JsonNode signal = read.path("visual").path("signals").get(0);
        assertThat(List.of(signal.path("kind").asText(), signal.path("type").asText(), signal.path("code").asText()))
                .containsExactly("VISUAL_SIMILARITY", "OBJECT", "smartphone");
        assertThat(codes(read)).containsExactly("TEXT_DIFFERS", "LOGOS_NOT_COMPARED");
        assertThat(read.path("hypotheses").isNull()).as("a read asks no model").isTrue();
        assertThat(read.path("caveat").asText()).isNotBlank();
        verify(intelligence, never()).adviseDesign(any(), any(), any());

        // no tenant is listed for the model by default
        JsonNode explained = explain(designer, id);
        assertThat(explained.path("hypotheses").path("kind").asText()).isEqualTo("MODEL_HYPOTHESIS");
        assertThat(explained.path("hypotheses").path("advisory").path("status").asText()).isEqualTo("DISABLED");
        assertThat(jdbc.queryForObject(kept, String.class, UUID.fromString(id))).as("evidence changes no check").isEqualTo(before);

        jdbc.update("UPDATE workspace_picture_look SET sha256 = repeat('0', 64) WHERE picture_id = ?", UUID.fromString(id));
        JsonNode stale = evidence(designer, id);
        assertThat(stale.path("visual").path("status").asText()).as("a look at another picture").isEqualTo("STALE");
        assertThat(stale.path("visual").path("signals")).isEmpty();
        assertThat(codes(stale)).contains("VISUAL_NOT_CHECKED");
    }

    @Test
    void emptyReadingWithNoVisualFindingsStillNeedsAnAuthorizedConfirmation() throws Exception {
        when(ocr.state()).thenReturn(SidecarState.READY);
        when(ocr.read(any())).thenReturn(ImageTextFixtures.reading());
        when(looker.look(any())).thenReturn(new LookReading(LookReading.Status.DONE, "fake@1", List.of()));
        serve("design-no-text", "quorra vale");
        World w = world();
        ConsoleAccount designer = designer(w);
        String id = check(designer, w, null, Color.GREEN);
        String page = "/app-api/design-checks/" + id;
        readUntilDone(id);
        lookUntilDone(id);

        JsonNode before = evidence(designer, id);
        assertThat(before.at("/reading/status").asText()).isEqualTo("EMPTY");
        assertThat(before.at("/reading/humanReview").asText()).isEqualTo("UNCONFIRMED");
        assertThat(before.at("/visual/status").asText()).isEqualTo("DONE");
        assertThat(before.at("/visual/signals")).isEmpty();
        assertThat(before.path("findings")).isEmpty();
        assertThat(before.path("state").asText()).isEqualTo("PARTIAL");
        assertThat(codes(before)).contains("NO_TEXT_FOUND");

        var give = send(designer, post(page + "/give").contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(java.util.Map.of("sellerId", w.seller().getId()))));
        assertThat(data(give).path("notice").asText()).contains("confirm the text");
        assertThat(send(designer(w), post(page + "/confirm").contentType(MediaType.APPLICATION_JSON)
                .content("{\"text\":\"\"}")).getStatus()).isEqualTo(404);
        assertThat(data(send(designer, post(page + "/confirm").contentType(MediaType.APPLICATION_JSON)
                .content("{\"text\":\"\"}"))).path("outcome").asText()).isEqualTo("DONE");

        JsonNode confirmed = evidence(designer, id);
        assertThat(confirmed.at("/reading/status").asText()).isEqualTo("EMPTY");
        assertThat(confirmed.at("/reading/humanReview").asText()).isEqualTo("CONFIRMED_NO_TEXT");
        assertThat(confirmed.path("state").asText()).isEqualTo("PARTIAL");
        assertThat(confirmed.path("findings")).isEmpty();

        String next = upload(designer, w, page + "/versions", "Moonlit otter", Color.BLUE);
        readUntilDone(next);
        JsonNode other = evidence(designer, next);
        assertThat(other.at("/asset/sha256").asText()).isNotEqualTo(before.at("/asset/sha256").asText());
        assertThat(other.at("/reading/humanReview").asText()).isEqualTo("UNCONFIRMED");
        assertThat(other.at("/reading/status").asText()).isEqualTo("EMPTY");
        assertThat(other.path("typedText").asText()).isEqualTo("Moonlit otter");
        assertThat(other.path("state").asText()).isEqualTo("PARTIAL");
        assertThat(evidence(designer, id).path("current").asBoolean()).isFalse();
    }

    @Test
    void aReplacedStorageObjectCannotSupplyOcrOrVisualEvidenceForTheOldAsset() throws Exception {
        when(ocr.state()).thenReturn(SidecarState.READY);
        when(ocr.read(any())).thenReturn(ImageTextFixtures.reading("OTHER PICTURE"));
        when(looker.look(any())).thenReturn(new LookReading(LookReading.Status.DONE, "fake@1", List.of()));
        World w = world();
        ConsoleAccount designer = designer(w);
        String id = check(designer, w, null, Color.GREEN);
        assets.put(new AssetStore.Key(w.client(), w.alpha().id(), UUID.fromString(id)), ImageTextFixtures.picture(Color.BLACK));

        readUntilDone(id);
        lookUntilDone(id);
        JsonNode read = evidence(designer, id);
        assertThat(read.at("/reading/status").asText()).isEqualTo("FAILED");
        assertThat(read.at("/reading/lines")).isEmpty();
        assertThat(read.at("/visual/status").asText()).isEqualTo("FAILED");
        assertThat(read.at("/visual/signals")).isEmpty();
        assertThat(read.path("state").asText()).isEqualTo("UNAVAILABLE");
        assertThat(send(designer, get("/app-api/design-checks/" + id + "/file")).getStatus()).isEqualTo(404);
    }

    @Test
    void anOlderPictureAndAChangedCatalogAreNotCurrent() throws Exception {
        World w = world();
        ConsoleAccount designer = designer(w);
        String first = check(designer, w, "Hello there", Color.BLUE);
        String second = upload(designer, w, "/app-api/design-checks/" + first + "/versions", "Hello again", Color.GREEN);
        explaining(() -> { });

        JsonNode old = explain(designer, first);
        assertThat(old.path("newest").asBoolean()).isFalse();
        assertThat(old.path("current").asBoolean()).isFalse();
        assertThat(codes(old)).contains("SUPERSEDED");
        assertThat(old.path("hypotheses").isNull()).as("nothing is explained of an older picture").isTrue();
        verify(intelligence, never()).adviseDesign(any(), any(), any());

        JsonNode now = evidence(designer, second);
        assertThat(now.path("designId").asText()).isEqualTo(first);
        assertThat(now.path("revision").asInt()).isEqualTo(2);
        assertThat(now.path("current").asBoolean()).isTrue();

        jdbc.update("UPDATE workspace_design_check SET catalog_version = 'older' WHERE id = ?", UUID.fromString(second));
        JsonNode outdated = evidence(designer, second);
        assertThat(outdated.path("current").asBoolean()).isFalse();
        assertThat(codes(outdated)).contains("CHECK_OUTDATED");

        jdbc.update("UPDATE workspace_design_check SET catalog_version = ?, ruleset_version = 'older' WHERE id = ?",
                now.at("/comparison/catalogVersion").asText(), UUID.fromString(second));
        assertThat(codes(evidence(designer, second))).contains("CHECK_OUTDATED");

        jdbc.update("UPDATE workspace_design_check SET catalog_version = NULL, ruleset_version = NULL WHERE id = ?", UUID.fromString(second));
        JsonNode unknown = evidence(designer, second);
        assertThat(unknown.path("comparison").isNull()).as("checked before the version was kept").isTrue();
        assertThat(unknown.path("current").asBoolean()).isFalse();
    }

    @Test
    void anExplanationIsDroppedWhenTheCheckChangedMeanwhile() throws Exception {
        serve("design-explain", "quorra vale");
        World w = world();
        watch(w.team(), "Zorvex Quilt");
        ConsoleAccount designer = designer(w);
        String id = check(designer, w, "Zorvex Quilt", Color.ORANGE);

        List<ContextIntelligence.Input> inputs = explaining(() -> { });
        JsonNode explained = explain(designer, id);
        assertThat(explained.path("hypotheses").path("advisory").path("status").asText()).isEqualTo("AVAILABLE");
        assertThat(inputs).singleElement().satisfies(input -> {
            assertThat(input.facts()).isNotEmpty().allSatisfy(fact -> {
                assertThat(fact.surface()).isEqualTo(ContextIntelligence.Surface.PRINTED_TEXT);
                assertThat(fact.address().checkId()).isEqualTo(UUID.fromString(id));
            });
            assertThat(input.catalogVersion()).isEqualTo(explained.path("comparison").path("catalogVersion").asText());
        });

        explaining(() -> jdbc.update("UPDATE workspace_design_check SET checked_at = checked_at + interval '1 second' WHERE id = ?", UUID.fromString(id)));
        JsonNode dropped = explain(designer, id);
        assertThat(dropped.path("hypotheses").isNull()).isTrue();
        assertThat(codes(dropped)).contains("CHANGED_DURING_ANALYSIS");
    }

    @Test
    void anExplanationRequiresTheSameAssetAndCurrentPermissionsWhenItReturns() throws Exception {
        serve("design-explain-fresh", "quorra vale");
        World w = world();
        watch(w.team(), "Zorvex Quilt");
        ConsoleAccount designer = designer(w);
        String id = check(designer, w, "Zorvex Quilt", Color.ORANGE);
        UUID checkId = UUID.fromString(id);

        explaining(() -> jdbc.update("UPDATE workspace_design_check SET ruleset_version = 'older' WHERE id = ?", checkId));
        JsonNode stale = explain(designer, id);
        assertThat(stale.path("hypotheses").isNull()).isTrue();
        assertThat(codes(stale)).contains("CHECK_OUTDATED", "CHANGED_DURING_ANALYSIS");

        data(send(designer, post("/app-api/design-checks/" + id + "/check")));
        String digest = evidence(designer, id).at("/asset/sha256").asText();
        explaining(() -> jdbc.update("UPDATE workspace_design_check SET sha256 = repeat('0', 64) WHERE id = ?", checkId));
        assertThat(send(designer, post(evidenceOf(id))).getStatus()).isEqualTo(404);
        jdbc.update("UPDATE workspace_design_check SET sha256 = ? WHERE id = ?", digest, checkId);

        List<ContextIntelligence.Input> invoked = explaining(() -> projectStore.removeMember(w.client(), w.alpha().id(), designer.getId()));
        assertThat(send(designer, post(evidenceOf(id))).getStatus()).isIn(403, 404);
        assertThat(invoked).hasSize(1);
    }
}
