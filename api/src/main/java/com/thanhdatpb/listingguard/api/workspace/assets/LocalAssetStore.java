package com.thanhdatpb.listingguard.api.workspace.assets;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;

/**
 * {@link AssetStore} in a folder of this machine: {@code <root>/<client>/<listing>/<asset>}, a small copy beside it as {@code <asset>.small}. A picture is
 * written to a temporary folder of the root first and then moved into place, so a reader never sees half of one. The folder is not part of {@code pg_dump}: it
 * has to be backed up with the database.
 */
public final class LocalAssetStore implements AssetStore {

    private static final String TEMPORARY = ".tmp";
    private static final String SMALL = ".small";

    private final Path root;

    /** @throws IllegalStateException when the folder cannot be made or written */
    public LocalAssetStore(Path root) {
        this.root = root.toAbsolutePath().normalize();
        try {
            Files.createDirectories(this.root.resolve(TEMPORARY));
            Files.delete(Files.createTempFile(this.root.resolve(TEMPORARY), "probe", null));
        } catch (IOException e) {
            throw new IllegalStateException("The asset folder " + this.root + " cannot be written (listing-guard.workspace.assets.directory)", e);
        }
    }

    @Override
    public String storage() {
        return "LOCAL";
    }

    private Path file(Key key) {
        return root.resolve(key.clientId().toString()).resolve(key.listingId().toString()).resolve(key.assetId().toString());
    }

    private Path small(Key key) {
        return file(key).resolveSibling(key.assetId() + SMALL);
    }

    @Override
    public void put(Key key, byte[] bytes) {
        write(file(key), bytes, false);
    }

    /** Two requests may make the same copy at the same time: the later one takes the place of the other. */
    @Override
    public void putSmall(Key key, byte[] bytes) {
        write(small(key), bytes, true);
    }

    private void write(Path target, byte[] bytes, boolean again) {
        try {
            Path temporary = Files.createTempFile(root.resolve(TEMPORARY), "asset", null);
            try {
                Files.write(temporary, bytes);
                Files.createDirectories(target.getParent());
                try {
                    Files.move(temporary, target, StandardCopyOption.ATOMIC_MOVE);
                } catch (AtomicMoveNotSupportedException e) {
                    if (again) {
                        Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING);
                    } else {
                        Files.move(temporary, target);
                    }
                }
            } finally {
                Files.deleteIfExists(temporary);
            }
        } catch (IOException e) {
            throw new UncheckedIOException("An asset could not be stored", e);
        }
    }

    @Override
    public Optional<byte[]> read(Key key) {
        return bytes(file(key));
    }

    @Override
    public Optional<byte[]> readSmall(Key key) {
        return bytes(small(key));
    }

    private static Optional<byte[]> bytes(Path file) {
        try {
            return Optional.of(Files.readAllBytes(file));
        } catch (NoSuchFileException e) {
            return Optional.empty();
        } catch (IOException e) {
            throw new UncheckedIOException("An asset could not be read", e);
        }
    }

    @Override
    public void delete(Key key) {
        try {
            Files.deleteIfExists(small(key));
            Files.deleteIfExists(file(key));
        } catch (IOException e) {
            throw new UncheckedIOException("An asset could not be deleted", e);
        }
    }

    @Override
    public void deleteClient(UUID clientId) {
        // the folder is named by the id alone, so this can reach nothing but that client's objects; links are not followed
        Path folder = root.resolve(clientId.toString());
        if (!Files.isDirectory(folder)) {
            return;
        }
        try (Stream<Path> walk = Files.walk(folder)) {
            List<Path> found = walk.sorted(Comparator.reverseOrder()).toList();
            for (Path path : found) {
                Files.delete(path);
            }
        } catch (IOException e) {
            throw new UncheckedIOException("The assets of a client could not be deleted", e);
        }
    }
}
