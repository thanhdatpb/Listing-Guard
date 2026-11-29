package com.thanhdatpb.listingguard.api.workspace.audit;

import static org.assertj.core.api.Assertions.assertThat;

import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.SellerAccount;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;

/**
 * What a person can do to a column of the grid (ADR-069 §3): the same value for every child, a cell copied to the family, a template of text, the test of the rows
 * that changed, and the marks the checks leave in the cells. Every operation shows what it would change before it changes anything, and none of them writes: only the
 * save does.
 */
class FamilyOperationsIntegrationTest extends FamilyBase {

    private static final Pattern TEXTAREA = Pattern.compile("<textarea[^>]*name=\"([^\"]+)\"[^>]*>([^<]*)</textarea>");

    private String path(List<Listing> family) {
        return "/console/workspace/families/" + family.get(0).id();
    }

    /** What the cell of a row of the grid shows: the text of its input. */
    private static String cell(String html, Listing listing, String key) {
        Matcher matcher = Pattern.compile("name=\"v\\." + listing.id() + "\\." + key + "\"[^>]*>([^<]*)</textarea>|name=\"v\\." + listing.id() + "\\." + key + "\"[^>]*value=\"([^\"]*)\"")
                .matcher(html);
        assertThat(matcher.find()).as(listing.sku() + " " + key).isTrue();
        return matcher.group(1) != null ? matcher.group(1) : matcher.group(2);
    }

    private long rows(String table) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM " + table, Long.class);
    }

    @Test
    void theSameValueForEveryChildIsPreviewedThenPutInTheGridAndOnlyASaveWritesIt() throws Exception {
        World w = world();
        SellerAccount shop = amazonShop(w, "Amazon Alpha");
        List<Listing> family = family(w, shop, "MUG-P", 3);
        long[] versions = family.stream().mapToLong(l -> fresh(l).version()).toArray();
        MvcResult preview = send(w.seller(), path(family) + "/ops", join(versions(family), "common.bullet_point1", "Dishwasher safe", "opc.bullet_point1", "1"));
        assertThat(preview.getResponse().getStatus()).isEqualTo(200);
        String html = preview.getResponse().getContentAsString();
        // 3 children differ from it; the parent is not touched; nothing changed yet
        assertThat(html).contains("id=\"family-preview\"").contains("3 cell(s) would change.").contains("MUG-P-01").contains("MUG-P-03").contains("Dishwasher safe")
                .contains("Holds hot drinks").contains("id=\"family-preview-apply\"").doesNotContain("<code class=\"lg-code\">MUG-P</code></th><td class=\"lg-wrap\">Holds");
        assertThat(cell(html, family.get(1), "bullet_point1")).isEqualTo("Holds hot drinks");
        for (int i = 0; i < family.size(); i++) {
            assertThat(fresh(family.get(i)).version()).isEqualTo(versions[i]);
        }
        // yes: the grid shows the new value in the children, marks the cells as changed and says it is not saved
        MvcResult applied = send(w.seller(), path(family) + "/ops", join(versions(family), "step", "apply", "op", "common", "okey", "bullet_point1", "orow", "", "ovalue", "Dishwasher safe",
                "otemplate", ""));
        String after = applied.getResponse().getContentAsString();
        assertThat(applied.getResponse().getStatus()).isEqualTo(200);
        assertThat(after).contains("Put the values into 3 cell(s). They are not saved yet.").doesNotContain("id=\"family-preview\"");
        for (Listing child : family.subList(1, 4)) {
            assertThat(cell(after, child, "bullet_point1")).isEqualTo("Dishwasher safe");
        }
        assertThat(cell(after, family.get(0), "bullet_point1")).isEqualTo("Warm".equals("") ? "" : "Holds hot drinks");
        assertThat(after).contains("lg-fam-cell--changed").contains("lg-fam-edited");
        for (int i = 0; i < family.size(); i++) {
            assertThat(fresh(family.get(i)).version()).isEqualTo(versions[i]);
            assertThat(fresh(family.get(i)).data().get("bullet_point1")).isEqualTo("Holds hot drinks");
        }
        // cancel drops the preview and keeps what was typed
        MvcResult cancelled = send(w.seller(), path(family) + "/ops", join(versions(family), "v." + family.get(1).id() + ".item_name", "Typed", "step", "cancel", "op", "common", "okey",
                "bullet_point1", "ovalue", "Dishwasher safe"));
        assertThat(cancelled.getResponse().getContentAsString()).doesNotContain("id=\"family-preview\"").contains("Typed");
        // the save writes it: three listings, in one save
        send(w.seller(), path(family), join(versions(family), "v." + family.get(1).id() + ".bullet_point1", "Dishwasher safe", "v." + family.get(2).id() + ".bullet_point1", "Dishwasher safe",
                "v." + family.get(3).id() + ".bullet_point1", "Dishwasher safe"));
        assertThat(family.subList(1, 4)).allSatisfy(child -> assertThat(fresh(child).data()).containsEntry("bullet_point1", "Dishwasher safe"));
        assertThat(fresh(family.get(0)).version()).isEqualTo(versions[0]);
        assertThat(jdbc.queryForObject("SELECT changed FROM workspace_family_save WHERE client_id = ?", Integer.class, w.client())).isEqualTo(3);
    }

    @Test
    void aCellCopiedToTheWholeFamilyIsPreviewedLikeTheOthers() throws Exception {
        World w = world();
        SellerAccount shop = amazonShop(w, "Amazon Alpha");
        List<Listing> family = family(w, shop, "MUG-P", 3);
        String cellName = family.get(1).id() + "|item_name";
        MvcResult preview = send(w.seller(), path(family) + "/ops", join(versions(family), "acell", cellName));
        String html = preview.getResponse().getContentAsString();
        // the title of the first child goes to the parent and the other two children, which differ
        assertThat(html).contains("id=\"family-preview\"").contains("3 cell(s) would change.").contains("Plain mug Red S1").contains("Plain mug Blue S1");
        String applied = send(w.seller(), path(family) + "/ops", join(versions(family), "step", "apply", "op", "cell", "okey", "item_name", "orow", family.get(1).id().toString(), "ovalue", "",
                "otemplate", "")).getResponse().getContentAsString();
        for (Listing listing : family) {
            assertThat(cell(applied, listing, "item_name")).isEqualTo("Plain mug Red S1");
        }
        // a cell of another column of the same row does not travel with it
        assertThat(cell(applied, family.get(2), "color_name")).isEqualTo("Blue");
    }

    @Test
    void aTemplateOfTextIsPreviewedForEachChildAndANameNoColumnHasFillsNothing() throws Exception {
        World w = world();
        SellerAccount shop = amazonShop(w, "Amazon Alpha");
        List<Listing> family = family(w, shop, "MUG-P", 3);
        String html = send(w.seller(), path(family) + "/ops", join(versions(family), "opp", "1", "pkey", "item_name", "ptemplate", "{base} - {color} {size}")).getResponse().getContentAsString();
        assertThat(html).contains("3 cell(s) would change.").contains("Plain mug - Red S1").contains("Plain mug - Blue S1").contains("Plain mug - Green S1")
                .contains("id=\"family-preview-apply\"");
        for (Listing child : family.subList(1, 4)) {
            assertThat(fresh(child).title()).startsWith("Plain mug ").doesNotContain(" - ");
        }
        String applied = send(w.seller(), path(family) + "/ops", join(versions(family), "step", "apply", "op", "pattern", "okey", "item_name", "orow", "", "ovalue", "", "otemplate",
                "{base} - {color} {size}")).getResponse().getContentAsString();
        assertThat(cell(applied, family.get(2), "item_name")).isEqualTo("Plain mug - Blue S1");
        assertThat(cell(applied, family.get(0), "item_name")).isEqualTo("Plain mug");
        // it is saved with the family, like any typed text
        send(w.seller(), path(family), join(versions(family), "v." + family.get(1).id() + ".item_name", "Plain mug - Red S1", "v." + family.get(2).id() + ".item_name", "Plain mug - Blue S1"));
        assertThat(fresh(family.get(2)).title()).isEqualTo("Plain mug - Blue S1");

        // a typo in a name: nothing is filled, the problem is named, and the button to apply is not there to be pressed
        String typo = send(w.seller(), path(family) + "/ops", join(versions(family), "opp", "1", "pkey", "item_name", "ptemplate", "{base} - {colour}")).getResponse().getContentAsString();
        assertThat(typo).contains("No column is called colour").contains("0 cell(s) would change.").contains("id=\"family-preview-apply\"").contains("disabled");
        // a child with nothing in the column is left out and named
        jdbc.update("UPDATE workspace_listing SET data = data - 'color_name' WHERE id = ?", family.get(3).id());
        String gap = send(w.seller(), path(family) + "/ops", join(versions(family), "opp", "1", "pkey", "item_name", "ptemplate", "{base} ({color})")).getResponse().getContentAsString();
        assertThat(gap).contains("2 cell(s) would change.").contains("Left out: its color is empty.").contains("MUG-P-03");
    }

    @Test
    void whoMayNotChangeAnythingOfTheFamilyDoesNotOperateOnIt() throws Exception {
        World w = world();
        SellerAccount shop = amazonShop(w, "Amazon Alpha");
        List<Listing> family = family(w, shop, "MUG-P", 2);
        for (var who : List.of(w.otherSeller(), w.reviewer())) {
            assertThat(send(who, path(family) + "/ops", join(versions(family), "common.bullet_point1", "X", "opc.bullet_point1", "1")).getResponse().getStatus()).as(who.getEmail()).isEqualTo(403);
        }
        assertThat(send(w.outsider(), path(family) + "/ops", join(versions(family), "common.bullet_point1", "X", "opc.bullet_point1", "1")).getResponse().getStatus()).isEqualTo(404);
    }

    @Test
    void theTestOfTheChangedRowsMarksTheCellsAndWritesNothing() throws Exception {
        World w = world();
        SellerAccount shop = amazonShop(w, "Amazon Alpha");
        List<Listing> family = family(w, shop, "MUG-P", 3);
        watch(w.team(), "Zetamark");
        audit();
        long[] versions = family.stream().mapToLong(l -> fresh(l).version()).toArray();
        long history = rows("workspace_listing_history");
        long audits = rows("workspace_listing_audit");
        long findings = rows("workspace_listing_finding");
        long checks = rows("listing_check");
        long trademark = rows("trademark_check");
        long saves = rows("workspace_family_save");

        MvcResult result = send(w.seller(), path(family) + "/check?lang=en", join(versions(family), "v." + family.get(2).id() + ".item_name", "Zetamark mug Blue",
                "v." + family.get(1).id() + ".item_name", fresh(family.get(1)).title()));
        assertThat(result.getResponse().getStatus()).isEqualTo(200);
        String html = result.getResponse().getContentAsString();
        // one row changed, one row tested: its cell is marked with a word and a shape, and its panel says "not saved"
        assertThat(html).contains("Tested 1 changed row(s) without saving them.").contains("id=\"family-draft\"").contains("lg-fam-cell--severe").contains("lg-fam-mark--severe")
                .contains("lg-i-risk-severe").contains("Zetamark").contains("not saved");
        assertThat(html).contains("data-rule=\"").contains("1 listing(s)");
        // nothing was written: no listing, no history, no audit, no finding, no check, no save, no event that the audit would work
        for (int i = 0; i < family.size(); i++) {
            assertThat(fresh(family.get(i)).version()).isEqualTo(versions[i]);
        }
        assertThat(fresh(family.get(2)).title()).isEqualTo("Plain mug Blue S1");
        assertThat(rows("workspace_listing_history")).isEqualTo(history);
        assertThat(rows("workspace_listing_audit")).isEqualTo(audits);
        assertThat(rows("workspace_listing_finding")).isEqualTo(findings);
        assertThat(rows("listing_check")).isEqualTo(checks);
        assertThat(rows("trademark_check")).isEqualTo(trademark);
        assertThat(rows("workspace_family_save")).isEqualTo(saves);
        // a test of rows that did not change is a sentence, not a test
        MvcResult nothing = send(w.seller(), path(family) + "/check?lang=en", versions(family).toArray(String[]::new));
        assertThat(nothing.getResponse().getContentAsString()).contains("No row was changed").doesNotContain("id=\"family-draft\"");
    }

    @Test
    void theTestIsBoundedPerPersonLikeTheTestOfOneListing() throws Exception {
        World w = world();
        SellerAccount shop = amazonShop(w, "Amazon Alpha");
        List<Listing> family = family(w, shop, "MUG-P", 2);
        int limit = 6;
        for (int i = 0; i < limit; i++) {
            assertThat(send(w.lead(), path(family) + "/check", join(versions(family), "v." + family.get(1).id() + ".item_name", "Mug " + i)).getResponse().getStatus()).isEqualTo(200);
        }
        MvcResult limited = send(w.lead(), path(family) + "/check", join(versions(family), "v." + family.get(1).id() + ".item_name", "Mug again"));
        assertThat(limited.getResponse().getStatus()).isEqualTo(429);
        assertThat(limited.getResponse().getHeader("Retry-After")).isNotNull();
    }

    @Test
    void aSavedResultMarksTheCellOfTheFindingSummarisesByRuleAndFiltersTheRows() throws Exception {
        World w = world();
        SellerAccount shop = amazonShop(w, "Amazon Alpha");
        List<Listing> family = family(w, shop, "MUG-P", 3);
        watch(w.team(), "Zetamark");
        for (Listing child : family.subList(1, 3)) {
            send(w.seller(), path(family), join(versions(family), "v." + child.id() + ".item_name", "Zetamark mug " + child.sku()));
        }
        audit();
        String html = page(w.seller(), path(family) + "?lang=en");
        assertThat(html).contains("lg-fam-cell--severe").contains("lg-fam-mark--severe").contains("Error in this cell").contains("id=\"family-rules-table\"").contains("2 listing(s)");
        Matcher rule = Pattern.compile("data-rule-id=\"(r[0-9a-f-]+)\"").matcher(html);
        assertThat(rule.find()).isTrue();
        // the summary line is a link to the same page with only the rows that have the rule: the rows without it are hidden
        String filtered = page(w.seller(), path(family) + "?rule=" + rule.group(1) + "&lang=en");
        assertThat(filtered).contains("id=\"family-rules-all\"");
        assertThat(Pattern.compile("<tr id=\"row-[0-9a-f-]+\"[^>]* hidden").matcher(filtered).results().count()).isEqualTo(2);
        // the findings of a row are the panel of the listing page, loaded when asked for, with feedback buttons: it is a saved result
        String panel = page(w.seller(), path(family) + "/findings/" + family.get(1).id() + "?lang=en");
        assertThat(panel).contains("Zetamark").doesNotContain("not saved");
        assertThat(status(w.outsider(), path(family) + "/findings/" + family.get(1).id())).isEqualTo(404);
        assertThat(status(w.seller(), path(family) + "/findings/" + java.util.UUID.randomUUID())).isEqualTo(404);
        assertThat(TEXTAREA.matcher(html).find()).isTrue();
    }
}
