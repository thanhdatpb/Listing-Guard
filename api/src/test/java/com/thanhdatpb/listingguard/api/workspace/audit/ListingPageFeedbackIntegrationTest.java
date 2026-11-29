package com.thanhdatpb.listingguard.api.workspace.audit;

import static com.thanhdatpb.listingguard.api.console.ConsoleTestSupport.signedIn;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.thanhdatpb.listingguard.api.console.ConsoleAccount;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.profile.RuleCatalog;
import com.thanhdatpb.listingguard.api.workspace.profile.RuleProfileService;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * Feedback on the findings of the workspace (ADR-068 §5): a verdict is kept for the person, the content and the finding it was given on, can be changed, is a 404
 * for a client or a project the person does not see, is never offered on the test of unsaved text, and counts in the false-positive rate of the project's rule
 * profile (ADR-067 §8). Read from the database at the end.
 */
class ListingPageFeedbackIntegrationTest extends ListingPageBase {

    private static final String LONG_TITLE = "Mug ".repeat(40).strip();
    private static final String TITLE_LENGTH = RuleCatalog.key("listing-rules", "ETSY", "title_length");

    private record Address(String checkId, String position, String audit) {
    }

    /** The address of the finding of the rule "title_length" of the listing's latest audit, as the page prints it. */
    private Address addressOf(Listing listing) {
        String audit = jdbc.queryForObject("SELECT input_hash FROM workspace_listing_audit WHERE listing_id = ?", String.class, listing.id());
        Integer position = jdbc.queryForObject("SELECT position FROM workspace_listing_finding WHERE listing_id = ? AND rule_id = 'title_length'", Integer.class, listing.id());
        return new Address(listing.id().toString(), String.valueOf(position), audit);
    }

    private MockHttpServletRequestBuilder give(ConsoleAccount who, Address a, String verdict, String note) {
        MockHttpServletRequestBuilder request = post("/console/feedback").with(signedIn(userOf(who))).with(csrf()).param("pack", "listing-rules")
                .param("checkId", a.checkId()).param("position", a.position()).param("audit", a.audit()).param("verdict", verdict);
        return note == null ? request : request.param("note", note);
    }

    private Listing flagged(World w, ConsoleAccount by) {
        Listing listing = etsyListing(w, by, w.alphaShop(), "F-" + System.nanoTime(), LONG_TITLE, "Plain.", "gift");
        assertThat(rulesOf(listing)).contains("title_length");
        return listing;
    }

    private List<Map<String, Object>> rows(Listing listing) {
        return jdbc.queryForList("SELECT * FROM workspace_finding_verdict WHERE listing_id = ? ORDER BY id", listing.id());
    }

    @Test
    void aVerdictIsKeptForThePersonAndTheContentAndCanBeChanged() throws Exception {
        World w = world();
        Listing listing = flagged(w, w.seller());
        Address a = addressOf(listing);

        assertThat(mvc.perform(give(w.seller(), a, "FALSE_POSITIVE", "our titles are long")).andReturn().getResponse().getStatus()).isEqualTo(200);
        assertThat(rows(listing)).hasSize(1).first().satisfies(row -> {
            assertThat(row.get("verdict")).isEqualTo("FALSE_POSITIVE");
            assertThat(row.get("note")).isEqualTo("our titles are long");
            assertThat(row.get("rule_id")).isEqualTo("title_length");
            assertThat(row.get("pack_id")).isEqualTo("listing-rules");
            assertThat(row.get("marketplace")).isEqualTo("ETSY");
            assertThat(row.get("source")).isEqualTo("RULE");
            assertThat(row.get("input_hash")).isEqualTo(a.audit());
            assertThat(row.get("account_id")).isEqualTo(w.seller().getId());
        });

        // one verdict for each person and finding: a second answer changes it
        mvc.perform(give(w.seller(), a, "CORRECT", null));
        assertThat(rows(listing)).hasSize(1).first().satisfies(row -> {
            assertThat(row.get("verdict")).isEqualTo("CORRECT");
            assertThat(row.get("note")).isNull();
        });
        // another person who sees the listing has a verdict of their own, a reviewer too
        mvc.perform(give(w.lead(), a, "NOT_USEFUL", null));
        mvc.perform(give(w.reviewer(), a, "FALSE_POSITIVE", null));
        assertThat(rows(listing)).extracting(row -> row.get("verdict")).containsExactly("CORRECT", "NOT_USEFUL", "FALSE_POSITIVE");

        // a word that is not a verdict of ADR-034 is refused, and nothing changes
        assertThat(mvc.perform(give(w.seller(), a, "MAYBE", null)).andReturn().getResponse().getStatus()).isEqualTo(400);
        assertThat(mvc.perform(give(w.seller(), a, "CORRECT", "x".repeat(281))).andReturn().getResponse().getStatus()).isEqualTo(400);
        assertThat(rows(listing)).hasSize(3);
        // the table holds no text of the listing
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM workspace_finding_verdict WHERE position(? in note) > 0 OR position(? in rule_id) > 0", Long.class,
                "Plain", "Mug")).isZero();
    }

    @Test
    void aClientAProjectAFindingOrAContentThePersonDoesNotSeeIsNotFound() throws Exception {
        World w = world();
        World other = world();
        Listing listing = flagged(w, w.seller());
        Address a = addressOf(listing);
        // another client, and a member of this client who is in no project of the listing: 404, nothing written
        assertThat(mvc.perform(give(other.seller(), a, "CORRECT", null)).andReturn().getResponse().getStatus()).isEqualTo(404);
        assertThat(mvc.perform(give(w.outsider(), a, "CORRECT", null)).andReturn().getResponse().getStatus()).isEqualTo(404);
        // a finding that is not there, a pack that does not hold it, and a content that is not the audited one
        assertThat(mvc.perform(give(w.seller(), new Address(a.checkId(), "99", a.audit()), "CORRECT", null)).andReturn().getResponse().getStatus()).isEqualTo(404);
        assertThat(mvc.perform(give(w.seller(), new Address(a.checkId(), a.position(), "0".repeat(64)), "CORRECT", null)).andReturn().getResponse().getStatus()).isEqualTo(404);
        assertThat(mvc.perform(give(w.seller(), a, "CORRECT", null).param("pack", "trademark-risk")).andReturn().getResponse().getStatus()).isEqualTo(404);
        assertThat(mvc.perform(give(w.seller(), a, "CORRECT", null).param("pack", "phrase-screening")).andReturn().getResponse().getStatus()).isEqualTo(404);
        assertThat(rows(listing)).isEmpty();
        // after the text changes the old audit is not the audit of this content any more
        editor.save(actorOf(w.seller()), listing.id(), listing.version(), Map.of("title", LONG_TITLE + " mug"));
        assertThat(mvc.perform(give(w.seller(), a, "CORRECT", null)).andReturn().getResponse().getStatus()).isEqualTo(404);
        assertThat(rows(listing)).isEmpty();
    }

    @Test
    void thePageOffersTheWidgetOnASavedFindingAndNotOnATestOfUnsavedText() throws Exception {
        World w = world();
        Listing listing = flagged(w, w.seller());
        Address a = addressOf(listing);
        String html = mvc.perform(get("/console/workspace/listings/" + listing.id()).with(signedIn(userOf(w.seller())))).andReturn().getResponse().getContentAsString();
        assertThat(html).contains("class=\"lg-feedback\"").contains("name=\"audit\" value=\"" + a.audit() + "\"").contains("value=\"FALSE_POSITIVE\"");
        // the verdict that was given is shown pressed to the person who gave it
        mvc.perform(give(w.seller(), a, "FALSE_POSITIVE", null));
        String after = mvc.perform(get("/console/workspace/listings/" + listing.id()).with(signedIn(userOf(w.seller())))).andReturn().getResponse().getContentAsString();
        assertThat(after).contains("aria-pressed=\"true\"");
        assertThat(html).doesNotContain("aria-pressed=\"true\"");

        MvcResult draft = mvc.perform(post("/console/workspace/listings/" + listing.id() + "/check").with(signedIn(userOf(w.seller()))).with(csrf()).header("HX-Request", "true")
                .param("v.title", LONG_TITLE)).andReturn();
        assertThat(draft.getResponse().getStatus()).isEqualTo(200);
        String fragment = draft.getResponse().getContentAsString();
        assertThat(fragment).contains("id=\"findings-draft\"").doesNotContain("class=\"lg-feedback\"").doesNotContain("<html");
        assertThat(rows(listing)).hasSize(1);
        // the answer swaps the one panel of the page (htmx puts what it gets in the place of the panel), and the boxes under the inputs out of band
        assertThat(fragment.split("id=\"findings-panel\"", -1).length - 1).as(fragment).isEqualTo(1);
        assertThat(fragment).contains("hx-swap-oob=\"true\"").contains("hx-swap-oob=\"beforeend:#toast-region\"");
    }

    @Test
    void theRuleProfilePageCountsTheVerdictsOfTheProjectsListings() throws Exception {
        World w = world();
        Listing listing = flagged(w, w.seller());
        Listing inBeta = etsyListing(w, w.owner(), w.betaShop(), "F-BETA", LONG_TITLE, "Plain.", "gift");
        mvc.perform(give(w.seller(), addressOf(listing), "FALSE_POSITIVE", null));
        mvc.perform(give(w.lead(), addressOf(listing), "CORRECT", null));
        mvc.perform(give(w.owner(), addressOf(inBeta), "FALSE_POSITIVE", null));

        RuleProfileService.Row alpha = row(profileService.page(actorOf(w.lead()), w.alpha().id()));
        assertThat(alpha.verdicts()).as("two verdicts of Alpha's listing, none of Beta's").isEqualTo(2);
        assertThat(alpha.falsePositives()).isEqualTo(1);
        assertThat(alpha.fromWorkspace()).isEqualTo(2);
        assertThat(alpha.rate()).isEqualTo(0.5);
        RuleProfileService.Row beta = row(profileService.page(actorOf(w.owner()), w.beta().id()));
        assertThat(beta.verdicts()).isEqualTo(1);
        assertThat(beta.falsePositives()).isEqualTo(1);
        // the page prints how many came from the workspace
        String html = mvc.perform(get("/console/rule-profile?project=" + w.alpha().id()).with(signedIn(userOf(w.lead())))).andReturn().getResponse().getContentAsString();
        assertThat(html).contains("50% (2 verdicts), of which 2 from the workspace");
    }

    private RuleProfileService.Row row(RuleProfileService.Page page) {
        return page.rows().stream().filter(r -> r.entry().key().equals(TITLE_LENGTH)).findFirst().orElseThrow();
    }

    @Test
    void deletingAListingTakesItsVerdictsAndAnExportKeepsTheNoteOut() throws Exception {
        World w = world();
        Listing listing = flagged(w, w.seller());
        mvc.perform(give(w.seller(), addressOf(listing), "FALSE_POSITIVE", "private words"));
        assertThat(rows(listing)).hasSize(1);
        jdbc.update("DELETE FROM workspace_listing WHERE id = ?", listing.id());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM workspace_finding_verdict WHERE listing_id = ?", Long.class, listing.id())).isZero();
    }
}
