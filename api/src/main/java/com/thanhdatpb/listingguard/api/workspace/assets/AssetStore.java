package com.thanhdatpb.listingguard.api.workspace.assets;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Optional;
import java.util.UUID;

/** Where the bytes of the pictures of stored listings are (ADR-081 §1.4). It knows no permission: ask {@link ListingAssets}. */
public interface AssetStore {

    /** The name of an object: three ids and nothing a person typed, so no SKU, file name or path can be in it. */
    record Key(UUID clientId, UUID listingId, UUID assetId) {
        public String path() {
            return clientId + "/" + listingId + "/" + assetId;
        }
    }

    /** The code stored with a row: {@code LOCAL} or {@code S3}. */
    String storage();

    void put(Key key, byte[] bytes);

    Optional<byte[]> read(Key key);

    /** Reads only the content the asset row describes. A missing or replaced object cannot supply evidence. */
    default Optional<byte[]> read(Key key, String digest) {
        return read(key).filter(bytes -> sha256(bytes).equals(digest));
    }

    static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Keeps the small copy of a picture beside it (ADR-123): made from the picture, so it can be made again and is no loss when it is missing. */
    void putSmall(Key key, byte[] bytes);

    Optional<byte[]> readSmall(Key key);

    /** Deletes a picture and its small copy. */
    void delete(Key key);

    /** Deletes every object of one client: the last step of a purge. */
    void deleteClient(UUID clientId);
}
