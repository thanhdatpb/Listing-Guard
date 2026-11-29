package com.thanhdatpb.listingguard.api.workspace;

import com.thanhdatpb.listingguard.api.console.ConsoleAccount;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess.Actor;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.SellerAccount;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Template;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ExportFormat;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.Marketplace;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.TemplateKind;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditTriggers;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditWorker;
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
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;

/**
 * The common set-up of the browser run of the template requirements (ADR-071): the family of {@link FamilyBrowserBase} (a parent and four children of an Amazon account whose template
 * has no file), with three columns that its template requires (marked by hand, with a reason) and lists of valid values for two of them, one child that leaves a required column empty and
 * one that has a value outside the list, and a listing of its own that does both; and one more Amazon account of project Alpha for each state of the tab "Yêu cầu của template":
 * a template read in full, a template read in part, a template with no definition sheet, a template that was never read and a file that cannot be read. Synthetic data only.
 */
@TestPropertySource(properties = {"listing-guard.workspace.families.enabled=true", "listing-guard.workspace.template-requirements.enabled=true"})
abstract class TemplateRequirementsBrowserBase extends FamilyBrowserBase {

    @Autowired TemplateService templateService;
    @Autowired TemplateRequirementService requirements;
    @Autowired AuditTriggers triggers;
    @Autowired AuditWorker worker;

    private static final List<String> FIELDS = List.of("item_sku", "feed_product_type", "item_name", "parent_child", "parent_sku", "item_type_keyword", "color_name", "size_name");

    private static void row(Sheet sheet, int index, String... cells) {
        Row row = sheet.createRow(index);
        for (int i = 0; i < cells.length; i++) {
            row.createCell(i).setCellValue(cells[i]);
        }
    }

    /** A template file of eight columns: a definition sheet when {@code definitions} is not null, a list on the size column (and, when asked, a rule that cannot be read). */
    private static byte[] file(String[][] definitions, boolean unreadableRule) throws IOException {
        try (XSSFWorkbook book = new XSSFWorkbook()) {
            Sheet template = book.createSheet("Template");
            row(template, 0, "TemplateType=synthetic", "Version=0.0");
            row(template, 1, "Seller SKU", "Product Type", "Item Name", "Parentage", "Parent SKU", "Item Type Keyword", "Color", "Size");
            row(template, 2, FIELDS.toArray(String[]::new));
            row(template, 3, "EX-1", "SHIRT", "Example", "child", "EX-P", "shirts", "Blue", "S");
            DataValidationHelper helper = template.getDataValidationHelper();
            template.addValidationData(helper.createValidation(helper.createExplicitListConstraint(new String[] {"S", "M", "L"}), new CellRangeAddressList(3, 2000, 7, 7)));
            if (unreadableRule) {
                template.addValidationData(helper.createValidation(helper.createFormulaListConstraint("INDIRECT(\"X1\")"), new CellRangeAddressList(3, 2000, 6, 6)));
            }
            if (definitions != null) {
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

    private Template upload(Actor owner, SellerAccount shop, byte[] bytes) throws IOException {
        SheetGrid grid = SheetReader.read(bytes, "Template", SheetLimits.defaults());
        return templateService.createFromFile(owner, shop.id(), TemplateKind.AMAZON_BULK, grid, 3, 4,
                new TemplateService.SourceFile(SheetFormat.XLSX, "amazon-template.xlsx", bytes), Map.of(0, "sku", 1, "product_type", 2, "title", 3, "parent_child", 4, "parent_sku"),
                Map.of()).template();
    }

    private SellerAccount shop(UUID client, UUID alpha, String name) {
        return accounts.create(client, Marketplace.AMAZON, name, "Zeta Brand", ExportFormat.XLSM, alpha, null);
    }

    /** Sets everything up and returns the manifest the script reads. */
    Map<String, Object> requirementsWorld(Family family) throws Exception {
        UUID client = family.fixture().client().getId();
        UUID alpha = family.fixture().alpha().id();
        ConsoleAccount person = family.fixture().owner();
        Actor owner = new Actor(person.getId(), client, person.getEmail(), false, person.getRole());
        Map<String, Object> templates = new LinkedHashMap<>();

        // the family's template has no file: three columns are required by marks made by hand, two of them with a list
        UUID familyTemplate = jdbc.queryForObject("SELECT template_id FROM workspace_listing WHERE id = ?", UUID.class, family.parent());
        // the third child leaves the colour empty; the fourth has a size that is not in the list
        jdbc.update("UPDATE workspace_listing SET data = data - 'color_name' WHERE id = ?", family.children().get(2));
        jdbc.update("UPDATE workspace_listing SET data = jsonb_set(data, '{size_name}', '\"XXL\"') WHERE id = ?", family.children().get(3));
        // a listing of its own that does both
        UUID solo = UUID.randomUUID();
        SellerAccount familyShop = accounts.find(client, jdbc.queryForObject("SELECT account_id FROM workspace_listing WHERE id = ?", UUID.class, family.parent())).orElseThrow();
        jdbc.update("INSERT INTO workspace_listing (id, client_id, account_id, template_id, sku, role, title, data, fields, content_hash, owner_account_id, status, source) "
                + "VALUES (?, ?, ?, ?, 'MUG-SOLO', 'STANDALONE', 'Plain mug solo', ?::jsonb, ?::jsonb, ?, ?, 'DRAFT', 'IMPORT')", solo, client, familyShop.id(), familyTemplate,
                mapper.writeValueAsString(Map.of("item_sku", "MUG-SOLO", "item_name", "Plain mug solo", "size_name", "XXL", "standard_price", "12.50", "quantity", "10")),
                mapper.writeValueAsString(Map.of("title", "Plain mug solo")), "0".repeat(64), family.fixture().seller().getId());

        requirements.mark(owner, familyTemplate, "item_name", Level.REQUIRED, false, "Amazon rejects a listing without a title");
        requirements.mark(owner, familyTemplate, "color_name", Level.REQUIRED, false, "A colour is needed for the set");
        requirements.mark(owner, familyTemplate, "size_name", Level.REQUIRED, false, "A size is needed for the set");
        jdbc.update("UPDATE workspace_template_requirement SET valid_values = '[\"Red\",\"Blue\",\"Green\",\"Black\"]'::jsonb, values_source = 'VALID_VALUES', values_sheet = 'Valid Values' "
                + "WHERE template_id = ? AND column_key = 'color_name'", familyTemplate);
        jdbc.update("UPDATE workspace_template_requirement SET valid_values = '[\"S1\",\"S2\",\"S3\"]'::jsonb, values_source = 'VALID_VALUES', values_sheet = 'Valid Values' "
                + "WHERE template_id = ? AND column_key = 'size_name'", familyTemplate);
        templates.put("nofile", familyTemplate.toString());
        // the other states of the tab
        String[][] full = {{"item_sku", "Required"}, {"feed_product_type", "Required"}, {"item_name", "Required"}, {"parent_child", "Optional"}, {"parent_sku", "Conditionally Required"},
                {"item_type_keyword", "Required"}, {"color_name", "Preferred"}, {"size_name", "Required"}};
        Template complete = upload(owner, shop(client, alpha, "Amazon Complete"), file(full, false));
        templates.put("complete", complete.id().toString());
        String[][] part = {{"item_sku", "Required"}, {"item_name", "Mandatory?"}, {"item_type_keyword", "Required"}, {"search_term_extra", "Required"}, {"size_name", "Optional"}};
        templates.put("partial", upload(owner, shop(client, alpha, "Amazon Partial"), file(part, true)).id().toString());
        templates.put("empty", upload(owner, shop(client, alpha, "Amazon No Definitions"), file(null, false)).id().toString());
        // a template read before the requirements were on: it has a file and no set
        Template never = upload(owner, shop(client, alpha, "Amazon Never Read"), file(full, false));
        jdbc.update("DELETE FROM workspace_template_requirement_event WHERE template_id = ?", never.id());
        jdbc.update("DELETE FROM workspace_template_requirement WHERE template_id = ?", never.id());
        jdbc.update("DELETE FROM workspace_template_requirement_set WHERE template_id = ?", never.id());
        templates.put("never", never.id().toString());
        // a file that cannot be read: a zip that is not a workbook
        Template broken = upload(owner, shop(client, alpha, "Amazon Broken File"), file(full, false));
        jdbc.update("UPDATE workspace_template SET file_bytes = ? WHERE id = ?", new byte[] {'P', 'K', 3, 4, 1, 2, 3, 4}, broken.id());
        requirements.refresh(client, broken.id(), person.getId());
        templates.put("failed", broken.id().toString());

        triggers.checkDrift();
        worker.drain();
        Map<String, Object> manifest = manifest(family, "templateRequirements");
        manifest.put("templates", templates);
        manifest.put("solo", solo.toString());
        return manifest;
    }
}
