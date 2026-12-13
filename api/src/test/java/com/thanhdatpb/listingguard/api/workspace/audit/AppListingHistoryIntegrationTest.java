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
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.SellerAccount;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;

/**
 * The history, the restore and the pictures of a listing in {@code /app-api/listings/{id}} (ADR-094, step 7e): the versions of a listing that stands alone and
 * what changed between two of them, putting one back as a new version (a conflict when somebody saved meanwhile), the saves of a set and what each wrote, and the
 * mockups and designs kept with a listing. The rules are the Console's. Every account, listing, text and picture is synthetic.
 */
@TestPropertySource(properties = {"listing-guard.app.nav.enabled=true", "listing-guard.app.web.enabled=true", "listing-guard.console.mode=workspace",
        "listing-guard.workspace.assets.enabled=true", "listing-guard.workspace.assets.max-per-listing=2"})
class AppListingHistoryIntegrationTest extends VariationsBase {

    private static final Path FOLDER = folderOf();

    private static Path folderOf() {
        try {
            return Files.createTempDirectory("lg-app-asset");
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

    private MockHttpServletResponse read(ConsoleAccount who, Listing listing, String path) throws Exception {
        nextRequest();
        return mvc.perform(get("/app-api/listings/" + listing.id() + path).with(signedIn(userOf(who)))).andReturn().getResponse();
    }

    private JsonNode data(MockHttpServletResponse response) throws Exception {
        assertThat(response.getStatus()).as(response.getContentAsString(StandardCharsets.UTF_8)).isEqualTo(200);
        assertThat(response.getHeader("Cache-Control")).contains("no-store");
        return json.readTree(response.getContentAsString(StandardCharsets.UTF_8)).path("data");
    }

    private MockHttpServletResponse send(ConsoleAccount who, Listing listing, String path, Object body) throws Exception {
        nextRequest();
        return mvc.perform(post("/app-api/listings/" + listing.id() + path).contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body))
                .with(signedIn(userOf(who))).with(csrf().asHeader())).andReturn().getResponse();
    }

    private static JsonNode version(JsonNode history, long number) {
        for (JsonNode row : history.path("versions")) {
            if (row.path("version").asLong() == number) {
                return row;
            }
        }
        throw new AssertionError("no version " + number);
    }

    // ------------------------------------------------------------------ versions

    @Test
    void theVersionsOfAListingAreListedAndTwoOfThemAreComparedColumnByColumn() throws Exception {
        World w = world();
        Listing etsy = etsyListing(w, w.seller(), w.alphaShop(), "ETSY-1", "Blue mug", "Plain.", "gift");
        long first = fresh(etsy).version();
        Listing second = edit(w, etsy, Map.of("title", "Green mug"));
        Listing third = edit(w, second, Map.of("title", "Red mug"));

        JsonNode history = data(read(w.seller(), etsy, "/history"));
        assertThat(history.path("kind").asText()).isEqualTo("SINGLE");
        assertThat(history.path("sku").asText()).isEqualTo("ETSY-1");
        assertThat(history.path("current").asLong()).isEqualTo(third.version());
        assertThat(history.path("canRestore").asBoolean()).isTrue();
        assertThat(history.path("versions")).hasSize(3);
        assertThat(version(history, third.version()).path("current").asBoolean()).isTrue();
        assertThat(version(history, third.version()).path("restorable").asBoolean()).isFalse();
        assertThat(version(history, first).path("restorable").asBoolean()).isTrue();
        assertThat(version(history, third.version()).path("by").asText()).isEqualTo(w.seller().getEmail());
        assertThat(history.path("compare").asBoolean()).isFalse();

        // the comparison: from the first version to the current one the title is the column that changed
        JsonNode compared = data(read(w.seller(), etsy, "/history?from=" + first + "&to=" + third.version()));
        assertThat(compared.path("compare").asBoolean()).isTrue();
        assertThat(compared.path("changes").toString()).contains("Blue mug").contains("Red mug");
        JsonNode same = data(read(w.seller(), etsy, "/history?from=" + first + "&to=" + first));
        assertThat(same.path("compare").asBoolean()).isTrue();
        assertThat(same.path("changes")).isEmpty();
        // a version that is not kept is said, not an error
        JsonNode unknown = data(read(w.seller(), etsy, "/history?from=9999"));
        assertThat(unknown.path("unknown").asBoolean()).isTrue();
        assertThat(unknown.path("compare").asBoolean()).isFalse();

        // who may not change the listing reads the history and cannot restore; who may not see it is told nothing
        JsonNode reviewer = data(read(w.reviewer(), etsy, "/history"));
        assertThat(reviewer.path("canRestore").asBoolean()).isFalse();
        assertThat(version(reviewer, first).path("restorable").asBoolean()).isFalse();
        assertThat(read(w.outsider(), etsy, "/history").getStatus()).isEqualTo(404);
    }

    @Test
    void aRestoreWritesANewVersionAndNeverOverwritesAndAStalePageIsAConflict() throws Exception {
        World w = world();
        Listing etsy = etsyListing(w, w.seller(), w.alphaShop(), "ETSY-1", "Blue mug", "Plain.", "gift");
        long first = fresh(etsy).version();
        Listing second = edit(w, etsy, Map.of("title", "Green mug"));
        long shown = second.version();

        // somebody saves after the page was opened: nothing is written and the person is told
        Listing theirs = edit(w, second, Map.of("title", "Their mug"));
        JsonNode stale = data(send(w.seller(), etsy, "/restore", Map.of("version", first, "expected", shown)));
        assertThat(stale.path("outcome").asText()).isEqualTo("CONFLICT");
        assertThat(fresh(etsy).title()).isEqualTo("Their mug");
        assertThat(fresh(etsy).version()).isEqualTo(theirs.version());

        JsonNode done = data(send(w.seller(), etsy, "/restore", Map.of("version", first, "expected", theirs.version())));
        assertThat(done.path("outcome").asText()).isEqualTo("DONE");
        assertThat(done.path("notice").asText()).isNotBlank();
        assertThat(fresh(etsy).title()).isEqualTo("Blue mug");
        // a new version on top of the others: the versions between are still there
        assertThat(fresh(etsy).version()).isEqualTo(theirs.version() + 1);
        JsonNode history = data(read(w.seller(), etsy, "/history"));
        assertThat(history.path("versions")).hasSize(4);
        assertThat(version(history, theirs.version() + 1).path("kind").asText()).isEqualTo("Restore");

        assertThat(data(send(w.seller(), etsy, "/restore", Map.of("version", 9999, "expected", fresh(etsy).version()))).path("outcome").asText()).isEqualTo("REJECTED");
        assertThat(send(w.reviewer(), etsy, "/restore", Map.of("version", first, "expected", fresh(etsy).version())).getStatus()).isEqualTo(403);
        assertThat(send(w.outsider(), etsy, "/restore", Map.of("version", first, "expected", fresh(etsy).version())).getStatus()).isEqualTo(404);
    }

    // ------------------------------------------------------------------ saves of a set

    @Test
    void theSavesOfASetAreListedAndOneIsOpenedToReadWhatItWroteToEachChild() throws Exception {
        World w = world();
        SellerAccount shop = amazonShop(w, "Amazon A");
        List<Listing> set = family(w, shop, "ZB-SET", 3);
        Listing child = set.get(1);
        JsonNode saved = json.readTree(send(w.seller(), set.get(0), "/save", Map.of("rows", List.of(Map.of("id", child.id().toString(), "version", child.version(),
                "values", Map.of("item_name", "A better mug name"))))).getContentAsString(StandardCharsets.UTF_8)).path("data");
        assertThat(saved.path("outcome").asText()).isEqualTo("SAVED");

        JsonNode history = data(read(w.seller(), set.get(0), "/history"));
        assertThat(history.path("kind").asText()).isEqualTo("SET");
        assertThat(history.path("sku").asText()).isEqualTo("ZB-SET");
        assertThat(history.path("saves")).isNotEmpty();
        assertThat(history.path("versions")).isEmpty();
        JsonNode save = history.path("saves").get(0);
        assertThat(save.path("changed").asInt()).isEqualTo(1);
        assertThat(save.path("by").asText()).isEqualTo(w.seller().getEmail());
        assertThat(history.path("open").isNull()).isTrue();

        JsonNode open = data(read(w.seller(), set.get(0), "/history?save=" + save.path("id").asText()));
        assertThat(open.path("open").asText()).isEqualTo(save.path("id").asText());
        JsonNode written = null;
        for (JsonNode row : open.path("children")) {
            if (child.sku().equals(row.path("sku").asText())) {
                written = row;
            }
        }
        assertThat(written).isNotNull();
        assertThat(written.path("changes").toString()).contains("A better mug name");

        // a save that is not the set's is a 404, and so is the history of a set the person may not see; a set has no restore
        assertThat(read(w.seller(), set.get(0), "/history?save=" + java.util.UUID.randomUUID()).getStatus()).isEqualTo(404);
        assertThat(read(w.outsider(), set.get(0), "/history").getStatus()).isEqualTo(404);
        assertThat(send(w.seller(), set.get(0), "/restore", Map.of("version", 1, "expected", 1)).getStatus()).isEqualTo(404);
    }

    // ------------------------------------------------------------------ pictures

    private static byte[] picture(String format, int width) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(width, 20, BufferedImage.TYPE_INT_RGB), format, out);
        return out.toByteArray();
    }

    private MockHttpServletResponse upload(ConsoleAccount who, Listing listing, byte[] bytes) throws Exception {
        nextRequest();
        return mvc.perform(multipart("/app-api/listings/" + listing.id() + "/images").file(new MockMultipartFile("file", "../../evil-name.php", "text/html", bytes))
                .param("kind", "DESIGN").with(signedIn(userOf(who))).with(csrf().asHeader())).andReturn().getResponse();
    }

    @Test
    void aPictureIsAddedReadAndRemovedByWhoMayEditTheListingAndSeenByWhoMaySeeIt() throws Exception {
        World w = world();
        Listing etsy = etsyListing(w, w.seller(), w.alphaShop(), "ETSY-1", "Blue mug", "Plain.", "gift");
        assertThat(data(read(w.seller(), etsy, "")).path("can").path("images").asBoolean()).isTrue();

        JsonNode empty = data(read(w.seller(), etsy, "/images"));
        assertThat(empty.path("items")).isEmpty();
        assertThat(empty.path("canEdit").asBoolean()).isTrue();
        assertThat(empty.path("canAdd").asBoolean()).isTrue();
        assertThat(empty.path("max").asInt()).isEqualTo(2);

        JsonNode added = data(upload(w.seller(), etsy, picture("png", 30)));
        assertThat(added.path("outcome").asText()).isEqualTo("DONE");
        JsonNode listed = data(read(w.seller(), etsy, "/images"));
        assertThat(listed.path("items")).hasSize(1);
        JsonNode item = listed.path("items").get(0);
        assertThat(item.path("kind").asText()).isEqualTo("DESIGN");
        assertThat(item.path("mime").asText()).isEqualTo("image/png");
        assertThat(item.path("width").asInt()).isEqualTo(30);
        // the name of the file is never kept
        assertThat(listed.toString()).doesNotContain("evil-name");

        MockHttpServletResponse file = read(w.reviewer(), etsy, "/images/" + item.path("id").asText() + "/file");
        assertThat(file.getStatus()).isEqualTo(200);
        assertThat(file.getContentType()).isEqualTo("image/png");
        assertThat(file.getHeader("Cache-Control")).contains("no-store");
        assertThat(file.getHeader("X-Content-Type-Options")).isEqualTo("nosniff");
        assertThat(file.getContentAsByteArray()).isEqualTo(picture("png", 30));

        // who may only look: they see the list, cannot add or remove
        JsonNode reviewer = data(read(w.reviewer(), etsy, "/images"));
        assertThat(reviewer.path("canEdit").asBoolean()).isFalse();
        assertThat(upload(w.reviewer(), etsy, picture("png", 31)).getStatus()).isEqualTo(403);
        assertThat(send(w.reviewer(), etsy, "/images/" + item.path("id").asText() + "/delete", Map.of()).getStatus()).isEqualTo(403);
        assertThat(read(w.outsider(), etsy, "/images").getStatus()).isEqualTo(404);
        assertThat(read(w.outsider(), etsy, "/images/" + item.path("id").asText() + "/file").getStatus()).isEqualTo(404);

        assertThat(data(send(w.seller(), etsy, "/images/" + item.path("id").asText() + "/delete", Map.of())).path("outcome").asText()).isEqualTo("DONE");
        assertThat(data(read(w.seller(), etsy, "/images")).path("items")).isEmpty();
        assertThat(send(w.seller(), etsy, "/images/" + item.path("id").asText() + "/delete", Map.of()).getStatus()).isEqualTo(404);
    }

    @Test
    void aFileThatIsNoPictureOrIsEmptyOrOneTooManyIsAnAnswerAndNothingIsKept() throws Exception {
        World w = world();
        Listing etsy = etsyListing(w, w.seller(), w.alphaShop(), "ETSY-1", "Blue mug", "Plain.", "gift");
        assertThat(data(upload(w.seller(), etsy, "<?php echo 1;".getBytes(StandardCharsets.UTF_8))).path("outcome").asText()).isEqualTo("REJECTED");
        assertThat(data(upload(w.seller(), etsy, new byte[0])).path("outcome").asText()).isEqualTo("REJECTED");
        assertThat(data(upload(w.seller(), etsy, picture("png", 30))).path("outcome").asText()).isEqualTo("DONE");
        assertThat(data(upload(w.seller(), etsy, picture("jpg", 31))).path("outcome").asText()).isEqualTo("DONE");
        JsonNode full = data(upload(w.seller(), etsy, picture("png", 32)));
        assertThat(full.path("outcome").asText()).isEqualTo("REJECTED");
        assertThat(full.path("notice").asText()).contains("2");
        JsonNode listed = data(read(w.seller(), etsy, "/images"));
        assertThat(listed.path("items")).hasSize(2);
        assertThat(listed.path("canAdd").asBoolean()).isFalse();
    }
}
