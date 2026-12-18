package com.thanhdatpb.listingguard.api.workspace.assets;

import com.thanhdatpb.listingguard.api.aidisclosure.AiDisclosure;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess.Actor;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.image.upload.UploadedImage;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Semaphore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The pictures of a stored listing (ADR-081 §1.4): who may see a listing may see its pictures, who may edit it adds and removes them. A listing the person
 * does not see is "not found". Nothing of a picture is logged but ids.
 */
public class ListingAssets {

    public enum Kind {
        MOCKUP, DESIGN
    }

    public record Asset(UUID id, UUID listingId, Kind kind, String mime, long bytes, int width, int height, int position, String sha256, Instant createdAt,
                        Boolean containsAiPerson, AiDisclosure.Facts facts) {
    }

    public record Content(String mime, byte[] bytes) {
    }

    /** Why nothing was done; {@link #code()} is one of the {@code Reason} codes. */
    public static final class AssetException extends RuntimeException {

        public enum Reason {
            NOT_FOUND, FORBIDDEN, NOT_A_PICTURE, TOO_MANY, BUSY
        }

        private final Reason reason;

        AssetException(Reason reason) {
            super(reason.name());
            this.reason = reason;
        }

        public Reason reason() {
            return reason;
        }
    }

    private static final Logger log = LoggerFactory.getLogger(ListingAssets.class);

    /** The longest text the column keeps (V79). */
    public static final int OCR_TEXT_MAX = 10_000;

    private static final String COLUMNS = "id, listing_id, kind, mime, bytes, width, height, position, sha256, created_at, "
            + "contains_ai_person, ai_tag_present, ai_source_type, ai_c2pa";

    private static final RowMapper<Asset> ASSET = (rs, n) -> new Asset(rs.getObject("id", UUID.class), rs.getObject("listing_id", UUID.class),
            Kind.valueOf(rs.getString("kind")), rs.getString("mime"), rs.getLong("bytes"), rs.getInt("width"), rs.getInt("height"), rs.getInt("position"),
            rs.getString("sha256"), rs.getTimestamp("created_at").toInstant(), rs.getObject("contains_ai_person", Boolean.class),
            rs.getObject("ai_tag_present") == null ? null
                    : new AiDisclosure.Facts(rs.getBoolean("ai_tag_present"), rs.getString("ai_source_type"), rs.getBoolean("ai_c2pa")));

    private final AssetProperties properties;
    private final AssetStore store;
    private final WorkspaceAccess access;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;
    private final Clock clock;
    private final Semaphore uploads;
    private final AiDisclosure disclosure;

    ListingAssets(AssetProperties properties, AssetStore store, WorkspaceAccess access, JdbcTemplate jdbc, TransactionTemplate transactions, Clock clock, AiDisclosure disclosure) {
        this.disclosure = disclosure;
        this.properties = properties;
        this.store = store;
        this.access = access;
        this.jdbc = jdbc;
        this.transactions = transactions;
        this.clock = clock;
        this.uploads = new Semaphore(properties.concurrentUploads());
    }

    private Listing visible(Actor actor, UUID listingId) {
        return access.listing(actor, listingId).filter(listing -> listing.deletedAt() == null)
                .orElseThrow(() -> new AssetException(AssetException.Reason.NOT_FOUND));
    }

    private Listing editable(Actor actor, UUID listingId) {
        Listing listing = visible(actor, listingId);
        if (!access.canEdit(actor, listing.accountId(), listing.ownerAccountId())) {
            throw new AssetException(AssetException.Reason.FORBIDDEN);
        }
        return listing;
    }

    /** The pictures of a listing, in the order they were added. */
    public List<Asset> list(Actor actor, UUID listingId) {
        visible(actor, listingId);
        return jdbc.query("SELECT " + COLUMNS + " FROM workspace_listing_asset WHERE client_id = ? AND listing_id = ? AND deleted_at IS NULL "
                + "ORDER BY position, created_at", ASSET, actor.clientId(), listingId).stream().map(asset -> withFacts(actor, asset)).toList();
    }

    /** A picture kept before its metadata was read (V90) is read once, from its bytes; a picture whose object is gone stays unread. */
    private Asset withFacts(Actor actor, Asset asset) {
        if (asset.facts() != null) {
            return asset;
        }
        return store.read(new AssetStore.Key(actor.clientId(), asset.listingId(), asset.id())).map(bytes -> {
            AiDisclosure.Facts facts = disclosure.read(bytes);
            jdbc.update("UPDATE workspace_listing_asset SET ai_tag_present = ?, ai_source_type = ?, ai_c2pa = ? WHERE client_id = ? AND id = ?",
                    facts.tagPresent(), facts.digitalSourceType(), facts.c2paPresent(), actor.clientId(), asset.id());
            return new Asset(asset.id(), asset.listingId(), asset.kind(), asset.mime(), asset.bytes(), asset.width(), asset.height(), asset.position(),
                    asset.sha256(), asset.createdAt(), asset.containsAiPerson(), facts);
        }).orElse(asset);
    }

    /**
     * Keeps what the person says about a picture: whether it shows an AI-generated person; null takes the statement back.
     *
     * @throws AssetException the listing is not seen, is not editable by the person, or has no such picture
     */
    public void declare(Actor actor, UUID listingId, UUID assetId, Boolean containsAiPerson) {
        editable(actor, listingId);
        int changed = jdbc.update("UPDATE workspace_listing_asset SET contains_ai_person = ? WHERE client_id = ? AND listing_id = ? AND id = ? AND deleted_at IS NULL",
                containsAiPerson, actor.clientId(), listingId, assetId);
        if (changed == 0) {
            throw new AssetException(AssetException.Reason.NOT_FOUND);
        }
        log.info("AI-person statement kept for asset {} of listing {} by account {}", assetId, listingId, actor.accountId());
    }

    /**
     * Keeps a picture with a listing. The same picture of the same kind added again is the one already there.
     *
     * @throws AssetException when the listing is not seen or not editable, the bytes are no acceptable picture, the listing is full or too many uploads run
     */
    public Asset add(Actor actor, UUID listingId, Kind kind, byte[] bytes) {
        return add(actor, listingId, kind, bytes, null);
    }

    /** As {@link #add(Actor, UUID, Kind, byte[])}, with the uploader's statement about an AI-generated person (null: none). */
    public Asset add(Actor actor, UUID listingId, Kind kind, byte[] bytes, Boolean containsAiPerson) {
        editable(actor, listingId);
        if (!uploads.tryAcquire()) {
            throw new AssetException(AssetException.Reason.BUSY);
        }
        try {
            UploadedImage image = UploadedImage.inspect(bytes).orElseThrow(() -> new AssetException(AssetException.Reason.NOT_A_PICTURE));
            return keep(actor, listingId, kind, image, bytes, containsAiPerson);
        } finally {
            uploads.release();
        }
    }

    private Asset keep(Actor actor, UUID listingId, Kind kind, UploadedImage image, byte[] bytes, Boolean containsAiPerson) {
        AiDisclosure.Facts facts = disclosure.read(bytes);
        String sha = sha256(bytes);
        UUID id = UUID.randomUUID();
        AssetStore.Key key = new AssetStore.Key(actor.clientId(), listingId, id);
        boolean[] written = {false};
        try {
            return transactions.execute(status -> {
                // one upload at a time for a listing, so that the count and the order hold
                jdbc.queryForList("SELECT id FROM workspace_listing WHERE client_id = ? AND id = ? FOR UPDATE", UUID.class, actor.clientId(), listingId);
                Optional<Asset> same = jdbc.query("SELECT " + COLUMNS + " FROM workspace_listing_asset WHERE client_id = ? AND listing_id = ? AND kind = ? "
                        + "AND sha256 = ? AND deleted_at IS NULL", ASSET, actor.clientId(), listingId, kind.name(), sha).stream().findFirst();
                if (same.isPresent()) {
                    if (containsAiPerson != null) {
                        jdbc.update("UPDATE workspace_listing_asset SET contains_ai_person = ? WHERE client_id = ? AND id = ?", containsAiPerson,
                                actor.clientId(), same.get().id());
                    }
                    return same.get();
                }
                int count = jdbc.queryForObject("SELECT count(*) FROM workspace_listing_asset WHERE client_id = ? AND listing_id = ? AND deleted_at IS NULL",
                        Integer.class, actor.clientId(), listingId);
                if (count >= properties.maxPerListing()) {
                    throw new AssetException(AssetException.Reason.TOO_MANY);
                }
                int position = jdbc.queryForObject("SELECT COALESCE(max(position) + 1, 0) FROM workspace_listing_asset WHERE client_id = ? AND listing_id = ?",
                        Integer.class, actor.clientId(), listingId);
                Instant now = clock.instant();
                jdbc.update("INSERT INTO workspace_listing_asset (id, client_id, listing_id, kind, storage, object_key, sha256, mime, bytes, width, height, "
                        + "position, created_by, created_at, contains_ai_person, ai_tag_present, ai_source_type, ai_c2pa) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)", id, actor.clientId(), listingId, kind.name(),
                        store.storage(), key.path(), sha, image.mime(), (long) bytes.length, image.width(), image.height(), position, actor.accountId(),
                        Timestamp.from(now), containsAiPerson, facts.tagPresent(), facts.digitalSourceType(), facts.c2paPresent());
                store.put(key, bytes);
                written[0] = true;
                log.info("Asset {} added to listing {} by account {}", id, listingId, actor.accountId());
                return new Asset(id, listingId, kind, image.mime(), bytes.length, image.width(), image.height(), position, sha, now, containsAiPerson, facts);
            });
        } catch (RuntimeException e) {
            // the row did not stay: neither does the object
            if (written[0]) {
                store.delete(key);
            }
            throw e;
        }
    }

    /** The bytes of a picture of a listing the person sees; empty when the listing has no such picture or its object is gone. */
    public Optional<Content> read(Actor actor, UUID listingId, UUID assetId) {
        visible(actor, listingId);
        return content(actor, listingId, assetId);
    }

    /**
     * {@link #read(Actor, UUID, UUID)} for a caller that has just read the listing through {@link WorkspaceAccess#listing}, which asked who may see it; the
     * listing is not read again.
     */
    public Optional<Content> read(Actor actor, Listing listing, UUID assetId) {
        return readable(actor, listing) ? content(actor, listing.id(), assetId) : Optional.empty();
    }

    private static boolean readable(Actor actor, Listing listing) {
        return listing.clientId().equals(actor.clientId()) && listing.deletedAt() == null;
    }

    private Optional<Content> content(Actor actor, UUID listingId, UUID assetId) {
        return jdbc.query("SELECT mime FROM workspace_listing_asset WHERE client_id = ? AND listing_id = ? AND id = ? AND deleted_at IS NULL",
                        (rs, n) -> rs.getString("mime"), actor.clientId(), listingId, assetId).stream().findFirst()
                .flatMap(mime -> store.read(new AssetStore.Key(actor.clientId(), listingId, assetId)).map(bytes -> new Content(mime, bytes)));
    }

    /** What the sidecar read on a picture (ADR-082 §2); {@code status} is DONE, EMPTY, INCOMPLETE or FAILED, null when the picture was never read. */
    public record Reading(UUID assetId, Kind kind, int position, String status, String engine, String text) {
    }

    /**
     * The pictures of a listing with the text read from each, in the order they were added, for the Workbench (ADR-081 §2.2): one statement. The caller has read the
     * listing through {@link WorkspaceAccess#listing}, which asked who may see it; a listing of another client has no picture here.
     */
    public List<Reading> readings(Actor actor, Listing listing) {
        if (!listing.clientId().equals(actor.clientId()) || listing.deletedAt() != null) {
            return List.of();
        }
        return jdbc.query("SELECT id, kind, position, ocr_status, ocr_engine, ocr_text FROM workspace_listing_asset WHERE client_id = ? AND listing_id = ? "
                + "AND deleted_at IS NULL ORDER BY position, created_at", (rs, n) -> new Reading(rs.getObject("id", UUID.class), Kind.valueOf(rs.getString("kind")),
                rs.getInt("position"), rs.getString("ocr_status"), rs.getString("ocr_engine"), rs.getString("ocr_text")), actor.clientId(), listing.id());
    }

    /**
     * Keeps what was read on a picture; the text is at most {@link #OCR_TEXT_MAX} characters (the column's) and is never logged.
     *
     * @throws AssetException the listing is not seen, is not editable by the person, or has no such picture
     */
    public void keepReading(Actor actor, UUID listingId, UUID assetId, String status, String engine, String text) {
        editable(actor, listingId);
        write(actor, listingId, assetId, status, engine, text);
    }

    /**
     * {@link #keepReading(Actor, UUID, UUID, String, String, String)} for a caller that has just read the listing through {@link WorkspaceAccess#listing}; the
     * listing is not read again, who may edit it is asked all the same.
     *
     * @throws AssetException as the other
     */
    public void keepReading(Actor actor, Listing listing, UUID assetId, String status, String engine, String text) {
        if (!readable(actor, listing)) {
            throw new AssetException(AssetException.Reason.NOT_FOUND);
        }
        if (!access.canEdit(actor, listing.accountId(), listing.ownerAccountId())) {
            throw new AssetException(AssetException.Reason.FORBIDDEN);
        }
        write(actor, listing.id(), assetId, status, engine, text);
    }

    private void write(Actor actor, UUID listingId, UUID assetId, String status, String engine, String text) {
        String kept = text == null ? null : text.length() > OCR_TEXT_MAX ? text.substring(0, OCR_TEXT_MAX) : text;
        int changed = jdbc.update("UPDATE workspace_listing_asset SET ocr_status = ?, ocr_engine = ?, ocr_text = ? WHERE client_id = ? AND listing_id = ? AND id = ? "
                + "AND deleted_at IS NULL", status, engine == null ? null : engine.length() > 255 ? engine.substring(0, 255) : engine, kept, actor.clientId(),
                listingId, assetId);
        if (changed == 0) {
            throw new AssetException(AssetException.Reason.NOT_FOUND);
        }
        log.info("Reading {} kept for asset {} of listing {} by account {}", status, assetId, listingId, actor.accountId());
    }

    /** Removes a picture: its object is deleted, its row stays marked as deleted, without the text read from it. */
    public boolean remove(Actor actor, UUID listingId, UUID assetId) {
        editable(actor, listingId);
        int changed = jdbc.update("UPDATE workspace_listing_asset SET deleted_at = ?, ocr_text = NULL WHERE client_id = ? AND listing_id = ? AND id = ? "
                + "AND deleted_at IS NULL", Timestamp.from(clock.instant()), actor.clientId(), listingId, assetId);
        if (changed == 0) {
            return false;
        }
        store.delete(new AssetStore.Key(actor.clientId(), listingId, assetId));
        log.info("Asset {} removed from listing {} by account {}", assetId, listingId, actor.accountId());
        return true;
    }

    private static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
