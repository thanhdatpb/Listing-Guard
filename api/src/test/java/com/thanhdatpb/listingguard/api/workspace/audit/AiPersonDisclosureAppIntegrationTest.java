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
import com.thanhdatpb.listingguard.api.image.XmpImages;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;

/** The statement about an AI-generated person on the pictures of an Amazon listing in {@code /app-api}. Everything is synthetic. */
@TestPropertySource(properties = {"listing-guard.app.nav.enabled=true", "listing-guard.app.web.enabled=true", "listing-guard.console.mode=workspace",
        "listing-guard.workspace.assets.enabled=true"})
class AiPersonDisclosureAppIntegrationTest extends VariationsBase {

    private static final Path FOLDER = folderOf();

    private static Path folderOf() {
        try {
            return Files.createTempDirectory("lg-ai-asset");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @DynamicPropertySource
    static void directory(DynamicPropertyRegistry registry) {
        registry.add("listing-guard.workspace.assets.directory", FOLDER::toString);
    }

    @Autowired
    private ObjectMapper json;

    private static void nextRequest() {
        org.springframework.web.context.request.RequestContextHolder.resetRequestAttributes();
    }

    private JsonNode images(ConsoleAccount who, Listing listing) throws Exception {
        nextRequest();
        return json.readTree(mvc.perform(get("/app-api/listings/" + listing.id() + "/images").with(signedIn(userOf(who)))).andReturn()
                .getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8)).path("data");
    }

    @Test
    void theStatementDecidesWhatTheScreenSaysAboutAPicture() throws Exception {
        World w = world();
        Listing listing = family(w, amazonShop(w, "Alpha US"), "AI-P", 1).get(0);
        nextRequest();
        mvc.perform(multipart("/app-api/listings/" + listing.id() + "/images")
                .file(new MockMultipartFile("file", "a.jpg", "image/jpeg", XmpImages.jpeg(5, "trainedAlgorithmicMedia")))
                .param("kind", "MOCKUP").with(signedIn(userOf(w.seller()))).with(csrf().asHeader())).andReturn();

        JsonNode view = images(w.seller(), listing);
        assertThat(view.path("aiDeclaration").asBoolean()).isTrue();
        JsonNode item = view.path("items").get(0);
        assertThat(item.path("containsAiPerson").isNull()).isTrue();
        assertThat(item.path("aiFinding").path("reason").asText()).isEqualTo("ai_media_check_people");
        assertThat(item.path("aiFinding").path("level").asText()).isEqualTo("WARNING");

        String path = "/app-api/listings/" + listing.id() + "/images/" + item.path("id").asText() + "/ai-person";
        nextRequest();
        mvc.perform(post(path).contentType(MediaType.APPLICATION_JSON).content("{\"containsAiPerson\":true}")
                .with(signedIn(userOf(w.seller()))).with(csrf().asHeader())).andReturn();
        JsonNode stated = images(w.seller(), listing).path("items").get(0);
        assertThat(stated.path("containsAiPerson").asBoolean()).isTrue();
        assertThat(stated.path("aiFinding").path("reason").asText()).isEqualTo("ai_person_tag_missing");
        assertThat(stated.path("aiFinding").path("level").asText()).isEqualTo("ERROR");

        nextRequest();
        assertThat(mvc.perform(post(path).contentType(MediaType.APPLICATION_JSON).content("{\"containsAiPerson\":false}")
                .with(signedIn(userOf(w.reviewer()))).with(csrf().asHeader())).andReturn().getResponse().getStatus()).isEqualTo(403);
    }
}
