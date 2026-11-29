package com.thanhdatpb.listingguard.api.workspace.audit;

import static com.thanhdatpb.listingguard.api.console.ConsoleTestSupport.signedIn;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.SellerAccount;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ListingStatus;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * The pages of ADR-070 as a person meets them (English and Vietnamese): the SKU patterns of a project, the page of a set with its new marks and its buttons, the three steps of
 * adding children, the dialog of the export by scope and the file it makes, and the screen of changes not exported yet with what each child changed since its export.
 */
class VariationsPagesIntegrationTest extends VariationsBase {

    private MvcResult htmx(com.thanhdatpb.listingguard.api.console.ConsoleAccount who, String path, String... pairs) throws Exception {
        MockHttpServletRequestBuilder request = post(path).with(signedIn(userOf(who))).with(csrf()).header("HX-Request", "true");
        for (int i = 0; i < pairs.length; i += 2) {
            request.param(pairs[i], pairs[i + 1]);
        }
        return mvc.perform(request).andReturn();
    }

    // ------------------------------------------------------------------ the patterns of a project

    @Test
    void thePatternPageShowsTheTokensAndTheNextSkusAndSavesOnlyAPatternWithoutProblems() throws Exception {
        World w = world();
        SellerAccount shop = amazonShop(w, "Amazon A");
        String path = "/console/projects/" + w.alpha().id() + "/sku-patterns";
        String html = page(w.owner(), path + "?lang=en");
        assertThat(html).contains("id=\"sku-parent\"").contains("data-sku-token=\"{BRAND}\"").contains("data-sku-example=\"{BRAND}{MM}{YY}{SEQ:2}\"").contains("id=\"sku-tokens-drawer\"")
                .contains("id=\"sku-preview\"");
        // the preview under the fields: the problem right under the field, the next three SKUs for the brand
        MvcResult good = htmx(w.owner(), path + "/preview", "parent", PARENT_PATTERN, "child", CHILD_PATTERN, "brand", w.brand().id().toString());
        String fragment = good.getResponse().getContentAsString();
        assertThat(fragment).contains("id=\"sku-pattern-feedback\"").contains("id=\"sku-preview-parents\"").contains("id=\"sku-preview-children\"").doesNotContain("<html")
                .contains("ZB" + String.format("%02d", skuPatterns.month().getMonthValue()));
        MvcResult bad = htmx(w.owner(), path + "/preview", "parent", "{BRAND}{FOO}", "child", "", "brand", w.brand().id().toString());
        assertThat(bad.getResponse().getContentAsString()).contains("id=\"sku-parent-problems\"").contains("{FOO}");
        // a pattern with a problem is not saved: 422 and the field keeps what was typed
        MvcResult refused = send(w.owner(), path, "parent", "{BRAND}{MM}", "child", CHILD_PATTERN);
        assertThat(refused.getResponse().getStatus()).isEqualTo(422);
        assertThat(skuPatterns.parentPattern(w.client(), shop).isPresent()).isFalse();
        // a good one is saved
        MvcResult saved = send(w.owner(), path, "parent", PARENT_PATTERN, "child", CHILD_PATTERN);
        assertThat(saved.getResponse().getStatus()).isEqualTo(302);
        assertThat(projectStore.settings(w.client(), w.alpha().id())).containsEntry("sku.parent-pattern", PARENT_PATTERN).containsEntry("sku.child-pattern", CHILD_PATTERN);
    }

    @Test
    void aPersonWhoManagesNothingReadsThePatternsButCannotSaveAndAProjectOutOfSightIsA404() throws Exception {
        World w = world();
        String path = "/console/projects/" + w.alpha().id() + "/sku-patterns";
        assertThat(status(w.seller(), path)).isEqualTo(200);
        assertThat(page(w.seller(), path + "?lang=en")).doesNotContain("id=\"sku-pattern-save\"");
        assertThat(send(w.seller(), path, "parent", PARENT_PATTERN, "child", CHILD_PATTERN).getResponse().getStatus()).isEqualTo(403);
        assertThat(status(w.seller(), "/console/projects/" + w.beta().id() + "/sku-patterns")).isEqualTo(404);
    }

    @Test
    void theProjectPageLinksToThePatternsAndBothLanguagesAreAnswered() throws Exception {
        World w = world();
        assertThat(page(w.owner(), "/console/projects/" + w.alpha().id() + "?lang=en")).contains("id=\"project-sku-patterns\"");
        assertThat(page(w.owner(), "/console/projects/" + w.alpha().id() + "/sku-patterns?lang=vi")).contains("Mẫu SKU").contains("Dùng mẫu gợi ý").contains("Ý nghĩa từng token");
    }

    // ------------------------------------------------------------------ the page of a set

    @Test
    void theThreeStepsAddTheChildrenAndTheNewRowsAreMarked() throws Exception {
        World w = world();
        SellerAccount shop = amazonShop(w, "Amazon A");
        examplePatterns(w);
        List<Listing> family = family(w, shop, "ZB-SET", 2);
        settle(shop, ListingStatus.EXPORTED);
        String base = "/console/workspace/families/" + family.get(0).id();
        String before = page(w.seller(), base + "?lang=en");
        assertThat(before).contains("id=\"family-add\"").contains("id=\"family-export-open\"").contains("id=\"family-add-drawer\"").doesNotContain("id=\"family-pending\"");
        // step 1
        String one = page(w.seller(), base + "/add-children?lang=en");
        assertThat(one).contains("id=\"add-step-1\"").contains("id=\"add-sample\"").contains("Plain mug");
        // step 2: the lines are counted
        MvcResult two = send(w.seller(), base + "/add-children", "step", "values", "sample", family.get(1).id().toString(), "column", "color_name", "pasted", "Pink\nRed\n\npink\nPurple",
                "title", "{base} - {color}");
        String twoHtml = two.getResponse().getContentAsString();
        assertThat(twoHtml).contains("id=\"add-step-2\"").contains("id=\"add-counts-list\"").contains("2 values can be added".replace("2 values", "2 values")).doesNotContain("id=\"add-step-3\"");
        // step 3: the preview, with the SKUs of the pattern and the title of the template, written nothing
        MvcResult three = send(w.seller(), base + "/add-children", "step", "preview", "sample", family.get(1).id().toString(), "column", "color_name", "pasted", "Pink\nRed\n\npink\nPurple",
                "title", "{base} - {color}");
        String threeHtml = three.getResponse().getContentAsString();
        assertThat(threeHtml).contains("id=\"add-step-3\"").contains("ZB-SETN1").contains("ZB-SETN2").contains("Plain mug - Pink").contains("id=\"add-create\"");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM workspace_listing WHERE account_id = ?", Long.class, shop.id())).isEqualTo(3);
        // the write
        MvcResult done = send(w.seller(), base + "/add-children", "step", "create", "sample", family.get(1).id().toString(), "column", "color_name", "pasted", "Pink\nRed\n\npink\nPurple",
                "title", "{base} - {color}", "confirm", "2");
        assertThat(done.getResponse().getStatus()).isEqualTo(302);
        assertThat(done.getResponse().getRedirectedUrl()).startsWith(base + "?focus=");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM workspace_listing WHERE account_id = ? AND added_at IS NOT NULL", Long.class, shop.id())).isEqualTo(2);
        String after = page(w.seller(), base + "?lang=en");
        assertThat(after).contains("id=\"family-pending\"").contains("2 children not exported yet").contains("id=\"family-changed\"").contains("lg-fam-row--new");
        assertThat(page(w.seller(), base + "?lang=vi")).contains("2 child chưa xuất").contains("Có thay đổi");
    }

    @Test
    void aWrongCountOrAPersonWhoMayNotAddIsRefusedAndNothingIsWritten() throws Exception {
        World w = world();
        SellerAccount shop = amazonShop(w, "Amazon A");
        examplePatterns(w);
        List<Listing> family = family(w, shop, "ZB-SET", 2);
        String base = "/console/workspace/families/" + family.get(0).id();
        MvcResult wrong = send(w.seller(), base + "/add-children", "step", "create", "sample", family.get(1).id().toString(), "column", "color_name", "pasted", "Pink", "confirm", "5");
        assertThat(wrong.getResponse().getStatus()).isEqualTo(422);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM workspace_listing WHERE account_id = ?", Long.class, shop.id())).isEqualTo(3);
        assertThat(status(w.reviewer(), base + "/add-children")).isEqualTo(403);
        assertThat(status(w.outsider(), base + "/add-children")).isEqualTo(404);
        assertThat(send(w.reviewer(), base + "/add-children", "step", "create").getResponse().getStatus()).isEqualTo(403);
    }

    @Test
    void stoppingChildrenNeedsAChoiceAndMarksOnlyTheChosen() throws Exception {
        World w = world();
        SellerAccount shop = amazonShop(w, "Amazon A");
        List<Listing> family = family(w, shop, "ZB-SET", 3);
        settle(shop, ListingStatus.EXPORTED);
        String base = "/console/workspace/families/" + family.get(0).id();
        assertThat(send(w.seller(), base + "/stop", "to", "stop").getFlashMap().get("error").toString()).contains("Choose the children to stop");
        MvcResult stopped = send(w.seller(), base + "/stop", "to", "stop", "child", family.get(2).id().toString());
        assertThat(stopped.getFlashMap().get("notice").toString()).contains("1 children were stopped");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM workspace_listing WHERE account_id = ? AND discontinued_at IS NOT NULL", Long.class, shop.id())).isEqualTo(1);
        assertThat(page(w.seller(), base + "?lang=en")).contains("Stopped").contains("id=\"family-stop-open\"");
        assertThat(send(w.reviewer(), base + "/stop", "to", "stop", "child", family.get(1).id().toString()).getResponse().getStatus()).isEqualTo(403);
    }

    // ------------------------------------------------------------------ the export dialog

    @Test
    void theDialogShowsEachScopeWithItsRowsTheRowsGroupedBySetAndTheHeldRowsApart() throws Exception {
        World w = world();
        SellerAccount shop = amazonShop(w, "Amazon A");
        examplePatterns(w);
        List<Listing> family = familyWithAction(w, shop, "ZB-SET", 3);
        settle(shop, ListingStatus.EXPORTED);
        edit(w, family.get(2), Map.of("item_name", "Plain mug Blue, new title"));
        cleanAgain(shop);
        jdbc.update("UPDATE workspace_listing_audit SET error_count = 1, state = 'ERROR' WHERE listing_id = ?", family.get(2).id());
        String dialog = page(w.seller(), "/console/workspace/families/export?member=" + family.get(0).id() + "&lang=en");
        assertThat(dialog).contains("id=\"fexport-scopes\"").contains("The whole set — 4 rows").contains("Only new or changed children — 2 rows").contains("id=\"fexport-held\"")
                .contains("ZB-SET-02").contains("href=\"/console/workspace/families/" + family.get(0).id() + "#row-" + family.get(2).id() + "\"").contains("Export 1 rows");
        // the change of the scope is the same dialog again, with the other rows
        MvcResult whole = htmx(w.seller(), "/console/workspace/families/export", "member", family.get(0).id().toString(), "shown", "1", "scope", "WHOLE", "withParent", "1", "medium", "TXT");
        assertThat(whole.getResponse().getContentAsString()).contains("id=\"family-export-body\"").contains("Export 3 rows").doesNotContain("<html");
        assertThat(page(w.seller(), "/console/workspace/families/export?member=" + family.get(0).id() + "&lang=vi")).contains("Chỉ child mới hoặc đã đổi").contains("Xuất ").contains(" dòng");
    }

    @Test
    void theExportMakesTheFileAndThePageOfWhatWasDoneOffersItAgainToThePersonWhoMadeItOnly() throws Exception {
        World w = world();
        SellerAccount shop = amazonShop(w, "Amazon A");
        List<Listing> family = familyWithAction(w, shop, "ZB-SET", 2);
        settle(shop, ListingStatus.READY_TO_EXPORT);
        String path = "/console/workspace/families/export";
        MockHttpServletRequestBuilder request = post(path).with(signedIn(userOf(w.seller()))).with(csrf()).header("Accept", "application/json").param("member", family.get(0).id().toString())
                .param("shown", "1").param("scope", "WHOLE").param("withParent", "1").param("medium", "TXT").param("step", "export").param("confirm", "3");
        MvcResult result = mvc.perform(request).andReturn();
        assertThat(result.getResponse().getStatus()).isEqualTo(200);
        String json = result.getResponse().getContentAsString();
        assertThat(json).contains("\"rows\":3").contains("\"download\":\"/console/workspace/families/export/download/");
        String token = json.replaceAll(".*\"token\":\"([^\"]+)\".*", "$1");
        MvcResult file = open(w.seller(), path + "/download/" + token);
        assertThat(file.getResponse().getStatus()).isEqualTo(200);
        assertThat(file.getResponse().getContentAsString()).contains("ZB-SET-01");
        assertThat(file.getResponse().getHeader("Content-Disposition")).contains("attachment");
        assertThat(page(w.seller(), path + "/done/" + token + "?lang=en")).contains("Exported 3 rows").contains("id=\"fexport-download\"");
        // another person does not get the file
        assertThat(status(w.lead(), path + "/download/" + token)).isEqualTo(404);
        assertThat(status(w.lead(), path + "/done/" + token)).isEqualTo(404);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM workspace_listing WHERE account_id = ? AND status = 'EXPORTED' AND exported_hash = content_hash", Long.class, shop.id())).isEqualTo(3);
    }

    @Test
    void aSetOfAProjectThePersonDoesNotSeeHasNoDialog() throws Exception {
        World w = world();
        SellerAccount shop = amazonShop(w, "Amazon A");
        List<Listing> family = family(w, shop, "ZB-SET", 2);
        assertThat(status(w.outsider(), "/console/workspace/families/export?member=" + family.get(0).id())).isEqualTo(404);
        assertThat(status(w.seller(), "/console/workspace/families/export")).isEqualTo(404);
    }

    // ------------------------------------------------------------------ the screen of changes

    @Test
    void theScreenListsTheSetsWithChangesTheirNumbersAndWhatEachChildChangedSinceItsExport() throws Exception {
        World w = world();
        SellerAccount shop = amazonShop(w, "Amazon A");
        examplePatterns(w);
        List<Listing> family = familyWithAction(w, shop, "ZB-SET", 3);
        settle(shop, ListingStatus.EXPORTED);
        String empty = page(w.seller(), "/console/workspace/changes?lang=en");
        assertThat(empty).contains("id=\"changes-empty\"").contains("No changes left to export");
        edit(w, family.get(2), Map.of("item_name", "Plain mug Blue, new title"));
        variations.create(actorOf(w.seller()), new com.thanhdatpb.listingguard.api.workspace.family.FamilyVariations.Request(family.get(0).id(), family.get(1).id(), "color_name", "Pink",
                "", null), 1);
        variations.stop(actorOf(w.seller()), family.get(0).id(), List.of(family.get(3).id()), true);
        String html = page(w.seller(), "/console/workspace/changes?lang=en");
        assertThat(html).contains("id=\"changes-table\"").contains("ZB-SET").contains("href=\"/console/workspace/families/" + family.get(0).id() + "\"").doesNotContain("id=\"changes-empty\"");
        assertThat(html.replaceAll("\\s+", " ")).contains("<td class=\"lg-num\">1</td> <td class=\"lg-num\">1</td> <td class=\"lg-num\">1</td>");
        // opened: the diff of the edited child against the version that was exported, and the new and stopped ones said in words
        MvcResult opened = mvc.perform(get("/console/workspace/changes/diff").param("member", family.get(0).id().toString()).with(signedIn(userOf(w.seller()))).header("HX-Request", "true")
                .param("lang", "en")).andReturn();
        String fragment = opened.getResponse().getContentAsString();
        assertThat(fragment).contains("Plain mug Blue, new title").contains("Plain mug Blue S1").contains("Compared with version").contains("Added after the set was posted")
                .contains("Stopped after its last export").doesNotContain("<html");
    }

    @Test
    void aChildWhoseExportedVersionIsGoneFromTheHistoryIsSaidSoAndNotGuessed() throws Exception {
        World w = world();
        SellerAccount shop = amazonShop(w, "Amazon A");
        List<Listing> family = family(w, shop, "ZB-SET", 2);
        settle(shop, ListingStatus.EXPORTED);
        edit(w, family.get(1), Map.of("item_name", "Plain mug Red, edited"));
        // the history no longer holds any version with the hash of the export
        jdbc.update("DELETE FROM workspace_listing_history WHERE listing_id = ?", family.get(1).id());
        MvcResult opened = mvc.perform(get("/console/workspace/changes/diff").param("member", family.get(0).id().toString()).param("lang", "en").with(signedIn(userOf(w.seller())))
                .header("HX-Request", "true")).andReturn();
        assertThat(opened.getResponse().getContentAsString()).contains("is not in the history any more").doesNotContain("Plain mug Red, edited");
    }

    @Test
    void theChosenSetsOfOneAccountOpenTheDialogWithTheScopeOfTheChanges() throws Exception {
        World w = world();
        SellerAccount shop = amazonShop(w, "Amazon A");
        List<Listing> one = familyWithAction(w, shop, "ZB-ONE", 2);
        List<Listing> two = familyWithAction(w, shop, "ZB-TWO", 2);
        settle(shop, ListingStatus.EXPORTED);
        edit(w, one.get(1), Map.of("item_name", "Plain mug Red, edited"));
        edit(w, two.get(2), Map.of("item_name", "Plain mug Blue, edited"));
        cleanAgain(shop);
        String html = page(w.seller(), "/console/workspace/changes?lang=en");
        assertThat(html).contains("data-select-row").contains("ZB-ONE").contains("ZB-TWO").contains("id=\"changes-export\"");
        String dialog = page(w.seller(), "/console/workspace/families/export?scope=CHANGED&member=" + one.get(0).id() + "&member=" + two.get(0).id() + "&lang=en");
        assertThat(dialog).contains("Sets chosen: 2").contains("Only new or changed children — 4 rows");
    }

    @Test
    void theMenuHasTheEntryAndTheProjectChosenLimitsTheScreen() throws Exception {
        World w = world();
        SellerAccount shop = amazonShop(w, "Amazon A");
        List<Listing> family = family(w, shop, "ZB-SET", 2);
        settle(shop, ListingStatus.EXPORTED);
        edit(w, family.get(1), Map.of("item_name", "Plain mug Red, edited"));
        String html = page(w.seller(), "/console/workspace/changes?lang=en");
        assertThat(html).contains("href=\"/console/workspace/changes\"").contains("ZB-SET");
        // the other project has nothing, and a project the person is not in is not theirs to read
        String beta = page(w.owner(), "/console/workspace/changes?lang=en&project=" + w.beta().id());
        assertThat(beta).contains("id=\"changes-empty\"");
        assertThat(page(w.seller(), "/console/workspace/changes?lang=vi")).contains("Thay đổi chưa xuất");
    }
}
