package com.thanhdatpb.listingguard.api.workspace.assets;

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

    /** Keeps the small copy of a picture beside it (ADR-123): made from the picture, so it can be made again and is no loss when it is missing. */
    void putSmall(Key key, byte[] bytes);

    Optional<byte[]> readSmall(Key key);

    /** Deletes a picture and its small copy. */
    void delete(Key key);

    /** Deletes every object of one client: the last step of a purge. */
    void deleteClient(UUID clientId);
}
