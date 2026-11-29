package com.thanhdatpb.listingguard.api.workspace.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.thanhdatpb.listingguard.api.trademark.watchlist.WatchlistModels.EntryInput;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.WorkspaceException;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditModels.NewFinding;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditTypes.Level;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditTypes.Source;
import com.thanhdatpb.listingguard.api.workspace.page.DraftCheckLimiter;
import com.thanhdatpb.listingguard.api.workspace.page.DraftChecker;
import com.thanhdatpb.listingguard.api.workspace.page.DraftChecker.Draft;
import com.thanhdatpb.listingguard.api.workspace.profile.RuleCatalog;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * The test of unsaved text (ADR-068 §4a): it finds what the background audit finds in the same text, with the levels, the allowlist and the watchlist of the
 * project, and it writes nothing: the rows of every table that holds a check, an audit, a history or a verdict are counted before and after.
 */
class ListingPageDraftCheckIntegrationTest extends ListingPageBase {

    private static final String LONG_TITLE = "Mug ".repeat(40).strip();
    private static final String TITLE_LENGTH = RuleCatalog.key("listing-rules", "ETSY", "title_length");

    private static final List<String> TABLES = List.of("listing_check", "finding", "trademark_check", "trademark_check_finding", "workspace_listing",
            "workspace_listing_history", "workspace_listing_audit", "workspace_listing_finding", "workspace_audit_run", "workspace_finding_verdict",
            "finding_verdict", "client_usage", "workspace_status_override", "workspace_export_log");

    private Map<String, Long> counts() {
        Map<String, Long> counts = new LinkedHashMap<>();
        for (String table : TABLES) {
            if (Boolean.TRUE.equals(jdbc.queryForObject("SELECT to_regclass(?) IS NOT NULL", Boolean.class, table))) {
                counts.put(table, jdbc.queryForObject("SELECT COUNT(*) FROM " + table, Long.class));
            }
        }
        // what a save would move: the version and the content hash of the listing
        counts.put("listing versions", jdbc.queryForObject("SELECT COALESCE(SUM(version), 0) FROM workspace_listing", Long.class));
        counts.put("usage", jdbc.queryForObject("SELECT COALESCE(SUM(used), 0) FROM client_usage", Long.class));
        return counts;
    }

    private DraftChecker.Item one(World w, com.thanhdatpb.listingguard.api.console.ConsoleAccount who, Listing listing, Map<String, String> typed) {
        return checker.check(actorOf(who), List.of(new Draft(listing.id(), typed))).items().get(0);
    }

    @Test
    void aTestFindsWhatTheAuditFindsInTheSameTextAndWritesNothing() {
        World w = world();
        serve("draft", "Zorvex");
        Listing listing = etsyListing(w, w.seller(), w.alphaShop(), "D-1", "Plain mug", "Plain.", "gift");
        assertThat(rulesOf(listing)).isEmpty();
        Map<String, Long> before = counts();

        DraftChecker.Item item = one(w, w.seller(), listing, Map.of("title", LONG_TITLE + " Zorvex"));

        assertThat(item.valid()).isTrue();
        assertThat(item.findings()).extracting(NewFinding::ruleId).contains("title_length");
        NewFinding mark = item.findings().stream().filter(f -> f.source() == Source.CATALOG).findFirst().orElseThrow();
        assertThat(mark.level()).isEqualTo(Level.HIGH);
        assertThat(mark.field()).isEqualTo("title");
        // the place is in the text that was typed, not in the stored one
        assertThat(item.texts().get("title").substring(mark.spanStart(), mark.spanEnd())).isEqualToIgnoringCase("Zorvex");
        assertThat(item.trademarkRan()).isTrue();
        assertThat(item.findings()).allSatisfy(f -> assertThat(f.isNew()).as("a draft has no \"new\" risk").isFalse());
        assertThat(counts()).as("a test writes nothing and uses no quota").isEqualTo(before);

        // saving the same text makes the audit find the same things at the same places
        editor.save(actorOf(w.seller()), listing.id(), listing.version(), Map.of("title", LONG_TITLE + " Zorvex"));
        List<Map<String, Object>> stored = findingsOf(listing);
        assertThat(stored).extracting(row -> row.get("rule_id")).containsExactlyInAnyOrderElementsOf(item.findings().stream().map(NewFinding::ruleId).toList());
        for (NewFinding f : item.findings()) {
            assertThat(stored).anySatisfy(row -> {
                assertThat(row.get("rule_id")).isEqualTo(f.ruleId());
                assertThat(row.get("level")).isEqualTo(f.level().code());
                assertThat(row.get("span_start")).isEqualTo(f.spanStart());
                assertThat(row.get("span_end")).isEqualTo(f.spanEnd());
            });
        }
    }

    @Test
    void aTestUsesTheLevelsTheAllowlistAndTheWatchlistOfTheProjectOfTheAccount() {
        World w = world();
        Listing alpha = etsyListing(w, w.seller(), w.alphaShop(), "D-2", "Plain mug", "Plain.", "gift");
        Listing beta = etsyListing(w, w.owner(), w.betaShop(), "D-3", "Plain mug", "Plain.", "gift");
        Map<String, String> typed = Map.of("title", LONG_TITLE);
        assertThat(one(w, w.seller(), alpha, typed).findings()).extracting(NewFinding::ruleId).contains("title_length");
        assertThat(one(w, w.owner(), beta, typed).findings()).extracting(NewFinding::ruleId).contains("title_length");

        // the lead of Alpha turns the rule off for Alpha: the test of Alpha stops reporting it, the one of Beta does not
        profileService.setLevel(actorOf(w.lead()), w.alpha().id(), TITLE_LENGTH, "OFF", "our titles are long on purpose");
        assertThat(one(w, w.seller(), alpha, typed).findings()).extracting(NewFinding::ruleId).doesNotContain("title_length");
        assertThat(one(w, w.owner(), beta, typed).findings()).extracting(NewFinding::ruleId).contains("title_length");

        // a mark on Alpha's own watchlist is found in Alpha's text and not in Beta's
        watchlists.replaceProject(w.client(), w.alpha().id(), List.of(new EntryInput("Quasar", List.of(), List.of(), null, "synthetic", true)), "test", null);
        Map<String, String> marked = Map.of("title", "Quasar mug");
        NewFinding hit = one(w, w.seller(), alpha, marked).findings().stream().filter(f -> f.source() == Source.WATCHLIST).findFirst().orElseThrow();
        assertThat(hit.mark()).isEqualToIgnoringCase("Quasar");
        assertThat(one(w, w.owner(), beta, marked).findings()).noneMatch(f -> f.source() == Source.WATCHLIST);
    }

    @Test
    void aSetOfUpTo65ListingsIsOneTestAndMoreIsRefused() {
        World w = world();
        Listing listing = etsyListing(w, w.seller(), w.alphaShop(), "D-4", "Plain mug", "Plain.", "gift");
        List<Draft> sixtyFive = new ArrayList<>();
        for (int i = 0; i < DraftChecker.MAX_LISTINGS; i++) {
            sixtyFive.add(new Draft(listing.id(), Map.of("title", "Mug " + i)));
        }
        assertThat(checker.check(actorOf(w.seller()), sixtyFive).items()).hasSize(65);
        sixtyFive.add(new Draft(listing.id(), Map.of()));
        assertThatThrownBy(() -> checker.check(actorOf(w.seller()), sixtyFive)).isInstanceOfSatisfying(WorkspaceException.class, e -> assertThat(e.code()).isEqualTo("check.too_many"));
        assertThatThrownBy(() -> checker.check(actorOf(w.seller()), List.of())).isInstanceOfSatisfying(WorkspaceException.class, e -> assertThat(e.code()).isEqualTo("check.empty"));
    }

    @Test
    void aPersonMayTestOnlyACertainNumberOfTimesInAMinute() {
        World w = world();
        Listing listing = etsyListing(w, w.seller(), w.alphaShop(), "D-5", "Plain mug", "Plain.", "gift");
        for (int i = 0; i < 6; i++) {
            checker.check(actorOf(w.seller()), List.of(new Draft(listing.id(), Map.of("title", "Mug " + i))));
        }
        assertThatThrownBy(() -> checker.check(actorOf(w.seller()), List.of(new Draft(listing.id(), Map.of()))))
                .isInstanceOfSatisfying(DraftCheckLimiter.Limited.class, e -> assertThat(e.retryAfterSeconds()).isBetween(1L, 60L));
        // the limit is the person's: somebody else still tests
        checker.check(actorOf(w.lead()), List.of(new Draft(listing.id(), Map.of())));
    }

    @Test
    void aListingOfAnotherClientOrOfAProjectThePersonDoesNotSeeIsNotThere() {
        World w = world();
        World other = world();
        Listing mine = etsyListing(w, w.seller(), w.alphaShop(), "D-6", "Plain mug", "Plain.", "gift");
        Listing theirs = etsyListing(other, other.seller(), other.alphaShop(), "D-7", "Plain mug", "Plain.", "gift");
        for (Listing foreign : List.of(theirs)) {
            assertThatThrownBy(() -> checker.check(actorOf(w.seller()), List.of(new Draft(foreign.id(), Map.of()))))
                    .isInstanceOfSatisfying(WorkspaceException.class, e -> assertThat(e.code()).isEqualTo("listing.unknown"));
        }
        assertThatThrownBy(() -> checker.check(actorOf(w.outsider()), List.of(new Draft(mine.id(), Map.of()))))
                .isInstanceOfSatisfying(WorkspaceException.class, e -> assertThat(e.code()).isEqualTo("listing.unknown"));
    }

    @Test
    void aCellThatIsTooLongIsReportedAndNothingElseIsLost() {
        World w = world();
        Listing listing = etsyListing(w, w.seller(), w.alphaShop(), "D-8", "Plain mug", "Plain.", "gift");
        DraftChecker.Result result = checker.check(actorOf(w.seller()), List.of(new Draft(listing.id(), Map.of("description", "x".repeat(40_000))),
                new Draft(listing.id(), Map.of("title", "Fine mug"))));
        assertThat(result.items().get(0).valid()).isFalse();
        assertThat(result.items().get(0).errorCode()).isEqualTo("value.too_long");
        assertThat(result.items().get(1).valid()).isTrue();
    }
}
