package com.thanhdatpb.listingguard.api.workspace.asset;

import com.thanhdatpb.listingguard.api.workspace.asset.AssetModels.Asset;
import com.thanhdatpb.listingguard.api.workspace.asset.AssetModels.AssetException;
import com.thanhdatpb.listingguard.api.workspace.asset.AssetModels.Inspected;
import com.thanhdatpb.listingguard.api.workspace.asset.AssetModels.Kind;
import com.thanhdatpb.listingguard.api.workspace.asset.AssetModels.Problem;
import java.io.IOException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;

/**
 * The images of a listing (ADR-081 §1.4): upload, list, read and remove. It decides nothing about who may: the controller has asked
 * {@code WorkspaceAccess} first, so the listing it passes is one the person sees (another client's or another project's is a 404 there, before this class).
 * Every statement still starts from {@code client_id = ?} and {@code listing_id = ?}, so an id of another listing is simply not found. The bytes go to the
 * {@link AssetStore} under a key made here from three UUIDs; the name of the file the person sent is never read. Nothing here logs a name, a byte or a text:
 * the log line holds ids and a size.
 */
@Service
@AssetEnabled
public class ListingAssets {

    private static final Logger log = LoggerFactory.getLogger(ListingAssets.class);

    private static final String COLUMNS = "id, client_id, listing_id, kind, storage, object_key, sha256, mime, bytes, width, height, position, ocr_status, "
            + "created_by, created_at";

    private final JdbcTemplate jdbc;
    private final AssetStore store;
    private final ImageIntake intake;
    private final AssetProperties properties;
    private final Clock clock;
    private final RowMapper<Asset> mapper = (rs, n) -> new Asset(rs.getObject("id", UUID.class), rs.getObject("client_id", UUID.class),
            rs.getObject("listing_id", UUID.class), Kind.valueOf(rs.getString("kind")), rs.getString("storage"), rs.getString("object_key"),
            rs.getString("sha256"), rs.getString("mime"), rs.getLong("bytes"), rs.getInt("width"), rs.getInt("height"), rs.getInt("position"),
            rs.getString("ocr_status"), rs.getObject("created_by", UUID.class), rs.getObject("created_at", OffsetDateTime.class).toInstant());

    public ListingAssets(JdbcTemplate jdbc, AssetStore store, ImageIntake intake, AssetProperties properties, Clock clock) {
        this.jdbc = jdbc;
        this.store = store;
        this.intake = intake;
        this.properties = properties;
        this.clock = clock;
    }

    public AssetProperties properties() {
        return properties;
    }

    public ImageIntake intake() {
        return intake;
    }

    /** The images of the listing in the order they were added. */
    public List<Asset> list(UUID clientId, UUID listingId) {
        return jdbc.query("SELECT " + COLUMNS + " FROM workspace_listing_asset WHERE client_id = ? AND listing_id = ? AND deleted_at IS NULL "
                + "ORDER BY position, created_at, id", mapper, clientId, listingId);
    }

    public Optional<Asset> find(UUID clientId, UUID listingId, UUID id) {
        return jdbc.query("SELECT " + COLUMNS + " FROM workspace_listing_asset WHERE id = ? AND client_id = ? AND listing_id = ? AND deleted_at IS NULL",
                mapper, id, clientId, listingId).stream().findFirst();
    }

    /** Checks the bytes and stores them. The check comes first: nothing is written for a file that is not an accepted image. */
    public Asset add(UUID clientId, UUID listingId, UUID createdBy, Kind kind, byte[] bytes) {
        Long existing = jdbc.queryForObject("SELECT COUNT(*) FROM workspace_listing_asset WHERE client_id = ? AND listing_id = ? AND deleted_at IS NULL",
                Long.class, clientId, listingId);
        if (existing != null && existing >= properties.maxPerListing()) {
            throw new AssetException(Problem.LIMIT_REACHED);
        }
        Inspected image = intake.inspect(bytes);
        UUID id = UUID.randomUUID();
        String key = LocalDirAssetStore.key(clientId, listingId, id);
        try {
            store.put(key, bytes);
        } catch (IOException | RuntimeException e) {
            log.warn("An image of listing {} could not be stored ({}).", listingId, e.getClass().getSimpleName());
            throw new AssetException(Problem.STORE_FAILED);
        }
        try {
            jdbc.update("INSERT INTO workspace_listing_asset (id, client_id, listing_id, kind, storage, object_key, sha256, mime, bytes, width, height, "
                            + "position, created_by, created_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, "
                            + "(SELECT COALESCE(MAX(position) + 1, 0) FROM workspace_listing_asset WHERE client_id = ? AND listing_id = ? AND deleted_at IS NULL), ?, ?)",
                    id, clientId, listingId, kind.name(), store.storage(), key, image.sha256(), image.mime(), image.bytes(), image.width(), image.height(),
                    clientId, listingId, createdBy, Timestamp.from(clock.instant()));
        } catch (RuntimeException e) {
            removeObject(key, id);
            throw e;
        }
        log.info("Image {} of listing {} (client {}) stored: {} bytes.", id, listingId, clientId, image.bytes());
        return find(clientId, listingId, id).orElseThrow();
    }

    /** The bytes of an image, or empty when the object is missing (the row is still there). */
    public Optional<byte[]> read(Asset asset) {
        try {
            return store.get(asset.objectKey());
        } catch (IOException | RuntimeException e) {
            log.warn("Image {} could not be read ({}).", asset.id(), e.getClass().getSimpleName());
            return Optional.empty();
        }
    }

    /** Marks the image removed, empties its text and deletes the object. True when there was such an image. */
    public boolean remove(UUID clientId, UUID listingId, UUID id) {
        Optional<Asset> asset = find(clientId, listingId, id);
        if (asset.isEmpty()) {
            return false;
        }
        int changed = jdbc.update("UPDATE workspace_listing_asset SET deleted_at = ?, ocr_text = NULL WHERE id = ? AND client_id = ? AND listing_id = ? "
                + "AND deleted_at IS NULL", Timestamp.from(clock.instant()), id, clientId, listingId);
        if (changed == 0) {
            return false;
        }
        removeObject(asset.get().objectKey(), id);
        log.info("Image {} of listing {} (client {}) removed.", id, listingId, clientId);
        return true;
    }

    private void removeObject(String key, UUID id) {
        try {
            store.delete(key);
        } catch (IOException | RuntimeException e) {
            // the row says removed, so the object is never served; the operator can delete the orphan by its id
            log.warn("The object of image {} could not be deleted ({}).", id, e.getClass().getSimpleName());
        }
    }
}
