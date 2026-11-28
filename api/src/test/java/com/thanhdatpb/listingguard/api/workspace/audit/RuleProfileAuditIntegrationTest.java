package com.thanhdatpb.listingguard.api.workspace.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.thanhdatpb.listingguard.api.console.ConsoleAccount;
import com.thanhdatpb.listingguard.api.console.ConsoleRole;
import com.thanhdatpb.listingguard.api.workspace.ListingStatusService;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess.Actor;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.SellerAccount;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Template;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ExportFormat;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.Marketplace;
import com.thanhdatpb.listingguard.api.workspace.profile.RuleCatalog;
import com.thanhdatpb.listingguard.api.workspace.profile.RuleProfileService;
import com.thanhdatpb.listingguard.api.workspace.profile.RuleProfileStore;
import com.thanhdatpb.listingguard.api.workspace.profile.RuleProfiles;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.Project;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.ProjectException;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.ProjectRole;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectStore;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;

/**
 * The rule profiles of the projects (ADR-067) on a real database, read at the end state: what a new project is seeded with, what a level does to the
 * findings the audit stores and to the gate, that a trademark rule and a watchlist entry cannot be lowered, the allowlist of catalog marks, the audit of
 * only the project whose profile changed, the permissions and the copy of another project's levels.
 */
@TestPropertySource(properties = {"listing-guard.workspace.projects.enabled=true", "listing-guard.workspace.rule-profiles.enabled=true"})
class RuleProfileAuditIntegrationTest extends AuditIntegrationBase {

    private static final String TITLE_LENGTH = RuleCatalog.key("listing-rules", "ETSY", "title_length");
    private static final String TAG_COUNT = RuleCatalog.key("listing-rules", "ETSY", "tag_count");

    @Autowired
    ProjectStore projectStore;
    @Autowired
    RuleProfileService service;
    @Autowired
    RuleProfileStore profileStore;
    @Autowired
    RuleProfiles profiles;
    @Autowired
    RuleCatalog catalog;
    @Autowired
    ListingStatusService gate;

    private record World(Team team, Project alpha, Project beta, SellerAccount alphaShop, SellerAccount betaShop, Actor owner, Actor leadAlpha, Actor leadBeta,
                         Actor sellerAlpha, Actor adminOutside) {
    }

    private Actor actorOf(ConsoleAccount account) {
        return new Actor(account.getId(), account.getClientId(), account.getEmail(), account.getRole() == ConsoleRole.ADMIN, account.getRole());
    }

    private ConsoleAccount person(UUID client, String prefix, ConsoleRole role) {
        return console.saveAndFlush(new ConsoleAccount(prefix + "-" + UUID.randomUUID() + "@example.test", client, role));
    }

    private World world() {
        Team team = team();
        UUID client = team.client().getId();
        Project alpha = projectStore.createProject(client, "Alpha", "ALPHA", null);
        Project beta = projectStore.createProject(client, "Beta", "BETA", null);
        ConsoleAccount owner = person(client, "ow", ConsoleRole.OWNER);
        ConsoleAccount leadA = person(client, "la", ConsoleRole.MEMBER);
        ConsoleAccount leadB = person(client, "lb", ConsoleRole.MEMBER);
        ConsoleAccount sellerA = person(client, "sa", ConsoleRole.MEMBER);
        projectStore.putMember(client, alpha.id(), leadA.getId(), ProjectRole.LEAD, null);
        projectStore.putMember(client, beta.id(), leadB.getId(), ProjectRole.LEAD, null);
        projectStore.putMember(client, alpha.id(), sellerA.getId(), ProjectRole.SELLER, null);
        SellerAccount alphaShop = accounts.create(client, Marketplace.ETSY, "Alpha Shop", null, ExportFormat.XLSM, alpha.id(), null);
        SellerAccount betaShop = accounts.create(client, Marketplace.ETSY, "Beta Shop", null, ExportFormat.XLSM, beta.id(), null);
        return new World(team, alpha, beta, alphaShop, betaShop, actorOf(owner), actorOf(leadA), actorOf(leadB), actorOf(sellerA), actorOf(team.adminAccount()));
    }

    private Listing longTitle(World w, SellerAccount shop, String sku) {
        Template template = etsyTemplate(w.team(), shop);
        // 160 characters: the title limit of Etsy is 140 and its source is verified
        return insert(w.team(), shop, template, sku, fields("Mug ".repeat(40).strip(), "A plain description.", "gift"), null);
    }

    private List<String> levelsOf(Listing listing, String rule) {
        return jdbc.queryForList("SELECT level FROM workspace_listing_finding WHERE listing_id = ? AND rule_id = ?", String.class, listing.id(), rule);
    }

    private int version(Project project) {
        return jdbc.queryForObject("SELECT version FROM workspace_rule_profile WHERE project_id = ?", Integer.class, project.id());
    }

    private long auditRuns(SellerAccount shop) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM workspace_audit_run WHERE account_id = ?", Long.class, shop.id());
    }

    // ------------------------------------------------------------------ seed and defaults

    @Test
    void aNewProjectIsSeededWithTheDefaultLevelOfEveryRuleAndOnlyAVerifiedMandatoryRuleIsAnError() {
        World w = world();
        long rules = catalog.entries().stream().filter(e -> !e.locked()).count();
        assertThat(rules).isPositive();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM workspace_rule_level WHERE project_id = ?", Long.class, w.alpha().id())).isEqualTo(rules);
        assertThat(version(w.alpha())).isEqualTo(1);
        assertThat(jdbc.queryForList("SELECT kind FROM workspace_rule_event WHERE project_id = ?", String.class, w.alpha().id())).containsExactly("SEED");
        // the default: ERROR only for a rule that was an ERROR and has a verified source; a secondary source is capped at WARNING
        assertThat(levelRow(w.alpha(), TITLE_LENGTH)).isEqualTo("ERROR");
        assertThat(levelRow(w.alpha(), TAG_COUNT)).as("an ERROR of the ruleset with a secondary source").isEqualTo("WARNING");
        assertThat(jdbc.queryForList("SELECT rule_key FROM workspace_rule_level WHERE project_id = ? AND level = 'ERROR'", String.class, w.alpha().id()))
                .allSatisfy(key -> assertThat(catalog.find(key).orElseThrow().status()).hasToString("VERIFIED"));
        // the Amazon ruleset has one mandatory rule
        assertThat(jdbc.queryForList("SELECT rule_key FROM workspace_rule_level WHERE project_id = ? AND level = 'ERROR' AND rule_key LIKE '%:AMAZON:%'", String.class,
                w.alpha().id())).containsExactly(RuleCatalog.key("listing-rules", "AMAZON", "required_fields"));
        // an internal rule is at most a WARNING and a trademark rule has no row at all
        assertThat(levelRow(w.alpha(), RuleCatalog.key("clone-leftover", "ANY", "clone_leftover_from_source"))).isEqualTo("WARNING");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM workspace_rule_level WHERE project_id = ? AND rule_key LIKE 'trademark-risk:%'", Long.class,
                w.alpha().id())).isZero();
        assertThat(profileStore.version(w.team().client().getId(), w.alpha().id())).contains(1);
    }

    private String levelRow(Project project, String key) {
        return jdbc.queryForObject("SELECT level FROM workspace_rule_level WHERE project_id = ? AND rule_key = ?", String.class, project.id(), key);
    }

    // ------------------------------------------------------------------ the audit

    @Test
    void aLevelIsAppliedToTheStoredFindingsOffMakesNoFindingAndOnlyTheChangedProjectIsAuditedAgain() {
        World w = world();
        Listing a = longTitle(w, w.alphaShop(), "A-1");
        Listing b = longTitle(w, w.betaShop(), "B-1");
        audit();
        assertThat(levelsOf(a, "title_length")).containsExactly("error");
        assertThat(levelsOf(b, "title_length")).containsExactly("error");
        assertThat(stateOf(a)).isEqualTo("ERROR");
        assertThat(jdbc.queryForObject("SELECT rule_profile_version FROM workspace_listing_audit WHERE listing_id = ?", Integer.class, a.id())).isEqualTo(1);
        long betaRuns = auditRuns(w.betaShop());
        long alphaRuns = auditRuns(w.alphaShop());
        var verdicts = gate.verdicts(w.team().client().getId(), List.of(a.id(), b.id()));
        assertThat(verdicts.get(a.id()).blocks()).contains(ListingStatusService.Block.ERROR);

        service.setLevel(w.leadAlpha(), w.alpha().id(), TITLE_LENGTH, "OFF", "Alpha writes long titles on purpose");
        assertThat(version(w.alpha())).isEqualTo(2);
        // between the change and the next audit the gate does not decide on levels the project no longer has
        assertThat(gate.verdicts(w.team().client().getId(), List.of(a.id())).get(a.id()).blocks()).containsExactly(ListingStatusService.Block.UNCHECKED);
        assertThat(gate.verdicts(w.team().client().getId(), List.of(b.id())).get(b.id()).blocks()).contains(ListingStatusService.Block.ERROR);

        audit();
        assertThat(levelsOf(a, "title_length")).as("OFF: no finding is made").isEmpty();
        assertThat(levelsOf(b, "title_length")).as("the other project keeps its finding").containsExactly("error");
        assertThat(auditRuns(w.alphaShop())).as("the project whose profile changed is audited again").isEqualTo(alphaRuns + 1);
        assertThat(auditRuns(w.betaShop())).as("another project is not").isEqualTo(betaRuns);
        assertThat(jdbc.queryForObject("SELECT rule_profile_version FROM workspace_listing_audit WHERE listing_id = ?", Integer.class, a.id())).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT reason FROM workspace_audit_run WHERE account_id = ? ORDER BY created_at DESC, id DESC LIMIT 1", String.class,
                w.alphaShop().id())).isEqualTo("RULESET");
        var after = gate.verdicts(w.team().client().getId(), List.of(a.id(), b.id()));
        assertThat(after.get(a.id()).blocks()).as("a text that breaks no rule of this project passes the gate").doesNotContain(ListingStatusService.Block.ERROR,
                ListingStatusService.Block.UNCHECKED);
        assertThat(after.get(b.id()).blocks()).contains(ListingStatusService.Block.ERROR);
    }

    @Test
    void aRuleWhoseSourceIsSecondaryIsAWarningThatNeverHoldsBackAndCannotBeRaisedToAnError() {
        World w = world();
        Template template = etsyTemplate(w.team(), w.alphaShop());
        // 15 tags, the limit of the ruleset is 13: its source is secondary
        String[] tags = new String[15];
        for (int i = 0; i < tags.length; i++) {
            tags[i] = "tagnumber" + (char) ('a' + i);
        }
        Listing listing = insert(w.team(), w.alphaShop(), template, "A-2", fields("A short and plain title", "A plain description.", tags), null);
        audit();
        assertThat(levelsOf(listing, "tag_count")).containsExactly("warning");
        assertThat(stateOf(listing)).isEqualTo("WARNING");
        assertThat(gate.verdicts(w.team().client().getId(), List.of(listing.id())).get(listing.id()).blocks()).isEmpty();

        assertThatThrownBy(() -> service.setLevel(w.leadAlpha(), w.alpha().id(), TAG_COUNT, "ERROR", "we want it to block"))
                .isInstanceOf(ProjectException.class).extracting("code").isEqualTo("rules.level.invalid");
        service.setLevel(w.leadAlpha(), w.alpha().id(), TAG_COUNT, "INFO", "only a hint for us");
        audit();
        assertThat(levelsOf(listing, "tag_count")).containsExactly("info");
        assertThat(stateOf(listing)).as("an INFO finding is listed and does not count").isIn("CLEAN", "INCOMPLETE");
    }

    @Test
    void aReasonIsRequiredAndEveryChangeIsInTheHistory() {
        World w = world();
        assertThatThrownBy(() -> service.setLevel(w.leadAlpha(), w.alpha().id(), TITLE_LENGTH, "WARNING", "  "))
                .isInstanceOf(ProjectException.class).extracting("code").isEqualTo("rules.reason.required");
        assertThatThrownBy(() -> service.setLevel(w.leadAlpha(), w.alpha().id(), TITLE_LENGTH, "WARNING", "x".repeat(301)))
                .isInstanceOf(ProjectException.class).extracting("code").isEqualTo("rules.reason.long");
        assertThatThrownBy(() -> service.setLevel(w.leadAlpha(), w.alpha().id(), "listing-rules:ETSY:nothing", "OFF", "why"))
                .isInstanceOf(ProjectException.class).extracting("code").isEqualTo("rules.rule.unknown");
        assertThat(version(w.alpha())).isEqualTo(1);
        service.setLevel(w.leadAlpha(), w.alpha().id(), TITLE_LENGTH, "WARNING", "Alpha accepts long titles");
        var events = profileStore.events(w.team().client().getId(), w.alpha().id(), 10);
        assertThat(events).hasSize(2);
        assertThat(events.get(0).kind()).isEqualTo(RuleProfileStore.EventKind.LEVEL);
        assertThat(events.get(0).from().name()).isEqualTo("ERROR");
        assertThat(events.get(0).to().name()).isEqualTo("WARNING");
        assertThat(events.get(0).reason()).isEqualTo("Alpha accepts long titles");
        assertThat(events.get(0).by()).isEqualTo(w.leadAlpha().accountId());
        assertThat(events.get(0).version()).isEqualTo(2);
        // the same level again changes nothing
        service.setLevel(w.leadAlpha(), w.alpha().id(), TITLE_LENGTH, "WARNING", "again");
        assertThat(version(w.alpha())).isEqualTo(2);
    }

    // ------------------------------------------------------------------ trademark

    @Test
    void aTrademarkRuleCannotBeLoweredAndAnAllowedCatalogMarkIsSkippedOnlyInItsProject() {
        World w = world();
        serve("p", "Qualmark");
        Listing a = insert(w.team(), w.alphaShop(), etsyTemplate(w.team(), w.alphaShop()), "A-3", fields("Soft Qualmark hoodie for you", "A plain description."), null);
        Listing b = insert(w.team(), w.betaShop(), etsyTemplate(w.team(), w.betaShop()), "B-3", fields("Soft Qualmark hoodie for you", "A plain description."), null);
        audit();
        var before = findingsOf(a);
        assertThat(before).anySatisfy(f -> assertThat(String.valueOf(f.get("source"))).isEqualTo("CATALOG"));
        String level = String.valueOf(before.stream().filter(f -> "CATALOG".equals(String.valueOf(f.get("source")))).findFirst().orElseThrow().get("level"));

        // the scanner's level is not a level of the profile
        assertThatThrownBy(() -> service.setLevel(w.owner(), w.alpha().id(), RuleCatalog.key("trademark-risk", "ANY", "catalog_exact"), "OFF", "no"))
                .isInstanceOf(ProjectException.class).extracting("code").isEqualTo("rules.rule.locked");
        assertThat(catalog.entries().stream().filter(e -> e.pack().equals("trademark-risk")).toList()).isNotEmpty().allSatisfy(e -> assertThat(e.locked()).isTrue());

        assertThatThrownBy(() -> service.addAllowed(w.leadAlpha(), w.alpha().id(), "Qualmark", " ")).isInstanceOf(ProjectException.class)
                .extracting("code").isEqualTo("rules.reason.required");
        service.addAllowed(w.leadAlpha(), w.alpha().id(), "Qualmark", "Our own registered brand");
        assertThatThrownBy(() -> service.addAllowed(w.leadAlpha(), w.alpha().id(), "QUALMARK", "again")).isInstanceOf(ProjectException.class)
                .extracting("code").isEqualTo("rules.mark.duplicate");
        audit();
        assertThat(findingsOf(a)).as("the project that allows the mark").noneSatisfy(f -> assertThat(String.valueOf(f.get("source"))).isEqualTo("CATALOG"));
        assertThat(findingsOf(b)).as("the other project keeps the finding at the scanner's level").anySatisfy(f -> {
            assertThat(String.valueOf(f.get("source"))).isEqualTo("CATALOG");
            assertThat(String.valueOf(f.get("level"))).isEqualTo(level);
        });
        assertThat(profileStore.events(w.team().client().getId(), w.alpha().id(), 5).get(0).kind()).isEqualTo(RuleProfileStore.EventKind.ALLOW_ADD);

        // removing the entry brings the finding back and keeps the entry in the history
        UUID entry = profileStore.allowed(w.team().client().getId(), w.alpha().id(), true).get(0).id();
        service.removeAllowed(w.leadAlpha(), w.alpha().id(), entry, "Not ours after all");
        audit();
        assertThat(findingsOf(a)).anySatisfy(f -> assertThat(String.valueOf(f.get("source"))).isEqualTo("CATALOG"));
        assertThat(profileStore.allowed(w.team().client().getId(), w.alpha().id(), false)).hasSize(1).allSatisfy(row -> assertThat(row.removedAt()).isNotNull());
        assertThat(profileStore.allowed(w.team().client().getId(), w.alpha().id(), true)).isEmpty();
    }

    @Test
    void aWatchlistEntryIsNeverSkippedByTheAllowlist() {
        World w = world();
        watch(w.team(), "Zorvex");
        Listing a = insert(w.team(), w.alphaShop(), etsyTemplate(w.team(), w.alphaShop()), "A-4", fields("Soft Zorvex hoodie for you", "A plain description."), null);
        service.addAllowed(w.leadAlpha(), w.alpha().id(), "Zorvex", "We think it is fine");
        audit();
        assertThat(findingsOf(a)).anySatisfy(f -> assertThat(String.valueOf(f.get("source"))).isEqualTo("WATCHLIST"));
    }

    // ------------------------------------------------------------------ permissions and copy

    @Test
    void onlyALeadOfTheProjectAndAnOwnerManageItsProfile() {
        World w = world();
        assertThat(service.mayManage(w.leadAlpha(), w.alpha().id())).isTrue();
        assertThat(service.mayManage(w.owner(), w.alpha().id())).isTrue();
        assertThat(service.mayManage(w.owner(), w.beta().id())).isTrue();
        assertThat(service.mayManage(w.sellerAlpha(), w.alpha().id())).isFalse();
        assertThat(service.mayManage(w.adminOutside(), w.alpha().id())).as("an ADMIN who is not in the project").isFalse();
        // a project the person cannot see is not found; one they see and may not manage is forbidden
        assertThatThrownBy(() -> service.setLevel(w.leadAlpha(), w.beta().id(), TITLE_LENGTH, "OFF", "why")).isInstanceOf(ProjectException.class)
                .extracting("code").isEqualTo("not-found");
        assertThatThrownBy(() -> service.setLevel(w.sellerAlpha(), w.alpha().id(), TITLE_LENGTH, "OFF", "why")).isInstanceOf(ProjectException.class)
                .extracting("code").isEqualTo("forbidden");
        assertThatThrownBy(() -> service.page(w.adminOutside(), w.alpha().id())).isInstanceOf(ProjectException.class);
        assertThat(version(w.alpha())).isEqualTo(1);
        // another client's project is not found
        World other = world();
        assertThatThrownBy(() -> service.page(w.owner(), other.alpha().id())).isInstanceOf(ProjectException.class).extracting("code").isEqualTo("not-found");
    }

    @Test
    void aProfileIsCopiedFromAProjectThePersonAlsoManagesAndTheAllowlistStays() {
        World w = world();
        service.setLevel(w.leadBeta(), w.beta().id(), TITLE_LENGTH, "OFF", "Beta does not mind");
        service.addAllowed(w.leadBeta(), w.beta().id(), "Qualmark", "Beta owns it");
        // the lead of Alpha does not manage Beta: not a source
        assertThatThrownBy(() -> service.copyFrom(w.leadAlpha(), w.alpha().id(), w.beta().id(), "copy")).isInstanceOf(ProjectException.class);
        service.copyFrom(w.owner(), w.alpha().id(), w.beta().id(), "Alpha follows Beta");
        assertThat(levelRow(w.alpha(), TITLE_LENGTH)).isEqualTo("OFF");
        assertThat(profileStore.allowed(w.team().client().getId(), w.alpha().id(), true)).as("the allowlist is not copied").isEmpty();
        assertThat(version(w.alpha())).isEqualTo(2);
        assertThat(profileStore.events(w.team().client().getId(), w.alpha().id(), 10)).extracting(RuleProfileStore.EventRow::kind)
                .contains(RuleProfileStore.EventKind.COPY, RuleProfileStore.EventKind.LEVEL);
        assertThatThrownBy(() -> service.copyFrom(w.owner(), w.alpha().id(), w.alpha().id(), "same")).isInstanceOf(ProjectException.class)
                .extracting("code").isEqualTo("rules.copy.same");
    }

    // ------------------------------------------------------------------ what the page shows

    @Test
    void aRuleIsMarkedToReviewOnlyAboveTheRateFromEnoughVerdicts() {
        World w = world();
        UUID client = w.team().client().getId();
        UUID account = w.team().adminAccount().getId();
        verdicts(client, account, "title_promotional_terms", 12, 3);
        verdicts(client, account, "tag_length", 9, 9);
        verdicts(client, account, "duplicate_tags", 10, 2);
        verdicts(client, account, "tag_characters", 10, 3);
        var page = service.page(w.leadAlpha(), w.alpha().id());
        assertThat(rowOf(page, "title_promotional_terms").review()).as("25% of 12").isTrue();
        assertThat(rowOf(page, "tag_length").review()).as("all false but only 9 verdicts").isFalse();
        assertThat(rowOf(page, "duplicate_tags").review()).as("exactly 20% is not above the threshold").isFalse();
        assertThat(rowOf(page, "tag_characters").review()).as("30% of 10").isTrue();
        assertThat(rowOf(page, "title_promotional_terms").rate()).isEqualTo(0.25);
        assertThat(rowOf(page, "title_length").rate()).as("no verdicts").isNull();
    }

    private RuleProfileService.Row rowOf(RuleProfileService.Page page, String ruleId) {
        return page.rows().stream().filter(r -> r.entry().ruleId().equals(ruleId) && r.entry().marketplace().equals("ETSY")).findFirst().orElseThrow();
    }

    private void verdicts(UUID client, UUID account, String rule, int total, int falsePositives) {
        for (int i = 0; i < total; i++) {
            jdbc.update("INSERT INTO finding_verdict (client_id, account_id, pack_id, check_id, finding_position, marketplace_code, rule_id, source, finding_level, "
                    + "analysis_version, verdict) VALUES (?, ?, 'listing-rules', ?, 0, 'ETSY', ?, 'RULE', 'WARNING', 'v', ?)", client, account, UUID.randomUUID(), rule,
                    i < falsePositives ? "FALSE_POSITIVE" : "CORRECT");
        }
    }

    @Test
    void theOccurrencesOfTheLastDaysAreCountedForTheProjectOnly() {
        World w = world();
        longTitle(w, w.alphaShop(), "A-5");
        longTitle(w, w.betaShop(), "B-5");
        longTitle(w, w.betaShop(), "B-6");
        audit();
        assertThat(rowOf(service.page(w.leadAlpha(), w.alpha().id()), "title_length").occurrences()).isEqualTo(1);
        assertThat(rowOf(service.page(w.leadBeta(), w.beta().id()), "title_length").occurrences()).isEqualTo(2);
        jdbc.update("UPDATE workspace_listing_audit SET audited_at = now() - interval '40 days' WHERE client_id = ?", w.team().client().getId());
        assertThat(rowOf(service.page(w.leadBeta(), w.beta().id()), "title_length").occurrences()).as("older than 30 days").isZero();
    }
}
