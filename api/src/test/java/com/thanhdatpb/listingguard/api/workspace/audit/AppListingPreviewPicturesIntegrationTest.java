package com.thanhdatpb.listingguard.api.workspace.audit;

import static com.thanhdatpb.listingguard.api.console.ConsoleTestSupport.signedIn;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.thanhdatpb.listingguard.api.console.ConsoleAccount;
import com.thanhdatpb.listingguard.api.perf.CountingDataSourceConfig;
import com.thanhdatpb.listingguard.api.perf.QueryCounter;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.SellerAccount;
import java.awt.Color;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;

/**
 * The pictures of the preview of a listing (ADR-121), with the picture store on: mockups in their order, never a design, those of the parent for a child without any of
 * its own, and the budget. The pictures are drawn here.
 */
@Import(CountingDataSourceConfig.class)
@TestPropertySource(properties = {"listing-guard.app.nav.enabled=true", "listing-guard.app.web.enabled=true", "listing-guard.console.mode=workspace",
        "listing-guard.workspace.listing-preview.enabled=true", "listing-guard.workspace.assets.enabled=true", "listing-guard.workspace.image-text.auto-start=false",
        "listing-guard.workspace.rule-profiles.enabled=true"})
class AppListingPreviewPicturesIntegrationTest extends FamilyBase {

    private static final String FOLDER = ImageTextFixtures.folder();

    @DynamicPropertySource
    static void directory(DynamicPropertyRegistry registry) {
        registry.add("listing-guard.workspace.assets.directory", () -> FOLDER);
    }

    @Autowired
    private ObjectMapper json;

    private MockHttpServletResponse read(ConsoleAccount who, String path) throws Exception {
        org.springframework.web.context.request.RequestContextHolder.resetRequestAttributes();
        return mvc.perform(get(path).with(signedIn(userOf(who)))).andReturn().getResponse();
    }

    private JsonNode data(ConsoleAccount who, Listing listing) throws Exception {
        MockHttpServletResponse response = read(who, "/app-api/listings/" + listing.id() + "/preview");
        assertThat(response.getStatus()).isEqualTo(200);
        return json.readTree(response.getContentAsString(StandardCharsets.UTF_8)).path("data");
    }

    private void upload(ConsoleAccount who, Listing listing, String kind, Color color) throws Exception {
        org.springframework.web.context.request.RequestContextHolder.resetRequestAttributes();
        assertThat(mvc.perform(multipart("/app-api/listings/" + listing.id() + "/images")
                .file(new MockMultipartFile("file", "a.png", "image/png", ImageTextFixtures.picture(color)))
                .param("kind", kind).with(signedIn(userOf(who))).with(csrf().asHeader())).andReturn().getResponse().getStatus()).isEqualTo(200);
    }

    @Test
    void theGalleryIsTheMockupsOfTheRowInTheirOrderAndNeverADesign() throws Exception {
        World w = world();
        SellerAccount shop = amazonShop(w, "Amazon Alpha");
        List<Listing> set = family(w, shop, "MUG-P", 2);
        JsonNode empty = data(w.seller(), set.get(1));
        assertThat(empty.path("pictures")).isEmpty();
        assertThat(empty.path("pictureNote").asText()).contains("MUG-P-01");

        List<Color> colors = List.of(Color.RED, Color.GREEN, Color.BLUE, Color.YELLOW, Color.CYAN, Color.PINK, Color.ORANGE);
        upload(w.seller(), set.get(1), "DESIGN", Color.BLACK);
        for (Color color : colors) {
            upload(w.seller(), set.get(1), "MOCKUP", color);
        }
        audit();
        JsonNode page = data(w.seller(), set.get(1));
        assertThat(page.path("pictureNote").isNull()).isTrue();
        assertThat(page.path("pictures")).hasSize(7);
        List<String> kept = new ArrayList<>(jdbc.queryForList("SELECT id::text FROM workspace_listing_asset WHERE listing_id = ? AND kind = 'MOCKUP' ORDER BY position", String.class,
                set.get(1).id()));
        List<String> drawn = new ArrayList<>();
        for (JsonNode picture : page.path("pictures")) {
            drawn.add(picture.path("id").asText());
            assertThat(picture.path("url").asText()).isEqualTo("/app-api/listings/" + set.get(1).id() + "/images/" + picture.path("id").asText() + "/file");
        }
        assertThat(drawn).isEqualTo(kept);
        // what the check says of a picture names it by its number and kind on the pictures tab, where the design is the first
        List<String> named = new ArrayList<>();
        page.path("issues").forEach(issue -> {
            assertThat(issue.path("zone").asText()).isEqualTo("IMAGE");
            assertThat(issue.path("tab").asText()).isEqualTo("IMAGES");
            assertThat(issue.path("marked").asBoolean()).isFalse();
            named.add(issue.path("field").asText());
        });
        assertThat(named).hasSize(8).doesNotHaveDuplicates().allMatch(name -> name.matches(".+ · [1-8] · (Mockup|Design|Thiết kế)"));
        assertThat(named).filteredOn(name -> !name.endsWith("Mockup")).singleElement().asString().contains(" · 1 · ");
        // the address of a picture answers the person who sees the preview and nobody else
        assertThat(read(w.seller(), page.path("pictures").get(0).path("url").asText()).getStatus()).isEqualTo(200);
        assertThat(read(w.outsider(), page.path("pictures").get(0).path("url").asText()).getStatus()).isEqualTo(404);
        // a brother without pictures borrows none of a brother, only of the parent, which has none
        assertThat(data(w.seller(), set.get(2)).path("pictures")).isEmpty();

        org.springframework.web.context.request.RequestContextHolder.resetRequestAttributes();
        var counted = QueryCounter.count(() -> mvc.perform(get("/app-api/listings/" + set.get(1).id() + "/preview").with(signedIn(userOf(w.seller())))).andReturn().getResponse());
        System.out.printf("[query budget] /app-api/listings/{id}/preview, a row with eight pictures: %d statements%n", counted.count());
        assertThat(counted.count()).as(counted.describe()).isLessThanOrEqualTo(15);
    }

    private static List<String> all(JsonNode list, String member) {
        List<String> found = new ArrayList<>();
        list.forEach(entry -> found.add(entry.path(member).asText()));
        return found;
    }

    private List<String> mockups(Listing listing) {
        return jdbc.queryForList("SELECT id::text FROM workspace_listing_asset WHERE listing_id = ? AND kind = 'MOCKUP' ORDER BY position", String.class, listing.id());
    }

    @Test
    void aChildWithoutAMockupIsDrawnWithThoseOfItsParentAndSaysSo() throws Exception {
        World w = world();
        SellerAccount shop = amazonShop(w, "Amazon Alpha");
        List<Listing> set = family(w, shop, "MUG-P", 2);
        Listing parent = set.get(0);
        Listing child = set.get(1);
        upload(w.seller(), parent, "MOCKUP", Color.RED);
        upload(w.seller(), parent, "DESIGN", Color.BLACK);
        upload(w.seller(), parent, "MOCKUP", Color.GREEN);
        // a design of its own is no mockup: the gallery is still the one of the parent
        upload(w.seller(), child, "DESIGN", Color.WHITE);
        audit();

        JsonNode page = data(w.seller(), child);
        assertThat(all(page.path("pictures"), "id")).hasSize(2).isEqualTo(mockups(parent));
        assertThat(all(page.path("pictures"), "url")).allMatch(url -> url.startsWith("/app-api/listings/" + parent.id() + "/images/"));
        assertThat(read(w.seller(), page.path("pictures").get(0).path("url").asText()).getStatus()).isEqualTo(200);
        assertThat(read(w.outsider(), page.path("pictures").get(0).path("url").asText()).getStatus()).isEqualTo(404);
        assertThat(page.path("pictureNote").asText()).contains("MUG-P-01");
        // what the check of the parent says of its two mockups comes with them, by the numbers of the pictures tab of the parent, and leads there; its design is not drawn
        List<JsonNode> own = new ArrayList<>();
        List<JsonNode> lent = new ArrayList<>();
        page.path("issues").forEach(issue -> (issue.path("row").asText().equals(child.id().toString()) ? own : lent).add(issue));
        assertThat(own).singleElement().satisfies(issue -> assertThat(issue.path("field").asText()).contains(" · 1 · ").doesNotContain("Mockup"));
        assertThat(lent).hasSize(2).allSatisfy(issue -> {
            assertThat(issue.path("row").asText()).isEqualTo(parent.id().toString());
            assertThat(issue.path("zone").asText()).isEqualTo("IMAGE");
            assertThat(issue.path("tab").asText()).isEqualTo("IMAGES");
            assertThat(issue.path("marked").asBoolean()).isFalse();
        });
        assertThat(lent.get(0).path("field").asText()).contains(" · 1 · Mockup · ");
        assertThat(lent.get(1).path("field").asText()).contains(" · 3 · Mockup · ");
        assertThat(all(page.path("issues"), "number")).containsExactly("1", "2", "3");
        // the pictures of the parent alone, for the parent
        JsonNode head = json.readTree(read(w.seller(), "/app-api/listings/" + parent.id() + "/preview?row=" + parent.id()).getContentAsString(StandardCharsets.UTF_8)).path("data");
        assertThat(all(head.path("pictures"), "id")).isEqualTo(mockups(parent));
        assertThat(head.path("pictureNote").isNull()).isTrue();

        org.springframework.web.context.request.RequestContextHolder.resetRequestAttributes();
        var counted = QueryCounter.count(() -> mvc.perform(get("/app-api/listings/" + child.id() + "/preview").with(signedIn(userOf(w.seller())))).andReturn().getResponse());
        System.out.printf("[query budget] /app-api/listings/{id}/preview, a row with the pictures of its parent: %d statements%n", counted.count());
        assertThat(counted.count()).as(counted.describe()).isLessThanOrEqualTo(15);

        // one mockup of its own replaces them all, and nothing of the parent is said any more
        upload(w.seller(), child, "MOCKUP", Color.BLUE);
        audit();
        JsonNode alone = data(w.seller(), child);
        assertThat(all(alone.path("pictures"), "id")).hasSize(1).isEqualTo(mockups(child));
        assertThat(alone.path("pictureNote").isNull()).isTrue();
        assertThat(alone.path("check").path("sharedLine").isNull()).isTrue();
        assertThat(all(alone.path("issues"), "row")).isNotEmpty().allMatch(child.id().toString()::equals);
    }

    @Test
    void theBorrowedPicturesAreCalledFineOnlyWhenTheCheckOfTheParentWasFull() throws Exception {
        World w = world();
        SellerAccount shop = amazonShop(w, "Amazon Alpha");
        List<Listing> set = family(w, shop, "MUG-P", 1);
        upload(w.seller(), set.get(0), "MOCKUP", Color.RED);
        audit();
        jdbc.update("DELETE FROM workspace_listing_finding WHERE client_id = ?", w.client());
        jdbc.update("UPDATE workspace_listing_audit SET error_count = 0, warning_count = 0, state = 'CLEAN', trademark_reason = 'RAN' WHERE client_id = ?", w.client());
        JsonNode fine = data(w.seller(), set.get(1)).path("check");
        assertThat(fine.path("state").asText()).isEqualTo("CURRENT");
        assertThat(fine.path("level").path("code").asText()).isEqualTo("OK");
        assertThat(fine.path("sharedLine").isNull()).isTrue();

        // the parent was checked before the rules of the project changed, was not checked in full, was checked before its pictures changed, or was never checked
        for (String state : List.of("UPDATE workspace_listing_audit SET rule_profile_version = rule_profile_version + 1 WHERE listing_id = ?",
                "UPDATE workspace_listing_audit SET rule_profile_version = rule_profile_version - 1, state = 'INCOMPLETE' WHERE listing_id = ?",
                "UPDATE workspace_listing_audit SET state = 'CLEAN', readings_hash = repeat('0', 64) WHERE listing_id = ?", "DELETE FROM workspace_listing_audit WHERE listing_id = ?")) {
            jdbc.update(state, set.get(0).id());
            JsonNode check = data(w.seller(), set.get(1)).path("check");
            assertThat(check.path("state").asText()).as(state).isEqualTo("CURRENT");
            assertThat(check.path("level").isNull()).as(state).isTrue();
            assertThat(check.path("sharedLine").asText()).as(state).isNotBlank();
        }
    }
}
