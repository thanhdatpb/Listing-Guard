package com.thanhdatpb.listingguard.api.workspace.audit;

import static com.thanhdatpb.listingguard.api.console.ConsoleTestSupport.signedIn;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.thanhdatpb.listingguard.api.console.ConsoleAccount;
import com.thanhdatpb.listingguard.api.perf.CountingDataSourceConfig;
import com.thanhdatpb.listingguard.api.perf.QueryCounter;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.SellerAccount;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.TestPropertySource;

/**
 * {@code /app-api/listings/{id}/preview} and its frame (ADR-121), with the picture store off: who may see it, what is drawn of a single listing, a set, a child and
 * an Etsy listing, the variants, the button of an Amazon page, the places of the findings, a check that is out of date, the budget, and the headers of the frame.
 * Everything is synthetic.
 */
@Import(CountingDataSourceConfig.class)
@TestPropertySource(properties = {"listing-guard.app.nav.enabled=true", "listing-guard.app.web.enabled=true", "listing-guard.console.mode=workspace",
        "listing-guard.workspace.listing-preview.enabled=true"})
class AppListingPreviewIntegrationTest extends VariationsBase {

    @Autowired
    private ObjectMapper json;

    private MockHttpServletResponse read(ConsoleAccount who, String path) throws Exception {
        org.springframework.web.context.request.RequestContextHolder.resetRequestAttributes();
        return mvc.perform(get(path).with(signedIn(userOf(who)))).andReturn().getResponse();
    }

    private JsonNode data(ConsoleAccount who, String path) throws Exception {
        MockHttpServletResponse response = read(who, path);
        assertThat(response.getStatus()).as(path + " " + response.getContentAsString(StandardCharsets.UTF_8)).isEqualTo(200);
        return json.readTree(response.getContentAsString(StandardCharsets.UTF_8)).path("data");
    }

    private static String preview(Listing listing) {
        return "/app-api/listings/" + listing.id() + "/preview";
    }

    private static List<String> texts(JsonNode list, String member) {
        List<String> found = new ArrayList<>();
        list.forEach(entry -> found.add(member == null ? entry.asText() : entry.path(member).asText()));
        return found;
    }

    /** The text of a mark as the frame cuts it: the units from start to end of the text the mark names. */
    private static String marked(JsonNode preview, JsonNode mark) {
        JsonNode text = preview.path("product").path(mark.path("field").asText());
        String whole = text.isArray() ? text.get(mark.path("index").asInt()).asText() : text.asText();
        return whole.substring(mark.path("start").asInt(), mark.path("end").asInt());
    }

    @Test
    void aSetIsDrawnRowByRowWithTheFieldsItsGridDoesNotShow() throws Exception {
        World w = world();
        SellerAccount shop = amazonShop(w, "Amazon Alpha");
        List<Listing> set = family(w, shop, "MUG-P", 3);

        // the set opens at its first child: the parent has no price and is not sold, and stays a row to choose
        JsonNode opened = data(w.seller(), preview(set.get(0)));
        assertThat(opened.path("row").asText()).isEqualTo(set.get(1).id().toString());
        assertThat(opened.path("product").path("price").asText()).isEqualTo("12.50");
        JsonNode parent = data(w.seller(), preview(set.get(0)) + "?row=" + set.get(0).id());
        assertThat(parent.path("marketplace").asText()).isEqualTo("AMAZON");
        assertThat(parent.path("row").asText()).isEqualTo(set.get(0).id().toString());
        assertThat(texts(parent.path("rows"), "sku")).containsExactly("MUG-P", "MUG-P-01", "MUG-P-02", "MUG-P-03");
        assertThat(parent.path("rows").get(0).path("parent").asBoolean()).isTrue();
        assertThat(parent.path("rows").get(1).path("name").asText()).isEqualTo("Red / S1");
        assertThat(parent.path("product").path("title").asText()).isEqualTo("Plain mug");
        assertThat(parent.path("product").path("price").isNull()).isTrue();
        // a parent is not sold, so the price it does not have is not asked for
        assertThat(texts(parent.path("missing"), "field")).isEmpty();
        // a mug is a thing for the home; the three layouts are the person's to choose
        assertThat(parent.path("layout").asText()).isEqualTo("HOME_VERTICAL");
        assertThat(texts(parent.path("layouts"), "code")).containsExactly("CLOTHING", "HOME_VERTICAL", "HOME_HORIZONTAL");

        // the address of a child draws the child; the page of the set with the child as its row draws the same
        JsonNode child = data(w.seller(), preview(set.get(1)));
        assertThat(child).isEqualTo(data(w.seller(), preview(set.get(0)) + "?row=" + set.get(1).id()));
        assertThat(child.path("id").asText()).isEqualTo(set.get(0).id().toString());
        JsonNode product = child.path("product");
        assertThat(product.path("title").asText()).isEqualTo("Plain mug Red S1");
        assertThat(product.path("price").asText()).isEqualTo("12.50");
        assertThat(product.path("brand").asText()).isEqualTo("Zeta Brand");
        assertThat(product.path("seller").asText()).isEqualTo("Amazon Alpha");
        assertThat(texts(product.path("bullets"), null)).containsExactly("Holds hot drinks", "Easy to wash");
        assertThat(product.path("description").asText()).isEqualTo("A plain mug for everyday use.");
        assertThat(product.path("searchTerms").asText()).isEqualTo("mug cup kitchen");
        assertThat(texts(product.path("attributes"), "name")).containsExactly("Color", "Size");
        assertThat(product.path("marketplaceId").isNull()).as("no ASIN is made up").isTrue();
        // the real colours and the real size, the ones of the row chosen
        assertThat(texts(child.path("variants"), "code")).containsExactly("COLOR", "SIZE");
        assertThat(texts(child.path("variants").get(0).path("items"), "name")).containsExactly("Red", "Blue", "Green");
        assertThat(texts(child.path("variants").get(0).path("items"), "selected")).containsExactly("true", "false", "false");
        assertThat(texts(child.path("variants").get(1).path("items"), "name")).containsExactly("S1");
        // the picture store is off: the gallery is empty and says why
        assertThat(child.path("pictures")).isEmpty();
        assertThat(child.path("pictureNote").asText()).isNotBlank();
        child.path("labels").forEach(label -> assertThat(label.asText()).isNotBlank());
        // the page of the set names its rows the same way, for the chooser of its pictures
        assertThat(texts(data(w.seller(), "/app-api/listings/" + set.get(0).id()).path("rows"), "name")).containsExactly("", "Red / S1", "Blue / S1", "Green / S1");
    }

    @Test
    void theButtonOfAnAmazonPageFollowsTheCustomizeFileOfTheAccount() throws Exception {
        World w = world();
        SellerAccount shop = amazonShop(w, "Amazon Alpha");
        List<Listing> set = family(w, shop, "MUG-P", 2);

        // no Customize file was ever read: nobody can tell, the button stays as it is and a line says so
        JsonNode unknown = data(w.seller(), preview(set.get(1)));
        assertThat(unknown.path("product").path("customized").isNull()).isTrue();
        assertThat(unknown.path("buttonNote").asText()).isNotBlank();

        importCustom(w, shop, List.of(List.of("MUG-P-01", "Front", "Your name"), List.of("MUG-P-02", "", "")));
        JsonNode customized = data(w.seller(), preview(set.get(1)));
        assertThat(customized.path("product").path("customized").asBoolean()).isTrue();
        assertThat(customized.path("buttonNote").isNull()).isTrue();
        // a row that holds nothing but the SKU customizes nothing
        JsonNode plain = data(w.seller(), preview(set.get(2)));
        assertThat(plain.path("product").path("customized").isBoolean()).isTrue();
        assertThat(plain.path("product").path("customized").asBoolean()).isFalse();
        assertThat(plain.path("buttonNote").isNull()).isTrue();
        assertThat(data(w.seller(), preview(set.get(0)) + "?row=" + set.get(0).id()).path("product").path("customized").asBoolean()).as("a set with a child that is").isTrue();

        // the question is one of Amazon
        JsonNode etsy = data(w.seller(), preview(etsyListing(w, w.seller(), w.alphaShop(), "ETSY-1", "Blue mug", "Plain.", "gift")));
        assertThat(etsy.path("product").path("customized").isNull()).isTrue();
        assertThat(etsy.path("buttonNote").isNull()).isTrue();
    }

    @Test
    void whatTheMarketplaceShowsElsewhereIsHandedOverInFull() throws Exception {
        World w = world();
        Map<String, String> typed = new java.util.LinkedHashMap<>(Map.of("sku", "ETSY-1", "title", "Blue mug", "description", "Plain.", "tags", "gift", "price", "19.99",
                "quantity", "5", "who_made", "i_did", "when_made", "made_to_order"));
        typed.put("category", "Home & Living > Kitchen & Dining > Drinkware > Mugs");
        typed.put("personalization", "Type the name to print.");
        JsonNode etsy = data(w.seller(), preview(editor.create(actorOf(w.seller()), w.alphaShop().id(), typed)));
        assertThat(texts(etsy.path("product").path("place"), null)).containsExactly("Home & Living", "Kitchen & Dining", "Drinkware", "Mugs");
        assertThat(etsy.path("product").path("personalization").asText()).isEqualTo("Type the name to print.");

        SellerAccount shop = amazonShop(w, "Amazon Alpha");
        List<String> columns = new ArrayList<>(COLUMNS);
        columns.add("item_highlights");
        Map<String, String> row = child("LONE-1", "", "Red", "S");
        row.put("parent_child", "");
        row.put("item_highlights", "Dishwasher safe");
        importFile(w.team(), shop, flatFile(columns, List.of(row(columns, row))));
        JsonNode amazon = data(w.lead(), preview(bySku(w.team(), shop, "LONE-1")));
        assertThat(amazon.path("product").path("itemHighlights").asText()).isEqualTo("Dishwasher safe");
        assertThat(amazon.path("product").path("personalization").isNull()).isTrue();
        assertThat(amazon.path("labels").path("itemHighlights").asText()).isNotBlank();
    }

    @Test
    void childrenWhoseColumnsDoNotTellThemApartAreNamedByTheirSku() throws Exception {
        World w = world();
        SellerAccount shop = amazonShop(w, "Amazon Alpha");
        importRows(w, shop, List.of(parent("TW-P"), child("TW-1", "TW-P", "Red", "S"), child("TW-2", "TW-P", "Blue", ""), child("TW-3", "TW-P", "Red", "M"),
                child("TW-4", "TW-P", "Red", "M")));
        JsonNode set = data(w.lead(), preview(bySku(w.team(), shop, "TW-2")));

        assertThat(texts(set.path("variants"), "code")).containsExactly("COLOR", "SIZE", "SKU");
        assertThat(texts(set.path("variants").get(0).path("items"), "name")).containsExactly("Red");
        assertThat(texts(set.path("variants").get(1).path("items"), "name")).containsExactly("S");
        assertThat(texts(set.path("variants").get(2).path("items"), "name")).containsExactly("TW-2", "TW-3", "TW-4");
        assertThat(texts(set.path("variants").get(2).path("items"), "selected")).containsExactly("true", "false", "false");
        assertThat(texts(set.path("rows"), "name")).containsExactly("", "Red / S", "", "", "");
    }

    @Test
    void whoMayNotSeeTheListingFindsNoPreviewAndARowOfAnotherSetIsNotThere() throws Exception {
        World w = world();
        SellerAccount shop = amazonShop(w, "Amazon Alpha");
        List<Listing> set = family(w, shop, "MUG-P", 1);
        Listing etsy = etsyListing(w, w.seller(), w.alphaShop(), "ETSY-1", "Blue mug", "Plain.", "gift");
        World other = world();

        assertThat(read(w.outsider(), preview(set.get(0))).getStatus()).isEqualTo(404);
        assertThat(read(w.outsider(), preview(etsy)).getStatus()).isEqualTo(404);
        assertThat(read(other.owner(), preview(set.get(0))).getStatus()).as("another client").isEqualTo(404);
        assertThat(read(w.seller(), "/app-api/listings/" + UUID.randomUUID() + "/preview").getStatus()).isEqualTo(404);
        assertThat(read(w.seller(), preview(set.get(0)) + "?row=" + etsy.id()).getStatus()).isEqualTo(404);
        assertThat(read(w.seller(), preview(set.get(0)) + "?row=nonsense").getStatus()).isEqualTo(400);
        assertThat(read(w.reviewer(), preview(set.get(0))).getStatus()).isEqualTo(200);
        assertThat(data(w.seller(), "/app-api/listings/" + set.get(0).id()).path("can").path("preview").asBoolean()).isTrue();
        assertThat(json.readTree(read(w.seller(), "/app-api/nav").getContentAsString(StandardCharsets.UTF_8)).path("nav").path("screens").path("PREVIEW_STUDIO")
                .asBoolean()).isTrue();
    }

    @Test
    void aFindingIsMarkedAtItsPlaceInTheTagTheTitleAndTheBulletOfTheRow() throws Exception {
        World w = world();
        watch(w.team(), "Zorvex Quilt");
        // one column of tags, cut at its commas with the spaces around them left out: the place is counted in the tag
        Listing etsy = etsyListing(w, w.seller(), w.alphaShop(), "ETSY-1", "Café 🎁 Zorvex Quilt mug", "Plain.", " blue mug ,, a Zorvex Quilt gift , cup");
        SellerAccount shop = amazonShop(w, "Amazon Alpha");
        Map<String, String> row = child("LONE-1", "", "Red", "S");
        row.put("parent_child", "");
        row.put("bullet_point1", "");
        row.put("bullet_point2", "Fits a Zorvex Quilt cover");
        row.put("brand_name", "");
        importRows(w, shop, List.of(row));
        audit();

        JsonNode page = data(w.lead(), preview(etsy));
        assertThat(page.path("marketplace").asText()).isEqualTo("ETSY");
        assertThat(page.path("layout").isNull()).isTrue();
        assertThat(page.path("layouts")).isEmpty();
        assertThat(page.path("variants")).isEmpty();
        assertThat(texts(page.path("product").path("tags"), null)).containsExactly("blue mug", "a Zorvex Quilt gift", "cup");
        assertThat(texts(page.path("product").path("place"), null)).containsExactly("Mugs");
        assertThat(texts(page.path("missing"), "field")).containsExactly("materials");
        assertThat(texts(page.path("marks"), "field")).contains("title", "tags");
        page.path("marks").forEach(mark -> assertThat(marked(page, mark)).isEqualTo("Zorvex Quilt"));
        page.path("issues").forEach(issue -> {
            assertThat(issue.path("zone").asText()).isEqualTo("TEXT");
            assertThat(issue.path("tab").asText()).isEqualTo("CONTENT");
            assertThat(issue.path("row").asText()).isEqualTo(etsy.id().toString());
            assertThat(issue.path("level").asText()).isIn("WATCH", "FIX");
            assertThat(issue.path("levelLabel").asText()).isIn("Nên xem", "Cần sửa ngay", "Take a look", "Worth a look", "Fix now");
        });
        assertThat(page.path("check").path("state").asText()).isIn("CURRENT", "PARTIAL");
        assertThat(page.path("check").path("level").path("code").asText()).isEqualTo("FIX");

        JsonNode lone = data(w.lead(), preview(bySku(w.team(), shop, "LONE-1")));
        assertThat(lone.path("rows")).hasSize(1);
        assertThat(lone.path("rows").get(0).path("parent").asBoolean()).isFalse();
        assertThat(lone.path("variants")).as("a listing that stands alone has no variants").isEmpty();
        assertThat(texts(lone.path("missing"), "field")).containsExactly("brand");
        assertThat(texts(lone.path("marks"), "field")).contains("bullets");
        lone.path("marks").forEach(mark -> assertThat(marked(lone, mark)).isEqualTo("Zorvex Quilt"));
    }

    @Test
    void aCheckThatIsOldOrMissingOrNotFullIsNeverCalledFine() throws Exception {
        World w = world();
        SellerAccount shop = amazonShop(w, "Amazon Alpha");
        Listing child = family(w, shop, "MUG-P", 1).get(1);
        jdbc.update("DELETE FROM workspace_listing_finding WHERE client_id = ?", w.client());
        jdbc.update("DELETE FROM workspace_listing_audit WHERE client_id = ?", w.client());
        JsonNode none = data(w.seller(), preview(child)).path("check");
        assertThat(none.path("state").asText()).isEqualTo("NONE");
        assertThat(none.path("level").isNull()).isTrue();

        audit();
        jdbc.update("DELETE FROM workspace_listing_finding WHERE client_id = ?", w.client());
        jdbc.update("UPDATE workspace_listing_audit SET error_count = 0, warning_count = 0, state = 'CLEAN', trademark_reason = 'RAN' WHERE client_id = ?", w.client());
        JsonNode clean = data(w.seller(), preview(child)).path("check");
        assertThat(clean.path("state").asText()).isEqualTo("CURRENT");
        assertThat(clean.path("level").path("code").asText()).isEqualTo("OK");

        jdbc.update("UPDATE workspace_listing_audit SET state = 'INCOMPLETE' WHERE client_id = ?", w.client());
        JsonNode partial = data(w.seller(), preview(child)).path("check");
        assertThat(partial.path("state").asText()).isEqualTo("PARTIAL");
        assertThat(partial.path("level").isNull()).isTrue();

        jdbc.update("UPDATE workspace_listing_audit SET input_hash = repeat('0', 64) WHERE client_id = ?", w.client());
        JsonNode stale = data(w.seller(), preview(child));
        assertThat(stale.path("check").path("state").asText()).isEqualTo("STALE");
        assertThat(stale.path("check").path("line").asText()).isNotBlank();
        assertThat(stale.path("check").path("level").isNull()).isTrue();
        assertThat(stale.path("marks")).isEmpty();
    }

    @Test
    void thePreviewStaysWithinTheBudgetOfStatementsAndSize() throws Exception {
        World w = world();
        watch(w.team(), "Plain mug");
        SellerAccount shop = amazonShop(w, "Amazon Alpha");
        List<Listing> set = family(w, shop, "MUG-P", 150);
        audit();
        for (Listing listing : List.of(set.get(0), set.get(7))) {
            org.springframework.web.context.request.RequestContextHolder.resetRequestAttributes();
            var counted = QueryCounter.count(() -> mvc.perform(get(preview(listing)).with(signedIn(userOf(w.seller())))).andReturn().getResponse());
            assertThat(counted.result().getStatus()).isEqualTo(200);
            System.out.printf("[query budget] /app-api/listings/{id}/preview, a row of 151: %d statements, %d bytes%n", counted.count(),
                    counted.result().getContentAsByteArray().length);
            assertThat(counted.count()).as(counted.describe()).isLessThanOrEqualTo(15);
            assertThat(counted.result().getContentAsByteArray().length).isLessThan(150_000);
        }
    }

    @Test
    void theFrameIsForPeopleWhoSignedIn() throws Exception {
        org.springframework.web.context.request.RequestContextHolder.resetRequestAttributes();
        MockHttpServletResponse nobody = mvc.perform(get("/app/preview-frame")).andReturn().getResponse();
        assertThat(nobody.getStatus()).isEqualTo(302);
        assertThat(nobody.getRedirectedUrl()).as("the sign-in page, not a page to come back to").isEqualTo("/");
        // the page beside it keeps what every page has
        MockHttpServletResponse page = read(world().seller(), "/app/listings");
        assertThat(page.getHeader("X-Frame-Options")).isEqualTo("DENY");
        assertThat(page.getHeader("Content-Security-Policy")).contains("frame-ancestors 'none'");
    }

    @Test
    @DisabledIfSystemProperty(named = "skip.web", matches = "true")
    void onlyThePageOfTheFrameMayBeHeldAndOnlyByTheApplication() throws Exception {
        MockHttpServletResponse frame = read(world().seller(), "/app/preview-frame");
        assertThat(frame.getStatus()).isEqualTo(200);
        assertThat(frame.getContentType()).startsWith("text/html");
        assertThat(frame.getHeader("X-Frame-Options")).isEqualTo("SAMEORIGIN");
        assertThat(frame.getHeader("Cache-Control")).isEqualTo("no-cache");
        assertThat(frame.getHeader("Content-Security-Policy")).isEqualTo("default-src 'self'; script-src 'self'; style-src 'self'; img-src 'self' data: blob:; "
                + "connect-src 'self'; font-src 'self'; frame-ancestors 'self'; base-uri 'self'; form-action 'self'; object-src 'none'");
        for (String path : List.of("/app/listings", "/app/index.html", "/app-api/nav")) {
            assertThat(read(world().seller(), path).getHeader("X-Frame-Options")).as(path).isEqualTo("DENY");
        }
        assertThat(read(world().seller(), "/app/preview.html").getStatus()).as("no second address").isEqualTo(404);
    }
}
