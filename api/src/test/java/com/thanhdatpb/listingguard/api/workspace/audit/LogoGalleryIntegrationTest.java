package com.thanhdatpb.listingguard.api.workspace.audit;

import static com.thanhdatpb.listingguard.api.console.ConsoleTestSupport.signedIn;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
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
import com.thanhdatpb.listingguard.api.workspace.look.LogoGallery;
import com.thanhdatpb.listingguard.api.workspace.look.PictureLooks;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.ProjectRole;
import com.thanhdatpb.listingguard.image.look.LookReading;
import com.thanhdatpb.listingguard.image.look.PictureLooker;
import java.awt.Color;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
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
 * ADR-118, the gallery of logos, with a fake image model whose vectors are written here: a likeness alone is "Nên xem", a person's answer decides, a logo added
 * later needs no new look, vectors of another model are not mixed, and an empty gallery is said. Every logo and serial number is invented.
 */
@TestPropertySource(properties = {"listing-guard.app.nav.enabled=true", "listing-guard.app.web.enabled=true", "listing-guard.console.mode=workspace",
        "listing-guard.workspace.assets.enabled=true", "listing-guard.ai.sidecar.base-url=http://127.0.0.1:9",
        "listing-guard.workspace.image-text.auto-start=false", "listing-guard.workspace.design-check.enabled=true",
        "listing-guard.workspace.design-objects.enabled=true", "listing-guard.workspace.design-objects.auto-start=false",
        "listing-guard.workspace.logo-gallery.enabled=true"})
class LogoGalleryIntegrationTest extends VariationsBase {

    private static final String FOLDER = ImageTextFixtures.folder();
    private static final String MODEL = "fake@1";
    private static final String OWNER = "Invented Private Person";

    @DynamicPropertySource
    static void directory(DynamicPropertyRegistry registry) {
        registry.add("listing-guard.workspace.assets.directory", () -> FOLDER);
    }

    @Autowired
    private ObjectMapper json;
    @Autowired
    private PictureLooks looks;
    @Autowired
    private LogoGallery gallery;
    @MockitoBean
    private PictureLooker looker;

    private World w;
    private ConsoleAccount designer;

    @BeforeEach
    @AfterEach
    void emptyGallery() {
        gallery.clear();
        gallery.refresh();
    }

    @BeforeEach
    void people() {
        w = world();
        designer = console.saveAndFlush(new ConsoleAccount("logo-" + UUID.randomUUID() + "@example.test", w.client(), ConsoleRole.MEMBER));
        projectStore.putMember(w.client(), w.alpha().id(), designer.getId(), ProjectRole.DESIGNER, null);
        LookReading seen = new LookReading(LookReading.Status.DONE, MODEL, List.of(new LookReading.Found("guitar", 0.01, 0, 0, 60, 40)));
        when(looker.look(any())).thenReturn(seen);
        // two parts: one points along the first axis, one between the second and the third
        when(looker.lookWithVectors(any())).thenReturn(new LookReading(seen.status(), MODEL, seen.found(), List.of(vector(1, 0, 0), vector(0, 0.9f, 0.43589f))));
    }

    /** A vector of length one that is zero after its first three numbers. */
    private static float[] vector(float... first) {
        float[] vector = new float[768];
        System.arraycopy(first, 0, vector, 0, first.length);
        return vector;
    }

    private boolean logo(String serial, String label, String model, float... first) {
        return gallery.put(new LogoGallery.Logo(serial, label, OWNER, "25", "0".repeat(64), "FILE", model, vector(first)));
    }

    private JsonNode data(ConsoleAccount who, AbstractMockHttpServletRequestBuilder<?> request) throws Exception {
        org.springframework.web.context.request.RequestContextHolder.resetRequestAttributes();
        MockHttpServletResponse response = mvc.perform(request.param("lang", "vi").with(signedIn(userOf(who))).with(csrf().asHeader())).andReturn().getResponse();
        assertThat(response.getStatus()).isEqualTo(200);
        String body = response.getContentAsString(StandardCharsets.UTF_8);
        assertThat(body).as("an owner may be a person").doesNotContain(OWNER);
        return json.readTree(body).path("data");
    }

    private String check(Color color) throws Exception {
        var request = multipart("/app-api/design-checks").file(new MockMultipartFile("file", "a.png", "image/png", ImageTextFixtures.picture(color)));
        request.param("project", w.alpha().id().toString()).param("name", "Desk mug").param("marketplace", "ETSY");
        return data(designer, request).path("id").asText();
    }

    private JsonNode seen(String id) throws Exception {
        return data(designer, get("/app-api/design-checks/" + id)).path("objects");
    }

    private JsonNode answer(String id, String serial, String answers) throws Exception {
        return data(designer, post("/app-api/design-checks/" + id + "/objects/logo-" + serial).contentType(MediaType.APPLICATION_JSON)
                .content("{\"answers\":" + answers + "}"));
    }

    /** Works the job until nothing is left: the database is shared, so pictures of other tests may be waiting. */
    private void work() {
        for (int i = 0; i < 1000 && looks.lookNext(); i++) {
            // one picture a turn
        }
    }

    @Test
    void aLikenessAsksOneQuestionAndTheAnswerDecides() throws Exception {
        assertThat(logo("90000401", "Zorvexa", MODEL, 1, 0, 0)).isTrue();
        assertThat(logo("90000402", "Quillmont", MODEL, 0, 1, 0)).isTrue();
        assertThat(logo("90000403", "Tarnhelm", MODEL, 0, 0, 1)).isTrue();
        gallery.refresh();
        String id = check(Color.RED);
        assertThat(seen(id).path("status").asText()).isEqualTo("NOT_CHECKED");

        work();
        JsonNode seen = seen(id);
        assertThat(seen.path("logoNote").asText()).contains("3 logo");
        assertThat(seen.path("level").asText()).isEqualTo("WATCH");
        // 1.0 and 0.9 reach the starting threshold, 0.44 does not
        assertThat(seen.path("objects")).extracting(object -> object.path("code").asText()).containsExactly("logo-90000401", "logo-90000402");
        JsonNode first = seen.path("objects").get(0);
        assertThat(first.path("headline").asText()).isEqualTo("Có thể giống logo Zorvexa");
        assertThat(first.path("questions").get(0).path("text").asText()).isEqualTo("Logo trong hình có phải logo Zorvexa không?");
        assertThat(first.path("link").asText()).startsWith("https://tsdr.uspto.gov/#caseNumber=90000401&");
        assertThat(first.path("level").asText()).isEqualTo("WATCH");

        assertThat(answer(id, "90000403", "{\"same_logo\":true}").path("outcome").asText()).as("below its threshold").isEqualTo("REJECTED");
        assertThat(answer(id, "90000401", "{\"other\":true}").path("outcome").asText()).isEqualTo("REJECTED");
        assertThat(answer(id, "90000401", "{\"same_logo\":false}").path("outcome").asText()).isEqualTo("DONE");
        assertThat(seen(id).path("level").asText()).as("the other logo is not answered").isEqualTo("WATCH");
        assertThat(answer(id, "90000402", "{\"same_logo\":false}").path("outcome").asText()).isEqualTo("DONE");
        assertThat(seen(id).path("level").asText()).isEqualTo("OK");
        assertThat(answer(id, "90000402", "{\"same_logo\":true}").path("outcome").asText()).isEqualTo("DONE");
        assertThat(seen(id).path("level").asText()).isEqualTo("FIX");
        assertThat(seen(id).path("objects").get(1).path("answeredBy").asText()).isEqualTo(designer.getEmail());
    }

    @Test
    void aLogoAddedLaterNeedsNoNewLookAndAnswersStay() throws Exception {
        logo("90000401", "Zorvexa", MODEL, 1, 0, 0);
        String id = check(Color.BLUE);
        work();
        answer(id, "90000401", "{\"same_logo\":false}");
        org.mockito.Mockito.clearInvocations(looker);

        logo("90000404", "Ossmere", MODEL, 0, 0.9f, 0.43589f);
        work();

        verify(looker, never()).lookWithVectors(any());
        JsonNode seen = seen(id);
        assertThat(seen.path("objects")).extracting(object -> object.path("code").asText() + object.path("answered").asBoolean())
                .containsExactly("logo-90000401true", "logo-90000404false");
        assertThat(seen.path("level").asText()).isEqualTo("WATCH");
    }

    @Test
    void anEmptyGalleryIsSaidAndNoVectorsAreMade() throws Exception {
        String id = check(Color.GREEN);
        work();
        verify(looker, never()).lookWithVectors(any());
        JsonNode seen = seen(id);
        assertThat(seen.path("logoNote").asText()).isEqualTo("Chưa kiểm logo: thư viện logo đang trống.");
        assertThat(seen.path("objects")).isEmpty();
        assertThat(seen.path("level").asText()).as("nothing else is wrong with the picture").isEqualTo("OK");

        // the first logo: a picture without vectors is looked at once more, and until then it is not "Ổn"
        logo("90000401", "Zorvexa", MODEL, 1, 0, 0);
        gallery.refresh();
        JsonNode waiting = seen(id);
        assertThat(waiting.path("logoNote").asText()).isEqualTo("Hình này chưa được so với thư viện logo.");
        assertThat(waiting.path("level").asText()).isEqualTo("WATCH");
        assertThat(waiting.path("pending").asBoolean()).isTrue();
        work();
        assertThat(seen(id).path("objects")).hasSize(1);
    }

    @Test
    void vectorsOfAnotherModelAreRefusedAndNotCompared() throws Exception {
        assertThat(logo("90000401", "Zorvexa", "other@2", 1, 0, 0)).isTrue();
        assertThat(logo("90000402", "Quillmont", MODEL, 0, 1, 0)).as("two models are never mixed").isFalse();
        assertThat(gallery.refresh().logos()).isEqualTo(1);

        String id = check(Color.YELLOW);
        work();
        assertThat(seen(id).path("objects")).isEmpty();
        assertThat(seen(id).path("logoNote").asText()).isEqualTo("Hình này chưa được so với thư viện logo.");
        assertThat(seen(id).path("level").asText()).isEqualTo("WATCH");
    }

    @Test
    void atMostThreeLogosOfAPictureAreShown() throws Exception {
        for (int i = 1; i <= 5; i++) {
            logo("9000041" + i, "Logo " + i, MODEL, 1, 0, 0);
        }
        String id = check(Color.MAGENTA);
        work();
        assertThat(seen(id).path("objects")).hasSize(3);
    }
}
