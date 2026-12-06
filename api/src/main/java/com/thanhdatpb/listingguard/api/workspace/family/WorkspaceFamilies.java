package com.thanhdatpb.listingguard.api.workspace.family;

import com.thanhdatpb.listingguard.api.workspace.family.FamilyModels.Save;
import com.thanhdatpb.listingguard.api.workspace.family.FamilyModels.SavedListing;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * What the families remember (V66, ADR-069): the saves of a family and what a person chose to see. Every statement starts from {@code client_id = ?}. Counts and
 * ids only: the text of a listing is in the listings and their history, which {@code WorkspaceListings} owns.
 */
@Repository
@FamiliesEnabled
public class WorkspaceFamilies {

    /** The preference that says whether the list has a row for each family or for each listing. */
    public static final String VIEW_KEY = "families.view";
    /** The filters of the list of listings of the React screen (ADR-085) a person left on: {@code owner=me;account=;issue=all}. */
    public static final String LISTINGS_FILTERS_KEY = "families.listings.filters";
    /** The beginning of the preference that says which columns a person added to the grid of a template. */
    public static final String COLUMNS_KEY = "families.columns.";

    private final JdbcTemplate jdbc;
    private final Clock clock;

    public WorkspaceFamilies(JdbcTemplate jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    // ------------------------------------------------------------------ saves

    /** Starts the record of a save (or of a change of status or person responsible) of the family; the counts are set when the save is done. */
    public UUID startSave(UUID clientId, UUID accountId, String parentSku, UUID rootListingId, String kind, String detail, UUID savedBy) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO workspace_family_save (id, client_id, account_id, parent_sku, root_listing_id, kind, detail, saved_by, saved_at) "
                + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)", id, clientId, accountId, parentSku, rootListingId, kind, detail, savedBy, Timestamp.from(clock.instant()));
        return id;
    }

    public void finishSave(UUID clientId, UUID saveId, int changed, int unchanged) {
        jdbc.update("UPDATE workspace_family_save SET changed = ?, unchanged = ? WHERE id = ? AND client_id = ?", changed, unchanged, saveId, clientId);
    }

    /** The saves of a family, newest first. */
    public List<Save> saves(UUID clientId, UUID accountId, String parentSku, int limit) {
        return jdbc.query("SELECT id, kind, detail, saved_by, saved_at, changed, unchanged FROM workspace_family_save WHERE client_id = ? AND account_id = ? "
                + "AND parent_sku = ? ORDER BY saved_at DESC, id DESC LIMIT ?", (rs, n) -> new Save(rs.getObject("id", UUID.class), rs.getString("kind"),
                rs.getString("detail"), rs.getObject("saved_by", UUID.class), rs.getObject("saved_at", OffsetDateTime.class).toInstant(), rs.getInt("changed"),
                rs.getInt("unchanged")), clientId, accountId, parentSku, limit);
    }

    /** One save of a family, when it belongs to the family. */
    public java.util.Optional<Save> save(UUID clientId, UUID accountId, String parentSku, UUID saveId) {
        return jdbc.query("SELECT id, kind, detail, saved_by, saved_at, changed, unchanged FROM workspace_family_save WHERE client_id = ? AND account_id = ? "
                + "AND parent_sku = ? AND id = ?", (rs, n) -> new Save(rs.getObject("id", UUID.class), rs.getString("kind"), rs.getString("detail"),
                rs.getObject("saved_by", UUID.class), rs.getObject("saved_at", OffsetDateTime.class).toInstant(), rs.getInt("changed"), rs.getInt("unchanged")),
                clientId, accountId, parentSku, saveId).stream().findFirst();
    }

    /** The history entries a save wrote, one per listing, by SKU (the history of a listing keeps only its newest entries: an old save may have none left). */
    public List<SavedListing> savedListings(UUID clientId, UUID saveId) {
        return jdbc.query("SELECT h.listing_id, l.sku, h.version, h.change_kind FROM workspace_listing_history h JOIN workspace_listing l "
                + "ON l.id = h.listing_id AND l.client_id = h.client_id WHERE h.client_id = ? AND h.family_save_id = ? ORDER BY l.sku, h.id",
                (rs, n) -> new SavedListing(rs.getObject("listing_id", UUID.class), rs.getString("sku"), rs.getLong("version"), rs.getString("change_kind")),
                clientId, saveId);
    }

    // ------------------------------------------------------------------ what a person chose to see

    public String pref(UUID clientId, UUID consoleAccountId, String key) {
        return jdbc.query("SELECT pref_value FROM workspace_family_pref WHERE client_id = ? AND account_id = ? AND pref_key = ?", (rs, n) -> rs.getString(1),
                clientId, consoleAccountId, key).stream().findFirst().orElse(null);
    }

    public void putPref(UUID clientId, UUID consoleAccountId, String key, String value) {
        jdbc.update("INSERT INTO workspace_family_pref (client_id, account_id, pref_key, pref_value, updated_at) VALUES (?, ?, ?, ?, ?) "
                + "ON CONFLICT (account_id, pref_key) DO UPDATE SET pref_value = EXCLUDED.pref_value, updated_at = EXCLUDED.updated_at",
                clientId, consoleAccountId, key, value, Timestamp.from(clock.instant()));
    }

    /** What a save of the grid chose to show: the preferences of a person for one template, by key. Missing is absent. */
    public Map<String, String> prefs(UUID clientId, UUID consoleAccountId, List<String> keys) {
        Map<String, String> found = new LinkedHashMap<>();
        if (keys.isEmpty()) {
            return found;
        }
        jdbc.query("SELECT pref_key, pref_value FROM workspace_family_pref WHERE client_id = ? AND account_id = ? AND pref_key = ANY (?)",
                (org.springframework.jdbc.core.RowCallbackHandler) rs -> found.put(rs.getString(1), rs.getString(2)), clientId, consoleAccountId,
                new ArrayList<>(keys).toArray(String[]::new));
        return found;
    }
}
