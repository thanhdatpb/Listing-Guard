package com.thanhdatpb.listingguard.api.workspace.audit;

import static com.thanhdatpb.listingguard.api.console.ConsoleTestSupport.signedIn;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.thanhdatpb.listingguard.api.console.ConsoleAccount;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.SellerAccount;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.TestPropertySource;

/**
 * The tools of {@code /app-api/listings/{id}}: ready to export and back to a draft with the gate of the Console, the person responsible, the columns of the grid
 * and the preview of an operation on a column (ADR-094, step 7c). Every account, listing and text is synthetic.
 */
@TestPropertySource(properties = {"listing-guard.app.nav.enabled=true", "listing-guard.app.web.enabled=true", "listing-guard.console.mode=workspace"})
class AppListingToolsIntegrationTest extends FamilyBase {

    @Autowired
    private ObjectMapper json;

    private static void nextRequest() {
        org.springframework.web.context.request.RequestContextHolder.resetRequestAttributes();
    }

    private JsonNode page(ConsoleAccount who, Listing listing) throws Exception {
        nextRequest();
        MockHttpServletResponse response = mvc.perform(get("/app-api/listings/" + listing.id()).with(signedIn(userOf(who)))).andReturn().getResponse();
        assertThat(response.getStatus()).isEqualTo(200);
        return json.readTree(response.getContentAsString(StandardCharsets.UTF_8)).path("data");
    }

    private MockHttpServletResponse send(ConsoleAccount who, Listing listing, String action, Object body) throws Exception {
        nextRequest();
        return mvc.perform(post("/app-api/listings/" + listing.id() + "/" + action).contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body))
                .with(signedIn(userOf(who))).with(csrf().asHeader())).andReturn().getResponse();
    }

    private JsonNode answer(ConsoleAccount who, Listing listing, String action, Object body) throws Exception {
        MockHttpServletResponse response = send(who, listing, action, body);
        assertThat(response.getStatus()).as(action + " " + response.getContentAsString(StandardCharsets.UTF_8)).isEqualTo(200);
        assertThat(response.getHeader("Cache-Control")).contains("no-store");
        return json.readTree(response.getContentAsString(StandardCharsets.UTF_8)).path("data");
    }

    private List<String> statuses(List<Listing> set) {
        return set.stream().map(listing -> fresh(listing).status().name()).toList();
    }

    private static Map<String, Object> status(String to) {
        return Map.of("to", to, "open", false, "reason", "");
    }

    private static Map<String, Object> operation(String op, String column, String value, String template, String row) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("op", op);
        body.put("column", column);
        body.put("value", value);
        body.put("template", template);
        body.put("row", row);
        body.put("edit", Map.of("rows", List.of()));
        return body;
    }

    @Test
    void aSetNobodyCheckedIsHeldBackAndTheAnswerSaysSoWithNothingWritten() throws Exception {
        World w = world();
        SellerAccount shop = amazonShop(w, "Amazon Alpha");
        List<Listing> set = family(w, shop, "MUG-P", 2);
        jdbc.update("DELETE FROM workspace_listing_finding WHERE client_id = ?", w.client());
        jdbc.update("DELETE FROM workspace_listing_audit WHERE client_id = ?", w.client());

        JsonNode view = page(w.seller(), set.get(0));
        assertThat(view.path("gate").path("active").asBoolean()).isTrue();
        assertThat(view.path("gate").path("lines").size()).isEqualTo(3);
        assertThat(view.path("gate").path("reasonMax").asInt()).isEqualTo(500);

        JsonNode held = answer(w.seller(), set.get(0), "status", status("READY"));
        assertThat(held.path("outcome").asText()).isEqualTo("BLOCKED");
        assertThat(held.path("notice").asText()).contains("3");
        assertThat(statuses(set)).containsOnly("DRAFT");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM workspace_family_save WHERE client_id = ? AND kind = 'STATUS'", Long.class, w.client())).isZero();
    }

    @Test
    void aSetWhoseEveryListingPassesGoesReadyAsAWholeAndBackToADraftAsAWhole() throws Exception {
        World w = world();
        SellerAccount shop = amazonShop(w, "Amazon Alpha");
        List<Listing> set = family(w, shop, "MUG-P", 3);
        audit();
        jdbc.update("UPDATE workspace_listing_audit SET error_count = 0, state = 'CLEAN', trademark_reason = 'RAN' WHERE client_id = ?", w.client());

        assertThat(page(w.seller(), set.get(0)).path("can").path("status").asBoolean()).as("nobody reviews this project").isTrue();
        assertThat(answer(w.seller(), set.get(0), "status", status("READY")).path("outcome").asText()).isEqualTo("DONE");
        assertThat(statuses(set)).containsOnly("READY_TO_EXPORT");
        assertThat(page(w.seller(), set.get(0)).path("header").path("status").path("code").asText()).isEqualTo("READY");
        // a set that is ready is not made ready again: a refusal with words, nothing written
        JsonNode again = answer(w.seller(), set.get(0), "status", status("READY"));
        assertThat(again.path("outcome").asText()).isEqualTo("REJECTED");
        assertThat(again.path("notice").asText()).isNotBlank();

        JsonNode back = answer(w.seller(), set.get(0), "status", status("DRAFT"));
        assertThat(back.path("outcome").asText()).isEqualTo("DONE");
        assertThat(back.path("notice").asText()).contains("4");
        assertThat(statuses(set)).containsOnly("DRAFT");
        // anything but the two words is not a request this page could have made
        assertThat(send(w.seller(), set.get(0), "status", status("LIVE")).getStatus()).isEqualTo(400);
    }

    @Test
    void whatTheGateHoldsBackIsOpenedOnlyByWhoMayWithAReason() throws Exception {
        World w = world();
        SellerAccount shop = amazonShop(w, "Amazon Alpha");
        List<Listing> set = family(w, shop, "MUG-P", 3);
        watch(w.team(), "Zetamark");
        Listing bad = fresh(set.get(2));
        Map<String, String> typed = new LinkedHashMap<>(bad.data());
        typed.put("item_name", "Zetamark mug");
        editor.save(actorOf(w.seller()), bad.id(), bad.version(), typed);
        audit();
        jdbc.update("UPDATE workspace_listing_audit SET trademark_reason = 'RAN' WHERE client_id = ? AND error_count = 0", w.client());
        jdbc.update("UPDATE workspace_listing_audit SET state = 'CLEAN' WHERE client_id = ? AND error_count = 0", w.client());

        assertThat(page(w.seller(), set.get(0)).path("can").path("openGate").asBoolean()).isFalse();
        assertThat(page(w.lead(), set.get(0)).path("can").path("openGate").asBoolean()).isTrue();
        assertThat(answer(w.seller(), set.get(0), "status", status("READY")).path("outcome").asText()).isEqualTo("BLOCKED");
        // a seller may not open the block, whatever they write
        Map<String, Object> open = Map.of("to", "READY", "open", true, "reason", "I know");
        assertThat(answer(w.seller(), set.get(0), "status", open).path("outcome").asText()).isNotEqualTo("DONE");
        assertThat(statuses(set)).containsOnly("DRAFT");
        // the lead may, with a reason, and then every listing moves
        JsonNode opened = answer(w.lead(), set.get(0), "status", Map.of("to", "READY", "open", true, "reason", "The mark is ours"));
        assertThat(opened.path("outcome").asText()).isEqualTo("DONE");
        assertThat(statuses(set)).containsOnly("READY_TO_EXPORT");
    }

    @Test
    void aListingThatStandsAloneGoesReadyAndBackAndNobodyElseMovesIt() throws Exception {
        World w = world();
        Listing etsy = etsyListing(w, w.seller(), w.alphaShop(), "ETSY-1", "Blue mug", "Plain.", "gift");
        audit();
        jdbc.update("UPDATE workspace_listing_audit SET error_count = 0, state = 'CLEAN', trademark_reason = 'RAN' WHERE client_id = ?", w.client());

        assertThat(send(w.reviewer(), etsy, "status", status("READY")).getStatus()).isEqualTo(403);
        assertThat(send(w.outsider(), etsy, "status", status("READY")).getStatus()).isEqualTo(404);
        assertThat(fresh(etsy).status().name()).isEqualTo("DRAFT");
        assertThat(answer(w.seller(), etsy, "status", status("READY")).path("outcome").asText()).isEqualTo("DONE");
        assertThat(fresh(etsy).status().name()).isEqualTo("READY_TO_EXPORT");
        assertThat(answer(w.seller(), etsy, "status", status("DRAFT")).path("outcome").asText()).isEqualTo("DONE");
        assertThat(fresh(etsy).status().name()).isEqualTo("DRAFT");
        // it was a draft: there is nothing to send back
        assertThat(answer(w.seller(), etsy, "status", status("DRAFT")).path("outcome").asText()).isEqualTo("REJECTED");
    }

    @Test
    void thePersonResponsibleIsOneForTheWholeSetAndOnlyWhoMayChangeItChangesIt() throws Exception {
        World w = world();
        SellerAccount shop = amazonShop(w, "Amazon Alpha");
        List<Listing> set = family(w, shop, "MUG-P", 3);
        String other = w.otherSeller().getId().toString();

        assertThat(page(w.seller(), set.get(0)).path("owners").size()).isZero();
        JsonNode owners = page(w.lead(), set.get(0)).path("owners");
        assertThat(owners.size()).isPositive();
        assertThat(owners.toString()).contains(other);

        assertThat(send(w.seller(), set.get(0), "owner", Map.of("owner", other, "version", 0)).getStatus()).isEqualTo(403);
        assertThat(send(w.outsider(), set.get(0), "owner", Map.of("owner", other, "version", 0)).getStatus()).isEqualTo(404);
        JsonNode done = answer(w.lead(), set.get(0), "owner", Map.of("owner", other, "version", 0));
        assertThat(done.path("outcome").asText()).isEqualTo("DONE");
        assertThat(done.path("notice").asText()).contains("4");
        for (Listing listing : set) {
            assertThat(fresh(listing).ownerAccountId()).as(listing.sku()).isEqualTo(w.otherSeller().getId());
        }
        assertThat(page(w.lead(), set.get(0)).path("header").path("ownerId").asText()).isEqualTo(other);
        // a person who may not be responsible in the project is refused with words, and nobody changes
        JsonNode refused = answer(w.lead(), set.get(0), "owner", Map.of("owner", w.outsider().getId().toString(), "version", 0));
        assertThat(refused.path("outcome").asText()).isEqualTo("REJECTED");
        assertThat(fresh(set.get(2)).ownerAccountId()).isEqualTo(w.otherSeller().getId());
        // nobody at all
        assertThat(answer(w.lead(), set.get(0), "owner", Map.of("owner", "", "version", 0)).path("outcome").asText()).isEqualTo("DONE");
        assertThat(fresh(set.get(1)).ownerAccountId()).isNull();
        assertThat(send(w.lead(), set.get(0), "owner", Map.of("owner", "not-an-id", "version", 0)).getStatus()).isEqualTo(400);
    }

    @Test
    void theOwnerOfAListingThatStandsAloneIsChangedWithTheVersionOfThePage() throws Exception {
        World w = world();
        Listing etsy = etsyListing(w, w.seller(), w.alphaShop(), "ETSY-1", "Blue mug", "Plain.", "gift");
        long version = page(w.lead(), etsy).path("rows").get(0).path("version").asLong();
        String other = w.otherSeller().getId().toString();

        assertThat(answer(w.lead(), etsy, "owner", Map.of("owner", other, "version", version)).path("outcome").asText()).isEqualTo("DONE");
        assertThat(fresh(etsy).ownerAccountId()).isEqualTo(w.otherSeller().getId());
        // the page was made from a version that is not the listing's any more: a conflict, nothing written
        assertThat(answer(w.lead(), etsy, "owner", Map.of("owner", w.seller().getId().toString(), "version", version)).path("outcome").asText()).isEqualTo("CONFLICT");
        assertThat(fresh(etsy).ownerAccountId()).isEqualTo(w.otherSeller().getId());
    }

    @Test
    void theColumnsAPersonAddsToTheGridAreKeptForThemAndOnlyTheOnesTheTemplateHas() throws Exception {
        World w = world();
        SellerAccount shop = amazonShop(w, "Amazon Alpha");
        List<Listing> set = family(w, shop, "MUG-P", 2);

        JsonNode before = page(w.seller(), set.get(0));
        JsonNode choices = before.path("choices");
        assertThat(choices.size()).isPositive();
        // the standard fields are in every grid and cannot be left out; the others are the person's to add
        JsonNode extra = null;
        for (JsonNode choice : choices) {
            if (choice.path("fixed").asBoolean()) {
                assertThat(choice.path("shown").asBoolean()).isTrue();
            } else if (extra == null) {
                extra = choice;
            }
        }
        assertThat(extra).isNotNull();
        String key = extra.path("key").asText();
        assertThat(extra.path("shown").asBoolean()).isFalse();
        assertThat(before.path("columns").toString()).doesNotContain("\"key\":\"" + key + "\"");

        assertThat(answer(w.seller(), set.get(0), "columns", Map.of("columns", List.of(key, key, "not_a_column"))).path("outcome").asText()).isEqualTo("DONE");
        JsonNode after = page(w.seller(), set.get(0));
        assertThat(after.path("columns").toString()).contains("\"key\":\"" + key + "\"");
        assertThat(after.path("choices").toString()).doesNotContain("not_a_column");
        // the choice is theirs: another person has the columns every grid has
        assertThat(page(w.lead(), set.get(0)).path("columns").toString()).doesNotContain("\"key\":\"" + key + "\"");
        // and back
        answer(w.seller(), set.get(0), "columns", Map.of("columns", List.of()));
        assertThat(page(w.seller(), set.get(0)).path("columns").toString()).doesNotContain("\"key\":\"" + key + "\"");
        // a listing that stands alone has every field, so it has nothing to choose
        Listing etsy = etsyListing(w, w.seller(), w.alphaShop(), "ETSY-1", "Blue mug", "Plain.", "gift");
        assertThat(page(w.seller(), etsy).path("choices").size()).isZero();
        assertThat(send(w.seller(), etsy, "columns", Map.of("columns", List.of())).getStatus()).isEqualTo(400);
    }

    @Test
    void theSameValueForEveryChildIsAPreviewOfTheCellsItChangesAndWritesNothing() throws Exception {
        World w = world();
        SellerAccount shop = amazonShop(w, "Amazon Alpha");
        List<Listing> set = family(w, shop, "MUG-P", 3);
        long[] versions = set.stream().mapToLong(l -> fresh(l).version()).toArray();

        JsonNode preview = answer(w.seller(), set.get(0), "operation", operation("common", "bullet_point1", "Dishwasher safe", "", ""));
        assertThat(preview.path("outcome").asText()).isEqualTo("PREVIEW");
        assertThat(preview.path("notice").asText()).contains("3");
        assertThat(preview.path("limit").asInt()).isPositive();
        // three children differ from it; the parent is not touched
        assertThat(preview.path("changes").size()).isEqualTo(3);
        JsonNode first = preview.path("changes").get(0);
        assertThat(first.path("row").asText()).isEqualTo(set.get(1).id().toString());
        assertThat(first.path("sku").asText()).isEqualTo("MUG-P-01");
        assertThat(first.path("column").asText()).isEqualTo("bullet_point1");
        assertThat(first.path("before").asText()).isEqualTo("Holds hot drinks");
        assertThat(first.path("after").asText()).isEqualTo("Dishwasher safe");
        assertThat(preview.path("changes").toString()).doesNotContain(set.get(0).id().toString());
        for (int i = 0; i < set.size(); i++) {
            assertThat(fresh(set.get(i)).version()).isEqualTo(versions[i]);
            assertThat(fresh(set.get(i)).data().get("bullet_point1")).isEqualTo("Holds hot drinks");
        }
        // what the person typed is what the preview starts from
        Map<String, Object> typedFirst = operation("common", "bullet_point1", "Dishwasher safe", "", "");
        typedFirst.put("edit", Map.of("rows", List.of(Map.of("id", set.get(1).id().toString(), "version", versions[1], "values", Map.of("bullet_point1", "Dishwasher safe")))));
        assertThat(answer(w.seller(), set.get(0), "operation", typedFirst).path("changes").size()).isEqualTo(2);
    }

    @Test
    void aCellCopiedToTheSetAndATemplateOfTextArePreviewedAndATypoFillsNothing() throws Exception {
        World w = world();
        SellerAccount shop = amazonShop(w, "Amazon Alpha");
        List<Listing> set = family(w, shop, "MUG-P", 3);

        JsonNode copy = answer(w.seller(), set.get(0), "operation", operation("cell", "item_name", "", "", set.get(1).id().toString()));
        assertThat(copy.path("changes").size()).isEqualTo(3);
        assertThat(copy.path("changes").toString()).contains("Plain mug Red S1");

        JsonNode filled = answer(w.seller(), set.get(0), "operation", operation("pattern", "item_name", "", "{base} - {color} {size}", ""));
        assertThat(filled.path("changes").size()).isEqualTo(3);
        assertThat(filled.path("changes").toString()).contains("Plain mug - Red S1").contains("Plain mug - Blue S1").contains("Plain mug - Green S1");
        assertThat(filled.path("problems").size()).isZero();

        JsonNode typo = answer(w.seller(), set.get(0), "operation", operation("pattern", "item_name", "", "{base} - {colour}", ""));
        assertThat(typo.path("changes").size()).isZero();
        assertThat(typo.path("problems").toString()).contains("colour");

        jdbc.update("UPDATE workspace_listing SET data = data - 'color_name' WHERE id = ?", set.get(3).id());
        JsonNode gap = answer(w.seller(), set.get(0), "operation", operation("pattern", "item_name", "", "{base} ({color})", ""));
        assertThat(gap.path("changes").size()).isEqualTo(2);
        assertThat(gap.path("problems").toString()).contains("MUG-P-03");
        for (Listing child : set.subList(1, 4)) {
            assertThat(fresh(child).title()).startsWith("Plain mug ").doesNotContain(" - ");
        }
    }

    @Test
    void whoMayNotChangeAnythingOfTheSetDoesNotOperateOnItAndAShapeThePageNeverSendsIsRefused() throws Exception {
        World w = world();
        SellerAccount shop = amazonShop(w, "Amazon Alpha");
        List<Listing> set = family(w, shop, "MUG-P", 2);
        Map<String, Object> body = operation("common", "bullet_point1", "X", "", "");

        assertThat(send(w.reviewer(), set.get(0), "operation", body).getStatus()).isEqualTo(403);
        assertThat(send(w.otherSeller(), set.get(0), "operation", body).getStatus()).isEqualTo(403);
        assertThat(send(w.outsider(), set.get(0), "operation", body).getStatus()).isEqualTo(404);
        assertThat(send(w.seller(), set.get(0), "operation", operation("unknown", "bullet_point1", "X", "", "")).getStatus()).isEqualTo(400);
        assertThat(send(w.seller(), set.get(0), "operation", operation("common", "no_such_column", "X", "", "")).getStatus()).isEqualTo(400);
        assertThat(send(w.seller(), set.get(0), "operation", operation("cell", "item_name", "", "", "not-an-id")).getStatus()).isEqualTo(400);
        Listing etsy = etsyListing(w, w.seller(), w.alphaShop(), "ETSY-1", "Blue mug", "Plain.", "gift");
        assertThat(send(w.seller(), etsy, "operation", operation("common", "title", "X", "", "")).getStatus()).isEqualTo(400);
    }
    @Test
    void aListingThatStandsAloneIsDeletedOnlyByWhoMayGiveItAwayAndOnlyAtTheVersionTheyRead() throws Exception {
        World w = world();
        Listing etsy = etsyListing(w, w.seller(), w.alphaShop(), "ETSY-DEL", "Blue mug", "Plain.", "gift");
        SellerAccount shop = amazonShop(w, "Amazon Alpha");
        List<Listing> set = family(w, shop, "MUG-P", 2);
        assertThat(page(w.seller(), etsy).path("can").path("delete").asBoolean()).isFalse();
        assertThat(page(w.lead(), etsy).path("can").path("delete").asBoolean()).isTrue();
        // a set is not deleted here
        assertThat(page(w.lead(), set.get(0)).path("can").path("delete").asBoolean()).isFalse();
        assertThat(send(w.lead(), set.get(0), "delete", Map.of("version", 1)).getStatus()).isEqualTo(404);
        assertThat(send(w.seller(), etsy, "delete", Map.of("version", fresh(etsy).version())).getStatus()).isEqualTo(403);
        assertThat(send(w.outsider(), etsy, "delete", Map.of("version", fresh(etsy).version())).getStatus()).isEqualTo(404);
        // a listing somebody saved meanwhile is a conflict and stays
        assertThat(answer(w.lead(), etsy, "delete", Map.of("version", fresh(etsy).version() - 1)).path("outcome").asText()).isEqualTo("CONFLICT");
        assertThat(send(w.lead(), etsy, "delete", Map.of("version", fresh(etsy).version())).getStatus()).isEqualTo(200);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM workspace_listing WHERE id = ? AND deleted_at IS NOT NULL", Long.class, etsy.id())).isEqualTo(1);
    }
}
