package com.thanhdatpb.listingguard.api.workspace;

import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ListingRole;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditTriggers;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditWorker;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectSettings;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;

/**
 * The common set-up of the browser runs of ADR-070: the family of {@link FamilyBrowserBase} (a parent MUG-P and four children) as a family that was posted, with what has not been
 * exported yet: the first child was edited after its export (its exported version is in the history, so the screen of changes shows the difference), the second was edited and
 * its exported version is gone from the history, the third is unchanged and the fourth was stopped; the SKU patterns of the example of the business on project Alpha (brand code
 * ZB); and a clean audit of every listing, so the gate lets them go. A second project (Beta) has nothing, for the empty screen. Synthetic data only.
 */
@TestPropertySource(properties = {"listing-guard.workspace.families.enabled=true", "listing-guard.workspace.families.variations.enabled=true"})
abstract class VariationsBrowserBase extends FamilyBrowserBase {

    @Autowired AuditTriggers triggers;
    @Autowired AuditWorker worker;

    /** The family as a seller finds it after a few exports; returns the manifest of the script. */
    Map<String, Object> posted(Family family, String key) throws Exception {
        UUID client = family.fixture().client().getId();
        store.putSetting(client, family.fixture().alpha().id(), ProjectSettings.find(ProjectSettings.SKU_PARENT_PATTERN).orElseThrow(), "{BRAND}{MM}{YY}{SEQ:2}", null);
        store.putSetting(client, family.fixture().alpha().id(), ProjectSettings.find(ProjectSettings.SKU_CHILD_PATTERN).orElseThrow(), "{PARENT}N{CHILD}", null);
        jdbc.update("UPDATE workspace_listing SET status = 'EXPORTED', exported_at = now() - interval '2 days', exported_hash = content_hash WHERE client_id = ?", client);
        // the first child: edited after its export. The version that was exported is in its history, with the hash it had.
        UUID first = family.children().get(0);
        Map<String, String> was = new LinkedHashMap<>();
        was.put("item_sku", "MUG-P-01");
        was.put("parent_sku", "MUG-P");
        was.put("item_name", "Plain mug Red S1 (old title)");
        was.put("bullet_point1", "Holds hot drinks for a long time.");
        was.put("bullet_point2", "Easy to wash by hand.");
        was.put("product_description", "A plain mug for every day. It is made of invented words only, so that a page can show it.");
        was.put("generic_keywords", "mug cup kitchen");
        was.put("standard_price", "12.50");
        was.put("quantity", "10");
        was.put("color_name", "Red");
        was.put("size_name", "S1");
        jdbc.update("INSERT INTO workspace_listing_history (client_id, listing_id, version, change_kind, data, fields, status, changed_at) VALUES (?, ?, 0, 'IMPORT', ?::jsonb, '{}'::jsonb, 'EXPORTED', now() - interval '2 days')",
                client, first, mapper.writeValueAsString(was));
        jdbc.update("UPDATE workspace_listing SET exported_hash = ? WHERE id = ?", ListingContent.hash(was, ListingRole.CHILD), first);
        // the second child: edited, and its exported version is not in the history any more
        jdbc.update("UPDATE workspace_listing SET exported_hash = repeat('b', 64) WHERE id = ?", family.children().get(1));
        // the fourth child: stopped after the export
        jdbc.update("UPDATE workspace_listing SET discontinued_at = now() - interval '1 hour' WHERE id = ?", family.children().get(3));
        // the audits are made, then set clean so that the gate lets the rows go (the checks of the synthetic mug are not what the pictures are about)
        triggers.checkDrift();
        worker.drain();
        jdbc.update("UPDATE workspace_listing_audit SET error_count = 0, warning_count = 0, new_count = 0, state = 'CLEAN', trademark_reason = 'RAN' WHERE client_id = ?", client);
        Map<String, Object> manifest = manifest(family, key);
        manifest.put("shop", jdbc.queryForObject("SELECT account_id FROM workspace_listing WHERE id = ?", UUID.class, family.parent()).toString());
        manifest.put("beta", jdbc.queryForObject("SELECT id FROM workspace_project WHERE client_id = ? AND code = 'BETA'", UUID.class, client).toString());
        manifest.put("pending", List.of(first.toString(), family.children().get(1).toString(), family.children().get(3).toString()));
        return manifest;
    }
}
