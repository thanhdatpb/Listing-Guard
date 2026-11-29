package com.thanhdatpb.listingguard.api.workspace.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.thanhdatpb.listingguard.api.console.ConsoleAccount;
import com.thanhdatpb.listingguard.api.console.ConsoleRole;
import com.thanhdatpb.listingguard.api.workspace.ListingStatusService;
import com.thanhdatpb.listingguard.api.workspace.TemplateService;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess.Actor;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceListings;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.SellerAccount;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Template;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.WorkspaceException;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ChangeKind;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ExportFormat;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ListingRole;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ListingSource;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ListingStatus;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.Marketplace;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.TemplateKind;
import com.thanhdatpb.listingguard.api.workspace.page.DraftChecker;
import com.thanhdatpb.listingguard.api.workspace.profile.RuleCatalog;
import com.thanhdatpb.listingguard.api.workspace.profile.RuleProfileService;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.Project;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectStore;
import com.thanhdatpb.listingguard.api.workspace.requirements.RequirementModels.Snapshot;
import com.thanhdatpb.listingguard.api.workspace.requirements.TemplateFinding;
import com.thanhdatpb.listingguard.api.workspace.requirements.TemplateRequirementService;
import com.thanhdatpb.listingguard.workspace.sheets.SheetFormat;
import com.thanhdatpb.listingguard.workspace.sheets.SheetGrid;
import com.thanhdatpb.listingguard.workspace.sheets.SheetLimits;
import com.thanhdatpb.listingguard.workspace.sheets.SheetReader;
import com.thanhdatpb.listingguard.workspace.sheets.TemplateRequirements.Level;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.apache.poi.ss.usermodel.DataValidationHelper;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.util.CellRangeAddressList;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;

/**
 * The template requirements (ADR-071) on a real database, read at the end state: what an upload reads from the template file, what the three rules make of
 * a child, a parent and a listing of its own, the merge with {@code required_fields}, the marks made by hand (reason, history, who may), the audit of exactly the
 * listings of the template after a change and the gate that waits for it, the carry of the marks to a new version, and that a test of unsaved text says what the
 * audit says. The template is built here with POI; nothing is read from a real Amazon file.
 */
@TestPropertySource(properties = {"listing-guard.workspace.projects.enabled=true", "listing-guard.workspace.rule-profiles.enabled=true",
        "listing-guard.workspace.template-requirements.enabled=true", "listing-guard.workspace.listing-page.enabled=true"})
class TemplateRequirementsIntegrationTest extends AuditIntegrationBase {

    /** The columns of the synthetic template, in order: 0 sku, 1 product type, 2 title, 3 parentage, 4 parent sku, 5 item_type_keyword, 6 color, 7 size. */
    private static final List<String> FIELDS = List.of("item_sku", "feed_product_type", "item_name", "parent_child", "parent_sku", "item_type_keyword", "color_name",
            "size_name");
    private static final Map<Integer, String> TARGETS = Map.of(0, "sku", 1, "product_type", 2, "title", 3, "parent_child", 4, "parent_sku");

    @Autowired
    ProjectStore projectStore;
    @Autowired
    RuleProfileService ruleProfiles;
    @Autowired
    TemplateRequirementService requirements;
    @Autowired
    ListingStatusService gate;
    @Autowired
    DraftChecker drafts;

    private record World(Team team, Project project, SellerAccount shop, Actor owner, Actor seller, Template template) {
    }

    private Actor actorOf(ConsoleAccount account) {
        return new Actor(account.getId(), account.getClientId(), account.getEmail(), account.getRole() == ConsoleRole.ADMIN, account.getRole());
    }

    private ConsoleAccount person(UUID client, String prefix, ConsoleRole role) {
        return console.saveAndFlush(new ConsoleAccount(prefix + "-" + UUID.randomUUID() + "@example.test", client, role));
    }

    /** The template file: a settings row, a label row, the field names, an example row, "Data Definitions", a list on the size column and a "Valid Values" sheet. */
    static byte[] file(String[][] definitions, boolean withDefinitions) throws IOException {
        try (XSSFWorkbook book = new XSSFWorkbook()) {
            Sheet template = book.createSheet("Template");
            row(template, 0, "TemplateType=synthetic", "Version=0.0");
            row(template, 1, "Seller SKU", "Product Type", "Item Name", "Parentage", "Parent SKU", "Item Type Keyword", "Color", "Size");
            row(template, 2, FIELDS.toArray(String[]::new));
            row(template, 3, "EX-1", "SHIRT", "Example", "child", "EX-P", "shirts", "Blue", "S");
            DataValidationHelper helper = template.getDataValidationHelper();
            template.addValidationData(helper.createValidation(helper.createExplicitListConstraint(new String[] {"S", "M", "L"}),
                    new CellRangeAddressList(3, 2000, 7, 7)));
            Sheet values = book.createSheet("Valid Values");
            row(values, 0, "color_name", "Blue", "Red");
            if (withDefinitions) {
                Sheet sheet = book.createSheet("Data Definitions");
                row(sheet, 0, "Group Name", "Field Name", "Definition", "Required?");
                for (int i = 0; i < definitions.length; i++) {
                    row(sheet, 1 + i, "Group", definitions[i][0], "A definition", definitions[i][1]);
                }
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            book.write(out);
            return out.toByteArray();
        }
    }

    private static void row(Sheet sheet, int index, String... cells) {
        Row row = sheet.createRow(index);
        for (int i = 0; i < cells.length; i++) {
            row.createCell(i).setCellValue(cells[i]);
        }
    }

    private static final String[][] DEFINITIONS = {{"item_sku", "Required"}, {"feed_product_type", "Required"}, {"item_name", "Required"},
            {"item_type_keyword", "Required"}, {"parent_sku", "Conditionally Required"}, {"color_name", "Preferred"}, {"size_name", "Optional"}};

    private Template upload(World w, byte[] bytes) throws IOException {
        SheetGrid grid = SheetReader.read(bytes, "Template", SheetLimits.defaults());
        return templateService.createFromFile(w.owner(), w.shop().id(), TemplateKind.AMAZON_BULK, grid, 3, 4,
                new TemplateService.SourceFile(SheetFormat.XLSX, "synthetic-template.xlsx", bytes), TARGETS, Map.of()).template();
    }

    private World world(boolean withDefinitions) throws IOException {
        Team team = team();
        UUID client = team.client().getId();
        Project project = projectStore.createProject(client, "Alpha", "ALPHA", null);
        SellerAccount shop = accounts.create(client, Marketplace.AMAZON, "Amazon Shop", "Nobrand", ExportFormat.XLSM, project.id(), null);
        ConsoleAccount owner = person(client, "ow", ConsoleRole.OWNER);
        ConsoleAccount seller = person(client, "se", ConsoleRole.MEMBER);
        World bare = new World(team, project, shop, actorOf(owner), actorOf(seller), null);
        Template template = upload(bare, file(DEFINITIONS, withDefinitions));
        return new World(team, project, shop, bare.owner(), bare.seller(), template);
    }

    /** A listing of the template: the columns by header, the standard fields the checks see. */
    private Listing listing(World w, String sku, ListingRole role, String parentSku, Map<String, String> columns) {
        Map<String, String> data = new LinkedHashMap<>();
        FIELDS.forEach(f -> data.put(f, ""));
        data.put("item_sku", sku);
        data.put("parent_sku", parentSku == null ? "" : parentSku);
        data.putAll(columns);
        ObjectNode fields = mapper.createObjectNode();
        if (!data.getOrDefault("item_name", "").isBlank()) {
            fields.put("title", data.get("item_name"));
        }
        if (!data.getOrDefault("feed_product_type", "").isBlank()) {
            fields.put("product_type", data.get("feed_product_type"));
        }
        UUID id = UUID.randomUUID();
        Listing built = new Listing(id, w.team().client().getId(), w.shop().id(), w.template().id(), sku, parentSku, role, data.getOrDefault("item_name", ""), data,
                fields, "0".repeat(64), null, ListingStatus.DRAFT, ListingSource.IMPORT, null, 0, null, null, null);
        listings.insertAll(w.team().client().getId(), List.of(new WorkspaceListings.Write(id, built, ChangeKind.IMPORT, w.team().adminAccount().getId(), 0)));
        return listings.find(w.team().client().getId(), id).orElseThrow();
    }

    private Map<String, String> complete() {
        return Map.of("feed_product_type", "SHIRT", "item_name", "A synthetic shirt", "item_type_keyword", "shirts", "color_name", "Blue", "size_name", "M");
    }

    private List<Map<String, Object>> templateFindings(Listing listing) {
        return jdbc.queryForList("SELECT rule_id, level, field FROM workspace_listing_finding WHERE listing_id = ? AND pack = 'template-requirements' ORDER BY position, rule_id",
                listing.id());
    }

    // ------------------------------------------------------------------ reading on upload

    @Test
    void theUploadReadsTheLevelsOnceAndTheListsOfTheTemplateAndSaysHowMuchWasRead() throws IOException {
        World w = world(true);
        UUID client = w.team().client().getId();

        Snapshot snapshot = requirements.fresh(client, w.template().id()).orElseThrow();
        assertThat(snapshot.version()).isEqualTo(1);
        assertThat(snapshot.coverage().hasDefinition()).isTrue();
        assertThat(snapshot.coverage().columns()).isEqualTo(8);
        assertThat(snapshot.coverage().withLevel()).isEqualTo(7);
        assertThat(snapshot.coverage().unmatched()).isEqualTo(1);
        assertThat(snapshot.row("item_type_keyword").level()).isEqualTo(Level.REQUIRED);
        assertThat(snapshot.row("item_type_keyword").rawText()).isEqualTo("Required");
        assertThat(snapshot.row("parent_sku").level()).isEqualTo(Level.CONDITIONAL);
        assertThat(snapshot.row("size_name").validValues()).containsExactly("S", "M", "L");
        assertThat(snapshot.row("color_name").validValues()).containsExactly("Blue", "Red");
        assertThat(snapshot.coverage().withList()).isEqualTo(2);
        assertThat(snapshot.row("parent_child")).as("a column the file says nothing of has no row").isNull();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM workspace_template_requirement_event WHERE template_id = ? AND kind = 'READ'", Long.class,
                w.template().id())).isEqualTo(1);
    }

    @Test
    void aTemplateWithoutADefinitionSheetHasNoLevelAndOnlyItsListsAreRead() throws IOException {
        World w = world(false);

        Snapshot snapshot = requirements.fresh(w.team().client().getId(), w.template().id()).orElseThrow();
        assertThat(snapshot.coverage().hasDefinition()).isFalse();
        assertThat(snapshot.coverage().withLevel()).isZero();
        assertThat(snapshot.rows().values()).allSatisfy(row -> assertThat(row.level()).isNull());
        assertThat(snapshot.row("size_name").validValues()).containsExactly("S", "M", "L");
        // nothing is required by a file that does not say so: a listing with every column empty has no template finding but an invalid value
        Listing empty = listing(w, "A-1", ListingRole.STANDALONE, null, Map.of("size_name", "XXL"));
        audit();
        assertThat(templateFindings(empty)).extracting(m -> m.get("rule_id")).containsExactly("template_invalid_value");
    }

    // ------------------------------------------------------------------ the three rules

    @Test
    void aRequiredColumnLeftEmptyIsAnErrorForAChildAndAListingOfItsOwnAndNotForAParent() throws IOException {
        World w = world(true);
        Map<String, String> noKeyword = new LinkedHashMap<>(complete());
        noKeyword.put("item_type_keyword", "");
        Listing parent = listing(w, "P-1", ListingRole.PARENT, null, noKeyword);
        Listing child = listing(w, "P-1-S", ListingRole.CHILD, "P-1", noKeyword);
        Listing single = listing(w, "S-1", ListingRole.STANDALONE, null, noKeyword);
        Listing full = listing(w, "P-1-M", ListingRole.CHILD, "P-1", complete());

        audit();

        assertThat(templateFindings(parent)).as("a parent is not checked").isEmpty();
        assertThat(templateFindings(child)).extracting(m -> m.get("rule_id") + ":" + m.get("level") + ":" + m.get("field"))
                .containsExactly("template_required_missing:error:col:5");
        assertThat(templateFindings(single)).extracting(m -> m.get("rule_id") + ":" + m.get("level")).containsExactly("template_required_missing:error");
        assertThat(templateFindings(full)).isEmpty();
        assertThat(jdbc.queryForObject("SELECT error_count FROM workspace_listing_audit WHERE listing_id = ?", Integer.class, child.id())).isEqualTo(1);
        // the stored message holds facts, never the text of the listing
        String stored = jdbc.queryForObject("SELECT message FROM workspace_listing_finding WHERE listing_id = ? AND rule_id = 'template_required_missing'", String.class,
                child.id());
        assertThat(TemplateFinding.decode(stored)).hasValueSatisfying(f -> {
            assertThat(f.column()).isEqualTo("item_type_keyword");
            assertThat(f.raw()).isEqualTo("Required");
            assertThat(f.sheet()).isEqualTo("Data Definitions");
            assertThat(f.template()).isEqualTo("synthetic-template.xlsx");
            assertThat(f.manual()).isFalse();
        });
        assertThat(stored).doesNotContain("A synthetic shirt");
    }

    @Test
    void aParentIsCheckedForTheColumnsMarkedAsAlsoApplyingToIt() throws IOException {
        World w = world(true);
        Map<String, String> noKeyword = new LinkedHashMap<>(complete());
        noKeyword.put("item_type_keyword", "");
        Listing parent = listing(w, "P-1", ListingRole.PARENT, null, noKeyword);

        requirements.mark(w.owner(), w.template().id(), "item_type_keyword", Level.REQUIRED, true, "The parent needs it too in this account");
        audit();

        assertThat(templateFindings(parent)).extracting(m -> m.get("rule_id")).containsExactly("template_required_missing");
        assertThat(jdbc.queryForList("SELECT kind FROM workspace_template_requirement_event WHERE template_id = ? ORDER BY id", String.class, w.template().id()))
                .containsExactly("READ", "PARENT");
    }

    @Test
    void aValueOutsideTheListIsAnErrorForEveryRowAndAConditionalColumnIsOffUntilTheProjectTurnsItOn() throws IOException {
        World w = world(true);
        Map<String, String> data = new LinkedHashMap<>(complete());
        data.put("size_name", "XXL");
        data.put("color_name", "Green");
        Listing parent = listing(w, "P-1", ListingRole.PARENT, null, data);
        Listing child = listing(w, "S-1", ListingRole.STANDALONE, null, data);

        audit();

        assertThat(templateFindings(parent)).extracting(m -> m.get("rule_id") + ":" + m.get("level")).containsExactly("template_invalid_value:error",
                "template_invalid_value:error");
        // the child has a parent SKU column that the template requires only under a condition: off by default, so no finding for it
        assertThat(templateFindings(child)).extracting(m -> m.get("rule_id")).doesNotContain("template_conditional_review");

        String key = RuleCatalog.key(RuleCatalog.TEMPLATE_PACK, "AMAZON", TemplateFinding.CONDITIONAL_REVIEW);
        ruleProfiles.setLevel(w.owner(), w.project().id(), key, "WARNING", "Remind us to look at the parent SKU");
        audit();

        assertThat(templateFindings(child)).extracting(m -> m.get("rule_id") + ":" + m.get("level") + ":" + m.get("field"))
                .contains("template_conditional_review:warning:parent_sku");
        assertThatThrownBy(() -> ruleProfiles.setLevel(w.owner(), w.project().id(), key, "ERROR", "Too high"))
                .as("a reminder is at most a warning").isNotNull();
    }

    @Test
    void theTemplateFindingAndTheOldRequiredFieldsOfTheSameCellAreCountedOnce() throws IOException {
        World w = world(true);
        Map<String, String> noType = new LinkedHashMap<>(complete());
        noType.put("feed_product_type", "");
        Listing child = listing(w, "P-1-S", ListingRole.CHILD, "P-1", noType);

        audit();

        List<String> rules = jdbc.queryForList("SELECT rule_id FROM workspace_listing_finding WHERE listing_id = ? ORDER BY rule_id", String.class, child.id());
        assertThat(rules).as("both are stored, nothing old is changed").contains("required_fields", "template_required_missing");
        assertThat(jdbc.queryForObject("SELECT error_count FROM workspace_listing_audit WHERE listing_id = ?", Integer.class, child.id()))
                .as("the gate counts the cell once").isEqualTo(1);
    }

    // ------------------------------------------------------------------ marks made by hand

    @Test
    void aMarkNeedsAReasonAndAManagerAndIsWrittenToTheHistory() throws IOException {
        World w = world(true);
        UUID templateId = w.template().id();

        assertThatThrownBy(() -> requirements.mark(w.owner(), templateId, "color_name", Level.REQUIRED, false, "  "))
                .isInstanceOfSatisfying(WorkspaceException.class, e -> assertThat(e.code()).isEqualTo("requirements.reason"));
        assertThatThrownBy(() -> requirements.mark(w.seller(), templateId, "color_name", Level.REQUIRED, false, "A reason"))
                .isInstanceOfSatisfying(WorkspaceException.class, e -> assertThat(e.code()).isIn("forbidden", "template.unknown"));
        assertThatThrownBy(() -> requirements.mark(w.owner(), templateId, "no_such_column", Level.REQUIRED, false, "A reason"))
                .isInstanceOfSatisfying(WorkspaceException.class, e -> assertThat(e.code()).isEqualTo("requirements.column"));
        assertThatThrownBy(() -> requirements.mark(w.owner(), templateId, "color_name", Level.UNKNOWN, false, "A reason"))
                .isInstanceOfSatisfying(WorkspaceException.class, e -> assertThat(e.code()).isEqualTo("requirements.level"));
        assertThat(requirements.fresh(w.team().client().getId(), templateId).orElseThrow().version()).as("nothing was written").isEqualTo(1);

        Listing child = listing(w, "P-1-S", ListingRole.CHILD, "P-1", Map.of("feed_product_type", "SHIRT", "item_name", "A synthetic shirt", "item_type_keyword", "shirts"));
        var outcome = requirements.mark(w.owner(), templateId, "color_name", Level.REQUIRED, false, "Amazon rejects a shirt without a colour");

        assertThat(outcome.listings()).as("the toast says how many listings are audited again").isEqualTo(1);
        assertThat(outcome.queued()).isTrue();
        Snapshot snapshot = outcome.snapshot();
        assertThat(snapshot.version()).isEqualTo(2);
        assertThat(snapshot.row("color_name").manual()).isTrue();
        assertThat(snapshot.row("color_name").level()).isEqualTo(Level.REQUIRED);
        assertThat(snapshot.row("color_name").fileLevel()).as("what the file said is kept").isEqualTo(Level.RECOMMENDED);
        assertThat(snapshot.row("color_name").rawText()).isEqualTo("Preferred");
        assertThat(snapshot.row("color_name").reason()).isEqualTo("Amazon rejects a shirt without a colour");
        assertThat(jdbc.queryForList("SELECT kind || ':' || coalesce(level_from, '-') || '>' || coalesce(level_to, '-') || ':' || coalesce(reason, '') FROM "
                + "workspace_template_requirement_event WHERE template_id = ? AND kind = 'MANUAL'", String.class, templateId))
                .containsExactly("MANUAL:RECOMMENDED>REQUIRED:Amazon rejects a shirt without a colour");

        audit();
        assertThat(templateFindings(child)).extracting(m -> m.get("rule_id") + ":" + m.get("field")).containsExactly("template_required_missing:col:6");
        TemplateFinding facts = TemplateFinding.decode(jdbc.queryForObject("SELECT message FROM workspace_listing_finding WHERE listing_id = ? AND pack = 'template-requirements'",
                String.class, child.id())).orElseThrow();
        assertThat(facts.manual()).isTrue();
        assertThat(facts.by()).isEqualTo(w.owner().email());
        assertThat(facts.reason()).isEqualTo("Amazon rejects a shirt without a colour");

        // clearing the mark gives the column back to the file
        requirements.clear(w.owner(), templateId, "color_name", "It was a wrong guess");
        audit();
        assertThat(templateFindings(child)).isEmpty();
        assertThat(requirements.fresh(w.team().client().getId(), templateId).orElseThrow().row("color_name").manual()).isFalse();
        assertThat(requirements.history(w.team().client().getId(), templateId, 10)).extracting(e -> e.kind()).containsExactly("CLEAR", "MANUAL", "READ");
    }

    @Test
    void aMarkOfAnotherClientsTemplateIsNotThere() throws IOException {
        World w = world(true);
        World other = world(true);

        assertThatThrownBy(() -> requirements.mark(other.owner(), w.template().id(), "color_name", Level.REQUIRED, false, "Not mine"))
                .isInstanceOfSatisfying(WorkspaceException.class, e -> assertThat(e.code()).isEqualTo("template.unknown"));
        assertThat(requirements.fresh(other.team().client().getId(), w.template().id())).isEmpty();
    }

    // ------------------------------------------------------------------ audit again, and the gate

    @Test
    void aChangeAuditsExactlyTheListingsOfTheTemplateAndTheGateWaitsForItAtTheEndState() throws IOException {
        World w = world(true);
        UUID client = w.team().client().getId();
        Listing child = listing(w, "P-1-S", ListingRole.CHILD, "P-1", Map.of("feed_product_type", "SHIRT", "item_name", "A synthetic shirt", "item_type_keyword", "shirts",
                "color_name", "Blue", "size_name", "M"));
        SellerAccount otherShop = accounts.create(client, Marketplace.AMAZON, "Other Shop", "Nobrand", ExportFormat.XLSM, w.project().id(), null);
        audit();
        String before = jdbc.queryForObject("SELECT analysis_version FROM workspace_listing_audit WHERE listing_id = ?", String.class, child.id());
        assertThat(jdbc.queryForObject("SELECT template_requirements_version FROM workspace_listing_audit WHERE listing_id = ?", Integer.class, child.id())).isEqualTo(1);
        assertThat(gate.verdicts(client, List.of(child.id())).get(child.id()).state()).as("an audit of the version in force").isNotIn("STALE", "NONE");

        requirements.mark(w.owner(), w.template().id(), "size_name", Level.REQUIRED, false, "Size is needed for a shirt");

        // between the change and the audit the gate does not trust the old result
        assertThat(gate.verdicts(client, List.of(child.id())).get(child.id()).state()).isEqualTo("STALE");
        assertThat(gate.verdicts(client, List.of(child.id())).get(child.id()).blocks()).contains(ListingStatusService.Block.UNCHECKED);
        assertThat(jdbc.queryForList("SELECT reason FROM workspace_audit_run WHERE account_id = ? AND status = 'QUEUED'", String.class, w.shop().id()))
                .containsExactly("RULESET");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM workspace_audit_run WHERE account_id = ?", Long.class, otherShop.id())).as("only the account of the template").isZero();

        audit();

        assertThat(jdbc.queryForObject("SELECT template_requirements_version FROM workspace_listing_audit WHERE listing_id = ?", Integer.class, child.id())).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT analysis_version FROM workspace_listing_audit WHERE listing_id = ?", String.class, child.id())).isNotEqualTo(before);
        assertThat(gate.verdicts(client, List.of(child.id())).get(child.id()).state()).isNotIn("STALE", "NONE");
        assertThat(gate.verdicts(client, List.of(child.id())).get(child.id()).blocks()).doesNotContain(ListingStatusService.Block.UNCHECKED);
    }

    @Test
    void aColumnWithoutAStandardFieldMakesTheAuditRunAgainWhenItsValueChanges() throws IOException {
        World w = world(true);
        UUID client = w.team().client().getId();
        Listing child = listing(w, "P-1-S", ListingRole.CHILD, "P-1", Map.of("feed_product_type", "SHIRT", "item_name", "A synthetic shirt"));
        audit();
        assertThat(templateFindings(child)).extracting(m -> m.get("rule_id")).containsExactly("template_required_missing");
        String hashBefore = jdbc.queryForObject("SELECT input_hash FROM workspace_listing_audit WHERE listing_id = ?", String.class, child.id());

        // the seller fills item_type_keyword: the standard fields do not change, the listing must still be audited again
        Map<String, String> data = new LinkedHashMap<>(child.data());
        data.put("item_type_keyword", "shirts");
        Listing edited = new Listing(child.id(), client, child.accountId(), child.templateId(), child.sku(), child.parentSku(), child.role(), child.title(), data,
                child.fields(), child.contentHash(), child.ownerAccountId(), child.status(), child.source(), child.clonedFrom(), child.version(), null, null, null);
        assertThat(gate.inputHash(client, edited)).isNotEqualTo(hashBefore);
        assertThat(gate.inputHash(client, child)).isEqualTo(hashBefore);
    }

    // ------------------------------------------------------------------ a new version of the template

    @Test
    void theMarksAreCarriedToANewVersionForTheColumnsThatAreStillThereAndWaitForAConfirmation() throws IOException {
        World w = world(true);
        UUID client = w.team().client().getId();
        requirements.mark(w.owner(), w.template().id(), "color_name", Level.REQUIRED, false, "Colour is needed");
        requirements.mark(w.owner(), w.template().id(), "size_name", Level.REQUIRED, false, "Size is needed");

        // the new version has no size column and a new one at the end
        byte[] second;
        try (XSSFWorkbook book = new XSSFWorkbook()) {
            Sheet template = book.createSheet("Template");
            row(template, 0, "TemplateType=synthetic", "Version=0.1");
            row(template, 1, "Seller SKU", "Product Type", "Item Name", "Parentage", "Parent SKU", "Item Type Keyword", "Color", "Material");
            row(template, 2, "item_sku", "feed_product_type", "item_name", "parent_child", "parent_sku", "item_type_keyword", "color_name", "material_type");
            Sheet sheet = book.createSheet("Data Definitions");
            row(sheet, 0, "Field Name", "Required?");
            row(sheet, 1, "item_sku", "Required");
            row(sheet, 2, "color_name", "Optional");
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            book.write(out);
            second = out.toByteArray();
        }
        Template v2 = upload(w, second);

        assertThat(v2.version()).isEqualTo(2);
        Snapshot snapshot = requirements.fresh(client, v2.id()).orElseThrow();
        assertThat(snapshot.row("color_name").manual()).isTrue();
        assertThat(snapshot.row("color_name").level()).isEqualTo(Level.REQUIRED);
        assertThat(snapshot.row("color_name").fileLevel()).as("the new file says Optional; the mark stays").isEqualTo(Level.OPTIONAL);
        assertThat(snapshot.row("color_name").needsConfirm()).isTrue();
        assertThat(snapshot.row("color_name").carriedFrom()).isEqualTo(1);
        assertThat(snapshot.row("size_name")).as("the column is gone and the mark with it").isNull();
        assertThat(jdbc.queryForList("SELECT kind || ':' || column_key FROM workspace_template_requirement_event WHERE template_id = ? AND kind IN ('CARRY', 'DROP') "
                + "ORDER BY kind", String.class, v2.id())).containsExactly("CARRY:color_name", "DROP:size_name");
        assertThat(requirements.pendingConfirmations(client, v2.id())).isEqualTo(1);

        assertThat(requirements.confirm(w.owner(), v2.id(), null)).isEqualTo(1);

        assertThat(requirements.fresh(client, v2.id()).orElseThrow().row("color_name").needsConfirm()).isFalse();
        assertThat(requirements.pendingConfirmations(client, v2.id())).isZero();
    }

    // ------------------------------------------------------------------ the test of unsaved text says what the audit says

    @Test
    void theTestOfUnsavedTextAndTheAuditAndTheGateSayTheSameThing() throws IOException {
        World w = world(true);
        UUID client = w.team().client().getId();
        Listing child = listing(w, "P-1-S", ListingRole.CHILD, "P-1", Map.of("feed_product_type", "SHIRT", "item_name", "A synthetic shirt", "size_name", "XXL"));
        audit();
        List<String> audited = templateFindings(child).stream().map(m -> m.get("rule_id") + ":" + m.get("level") + ":" + m.get("field")).toList();
        assertThat(audited).contains("template_required_missing:error:col:5", "template_invalid_value:error:col:7");

        DraftChecker.Result result = drafts.check(w.owner(), List.of(new DraftChecker.Draft(child.id(), new LinkedHashMap<>(child.data()))));

        assertThat(result.items().get(0).findings().stream().filter(f -> f.pack().equals("template-requirements"))
                .map(f -> f.ruleId() + ":" + f.level().code() + ":" + f.field()).toList()).containsExactlyElementsOf(audited);
        assertThat(gate.verdicts(client, List.of(child.id())).get(child.id()).blocks()).contains(ListingStatusService.Block.ERROR);

        // typed text that fixes both says so at once, with nothing saved
        Map<String, String> typed = new LinkedHashMap<>(child.data());
        typed.put("item_type_keyword", "shirts");
        typed.put("size_name", "M");
        DraftChecker.Result fixed = drafts.check(w.owner(), List.of(new DraftChecker.Draft(child.id(), typed)));
        assertThat(fixed.items().get(0).findings().stream().filter(f -> f.pack().equals("template-requirements"))).isEmpty();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM workspace_listing_finding WHERE listing_id = ? AND pack = 'template-requirements'", Long.class, child.id()))
                .as("the test wrote nothing").isEqualTo(2);
    }

    // ------------------------------------------------------------------ rule profile and permissions on the catalog

    @Test
    void theThreeRulesAreInTheCatalogWithTheirDefaultsAndAProjectLowersThemWithAReason() throws IOException {
        World w = world(true);

        assertThat(jdbc.queryForList("SELECT rule_key || '=' || level FROM workspace_rule_level WHERE project_id = ? AND rule_key LIKE 'template-requirements:%' ORDER BY rule_key",
                String.class, w.project().id())).containsExactly(
                "template-requirements:AMAZON:template_conditional_review=OFF",
                "template-requirements:AMAZON:template_invalid_value=ERROR",
                "template-requirements:AMAZON:template_required_missing=ERROR");
        String key = RuleCatalog.key(RuleCatalog.TEMPLATE_PACK, "AMAZON", TemplateFinding.REQUIRED_MISSING);
        Map<String, String> noKeyword = new LinkedHashMap<>(complete());
        noKeyword.put("item_type_keyword", "");
        Listing child = listing(w, "P-1-S", ListingRole.CHILD, "P-1", noKeyword);

        ruleProfiles.setLevel(w.owner(), w.project().id(), key, "WARNING", "We fix these when we upload");
        audit();

        assertThat(templateFindings(child)).extracting(m -> m.get("level")).containsExactly("warning");
        assertThat(jdbc.queryForObject("SELECT state FROM workspace_listing_audit WHERE listing_id = ?", String.class, child.id())).isEqualTo("WARNING");
    }
}
