package com.thanhdatpb.listingguard.api.workspace.asset;

import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.Optional;
import java.util.UUID;

/**
 * The images in a folder (ADR-081 §1.4): {@code <root>/<client_id>/<listing_id>/<asset_id>}. A key must pass {@link AssetStore#validKey}, so no name the person
 * sent and no {@code ..} reaches the file system; the resolved path is checked against the root again. A file is written to {@code <root>/.tmp} first and
 * moved into place, so a reader never sees half of one and a crash leaves at most a temporary file. The folder is not in {@code pg_dump}: it must be
 * backed up with the database (docs/deploy-readiness.md).
 */
public final class LocalDirAssetStore implements AssetStore {

    private final Path root;
    private final Path temporary;

    public LocalDirAssetStore(Path root) {
        try {
            this.root = Files.createDirectories(root.toAbsolutePath().normalize()).toRealPath();
            this.temporary = Files.createDirectories(this.root.resolve(".tmp"));
            restrict(this.temporary);
            if (!Files.isWritable(this.root)) {
                throw new IllegalStateException("listing-guard.workspace.assets.local-dir is not writable.");
            }
        } catch (IOException e) {
            throw new IllegalStateException("listing-guard.workspace.assets.local-dir cannot be used: " + e.getClass().getSimpleName(), e);
        }
        clearTemporary();
    }

    @Override
    public String storage() {
        return "LOCAL";
    }

    @Override
    public void put(String key, byte[] bytes) throws IOException {
        Path target = resolve(key);
        Files.createDirectories(target.getParent());
        Path part = Files.createTempFile(temporary, "upload-", ".part");
        try {
            Files.write(part, bytes);
            try {
                Files.move(part, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(part, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(part);
        }
    }

    @Override
    public Optional<byte[]> get(String key) throws IOException {
        try {
            return Optional.of(Files.readAllBytes(resolve(key)));
        } catch (NoSuchFileException e) {
            return Optional.empty();
        }
    }

    @Override
    public boolean delete(String key) throws IOException {
        return Files.deleteIfExists(resolve(key));
    }

    private Path resolve(String key) {
        if (!AssetStore.validKey(key)) {
            throw new IllegalArgumentException("Not an asset key.");
        }
        Path path = root.resolve(key).normalize();
        if (!path.startsWith(root) || path.startsWith(temporary)) {
            throw new IllegalArgumentException("Not an asset key.");
        }
        return path;
    }

    /** A crash can leave a file in the temporary folder; nothing waits for it, so it goes at start. */
    private void clearTemporary() {
        try (var files = Files.list(temporary)) {
            for (Path file : (Iterable<Path>) files::iterator) {
                Files.deleteIfExists(file);
            }
        } catch (IOException ignored) {
            // the folder is only a scratch area; a file that stays there is never served
        }
    }

    private static void restrict(Path path) {
        try {
            Files.setPosixFilePermissions(path, PosixFilePermissions.fromString("rwx------"));
        } catch (UnsupportedOperationException | IOException ignored) {
            // not a POSIX file system, or not ours to change: the operator's mount decides then
        }
    }

    static String key(UUID clientId, UUID listingId, UUID assetId) {
        return clientId + "/" + listingId + "/" + assetId;
    }
}
