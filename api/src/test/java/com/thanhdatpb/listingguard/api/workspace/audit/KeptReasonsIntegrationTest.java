package com.thanhdatpb.listingguard.api.workspace.audit;

import static org.assertj.core.api.Assertions.assertThat;

import com.thanhdatpb.listingguard.api.console.ConsoleAccount;
import com.thanhdatpb.listingguard.api.feedback.FeedbackTarget;
import com.thanhdatpb.listingguard.api.feedback.FeedbackVerdict;
import com.thanhdatpb.listingguard.api.feedback.FindingFeedbackService.Mine;
import com.thanhdatpb.listingguard.api.workspace.ListingStatusService;
import com.thanhdatpb.listingguard.api.workspace.ListingStatusService.Block;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.SellerAccount;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Template;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTemplates;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditContexts.Context;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditModels.StoredAudit;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditModels.StoredFinding;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditTypes.Level;
import com.thanhdatpb.listingguard.api.workspace.page.WorkspaceFindingFeedback;
import com.thanhdatpb.listingguard.api.workspace.page.WorkspaceFindingFeedback.Reason;
import com.thanhdatpb.listingguard.api.workspace.page.WorkspaceFindingFeedback.Subject;
import com.thanhdatpb.listingguard.api.workspace.requirements.TemplateRequirementService;
import com.thanhdatpb.listingguard.workspace.sheets.TemplateRequirements;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;

/**
 * ADR-127: a reason belongs to what it is about, the words or the mark in its field, and not to the version of the check or to the place in the list. It stays
 * through a new catalog, a new ruleset, a new entry of the watchlist and an edit elsewhere; it is asked for again when the words, the mark or the level are not what
 * they were. Every listing, mark and person is invented.
 */
@TestPropertySource(properties = {"listing-guard.app.nav.enabled=true", "listing-guard.app.web.enabled=true", "listing-guard.console.mode=workspace",
        "listing-guard.workspace.template-requirements.enabled=true"})
class KeptReasonsIntegrationTest extends VariationsBase {

    private static final String LONG = "Plain mug for coffee, tea and cocoa with a wide handle and a flat base for every kitchen shelf";
    private static final String TEMPLATE = "template-requirements:AMAZON:";
    private static final String CELL = "template_required_missing";

    @Autowired
    private WorkspaceFindingFeedback feedback;
    @Autowired
    private TemplateRequirementService requirements;
    @Autowired
    private WorkspaceTemplates templates;
    @Autowired
    private ListingAuditor auditor;
    @Autowired
    private ListingStatusService gate;
    @Autowired
    private AuditContexts contexts;

    private World w;
    private SellerAccount shop;
    private Listing mug;

    @BeforeEach
    void aListingWithAnAlmostMark() {
        w = world();
        shop = amazonShop(w, "Amazon Alpha");
        serve("kept", "quorra vale", "zorvex lumen");
        mug = family(w, shop, "MUG-P", 1).get(1);
    }

    // ------------------------------------------------------------------ what a test asks

    private StoredAudit check(Listing listing) {
        return store.audit(listing.clientId(), listing.id()).orElseThrow();
    }

    private List<StoredFinding> findings(Listing listing) {
        return store.findings(listing.clientId(), listing.id());
    }

    private StoredFinding only(Listing listing, String rule, String mark) {
        List<StoredFinding> found = findings(listing).stream().filter(f -> f.ruleId().equals(rule) && (mark == null || mark.equalsIgnoreCase(f.mark()))).toList();
        assertThat(found).as(rule + " " + mark + " in " + findings(listing)).hasSize(1);
        return found.get(0);
    }

    private Subject subject(Listing listing, StoredFinding finding) {
        return Subject.of(check(listing), finding, FindingFingerprints.of(fresh(listing)));
    }

    private void say(ConsoleAccount who, Listing listing, StoredFinding finding, FeedbackVerdict verdict, String note) {
        feedback.recordRead(actorOf(who), fresh(listing), accountOf(w, listing), check(listing), finding, verdict, note);
    }

    /** What is said about a finding now, with the reader's eyes: the reasons on the page. */
    private List<String> said(Listing listing, StoredFinding finding) {
        Subject subject = subject(listing, finding);
        return feedback.reasons(listing.clientId(), List.of(subject)).getOrDefault(subject, List.of()).stream().map(Reason::note).toList();
    }

    /** The same question asked by the person who wrote it. */
    private List<String> mine(ConsoleAccount who, Listing listing, StoredFinding finding) {
        StoredAudit audit = check(listing);
        Mine mine = feedback.mine(listing.clientId(), who.getId(), fresh(listing), audit, findings(listing))
                .get(FeedbackTarget.workspace(finding.pack(), listing.id(), finding.position(), audit.inputHash()).key());
        return mine == null ? List.of() : List.of(mine.note());
    }

    private void assertSaid(Listing listing, String rule, String mark, String... notes) {
        StoredFinding finding = only(listing, rule, mark);
        assertThat(said(listing, finding)).as("the reasons of " + rule + " " + mark).containsExactly(notes);
        assertThat(mine(w.seller(), listing, finding)).as("what the seller said of " + rule + " " + mark).containsExactly(notes);
    }

    private long rows(Listing listing) {
        return jdbc.queryForObject("SELECT count(*) FROM workspace_finding_verdict WHERE listing_id = ?", Long.class, listing.id());
    }

    // ------------------------------------------------------------------ another version of the check

    @Test
    void aReasonStaysThroughANewCatalogANewRulesetAndANewEntryOfTheWatchlist() {
        edit(w, mug, Map.of("item_name", LONG + " Quorra Valle"));
        audit();
        StoredFinding almost = only(mug, "catalog_fuzzy", "quorra vale");
        assertThat(almost.level()).isEqualTo(Level.MEDIUM);
        say(w.seller(), mug, almost, FeedbackVerdict.FALSE_POSITIVE, "The street the studio is in");
        say(w.seller(), mug, only(mug, "title_length", null), FeedbackVerdict.CORRECT, "The shop sells it under this name");
        String version = check(mug).analysisVersion();

        serve("kept-later", "aardlo quem", "quorra vale", "zorvex lumen");
        audit();
        String later = check(mug).analysisVersion();
        assertThat(later).as("the catalog is part of the version").isNotEqualTo(version);
        assertThat(check(mug).inputHash()).isEqualTo(subject(mug, almost).content());
        assertSaid(mug, "catalog_fuzzy", "quorra vale", "The street the studio is in");
        assertSaid(mug, "title_length", null, "The shop sells it under this name");

        watch(w.team(), "Teld Brin");
        audit();
        assertThat(check(mug).analysisVersion()).as("the watchlist is part of the version").isNotIn(version, later);
        assertSaid(mug, "catalog_fuzzy", "quorra vale", "The street the studio is in");
        assertSaid(mug, "title_length", null, "The shop sells it under this name");

        String before = check(mug).analysisVersion();
        checkedWith(mug, now -> new Context(now.marketplace(), "amazon-of-next-year", "trademark-risk-of-next-year", now.catalogVersion(), now.watchlistVersion(),
                now.watchlistRevision(), now.catalogAvailability(), now.cloneLeftover(), now.projectId(), now.ruleProfile(), now.niceClasses(), now.catalogActivation()));
        assertThat(check(mug).analysisVersion()).as("the rulesets are part of the version").isNotEqualTo(before);
        assertSaid(mug, "catalog_fuzzy", "quorra vale", "The street the studio is in");
        assertSaid(mug, "title_length", null, "The shop sells it under this name");

        // who and when are those of the day it was written
        Subject subject = subject(mug, only(mug, "catalog_fuzzy", "quorra vale"));
        Reason reason = feedback.reasons(w.client(), List.of(subject)).get(subject).get(0);
        assertThat(reason.by()).isEqualTo(w.seller().getEmail());
        assertThat(reason.verdict()).isEqualTo(FeedbackVerdict.FALSE_POSITIVE);
        assertThat(reason.at()).isEqualTo(jdbc.queryForObject("SELECT updated_at FROM workspace_finding_verdict WHERE listing_id = ? AND rule_id = 'catalog_fuzzy'",
                java.sql.Timestamp.class, mug.id()).toInstant());
    }

    /** Audits a listing in a context the application has not reached yet: the rulesets of a later release. */
    private void checkedWith(Listing listing, Function<Context, Context> later) {
        Template template = templates.find(w.client(), listing.templateId()).orElseThrow();
        Context now = contexts.of(w.client(), "AMAZON", w.alpha().id());
        ListingAuditor.Env env = auditor.env(w.client(), listing.accountId(), shop.marketplace(), template, later.apply(now), Map::of);
        assertThat(auditor.audit(env, fresh(listing), null).outcome()).isEqualTo(ListingAuditor.Outcome.AUDITED);
    }

    // ------------------------------------------------------------------ another text

    @Test
    void anEditElsewhereLeavesAReasonAndAnEditOfTheWordsAsksAgain() {
        edit(w, mug, Map.of("item_name", "Mug from Quorra Valle", "bullet_point2", "Made in Quorra Valle"));
        audit();
        assertThat(findings(mug).stream().filter(f -> f.ruleId().equals("catalog_fuzzy")).map(StoredFinding::field)).containsExactly("title", "bullet_points[1]");
        StoredFinding title = findings(mug).stream().filter(f -> f.ruleId().equals("catalog_fuzzy")).findFirst().orElseThrow();
        say(w.seller(), mug, title, FeedbackVerdict.FALSE_POSITIVE, "The street the studio is in");
        StoredFinding bullet = findings(mug).stream().filter(f -> f.ruleId().equals("catalog_fuzzy")).toList().get(1);
        assertThat(said(mug, bullet)).as("the same words in another field are another thing").isEmpty();

        // another field, another place in the same field, another case: the words are the same
        edit(w, mug, Map.of("bullet_point2", "Easy to wash", "product_description", "Another plain mug."));
        audit();
        assertSaid(mug, "catalog_fuzzy", "quorra vale", "The street the studio is in");
        edit(w, mug, Map.of("item_name", "Large red mug from QUORRA  VALLE for tea"));
        audit();
        assertSaid(mug, "catalog_fuzzy", "quorra vale", "The street the studio is in");
        assertThat(rows(mug)).isEqualTo(1);

        // other words near the same mark
        edit(w, mug, Map.of("item_name", "Mug from Quorra Valley"));
        audit();
        assertSaid(mug, "catalog_fuzzy", "quorra vale");
        // another mark
        edit(w, mug, Map.of("item_name", "Mug from Zorvex Lumenn"));
        audit();
        assertSaid(mug, "catalog_fuzzy", "zorvex lumen");
        // and the words that were judged are still judged when they come back
        edit(w, mug, Map.of("item_name", "Mug from Quorra Valle"));
        audit();
        assertSaid(mug, "catalog_fuzzy", "quorra vale", "The street the studio is in");
    }

    @Test
    void twoFindingsOfOneRuleThatSwapPlacesKeepTheirOwnReasons() {
        edit(w, mug, Map.of("item_name", "Quorra Valle and Zorvex Lumenn mug"));
        audit();
        StoredFinding first = only(mug, "catalog_fuzzy", "quorra vale");
        StoredFinding second = only(mug, "catalog_fuzzy", "zorvex lumen");
        assertThat(first.position()).isLessThan(second.position());
        say(w.seller(), mug, first, FeedbackVerdict.FALSE_POSITIVE, "The street");
        say(w.seller(), mug, second, FeedbackVerdict.CORRECT, "A lamp we built");

        edit(w, mug, Map.of("item_name", "Zorvex Lumenn and Quorra Valle mug"));
        audit();
        assertThat(only(mug, "catalog_fuzzy", "quorra vale").position()).as("they swapped").isEqualTo(second.position());
        assertSaid(mug, "catalog_fuzzy", "quorra vale", "The street");
        assertSaid(mug, "catalog_fuzzy", "zorvex lumen", "A lamp we built");
    }

    /** The text is what it was, but a later check lists the findings in another order: what is written then must not take the row of the other finding. */
    @Test
    void aVerdictAtAPlaceAnotherFindingHadLeavesTheOtherOne() {
        edit(w, mug, Map.of("item_name", "Quorra Valle and Zorvex Lumenn mug"));
        audit();
        StoredFinding first = only(mug, "catalog_fuzzy", "quorra vale");
        StoredFinding second = only(mug, "catalog_fuzzy", "zorvex lumen");
        say(w.seller(), mug, first, FeedbackVerdict.FALSE_POSITIVE, "The street");
        jdbc.update("UPDATE workspace_listing_finding SET position = CASE position WHEN ? THEN 900 ELSE 901 END WHERE listing_id = ? AND position IN (?, ?)",
                first.position(), mug.id(), first.position(), second.position());
        jdbc.update("UPDATE workspace_listing_finding SET position = CASE position WHEN 900 THEN ? ELSE ? END WHERE listing_id = ? AND position IN (900, 901)",
                second.position(), first.position(), mug.id());
        assertThat(only(mug, "catalog_fuzzy", "zorvex lumen").position()).isEqualTo(first.position());
        assertSaid(mug, "catalog_fuzzy", "quorra vale", "The street");
        assertSaid(mug, "catalog_fuzzy", "zorvex lumen");

        say(w.seller(), mug, only(mug, "catalog_fuzzy", "zorvex lumen"), FeedbackVerdict.CORRECT, "A lamp we built");
        assertThat(rows(mug)).isEqualTo(2);
        say(w.seller(), mug, only(mug, "catalog_fuzzy", "quorra vale"), FeedbackVerdict.FALSE_POSITIVE, "The street of the studio");
        assertSaid(mug, "catalog_fuzzy", "quorra vale", "The street of the studio");
        assertSaid(mug, "catalog_fuzzy", "zorvex lumen", "A lamp we built");
    }

    // ------------------------------------------------------------------ another level

    @Test
    void aReasonCountsAtItsLevelAndBelowAndNeverAbove() {
        requirements.mark(actorOf(w.lead()), mug.templateId(), "generic_keywords", TemplateRequirements.Level.REQUIRED, false, "synthetic");
        edit(w, mug, Map.of("generic_keywords", ""));
        level("WARNING");
        assertThat(only(mug, CELL, null).level()).isEqualTo(Level.WARNING);
        say(w.seller(), mug, only(mug, CELL, null), FeedbackVerdict.CORRECT, "This shop writes none");

        level("INFO");
        assertThat(only(mug, CELL, null).level()).isEqualTo(Level.INFO);
        assertSaid(mug, CELL, null, "This shop writes none");
        level("ERROR");
        assertThat(only(mug, CELL, null).level()).isEqualTo(Level.ERROR);
        assertSaid(mug, CELL, null);
        level("WARNING");
        assertSaid(mug, CELL, null, "This shop writes none");

        // what is said at the higher level counts there and below
        level("ERROR");
        say(w.seller(), mug, only(mug, CELL, null), FeedbackVerdict.CORRECT, "Agreed with the lead");
        assertSaid(mug, CELL, null, "Agreed with the lead");
        assertThat(only(mug, CELL, null).level()).as("a reason lowers no level").isEqualTo(Level.ERROR);
        assertThat(gate.verdicts(w.client(), List.of(mug.id())).get(mug.id()).blocks()).as("and opens no gate").contains(Block.ERROR);
        level("WARNING");
        assertSaid(mug, CELL, null, "Agreed with the lead");
    }

    private void level(String level) {
        profileService.setLevel(actorOf(w.lead()), w.alpha().id(), TEMPLATE + CELL, level, "synthetic");
        audit();
    }

    // ------------------------------------------------------------------ somebody else's

    @Test
    void theSameWordsInAnotherListingAnotherProjectOrAtAnotherClientHaveNoReason() {
        edit(w, mug, Map.of("item_name", "Mug from Quorra Valle"));
        Listing brother = family(w, shop, "CUP-P", 1).get(1);
        edit(w, brother, Map.of("item_name", "Mug from Quorra Valle"));
        Listing beta = etsyListing(w, w.owner(), w.betaShop(), "B-1", "Mug from Quorra Valle", "Plain.", "gift");
        World other = world();
        Listing theirs = etsyListing(other, other.owner(), other.alphaShop(), "O-1", "Mug from Quorra Valle", "Plain.", "gift");
        audit();
        say(w.seller(), mug, only(mug, "catalog_fuzzy", "quorra vale"), FeedbackVerdict.FALSE_POSITIVE, "The street the studio is in");
        assertSaid(mug, "catalog_fuzzy", "quorra vale", "The street the studio is in");
        for (Listing listing : List.of(brother, beta, theirs)) {
            StoredFinding finding = only(listing, "catalog_fuzzy", "quorra vale");
            assertThat(said(listing, finding)).as(listing.sku()).isEmpty();
            assertThat(subject(listing, finding).fingerprint()).isNotEqualTo(subject(mug, only(mug, "catalog_fuzzy", "quorra vale")).fingerprint());
        }
        // not even whoever knows the very subject reads it through another client
        assertThat(feedback.reasons(other.client(), List.of(subject(mug, only(mug, "catalog_fuzzy", "quorra vale"))))).isEmpty();
        // and what is stored about it says no word of the listing
        Map<String, Object> row = jdbc.queryForMap("SELECT * FROM workspace_finding_verdict WHERE listing_id = ?", mug.id());
        assertThat((String) row.get("fingerprint")).matches("[0-9a-f]{64}");
        assertThat(row.toString().toLowerCase(java.util.Locale.ROOT)).doesNotContain("quorra");
    }

    // ------------------------------------------------------------------ the template

    @Test
    void aCellOfTheTemplateIsAnotherThingOnlyWithAnotherValueOrInAnotherColumn() {
        requirements.mark(actorOf(w.lead()), mug.templateId(), "generic_keywords", TemplateRequirements.Level.CONDITIONAL, false, "synthetic");
        requirements.mark(actorOf(w.lead()), mug.templateId(), "bullet_point2", TemplateRequirements.Level.CONDITIONAL, false, "synthetic");
        profileService.setLevel(actorOf(w.lead()), w.alpha().id(), TEMPLATE + "template_conditional_review", "WARNING", "synthetic");
        edit(w, mug, Map.of("generic_keywords", "", "bullet_point2", ""));
        audit();
        List<StoredFinding> asked = findings(mug).stream().filter(f -> f.pack().equals("template-requirements")).toList();
        assertThat(asked).as(findings(mug).toString()).extracting(StoredFinding::about).containsExactlyInAnyOrder("generic_keywords", "bullet_point2");
        StoredFinding keywords = asked.stream().filter(f -> f.about().equals("generic_keywords")).findFirst().orElseThrow();
        say(w.seller(), mug, keywords, FeedbackVerdict.CORRECT, "This shop writes none");

        // the first of the two is gone and the one that stays moves up; the title has another text as well
        edit(w, mug, Map.of("bullet_point2", "Easy to wash", "item_name", "A mug"));
        serve("kept-template", "aardlo quem");
        audit();
        StoredFinding left = findings(mug).stream().filter(f -> f.pack().equals("template-requirements")).findFirst().orElseThrow();
        assertThat(left.about()).isEqualTo("generic_keywords");
        assertThat(said(mug, left)).containsExactly("This shop writes none");
        edit(w, mug, Map.of("bullet_point2", ""));
        audit();
        for (StoredFinding finding : findings(mug)) {
            if (finding.pack().equals("template-requirements")) {
                assertThat(said(mug, finding)).as(finding.about()).hasSize(finding.about().equals("generic_keywords") ? 1 : 0);
            }
        }
    }

    // ------------------------------------------------------------------ what was written before

    @Test
    void aRowOfBeforeCountsForItsOwnCheckAndGetsItsAddressOnlyFromThatCheck() {
        edit(w, mug, Map.of("item_name", "Mug from Quorra Valle"));
        audit();
        Listing old = family(w, shop, "OLD-P", 1).get(1);
        edit(w, old, Map.of("item_name", "Cup from Quorra Valle"));
        audit();
        for (Listing listing : List.of(mug, old)) {
            say(w.seller(), listing, only(listing, "catalog_fuzzy", "quorra vale"), FeedbackVerdict.FALSE_POSITIVE, "The street");
        }
        String address = address(mug);
        // the check of the other one is made again before its row is filled, with another text
        edit(w, old, Map.of("item_name", "Cup from Quorra Valle in red"));
        audit();
        jdbc.update("UPDATE workspace_finding_verdict SET fingerprint = NULL WHERE client_id = ?", w.client());
        assertThat(said(old, only(old, "catalog_fuzzy", "quorra vale"))).as("nobody knows whether it is the same").isEmpty();

        fill();
        assertThat(address(mug)).as("the stored check is the one it was given on").isEqualTo(address);
        assertThat(address(old)).as("nothing is guessed").isNull();
        serve("kept-old", "aardlo quem", "quorra vale");
        audit();
        assertSaid(mug, "catalog_fuzzy", "quorra vale", "The street");

        // a check that is made again with the same text fills them first, without the job
        jdbc.update("UPDATE workspace_finding_verdict SET fingerprint = NULL, analysis_version = ? WHERE listing_id = ?", check(mug).analysisVersion(), mug.id());
        serve("kept-older", "brellgo tann", "quorra vale");
        audit();
        assertThat(address(mug)).isEqualTo(address);
        assertSaid(mug, "catalog_fuzzy", "quorra vale", "The street");
    }

    private String address(Listing listing) {
        return jdbc.queryForObject("SELECT fingerprint FROM workspace_finding_verdict WHERE listing_id = ?", String.class, listing.id());
    }

    /** What the job does, one row at a time: rows of other tests may be in the shared database. */
    private void fill() {
        long after = 0;
        do {
            after = store.fingerprintVerdicts(after, 1);
        } while (after > 0);
    }

    // ------------------------------------------------------------------ in one read

    @Test
    void theReasonsOfManyFindingsAreReadTogetherTheLatestOfEachPersonFirst() {
        edit(w, mug, Map.of("item_name", LONG + " Quorra Valle"));
        audit();
        StoredFinding almost = only(mug, "catalog_fuzzy", "quorra vale");
        StoredFinding length = only(mug, "title_length", null);
        say(w.seller(), mug, almost, FeedbackVerdict.FALSE_POSITIVE, "First");
        say(w.lead(), mug, almost, FeedbackVerdict.CORRECT, "Second");
        say(w.seller(), mug, almost, FeedbackVerdict.CORRECT, "Third");
        say(w.lead(), mug, length, FeedbackVerdict.NOT_USEFUL, "No reason to leave it");
        Map<String, List<String>> notes = new HashMap<>();
        feedback.reasons(w.client(), List.of(subject(mug, almost), subject(mug, length)))
                .forEach((subject, reasons) -> notes.put(subject.rule(), reasons.stream().map(Reason::note).toList()));
        assertThat(notes).containsOnlyKeys("catalog_fuzzy").containsEntry("catalog_fuzzy", List.of("Third", "Second"));
        assertThat(feedback.reasons(w.client(), List.of())).isEmpty();
        // who takes a reason back by calling the finding not useful has none left
        say(w.seller(), mug, almost, FeedbackVerdict.NOT_USEFUL, null);
        assertThat(said(mug, almost)).containsExactly("Second");
    }
}
