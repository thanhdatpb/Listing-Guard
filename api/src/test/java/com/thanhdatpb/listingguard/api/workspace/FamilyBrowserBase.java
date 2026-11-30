package com.thanhdatpb.listingguard.api.workspace;

import com.thanhdatpb.listingguard.api.console.ConsoleAccount;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.SellerAccount;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ExportFormat;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.Marketplace;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.Brand;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectSettings;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.test.context.TestPropertySource;

/**
 * The common set-up of the browser runs of the Amazon product families (ADR-069): the world of the listing page (an OWNER and a SELLER of project Alpha, the project's watchlist with one
 * invented mark) and, in an Amazon account of Alpha, one family of a parent and four children written the way a seller's import writes them (their columns are mapped, the seller is
 * responsible for all five). The pictures of the "before" use the same data with the families off. Synthetic data only.
 */
@TestPropertySource(properties = {"listing-guard.workspace.listing-page.enabled=true"})
abstract class FamilyBrowserBase extends ListingPageBrowserBase {

    private static final List<String> KEYS = List.of("item_sku", "parent_sku", "item_name", "bullet_point1", "bullet_point2", "product_description", "generic_keywords",
            "standard_price", "quantity", "color_name", "size_name");

    record Family(Fixture fixture, UUID parent, List<UUID> children) {
    }

    /** The runs of ADR-069 to ADR-071 show the flow without a review, which ADR-072 turns on by default; the run of the review says yes. */
    boolean reviewAsked() {
        return false;
    }

    Family family() {
        Fixture fixture = fixture();
        if (!reviewAsked()) {
            store.putSetting(fixture.client().getId(), fixture.alpha().id(), ProjectSettings.REVIEW_REQUIRED_DEFINITION, "false", null);
        }
        Brand brand = store.brands(fixture.client().getId(), fixture.alpha().id()).get(0);
        SellerAccount shop = accounts.create(fixture.client().getId(), Marketplace.AMAZON, "Amazon Alpha", "Zeta Brand", ExportFormat.XLSM, fixture.alpha().id(), brand.id());
        UUID template = UUID.randomUUID();
        List<Object> columns = new ArrayList<>();
        for (int i = 0; i < KEYS.size(); i++) {
            columns.add(Map.of("index", i, "key", KEYS.get(i), "header", KEYS.get(i)));
        }
        Map<String, String> targets = new LinkedHashMap<>();
        targets.put("item_sku", "sku");
        targets.put("parent_sku", "parent_sku");
        targets.put("item_name", "title");
        targets.put("bullet_point1", "bullet_points");
        targets.put("bullet_point2", "bullet_points");
        targets.put("product_description", "description");
        targets.put("generic_keywords", "search_terms");
        targets.put("standard_price", "price");
        targets.put("quantity", "quantity");
        targets.put("color_name", "attribute");
        targets.put("size_name", "attribute");
        try {
            jdbc.update("INSERT INTO workspace_template (id, client_id, account_id, kind, version, source_format, field_row, first_data_row, header_rows, columns, mapping, header_hash) "
                    + "VALUES (?, ?, ?, 'AMAZON_BULK', 1, 'BUILTIN', 1, 2, '[]'::jsonb, ?::jsonb, ?::jsonb, repeat('7', 64))", template, fixture.client().getId(), shop.id(),
                    mapper.writeValueAsString(columns), mapper.writeValueAsString(Map.of("targets", targets, "separators", Map.of(), "source", Map.of())));
            UUID parent = null;
            List<UUID> children = new ArrayList<>();
            String[] colors = {"Red", "Blue", "Green", "Black"};
            for (int g = 0; g <= 4; g++) {
                UUID id = UUID.randomUUID();
                String sku = g == 0 ? "MUG-P" : "MUG-P-0" + g;
                String title = g == 0 ? "Plain mug" : "Plain mug " + colors[g - 1] + " S1";
                Map<String, String> data = new LinkedHashMap<>();
                data.put("item_sku", sku);
                if (g > 0) {
                    data.put("parent_sku", "MUG-P");
                }
                data.put("item_name", title);
                data.put("bullet_point1", "Holds hot drinks for a long time.");
                data.put("bullet_point2", "Easy to wash by hand or in a machine.");
                data.put("product_description", "A plain mug for every day. It is made of invented words only, so that a page can show it.");
                data.put("generic_keywords", "mug cup kitchen");
                data.put("standard_price", "12.50");
                data.put("quantity", "10");
                if (g > 0) {
                    data.put("color_name", colors[g - 1]);
                    data.put("size_name", "S1");
                }
                jdbc.update("INSERT INTO workspace_listing (id, client_id, account_id, template_id, sku, parent_sku, role, title, data, fields, content_hash, owner_account_id, status, source) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?::jsonb, ?, ?, 'DRAFT', 'IMPORT')", id, fixture.client().getId(), shop.id(), template, sku, g == 0 ? null : "MUG-P",
                        g == 0 ? "PARENT" : "CHILD", title, mapper.writeValueAsString(data), mapper.writeValueAsString(Map.of("title", title)), "0".repeat(64), ownerOf(fixture).getId());
                if (g == 0) {
                    parent = id;
                } else {
                    children.add(id);
                }
            }
            return new Family(fixture, parent, children);
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    private static ConsoleAccount ownerOf(Fixture fixture) {
        return fixture.seller();
    }

    /** The manifest the script reads: the parent and its children, with the key of the flow. */
    Map<String, Object> manifest(Family family, String key) {
        Map<String, Object> manifest = new LinkedHashMap<>();
        manifest.put(key, true);
        manifest.put("alpha", family.fixture().alpha().id().toString());
        manifest.put("family", family.parent().toString());
        manifest.put("children", family.children().stream().map(UUID::toString).toList());
        return manifest;
    }

    Path unused() {
        return null;
    }
}
