package com.thanhdatpb.listingguard.api.workspace.audit;

import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.SellerAccount;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ListingStatus;
import com.thanhdatpb.listingguard.api.workspace.family.FamilyChanges;
import com.thanhdatpb.listingguard.api.workspace.family.FamilyVariations;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectSettings;
import com.thanhdatpb.listingguard.api.workspace.sku.SkuNumbers;
import com.thanhdatpb.listingguard.api.workspace.sku.SkuPatterns;
import com.thanhdatpb.listingguard.api.workspace.ImportModels.Params;
import com.thanhdatpb.listingguard.api.workspace.TemplateService.SourceFile;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.TemplateKind;
import com.thanhdatpb.listingguard.workspace.sheets.SheetGrid;
import com.thanhdatpb.listingguard.workspace.sheets.SheetReader;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.List;
import java.util.UUID;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * What the tests of the SKU patterns, the added variations and the export of a family (ADR-070) share: the families of {@link FamilyBase} with the variations on, and
 * the patterns of the example of the business ({BRAND}{MM}{YY}{SEQ:2}, {PARENT}N{CHILD}) in project Alpha, whose brand has the short code ZB.
 */
@TestPropertySource(properties = "listing-guard.workspace.families.variations.enabled=true")
abstract class VariationsBase extends FamilyBase {

    protected static final String PARENT_PATTERN = "{BRAND}{MM}{YY}{SEQ:2}";
    protected static final String CHILD_PATTERN = "{PARENT}N{CHILD}";

    @Autowired
    protected SkuPatterns skuPatterns;
    @Autowired
    protected SkuNumbers skuNumbers;
    @Autowired
    protected FamilyVariations variations;
    @Autowired
    protected FamilyChanges changes;
    @Autowired
    protected TransactionTemplate transactions;

    /** Runs work in one transaction, as a request does. */
    protected <T> T tx(java.util.function.Supplier<T> work) {
        return transactions.execute(status -> work.get());
    }

    protected void setPatterns(World w, String parent, String child) {
        projectStore.putSetting(w.client(), w.alpha().id(), ProjectSettings.find(ProjectSettings.SKU_PARENT_PATTERN).orElseThrow(), parent, null);
        projectStore.putSetting(w.client(), w.alpha().id(), ProjectSettings.find(ProjectSettings.SKU_CHILD_PATTERN).orElseThrow(), child, null);
    }

    /** The example patterns of the business in project Alpha. */
    protected void examplePatterns(World w) {
        setPatterns(w, PARENT_PATTERN, CHILD_PATTERN);
    }

    /** The columns of the synthetic flat file with the column of the operation (the standard field {@code operation} is guessed from its name). */
    protected static final List<String> ACTION_COLUMNS;

    static {
        List<String> columns = new java.util.ArrayList<>(COLUMNS);
        columns.add("update_delete");
        ACTION_COLUMNS = List.copyOf(columns);
    }

    /** A set of a parent and {@code n} children whose template has the column of the operation, owned by the seller of the world; the parent first. */
    protected List<Listing> familyWithAction(World w, SellerAccount shop, String parentSku, int n) {
        List<java.util.Map<String, String>> rows = new java.util.ArrayList<>();
        rows.add(parent(parentSku));
        String[] colors = {"Red", "Blue", "Green", "Black", "White"};
        for (int i = 0; i < n; i++) {
            rows.add(child(parentSku + "-" + String.format("%02d", i + 1), parentSku, colors[i % colors.length], "S" + (i / colors.length + 1)));
        }
        List<List<String>> cells = new java.util.ArrayList<>();
        for (java.util.Map<String, String> row : rows) {
            cells.add(row(ACTION_COLUMNS, row));
        }
        importFile(w.team(), shop, flatFile(ACTION_COLUMNS, cells));
        jdbc.update("UPDATE workspace_listing SET owner_account_id = ? WHERE client_id = ? AND account_id = ?", w.seller().getId(), w.client(), shop.id());
        List<Listing> found = new java.util.ArrayList<>();
        found.add(bySku(w.team(), shop, parentSku));
        for (int i = 0; i < n; i++) {
            found.add(bySku(w.team(), shop, parentSku + "-" + String.format("%02d", i + 1)));
        }
        return found;
    }

    /**
     * The audits of the account are made, then every one is set clean and the listings are given this status: what the gate needs to let a set go. A set that was
     * exported has the hash and the time of that export.
     */
    protected void settle(SellerAccount shop, com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ListingStatus status) {
        audit();
        jdbc.update("UPDATE workspace_listing_audit SET error_count = 0, warning_count = 0, new_count = 0, state = 'CLEAN', trademark_reason = 'RAN' WHERE account_id = ?", shop.id());
        jdbc.update("UPDATE workspace_listing SET status = ? WHERE account_id = ?", status.name(), shop.id());
        if (status == com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ListingStatus.EXPORTED
                || status == com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ListingStatus.LIVE) {
            jdbc.update("UPDATE workspace_listing SET exported_hash = content_hash, exported_at = now() - interval '1 day' WHERE account_id = ?", shop.id());
        }
    }

    /** The audits of the account are made again after an edit (what was written is what the gate reads) and set clean. */
    protected void cleanAgain(SellerAccount shop) {
        audit();
        jdbc.update("UPDATE workspace_listing_audit SET error_count = 0, warning_count = 0, new_count = 0, state = 'CLEAN', trademark_reason = 'RAN' WHERE account_id = ?", shop.id());
    }

    /** An Amazon Custom workbook: a line of settings, the field names (the SKU, a surface, a text) and the rows. */
    protected static byte[] customFile(List<List<String>> data) {
        try (XSSFWorkbook book = new XSSFWorkbook()) {
            Sheet sheet = book.createSheet("Custom");
            writeRow(sheet, 0, List.of("Custom settings"));
            writeRow(sheet, 1, List.of("item_sku", "surface_name", "text_input_label"));
            int row = 2;
            for (List<String> cells : data) {
                writeRow(sheet, row++, cells);
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            book.write(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static void writeRow(Sheet sheet, int index, List<String> cells) {
        Row row = sheet.createRow(index);
        for (int i = 0; i < cells.size(); i++) {
            row.createCell(i).setCellValue(cells.get(i));
        }
    }

    /** Imports the rows as the Amazon Custom template of the account and as its customize rows (the real import). */
    protected void importCustom(World w, SellerAccount shop, List<List<String>> data) {
        byte[] bytes = customFile(data);
        SheetGrid grid = SheetReader.read(bytes, "Custom", properties.limits(false));
        var view = imports.mappingView(admin(w.team()), shop.id(), TemplateKind.AMAZON_CUSTOM, grid, 2);
        Map<Integer, String> targets = new LinkedHashMap<>();
        view.columns().forEach(c -> {
            if (!c.target().isEmpty()) {
                targets.put(c.index(), c.target());
            }
        });
        Params params = new Params(shop.id(), TemplateKind.AMAZON_CUSTOM, w.team().memberAccount().getId(), ListingStatus.DRAFT, "Custom", 2, 3, targets, Map.of(), Set.of(), Set.of());
        imports.commit(admin(w.team()), params, grid, new SourceFile(SheetReader.detect(bytes, properties.limits(false)), "template-file", bytes), null);
    }

    /** Saves the listing with these columns changed, as the seller of the world does in the editor. */
    protected Listing edit(World w, Listing listing, java.util.Map<String, String> changes) {
        Listing now = fresh(listing);
        java.util.Map<String, String> posted = new java.util.LinkedHashMap<>(now.data());
        posted.putAll(changes);
        editor.save(actorOf(w.seller()), now.id(), now.version(), posted);
        return fresh(listing);
    }

    protected SellerAccount accountOf(World w, Listing listing) {
        return accounts.find(w.client(), listing.accountId()).orElseThrow();
    }

    protected List<UUID> ids(List<Listing> listings) {
        return listings.stream().map(Listing::id).toList();
    }
}
