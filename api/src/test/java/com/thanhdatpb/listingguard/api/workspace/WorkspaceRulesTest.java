package com.thanhdatpb.listingguard.api.workspace;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.thanhdatpb.listingguard.api.console.ConsoleAccount;
import com.thanhdatpb.listingguard.api.console.ConsoleAccountRoles;
import com.thanhdatpb.listingguard.api.console.ConsoleRole;
import com.thanhdatpb.listingguard.api.console.ConsoleUser;
import com.thanhdatpb.listingguard.api.workspace.StandardTargets.Kind;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess.Actor;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceProperties.EditScope;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.Marketplace;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.util.unit.DataSize;

/** The small rules of the workspace that need no database: the permission matrix, the settings, the YAML lists, the schema and the commands. */
class WorkspaceRulesTest {

    // ---------------------------------------------------------------- permissions (ADR-059)

    @Test
    void aMemberChangesOnlyTheirOwnListingsUnlessTheScopeIsAllAndAnAdminChangesEverything() {
        UUID me = UUID.randomUUID();
        UUID other = UUID.randomUUID();
        Actor member = new Actor(me, UUID.randomUUID(), "m@example.test", false);
        Actor admin = new Actor(UUID.randomUUID(), member.clientId(), "a@example.test", true);
        WorkspaceAccess own = new WorkspaceAccess(Mockito.mock(ConsoleAccountRoles.class), PlanFixtures.properties(EditScope.OWN));
        WorkspaceAccess all = new WorkspaceAccess(Mockito.mock(ConsoleAccountRoles.class), PlanFixtures.properties(EditScope.ALL));

        assertThat(own.canEdit(member, me)).isTrue();
        assertThat(own.canEdit(member, other)).isFalse();
        assertThat(own.canEdit(member, null)).isFalse();
        assertThat(all.canEdit(member, other)).isTrue();
        assertThat(all.canEdit(member, null)).isTrue();
        assertThat(own.canEdit(admin, other)).isTrue();
        assertThat(own.canEdit(admin, null)).isTrue();
        // managing accounts and templates, the responsible person and deleting never depend on the scope
        assertThat(own.canManage(admin)).isTrue();
        assertThat(all.canManage(member)).isFalse();
    }

    @Test
    void theRoleComesFromTheDatabaseAndAnAccountOfAnotherClientHasNoAccess() {
        ConsoleAccountRoles roles = Mockito.mock(ConsoleAccountRoles.class);
        UUID client = UUID.randomUUID();
        ConsoleAccount admin = new ConsoleAccount("admin@example.test", client, ConsoleRole.ADMIN);
        Mockito.when(roles.account(new ConsoleUser("admin@example.test", client))).thenReturn(Optional.of(admin));
        Mockito.when(roles.account(new ConsoleUser("admin@example.test", UUID.randomUUID()))).thenReturn(Optional.empty());
        WorkspaceAccess access = new WorkspaceAccess(roles, PlanFixtures.properties(EditScope.OWN));

        assertThat(access.actor(new ConsoleUser("admin@example.test", client))).hasValueSatisfying(a -> {
            assertThat(a.admin()).isTrue();
            assertThat(a.clientId()).isEqualTo(client);
        });
        assertThat(access.actor(new ConsoleUser("admin@example.test", UUID.randomUUID()))).isEmpty();
    }

    // ---------------------------------------------------------------- settings

    @Test
    void theWorkspaceIsOffByDefaultAndOwnIsTheDefaultScope() throws IOException {
        // the defaults of the record (no property set) and of application.yml
        WorkspaceProperties bound = new org.springframework.boot.context.properties.bind.Binder(
                new org.springframework.boot.context.properties.source.MapConfigurationPropertySource(Map.of()))
                .bindOrCreate("listing-guard.workspace", WorkspaceProperties.class);
        assertThat(bound.enabled()).isFalse();
        assertThat(bound.memberEditScope()).isEqualTo(EditScope.OWN);
        assertThat(bound.importMaxRows()).isEqualTo(10_000);
        assertThat(bound.importMaxBytes()).isEqualTo(DataSize.ofMegabytes(20));
        assertThat(bound.maxTemplateBytes()).isEqualTo(DataSize.ofMegabytes(10));
        assertThat(bound.historyKeep()).isEqualTo(20);
        assertThat(bound.historyKeepDays()).isEqualTo(14);
        String yaml = Files.readString(Path.of("src/main/resources/application.yml"), StandardCharsets.UTF_8);
        assertThat(yaml).contains("enabled: ${LISTING_GUARD_WORKSPACE_ENABLED:false}")
                .contains("member-edit-scope: ${LISTING_GUARD_WORKSPACE_MEMBER_EDIT_SCOPE:own}");
    }

    @Test
    void theLimitsTheReaderGetsAreTheConfiguredOnes() {
        WorkspaceProperties properties = PlanFixtures.properties(EditScope.OWN);

        assertThat(properties.limits(false).maxBytes()).isEqualTo(20L << 20);
        assertThat(properties.limits(true).maxBytes()).isEqualTo(10L << 20);
        assertThat(properties.limits(false).maxRows()).isEqualTo(10_000 + WorkspaceProperties.HEADER_ALLOWANCE);
        assertThat(properties.limits(false).minInflateRatio()).isEqualTo(0.01);
        assertThatThrownBy(() -> new WorkspaceProperties(true, EditScope.OWN, DataSize.ofMegabytes(1), DataSize.ofMegabytes(1), 0, 1, 1, 14,
                Duration.ofHours(1), 0.01, DataSize.ofMegabytes(1), DataSize.ofMegabytes(1))).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void theApplicationRefusesToStartWhenAnImportCouldBeLargerThanTheUploadLimit() {
        WorkspaceConfig config = new WorkspaceConfig();
        WorkspaceProperties properties = PlanFixtures.properties(EditScope.OWN);

        assertThatThrownBy(() -> config.workspaceStartupCheck(properties, new MockEnvironment()
                .withProperty("spring.servlet.multipart.max-file-size", "10MB"))).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("LISTING_GUARD_MULTIPART_MAX_FILE_SIZE");
        assertThat(config.workspaceStartupCheck(properties, new MockEnvironment().withProperty("spring.servlet.multipart.max-file-size", "25MB")))
                .isNotNull();
    }

    // ---------------------------------------------------------------- the YAML lists (unverified guesses)

    @Test
    void theGuessesAreUnverifiedAndOnlyFillInAProposal() {
        StandardTargets targets = StandardTargets.load();

        assertThat(targets.guess(Marketplace.AMAZON, "item_sku")).hasValueSatisfying(t -> assertThat(t.kind()).isEqualTo(Kind.SKU));
        assertThat(targets.guess(Marketplace.AMAZON, "Seller SKU")).hasValueSatisfying(t -> assertThat(t.key()).isEqualTo("sku"));
        assertThat(targets.guess(Marketplace.AMAZON, "bullet_point[marketplace_id=X]#1.value")).hasValueSatisfying(t -> assertThat(t.key()).isEqualTo("bullet_points"));
        assertThat(targets.guess(Marketplace.AMAZON, "Tiêu đề")).hasValueSatisfying(t -> assertThat(t.key()).isEqualTo("title"));
        assertThat(targets.guess(Marketplace.AMAZON, "feed_product_type")).hasValueSatisfying(t -> assertThat(t.key()).isEqualTo("product_type"));
        assertThat(targets.guess(Marketplace.AMAZON, "totally_unknown_column")).isEmpty();
        // tags are an Etsy field and search terms an Amazon one: the same word means the field of the marketplace
        assertThat(targets.guess(Marketplace.ETSY, "tags")).hasValueSatisfying(t -> assertThat(t.key()).isEqualTo("tags"));
        assertThat(targets.guess(Marketplace.ETSY, "TAG7")).hasValueSatisfying(t -> assertThat(t.key()).isEqualTo("tags"));
        assertThat(targets.guess(Marketplace.AMAZON, "keywords")).hasValueSatisfying(t -> assertThat(t.key()).isEqualTo("search_terms"));
        assertThat(targets.isParentValue(" Parent ")).isTrue();
        assertThat(targets.isChildValue("CHILD")).isTrue();
        assertThat(targets.isChildValue("variation")).isFalse();
        assertThat(StandardTargets.normalize("  Bullet Point 1 ")).isEqualTo("bulletpoint1");
    }

    @Test
    void theEtsyFieldListIsUnverifiedFixedAndHoldsTheMainFields() {
        EtsyFields etsy = EtsyFields.load();
        StandardTargets targets = StandardTargets.load();

        assertThat(etsy.fields()).contains("title", "description", "tags", "materials", "personalization", "price", "quantity", "sku");
        // every Etsy field is a standard target of the marketplace, so a listing can be checked later without another mapping
        etsy.fields().forEach(field -> assertThat(targets.find(Marketplace.ETSY, field)).as(field).isPresent());
    }

    // ---------------------------------------------------------------- the schema equals the enums

    @Test
    void everyCheckConstraintOfTheMigrationEqualsItsJavaEnum() throws IOException {
        String sql = Files.readString(Path.of("src/main/resources/db/migration/V57__listing_workspace.sql"), StandardCharsets.UTF_8);

        assertThat(constraint(sql, "ck_workspace_account_marketplace")).containsExactlyElementsOf(names(Marketplace.values()));
        assertThat(constraint(sql, "ck_workspace_account_export")).containsExactlyElementsOf(names(WorkspaceTypes.ExportFormat.values()));
        assertThat(constraint(sql, "ck_workspace_template_kind")).containsExactlyElementsOf(names(WorkspaceTypes.TemplateKind.values()));
        assertThat(constraint(sql, "ck_workspace_listing_role")).containsExactlyElementsOf(names(WorkspaceTypes.ListingRole.values()));
        assertThat(constraint(sql, "ck_workspace_listing_source")).containsExactlyElementsOf(names(WorkspaceTypes.ListingSource.values()));
        // V69 (ADR-072) replaced the statuses with the ones of the review added
        String review = Files.readString(Path.of("src/main/resources/db/migration/V69__workspace_listing_review.sql"), StandardCharsets.UTF_8);
        assertThat(constraint(review, "ck_workspace_listing_status")).containsExactlyElementsOf(names(WorkspaceTypes.ListingStatus.values()));
        // V59 (ADR-062) replaced the kinds of change; the value list it writes is the one the enum has
        String editor = Files.readString(Path.of("src/main/resources/db/migration/V59__workspace_editor_and_cloning.sql"), StandardCharsets.UTF_8);
        assertThat(constraint(editor, "ck_workspace_history_kind")).containsExactlyElementsOf(names(WorkspaceTypes.ChangeKind.values()));
        assertThat(constraint(editor, "ck_workspace_override_state")).contains("CLEAN", "WARNING", "ERROR", "NEW_RISK", "INCOMPLETE", "NONE", "STALE");
        assertThat(constraint(sql, "ck_workspace_template_format")).contains("XLSX", "XLSM", "TSV", "CSV", "BUILTIN");
    }

    @Test
    void everyTableOfTheMigrationIsAdditiveAndEveryChildPointsToItsParentThroughTheClient() throws IOException {
        // V57 is the workspace, V58 the background audit (ADR-061), V59 the editor and the clone (ADR-062); all belong to the purge and the export.
        // V57 and V58 only create; V59 creates one table and replaces one CHECK of the history (its only ALTER and its only DROP).
        String editor = Files.readString(Path.of("src/main/resources/db/migration/V59__workspace_editor_and_cloning.sql"), StandardCharsets.UTF_8);
        String sql = Files.readString(Path.of("src/main/resources/db/migration/V57__listing_workspace.sql"), StandardCharsets.UTF_8) + "\n"
                + Files.readString(Path.of("src/main/resources/db/migration/V58__workspace_background_audit.sql"), StandardCharsets.UTF_8);

        assertThat(sql).doesNotContainIgnoringCase("ALTER TABLE").doesNotContainIgnoringCase("DROP ");
        assertThat(editor.lines().filter(line -> line.toUpperCase(java.util.Locale.ROOT).startsWith("ALTER TABLE")).toList())
                .hasSize(2).first().isEqualTo("ALTER TABLE workspace_listing_history DROP CONSTRAINT ck_workspace_history_kind;");
        assertThat(editor).contains("ALTER TABLE workspace_listing_history ADD CONSTRAINT ck_workspace_history_kind CHECK (change_kind IN (");
        assertThat(editor).containsOnlyOnce("DROP ").doesNotContainIgnoringCase("TRUNCATE").doesNotContainIgnoringCase("DELETE FROM");
        // V60 (ADR-063) creates the export log and adds two nullable columns; its shape is held by ExportSchemaTest
        String export = Files.readString(Path.of("src/main/resources/db/migration/V60__workspace_export.sql"), StandardCharsets.UTF_8);
        // V63 (ADR-066) creates the projects, brands, people, settings, the project watchlist, the picker's memory and the transfers (all workspace_*, each with client_id) and
        // adds two nullable columns and their keys to the account; its one DROP replaces the check of the console role (OWNER). Its shape is held by ProjectsSchemaTest.
        String projects = Files.readString(Path.of("src/main/resources/db/migration/V63__workspace_projects_brands_roles.sql"), StandardCharsets.UTF_8);
        // V64 (ADR-067) creates the four tables of the rule profiles (all workspace_*, each with client_id) and adds one nullable column and widens one check; its shape is held by RuleProfilesSchemaTest.
        String profiles = Files.readString(Path.of("src/main/resources/db/migration/V64__workspace_rule_profiles.sql"), StandardCharsets.UTF_8);
        // V65 (ADR-068) creates the table of the verdicts on the findings (workspace_*, with client_id); its shape is held by ListingPageSchemaTest.
        String verdicts = Files.readString(Path.of("src/main/resources/db/migration/V65__workspace_finding_feedback.sql"), StandardCharsets.UTF_8);
        // V66 (ADR-069) creates the saves of the families and the choices of a person (workspace_*, each with client_id) and adds one nullable column to the history; its shape is held by FamiliesSchemaTest.
        String families = Files.readString(Path.of("src/main/resources/db/migration/V66__workspace_amazon_families.sql"), StandardCharsets.UTF_8);
        // V67 (ADR-070) creates the counter of the numbers of the sets (workspace_*, with client_id) and adds two nullable columns to the listings; its shape is held by VariationsSchemaTest.
        String variations = Files.readString(Path.of("src/main/resources/db/migration/V67__workspace_family_variations.sql"), StandardCharsets.UTF_8);
        // V68 (ADR-071) creates the three tables of the template requirements (workspace_*, each with client_id and a composite key to the template) and adds one nullable column to the audit.
        String requirements = Files.readString(Path.of("src/main/resources/db/migration/V68__workspace_template_requirements.sql"), StandardCharsets.UTF_8);
        // V69 (ADR-072) creates the five tables of the review (workspace_*, each with client_id) and adds three nullable columns to the listings; it widens the two status
        // columns, and its one DROP replaces the check of the statuses with one that holds the old ones and three more
        String review = Files.readString(Path.of("src/main/resources/db/migration/V69__workspace_listing_review.sql"), StandardCharsets.UTF_8);
        assertThat(review).containsOnlyOnce("DROP ").doesNotContainIgnoringCase("TRUNCATE").doesNotContainIgnoringCase("DELETE FROM");
        // V70 (ADR-073) creates the runs of the bulk fixes, their rows and the choice of the start page (workspace_*, each with client_id) and adds nullable columns; its one DROP
        // replaces the check of the kinds of a family's save with one that holds the old ones and two more
        String queue = Files.readString(Path.of("src/main/resources/db/migration/V70__workspace_work_queue_and_bulk_fixes.sql"), StandardCharsets.UTF_8);
        assertThat(queue).containsOnlyOnce("DROP ").doesNotContainIgnoringCase("TRUNCATE").doesNotContainIgnoringCase("DELETE FROM");
        // V71 (ADR-074) creates the five tables of the dashboards (workspace_*, each with client_id) and adds two nullable columns to the log of exports
        String dashboards = Files.readString(Path.of("src/main/resources/db/migration/V71__workspace_portfolio_dashboards.sql"), StandardCharsets.UTF_8);
        assertThat(dashboards).doesNotContain("DROP ").doesNotContainIgnoringCase("TRUNCATE").doesNotContainIgnoringCase("DELETE FROM");
        // V113 (ADR-119) creates what was taken down, its pictures and the hashes of the pictures (workspace_*, each with client_id); its one ALTER adds the composite
        // key of the design checks that the takedowns point at
        String takedowns = Files.readString(Path.of("src/main/resources/db/migration/V113__workspace_takedown.sql"), StandardCharsets.UTF_8);
        assertThat(takedowns).doesNotContain("DROP ").containsOnlyOnce("ALTER TABLE").contains("ALTER TABLE workspace_design_check ADD CONSTRAINT")
                .doesNotContainIgnoringCase("TRUNCATE").doesNotContainIgnoringCase("DELETE FROM");
        String before = sql + "\n" + editor + "\n" + export + "\n" + projects + "\n" + profiles + "\n" + verdicts + "\n" + families + "\n" + variations + "\n" + requirements
                + "\n" + review + "\n" + queue + "\n" + dashboards + "\n" + takedowns;
        // V72 (ADR-077) creates the four tables of the alerts by project (workspace_*, each with client_id); it changes no table
        String alerts = Files.readString(Path.of("src/main/resources/db/migration/V72__workspace_project_alerts.sql"), StandardCharsets.UTF_8);
        assertThat(alerts).doesNotContain("DROP ").doesNotContain("ALTER TABLE").doesNotContainIgnoringCase("TRUNCATE").doesNotContainIgnoringCase("DELETE FROM");
        // V79 (ADR-081) creates the table of the pictures of the listings (workspace_*, with client_id); it changes no table. V78 only adds columns to the listings
        String pictures = Files.readString(Path.of("src/main/resources/db/migration/V79__workspace_listing_assets.sql"), StandardCharsets.UTF_8);
        assertThat(pictures).doesNotContain("DROP ").doesNotContain("ALTER TABLE").doesNotContainIgnoringCase("TRUNCATE").doesNotContainIgnoringCase("DELETE FROM");
        String ads = Files.readString(Path.of("src/main/resources/db/migration/V93__ads_sp_bulksheet.sql"), StandardCharsets.UTF_8);
        String feed = Files.readString(Path.of("src/main/resources/db/migration/V94__workspace_feed_reports.sql"), StandardCharsets.UTF_8);
        assertThat(feed).doesNotContainIgnoringCase("TRUNCATE").doesNotContainIgnoringCase("DELETE FROM").doesNotContainIgnoringCase("DROP TABLE");
        // V95 (ADR-098) adds one nullable column to the rows of a report
        String levels = Files.readString(Path.of("src/main/resources/db/migration/V95__workspace_feed_report_raw_level.sql"), StandardCharsets.UTF_8);
        assertThat(levels).doesNotContain("DROP ").doesNotContainIgnoringCase("TRUNCATE").doesNotContainIgnoringCase("DELETE FROM");
        // V96 (ADR-100) adds the suggested bids of the ads screen (with client_id) and two nullable columns of a batch
        String screen = Files.readString(Path.of("src/main/resources/db/migration/V96__ads_sp_screen.sql"), StandardCharsets.UTF_8);
        assertThat(screen).doesNotContain("DROP ").doesNotContainIgnoringCase("TRUNCATE").doesNotContainIgnoringCase("DELETE FROM");
        // V97 (ADR-101) creates the hints of the error codes (with client_id), an index, and adds one nullable column to the log of the ads exports
        String hints = Files.readString(Path.of("src/main/resources/db/migration/V97__workspace_file_status_hints.sql"), StandardCharsets.UTF_8);
        assertThat(hints).doesNotContain("DROP ").doesNotContainIgnoringCase("TRUNCATE").doesNotContainIgnoringCase("DELETE FROM");
        // V98 creates the map of the tracking import (workspace_*, with client_id) and adds three nullable columns to the listings
        String tracking = Files.readString(Path.of("src/main/resources/db/migration/V98__workspace_tracking_import.sql"), StandardCharsets.UTF_8);
        assertThat(tracking).doesNotContain("DROP ").doesNotContainIgnoringCase("TRUNCATE").doesNotContainIgnoringCase("DELETE FROM");
        // V99 (ADR-102) creates the targets of the ads (with client_id) and adds columns; its two drops replace the key of the entity index and its list of kinds
        String products = Files.readString(Path.of("src/main/resources/db/migration/V99__ads_sb_sd.sql"), StandardCharsets.UTF_8);
        assertThat(products).doesNotContain("DROP TABLE").doesNotContain("DROP COLUMN").doesNotContainIgnoringCase("TRUNCATE").doesNotContainIgnoringCase("DELETE FROM");
        // V104 (ADR-107) creates the statement and the confirmations of a printed design (workspace_*, each with client_id); it changes no table
        String design = Files.readString(Path.of("src/main/resources/db/migration/V104__workspace_design_review.sql"), StandardCharsets.UTF_8);
        assertThat(design).doesNotContain("DROP ").doesNotContain("ALTER TABLE").doesNotContainIgnoringCase("TRUNCATE").doesNotContainIgnoringCase("DELETE FROM");
        String catalog = Files.readString(Path.of("src/main/resources/db/migration/V105__catalog_operations.sql"), StandardCharsets.UTF_8);
        assertThat(catalog).doesNotContain("DROP ").doesNotContainIgnoringCase("TRUNCATE").doesNotContainIgnoringCase("DELETE FROM")
                .contains("FOREIGN KEY (listing_id, client_id) REFERENCES workspace_listing (id, client_id)");
        // V108 (ADR-111) creates the design checks (workspace_*, with client_id and a composite key to the project); its one DROP replaces the check of the
        // project roles with one that holds the old ones and DESIGNER
        String designs = Files.readString(Path.of("src/main/resources/db/migration/V108__workspace_design_check.sql"), StandardCharsets.UTF_8);
        assertThat(designs).containsOnlyOnce("DROP ").doesNotContain("DROP TABLE").doesNotContain("DROP COLUMN").doesNotContainIgnoringCase("TRUNCATE")
                .doesNotContainIgnoringCase("DELETE FROM").contains("REFERENCES workspace_project (id, client_id)");
        // V109 (ADR-112) creates what was seen in pictures and what was answered (workspace_*, each with client_id); it changes no table
        String objects = Files.readString(Path.of("src/main/resources/db/migration/V109__workspace_picture_objects.sql"), StandardCharsets.UTF_8);
        assertThat(objects).doesNotContain("DROP ").doesNotContain("ALTER TABLE").doesNotContainIgnoringCase("TRUNCATE").doesNotContainIgnoringCase("DELETE FROM");
        // V110 (ADR-113) creates the requests for the USPTO status of a mark (workspace_*, with client_id) and adds one column to the runs of the TSDR job
        String requests = Files.readString(Path.of("src/main/resources/db/migration/V110__workspace_tsdr_request.sql"), StandardCharsets.UTF_8);
        assertThat(requests).doesNotContain("DROP ").containsOnlyOnce("ALTER TABLE").contains("ALTER TABLE tsdr_status_run ADD COLUMN requested")
                .doesNotContainIgnoringCase("TRUNCATE").doesNotContainIgnoringCase("DELETE FROM");
        // V112 (ADR-118) creates the gallery of logos, which belongs to no client, and the vectors of the pictures (workspace_*, with client_id); it changes no table
        String logos = Files.readString(Path.of("src/main/resources/db/migration/V112__logo_gallery.sql"), StandardCharsets.UTF_8);
        assertThat(logos).doesNotContain("DROP ").doesNotContain("ALTER TABLE").doesNotContainIgnoringCase("TRUNCATE").doesNotContainIgnoringCase("DELETE FROM");
        // V115 (ADR-124) creates the steps of the designs (workspace_*, with client_id and composite keys to the check and the listing); its one ALTER adds the columns
        // of the versions and of the seller to the design checks
        String handoff = Files.readString(Path.of("src/main/resources/db/migration/V115__workspace_design_handoff.sql"), StandardCharsets.UTF_8);
        assertThat(handoff).doesNotContain("DROP ").containsOnlyOnce("ALTER TABLE").contains("ALTER TABLE workspace_design_check")
                .contains("FOREIGN KEY (listing_id, client_id) REFERENCES workspace_listing (id, client_id)")
                .doesNotContainIgnoringCase("TRUNCATE").doesNotContainIgnoringCase("DELETE FROM");
        // V116 (ADR-127) adds the hash of what a verdict is about and what a finding of a template or a likeness is about; its one DROP replaces the list of the packs of the
        // verdicts with one that holds the old ones and three more
        String reasons = Files.readString(Path.of("src/main/resources/db/migration/V116__verdict_fingerprint.sql"), StandardCharsets.UTF_8);
        assertThat(reasons).containsOnlyOnce("DROP ").contains("DROP CONSTRAINT ck_workspace_finding_verdict_pack").doesNotContain("CREATE TABLE")
                .doesNotContainIgnoringCase("TRUNCATE").doesNotContainIgnoringCase("DELETE FROM");
        String all = before + "\n" + alerts + "\n" + pictures + "\n" + ads + "\n" + feed + "\n" + levels + "\n" + screen + "\n"
                + hints + "\n" + tracking + "\n" + products + "\n" + design + "\n" + catalog + "\n" + designs + "\n" + objects + "\n" + requests + "\n" + logos
                + "\n" + handoff;
        Matcher tables = Pattern.compile("CREATE TABLE ((?:workspace|ads)_\\w+)").matcher(all);
        List<String> created = new ArrayList<>();
        while (tables.find()) {
            created.add(tables.group(1));
        }
        assertThat(created).containsExactlyInAnyOrderElementsOf(WorkspaceDataCommands.TABLES);
        // each table but the account has a client_id column, so every statement and the purge can filter by it
        created.forEach(table -> assertThat(all.substring(all.indexOf("CREATE TABLE " + table))).contains("client_id"));
        assertThat(all).contains("REFERENCES workspace_account (id, client_id)").contains("REFERENCES workspace_template (id, client_id)")
                .contains("REFERENCES workspace_listing (id, client_id)");
    }

    private static List<String> constraint(String sql, String name) {
        Matcher match = Pattern.compile("CONSTRAINT " + name + " CHECK \\((?:\\w+) IN \\(([^)]*)\\)").matcher(sql);
        assertThat(match.find()).as(name).isTrue();
        List<String> values = new ArrayList<>();
        Matcher value = Pattern.compile("'([A-Z0-9_]+)'").matcher(match.group(1));
        while (value.find()) {
            values.add(value.group(1));
        }
        return values;
    }

    private static List<String> names(Enum<?>[] values) {
        return java.util.Arrays.stream(values).map(Enum::name).toList();
    }

    // ---------------------------------------------------------------- the commands

    @Test
    void theConfirmationCodeFollowsTheCountsSoStaleDataNeedsANewLook() {
        UUID client = UUID.randomUUID();
        Map<String, Long> counts = new java.util.LinkedHashMap<>();
        WorkspaceDataCommands.TABLES.forEach(t -> counts.put(t, 3L));

        String code = WorkspaceDataCommands.confirmationCode(client, counts);
        assertThat(code).hasSize(8).isEqualTo(WorkspaceDataCommands.confirmationCode(client, counts));
        counts.put("workspace_listing", 4L);
        assertThat(WorkspaceDataCommands.confirmationCode(client, counts)).isNotEqualTo(code);
        assertThat(WorkspaceDataCommands.confirmationCode(UUID.randomUUID(), counts)).isNotEqualTo(WorkspaceDataCommands.confirmationCode(client, counts));
    }

    @Test
    void anExportedRowReadsBackAsItWasWrittenEvenWithTabsQuotesAndLineBreaks() {
        StringBuilder out = new StringBuilder();
        WorkspaceDataCommands.appendRow(out, List.of("plain", "has\ttab", "has \"quote\"", "line1\nline2", ""));

        assertThat(out.toString()).isEqualTo("plain\t\"has\ttab\"\t\"has \"\"quote\"\"\"\t\"line1\nline2\"\t\n");
    }

    @Test
    void thePurgeDeletesNothingOutsideTheWorkspaceTables() {
        assertThat(WorkspaceDataCommands.TABLES).allSatisfy(table -> assertThat(table).matches("(?:workspace|ads)_[a-z_]+"));
        assertThat(WorkspaceDataCommands.TABLES.indexOf("ads_batch")).isLessThan(WorkspaceDataCommands.TABLES.indexOf("workspace_account"));
        assertThat(WorkspaceDataCommands.TABLES.indexOf("ads_keyword")).isLessThan(WorkspaceDataCommands.TABLES.indexOf("ads_batch"));
        // children first, so a foreign key never blocks the delete
        assertThat(WorkspaceDataCommands.TABLES.indexOf("workspace_listing_history")).isLessThan(WorkspaceDataCommands.TABLES.indexOf("workspace_listing"));
        assertThat(WorkspaceDataCommands.TABLES.indexOf("workspace_catalog_audit_history")).isLessThan(WorkspaceDataCommands.TABLES.indexOf("workspace_listing"));
        assertThat(WorkspaceDataCommands.TABLES.indexOf("workspace_listing")).isLessThan(WorkspaceDataCommands.TABLES.indexOf("workspace_template"));
        assertThat(WorkspaceDataCommands.TABLES.indexOf("workspace_template")).isLessThan(WorkspaceDataCommands.TABLES.indexOf("workspace_account"));
    }

    @Test
    void theAdminJobCanBuildTheCommandsBean() {
        // two constructors (one for the tests): Spring must know which one to use, or every admin command stops working
        try (var context = new org.springframework.context.annotation.AnnotationConfigApplicationContext()) {
            context.getEnvironment().setActiveProfiles("admin");
            register(context, JdbcTemplate.class, Mockito.mock(JdbcTemplate.class));
            register(context, com.thanhdatpb.listingguard.api.client.ClientRepository.class,
                    Mockito.mock(com.thanhdatpb.listingguard.api.client.ClientRepository.class));
            register(context, com.fasterxml.jackson.databind.ObjectMapper.class, new com.fasterxml.jackson.databind.ObjectMapper());
            register(context, org.springframework.transaction.support.TransactionTemplate.class,
                    Mockito.mock(org.springframework.transaction.support.TransactionTemplate.class));
            context.register(WorkspaceDataCommands.class);
            context.refresh();

            assertThat(context.getBean(WorkspaceDataCommands.class)).isNotNull();
        }
    }

    private static <T> void register(org.springframework.context.support.GenericApplicationContext context, Class<T> type, T instance) {
        context.registerBean(type, (java.util.function.Supplier<T>) () -> instance);
    }

    // ---------------------------------------------------------------- the account columns and keys

    @Test
    void columnKeysKeepRepeatsAndBlankHeadersApartWithoutLosingTheHeaderText() {
        var columns = WorkspaceTemplates.columnsOf(List.of("item_sku", "tag", "tag", "", " item_name "), 6);

        assertThat(columns).extracting(c -> c.key()).containsExactly("item_sku", "tag", "tag~2", "col_D", "item_name", "col_F");
        assertThat(columns.get(4).header()).isEqualTo(" item_name ");
        assertThat(WorkspaceTemplates.letters(0)).isEqualTo("A");
        assertThat(WorkspaceTemplates.letters(25)).isEqualTo("Z");
        assertThat(WorkspaceTemplates.letters(26)).isEqualTo("AA");
        assertThat(WorkspaceTemplates.letters(701)).isEqualTo("ZZ");
        assertThat(WorkspaceTemplates.letters(702)).isEqualTo("AAA");
        // the identity of a version is the exact header: a different order or spelling is another hash
        assertThat(WorkspaceTemplates.headerHash(WorkspaceTemplates.columnsOf(List.of("a", "b"), 2)))
                .isNotEqualTo(WorkspaceTemplates.headerHash(WorkspaceTemplates.columnsOf(List.of("b", "a"), 2)));
    }
}
