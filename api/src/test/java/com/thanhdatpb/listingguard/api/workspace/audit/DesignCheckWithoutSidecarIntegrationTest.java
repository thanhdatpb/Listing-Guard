package com.thanhdatpb.listingguard.api.workspace.audit;

import static com.thanhdatpb.listingguard.api.console.ConsoleTestSupport.signedIn;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.thanhdatpb.listingguard.api.console.ConsoleAccount;
import com.thanhdatpb.listingguard.api.console.ConsoleRole;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.assets.ImageTextReader;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.ProjectRole;
import com.thanhdatpb.listingguard.api.workspace.takedown.TakenDownDesigns;
import java.awt.Color;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;

/**
 * ADR-128: "Kiểm thiết kế" on a server that cannot read pictures, as {@code trademark-setup.sh designs on} sets it up, with the designs that were taken down. The
 * designer types the text and confirms it, and nothing waits for a machine that is not there, also not a design that was sent while there was one.
 */
@TestPropertySource(properties = {"listing-guard.app.nav.enabled=true", "listing-guard.app.web.enabled=true", "listing-guard.console.mode=workspace",
        "listing-guard.workspace.assets.enabled=true", "listing-guard.ai.sidecar.base-url=", "listing-guard.workspace.design-check.enabled=true",
        "listing-guard.workspace.takedowns.enabled=true", "listing-guard.workspace.takedowns.auto-start=false"})
class DesignCheckWithoutSidecarIntegrationTest extends VariationsBase {

    private static final String FOLDER = ImageTextFixtures.folder();
    private static final String LIST = "/app-api/design-checks";

    @DynamicPropertySource
    static void directory(DynamicPropertyRegistry registry) {
        registry.add("listing-guard.workspace.assets.directory", () -> FOLDER);
    }

    @Autowired
    private ObjectMapper json;
    @Autowired
    private ObjectProvider<ImageTextReader> reader;
    @Autowired
    private TakenDownDesigns takenDown;

    private World w;
    private ConsoleAccount designer;

    @BeforeEach
    void people() {
        w = world();
        designer = console.saveAndFlush(new ConsoleAccount("dz-" + UUID.randomUUID() + "@example.test", w.client(), ConsoleRole.MEMBER));
        projectStore.putMember(w.client(), w.alpha().id(), designer.getId(), ProjectRole.DESIGNER, null);
        serve("design-by-hand", "quorra vale");
    }

    private JsonNode data(ConsoleAccount who, AbstractMockHttpServletRequestBuilder<?> request) throws Exception {
        org.springframework.web.context.request.RequestContextHolder.resetRequestAttributes();
        var response = mvc.perform(request.with(signedIn(userOf(who))).with(csrf().asHeader())).andReturn().getResponse();
        String body = response.getContentAsString(StandardCharsets.UTF_8);
        assertThat(response.getStatus()).as(body).isEqualTo(200);
        return json.readTree(body).path("data");
    }

    private JsonNode act(ConsoleAccount who, String path, Map<String, ?> body) throws Exception {
        return data(who, post(LIST + "/" + path).contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body)));
    }

    private JsonNode send(String name, Color color) throws Exception {
        return data(designer, multipart(LIST).file(new MockMultipartFile("file", "a.png", "image/png", ImageTextFixtures.picture(color)))
                .param("project", w.alpha().id().toString()).param("name", name).param("marketplace", "ETSY"));
    }

    @Test
    void theDesignerTypesTheTextAndTheDesignGoesAllTheWayIntoAListing() throws Exception {
        assertThat(reader.getIfAvailable()).isNull();
        JsonNode sent = send("Hello mug", Color.RED);
        assertThat(sent.path("notice").asText()).contains("Text on pictures is not read here").contains("confirm it");
        String id = sent.path("id").asText();
        for (int i = 0; i < 1000 && takenDown.hashNext(); i++) {
            // the comparison with the designs that were taken down needs no sidecar
        }

        JsonNode list = data(designer, get(LIST));
        assertThat(list.path("readingOn").asBoolean()).isFalse();
        assertThat(list.path("pending").asBoolean()).as("nothing to wait for").isFalse();
        JsonNode row = list.path("items").get(0);
        assertThat(row.path("step").asText()).isEqualTo("ANSWER");
        assertThat(row.path("next").asText()).isEqualTo("Confirm the text on the picture");
        JsonNode page = data(designer, get(LIST + "/" + id));
        assertThat(page.path("pending").asBoolean()).isFalse();
        assertThat(page.path("level").asText()).isEqualTo("WATCH");
        assertThat(page.path("notes").get(0).asText()).contains("type the printed text and look at the picture yourself");
        assertThat(page.path("canReadAgain").asBoolean()).isFalse();

        // what a person types is checked like what a machine reads
        assertThat(act(designer, id + "/confirm", Map.of("text", "Quorra Vale")).path("outcome").asText()).isEqualTo("DONE");
        assertThat(data(designer, get(LIST + "/" + id)).path("level").asText()).isEqualTo("FIX");
        assertThat(act(designer, id + "/confirm", Map.of("text", "Hello there")).path("outcome").asText()).isEqualTo("DONE");
        assertThat(data(designer, get(LIST)).path("items").get(0).path("next").asText()).isEqualTo("Give it to a seller");
        assertThat(act(designer, id + "/give", Map.of("sellerId", w.seller().getId())).path("outcome").asText()).isEqualTo("DONE");
        Listing listing = etsyListing(w, w.seller(), w.alphaShop(), "NS-1", "Plain mug", "Plain.", "gift");
        assertThat(act(w.seller(), id + "/attach", Map.of("listingId", listing.id())).path("notice").asText()).contains("Text on the design");
        assertThat(jdbc.queryForObject("SELECT design_text FROM workspace_listing WHERE id = ?", String.class, listing.id())).isEqualTo("Hello there");
    }

    @Test
    void aDesignSentWhileTheSidecarWasOnDoesNotWaitForItEither() throws Exception {
        String id = send("Old mug", Color.BLUE).path("id").asText();
        // it was put back to be read a moment before the sidecar was turned off
        jdbc.update("UPDATE workspace_design_check SET ocr_status = NULL, ocr_text = NULL, checked_at = now() WHERE id = ?", UUID.fromString(id));
        jdbc.update("INSERT INTO workspace_design_check (id, client_id, project_id, uploaded_by, name, marketplace, storage, object_key, sha256, mime, bytes, width, height, "
                + "ocr_status, ocr_text, findings, level, complete, trademark_ran, checked_at, created_at) SELECT gen_random_uuid(), client_id, project_id, uploaded_by, 'Read mug', "
                + "marketplace, storage, object_key, sha256, mime, bytes, width, height, 'DONE', 'HAPPY DAYS', '[]'::jsonb, 'OK', TRUE, TRUE, now(), now() "
                + "FROM workspace_design_check WHERE id = ?", UUID.fromString(id));
        for (int i = 0; i < 1000 && takenDown.hashNext(); i++) {
            // one picture a turn
        }

        JsonNode list = data(designer, get(LIST));
        assertThat(list.path("items")).hasSize(2);
        for (JsonNode row : list.path("items")) {
            assertThat(row.path("step").asText()).as(row.path("name").asText()).isEqualTo(row.path("name").asText().equals("Read mug") ? "OK" : "ANSWER");
        }
        assertThat(act(designer, id + "/confirm", Map.of("text", "")).path("outcome").asText()).as("no ten minutes to wait").isEqualTo("DONE");
    }
}
