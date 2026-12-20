package com.thanhdatpb.listingguard.api.workspace.design;

import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditHasher;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.stereotype.Component;

/**
 * What people have said about the printed design of listings (ADR-107): the declaration that it has no text, and the append-only confirmations. A
 * confirmation is of an identity, the hash of the typed text, the declaration and the pictures (id and bytes); when any of them changes it no longer counts.
 * The text read from a picture is not part of it: reading a picture again does not change the design. Nothing here logs a text.
 */
@Component
@ConditionalOnProperty(prefix = "listing-guard.workspace", name = "enabled", havingValue = "true")
public class DesignReviews {

    public enum State {
        /** nobody confirmed this design, or the last person to say something took the confirmation back */
        NOT_REVIEWED,
        /** confirmed as it is now */
        CONFIRMED,
        /** confirmed once, and the text, the declaration or a picture changed since */
        CHANGED
    }

    public record Decision(String identity, String outcome, String designText, boolean noText, String images, UUID by, Instant at) {
    }

    /**
     * The design of one listing now. {@code noText} is the declaration when it still holds (no text typed, the same pictures). {@code pictures} are the live
     * ones as {@code id:sha256}; {@code uploadedBy} are who added them. {@code latest} is the last decision, null when there is none.
     */
    public record Design(String designText, boolean noText, UUID declaredBy, List<String> pictures, List<UUID> uploadedBy, Decision latest) {

        public boolean stated() {
            return designText != null || noText;
        }

        public String identity() {
            return AuditHasher.analysis(List.of("design-v1", designText == null ? "" : designText, Boolean.toString(noText), String.join(",", pictures)));
        }

        public State state() {
            if (latest == null || "REVOKED".equals(latest.outcome())) {
                return State.NOT_REVIEWED;
            }
            return latest.identity().equals(identity()) ? State.CONFIRMED : State.CHANGED;
        }
    }

    /** A picture of a listing, removed ones included, for what changed since a moment. */
    public record PictureLife(UUID id, Instant added, Instant removed) {
    }

    /** What the review approved the listing with: the content hash and when. */
    public record Approved(String contentHash, Instant at) {
    }

    private static final String DECISION = "identity, outcome, design_text, no_text, images, decided_by, decided_at";

    private final JdbcTemplate jdbc;

    public DesignReviews(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** The designs of these listings of the client, by id, in one statement; none asked, no statement. */
    public Map<UUID, Design> read(UUID clientId, Collection<Listing> rows) {
        Map<UUID, Design> found = new HashMap<>();
        if (rows.isEmpty()) {
            return found;
        }
        Map<UUID, Listing> byId = rows.stream().collect(Collectors.toMap(Listing::id, Function.identity(), (a, b) -> a));
        jdbc.query("""
                SELECT l.id, d.images_hash, d.declared_by,
                    (SELECT string_agg(a.id::text || ':' || a.sha256, ',' ORDER BY a.position, a.id) FROM workspace_listing_asset a
                        WHERE a.client_id = l.client_id AND a.listing_id = l.id AND a.deleted_at IS NULL) AS pictures,
                    (SELECT string_agg(a.created_by::text, ',') FROM workspace_listing_asset a
                        WHERE a.client_id = l.client_id AND a.listing_id = l.id AND a.deleted_at IS NULL) AS uploaders,
                    r.identity, r.outcome, r.design_text, r.no_text, r.images, r.decided_by, r.decided_at
                FROM workspace_listing l
                LEFT JOIN workspace_design_declaration d ON d.client_id = l.client_id AND d.listing_id = l.id
                LEFT JOIN LATERAL (SELECT * FROM workspace_design_review x WHERE x.client_id = l.client_id AND x.listing_id = l.id
                    ORDER BY x.id DESC LIMIT 1) r ON true
                WHERE l.client_id = ? AND l.id = ANY (?)
                """, ps -> {
            ps.setObject(1, clientId);
            ps.setArray(2, ps.getConnection().createArrayOf("uuid", byId.keySet().toArray()));
        }, (RowCallbackHandler) rs -> {
            UUID id = rs.getObject("id", UUID.class);
            String designText = byId.get(id).designText();
            List<String> pictures = split(rs.getString("pictures"));
            boolean noText = designText == null && imagesHash(pictures).equals(rs.getString("images_hash"));
            Decision latest = rs.getString("identity") == null ? null : decision(rs);
            found.put(id, new Design(designText, noText, noText ? rs.getObject("declared_by", UUID.class) : null, pictures,
                    split(rs.getString("uploaders")).stream().map(UUID::fromString).toList(), latest));
        });
        return found;
    }

    /** The decisions about one listing, the newest first. */
    public List<Decision> history(UUID clientId, UUID listingId, int limit) {
        return jdbc.query("SELECT " + DECISION + " FROM workspace_design_review WHERE client_id = ? AND listing_id = ? ORDER BY id DESC LIMIT ?",
                (rs, n) -> decision(rs), clientId, listingId, limit);
    }

    public List<PictureLife> pictureLives(UUID clientId, UUID listingId) {
        return jdbc.query("SELECT id, created_at, deleted_at FROM workspace_listing_asset WHERE client_id = ? AND listing_id = ?",
                (rs, n) -> new PictureLife(rs.getObject("id", UUID.class), rs.getTimestamp("created_at").toInstant(),
                        rs.getTimestamp("deleted_at") == null ? null : rs.getTimestamp("deleted_at").toInstant()), clientId, listingId);
    }

    public Optional<Approved> approved(UUID clientId, UUID listingId) {
        return jdbc.query("SELECT approved_hash, approved_at FROM workspace_listing WHERE client_id = ? AND id = ? AND approved_hash IS NOT NULL",
                (rs, n) -> new Approved(rs.getString("approved_hash"), rs.getTimestamp("approved_at").toInstant()), clientId, listingId)
                .stream().findFirst();
    }

    /** One decision or declaration at a time for a listing, and never while its pictures change. */
    void lock(UUID clientId, UUID listingId) {
        jdbc.queryForList("SELECT id FROM workspace_listing WHERE client_id = ? AND id = ? FOR UPDATE", UUID.class, clientId, listingId);
    }

    void declare(UUID clientId, UUID listingId, List<String> pictures, UUID by, Instant at) {
        jdbc.update("INSERT INTO workspace_design_declaration (listing_id, client_id, images_hash, declared_by, declared_at) VALUES (?, ?, ?, ?, ?) "
                        + "ON CONFLICT (listing_id) DO UPDATE SET images_hash = EXCLUDED.images_hash, declared_by = EXCLUDED.declared_by, "
                        + "declared_at = EXCLUDED.declared_at", listingId, clientId, imagesHash(pictures), by, Timestamp.from(at));
    }

    void undeclare(UUID clientId, UUID listingId) {
        jdbc.update("DELETE FROM workspace_design_declaration WHERE client_id = ? AND listing_id = ?", clientId, listingId);
    }

    void record(UUID clientId, UUID listingId, Design design, String outcome, UUID by, Instant at) {
        jdbc.update("INSERT INTO workspace_design_review (client_id, listing_id, identity, outcome, design_text, no_text, images, decided_by, decided_at) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)", clientId, listingId, design.identity(), outcome, design.designText(), design.noText(),
                String.join(",", design.pictures()), by, Timestamp.from(at));
    }

    private static Decision decision(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new Decision(rs.getString("identity"), rs.getString("outcome"), rs.getString("design_text"), rs.getBoolean("no_text"),
                rs.getString("images"), rs.getObject("decided_by", UUID.class), rs.getObject("decided_at", OffsetDateTime.class).toInstant());
    }

    private static String imagesHash(List<String> pictures) {
        return AuditHasher.analysis(List.of("design-images-v1", String.join(",", pictures)));
    }

    private static List<String> split(String joined) {
        return joined == null || joined.isEmpty() ? new ArrayList<>() : new ArrayList<>(Arrays.asList(joined.split(",")));
    }
}
