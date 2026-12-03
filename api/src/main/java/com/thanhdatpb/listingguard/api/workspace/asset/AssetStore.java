package com.thanhdatpb.listingguard.api.workspace.asset;

import java.io.IOException;
import java.util.Optional;

/**
 * Where the bytes of a listing's images are kept (ADR-081 §1.4). The port knows nothing of tenants or permissions: the caller has already decided that
 * the person may touch the image, and made the key. A key is {@code <client_id>/<listing_id>/<asset_id>}, three UUIDs, never a file name or a SKU.
 *
 * <p>Two ways to implement it: a local folder ({@link LocalDirAssetStore}, the one that exists) and an S3-compatible bucket such as Cloudflare R2 (later, when
 * the maintainer has a bucket and a token; it needs the AWS SDK, which is not a dependency yet). An implementation never logs a key's content or the bytes.
 */
public interface AssetStore {

    /** The value of {@code workspace_listing_asset.storage} for what this store writes. */
    String storage();

    /** Writes the bytes under the key; writing the same key again replaces them. Nothing is visible under the key until all the bytes are written. */
    void put(String key, byte[] bytes) throws IOException;

    /** The bytes, or empty when there is nothing under the key. */
    Optional<byte[]> get(String key) throws IOException;

    /** Removes the bytes; true when there was something. A key that does not exist is not an error. */
    boolean delete(String key) throws IOException;

    /** Whether a key is one of the shape above. A store refuses anything else, so a key can never become a path outside its root. */
    static boolean validKey(String key) {
        if (key == null || key.length() != 36 * 3 + 2) {
            return false;
        }
        String[] parts = key.split("/", -1);
        if (parts.length != 3) {
            return false;
        }
        for (String part : parts) {
            if (!part.matches("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")) {
                return false;
            }
        }
        return true;
    }
}
