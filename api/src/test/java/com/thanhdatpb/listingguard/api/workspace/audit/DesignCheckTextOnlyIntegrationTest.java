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
import com.thanhdatpb.listingguard.api.workspace.assets.ImageTextReader;
import com.thanhdatpb.listingguard.api.workspace.look.PictureLooks;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.ProjectRole;
import com.thanhdatpb.listingguard.image.look.PictureLooker;
import com.thanhdatpb.listingguard.image.ocr.OcrReader;
import com.thanhdatpb.listingguard.image.sidecar.SidecarState;
import java.awt.Color;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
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
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;

/**
 * ADR-133, a server that only reads text: the sidecar says it does not load the object search. A design read in full still waits for the designer to confirm
 * what was read, is not "Ổn" before that, says that drawings and logos were not checked, and nothing waits for objects. Every picture is drawn here and every
 * mark is made up.
 */
@TestPropertySource(properties = {"listing-guard.app.nav.enabled=true", "listing-guard.app.web.enabled=true", "listing-guard.console.mode=workspace",
        "listing-guard.workspace.assets.enabled=true", "listing-guard.ai.sidecar.base-url=http://127.0.0.1:9",
        "listing-guard.workspace.image-text.auto-start=false", "listing-guard.workspace.design-check.enabled=true",
        "listing-guard.workspace.design-objects.enabled=true", "listing-guard.workspace.design-objects.auto-start=false"})
class DesignCheckTextOnlyIntegrationTest extends VariationsBase {

    private static final String FOLDER = ImageTextFixtures.folder();
    private static final String LIST = "/app-api/design-checks";
    private static final String OBJECTS_NOT_CHECKED = "Drawings and logos on this picture were not checked. Look at them yourself.";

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
    @MockitoBean
    private OcrReader ocr;
    @MockitoBean
    private PictureLooker looker;

    private MockHttpServletResponse call(ConsoleAccount who, AbstractMockHttpServletRequestBuilder<?> request) throws Exception {
        org.springframework.web.context.request.RequestContextHolder.resetRequestAttributes();
        return mvc.perform(request.with(signedIn(userOf(who))).with(csrf().asHeader())).andReturn().getResponse();
    }

    private JsonNode data(ConsoleAccount who, AbstractMockHttpServletRequestBuilder<?> request) throws Exception {
        MockHttpServletResponse response = call(who, request);
        String body = response.getContentAsString(StandardCharsets.UTF_8);
        assertThat(response.getStatus()).as(body).isEqualTo(200);
        return json.readTree(body).path("data");
    }

    private static List<String> texts(JsonNode array) {
        List<String> texts = new ArrayList<>();
        array.forEach(item -> texts.add(item.asText()));
        return texts;
    }

    /** Works the reading job until this check was read: the database is shared, so pictures of other tests may stand in front of it. */
    private void readUntilDone(String id) {
        String status = "SELECT ocr_status FROM workspace_design_check WHERE id = ?";
        for (int i = 0; i < 500 && jdbc.queryForList(status, String.class, UUID.fromString(id)).get(0) == null; i++) {
            if (!reader.readNext()) {
                break;
            }
        }
        assertThat(jdbc.queryForList(status, String.class, UUID.fromString(id))).containsExactly("DONE");
    }

    @Test
    void whatTheMachineReadWaitsForTheDesignerAndNothingWaitsForDrawings() throws Exception {
        when(ocr.state()).thenReturn(SidecarState.READY);
        when(looker.state()).thenReturn(SidecarState.OFF);
        when(ocr.read(any())).thenReturn(ImageTextFixtures.reading("PLAIN WORDS"));
        serve("design-text-only", "quorra vale");
        World w = world();
        ConsoleAccount designer = console.saveAndFlush(new ConsoleAccount("text-" + UUID.randomUUID() + "@example.test", w.client(), ConsoleRole.MEMBER));
        projectStore.putMember(w.client(), w.alpha().id(), designer.getId(), ProjectRole.DESIGNER, null);
        var upload = multipart(LIST).file(new MockMultipartFile("file", "a.png", "image/png", ImageTextFixtures.picture(Color.MAGENTA)));
        upload.param("project", w.alpha().id().toString()).param("name", "Words mug").param("marketplace", "ETSY");
        String id = data(designer, upload).path("id").asText();
        String page = LIST + "/" + id;

        assertThat(looks.lookNext()).as("nothing looks at pictures").isFalse();
        readUntilDone(id);
        JsonNode read = data(designer, get(page));
        assertThat(read.path("readFull").asBoolean()).isTrue();
        assertThat(read.path("level").asText()).as("not confirmed yet").isEqualTo("WATCH");
        assertThat(read.path("pending").asBoolean()).as("nothing to wait for").isFalse();
        assertThat(read.path("objects").isNull()).isTrue();
        assertThat(texts(read.path("notes"))).containsExactly(
                "The machine read the text only, and it often misses curved, worn or outlined letters. Look at the picture, type any word it missed or read wrong, and confirm.",
                OBJECTS_NOT_CHECKED);
        assertThat(read.path("handoff").path("canConfirm").asBoolean()).isTrue();
        assertThat(read.path("handoff").path("left").asText()).isEqualTo("Before a seller can have it: confirm the text on the picture");
        JsonNode list = data(designer, get(LIST));
        assertThat(list.path("objectsOn").asBoolean()).isFalse();
        JsonNode row = list.path("items").get(0);
        assertThat(row.path("step").asText()).isEqualTo("ANSWER");
        assertThat(row.path("next").asText()).isEqualTo("Confirm the text on the picture");

        // nothing missed: the box stays empty, and the confirmation is kept
        JsonNode answer = data(designer, post(page + "/confirm").contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(Map.of("text", ""))));
        assertThat(answer.path("outcome").asText()).as(answer.toString()).isEqualTo("DONE");
        JsonNode confirmed = data(designer, get(page));
        assertThat(confirmed.path("level").asText()).isEqualTo("OK");
        assertThat(confirmed.path("handoff").path("confirmed").asText()).startsWith("Read by the machine, confirmed by a person: ");
        assertThat(texts(confirmed.path("notes"))).containsExactly(OBJECTS_NOT_CHECKED);
        assertThat(confirmed.path("handoff").path("left").isNull()).isTrue();
    }
}
