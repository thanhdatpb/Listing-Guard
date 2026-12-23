package com.thanhdatpb.listingguard.api.workspace.assets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.thanhdatpb.listingguard.image.upload.UploadedImage;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import java.util.stream.Stream;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class LocalAssetStoreTest {

    private static AssetStore.Key key(UUID client) {
        return new AssetStore.Key(client, UUID.randomUUID(), UUID.randomUUID());
    }

    @Test
    void keepsReadsAndDeletesAnObjectUnderIdsOnly(@TempDir Path folder) throws IOException {
        LocalAssetStore store = new LocalAssetStore(folder);
        AssetStore.Key key = key(UUID.randomUUID());

        store.put(key, new byte[] {1, 2, 3});

        assertThat(store.read(key)).hasValue(new byte[] {1, 2, 3});
        assertThat(folder.resolve(key.path())).exists();
        try (Stream<Path> temporary = Files.list(folder.resolve(".tmp"))) {
            assertThat(temporary).isEmpty();
        }
        store.delete(key);
        store.delete(key);
        assertThat(store.read(key)).isEmpty();
    }

    @Test
    void theSmallCopyStandsBesideItsPictureAndGoesWithIt(@TempDir Path folder) throws IOException {
        LocalAssetStore store = new LocalAssetStore(folder);
        AssetStore.Key key = key(UUID.randomUUID());
        store.put(key, new byte[] {1, 2, 3});
        assertThat(store.readSmall(key)).isEmpty();

        store.putSmall(key, new byte[] {4});
        store.putSmall(key, new byte[] {5});

        assertThat(store.readSmall(key)).hasValue(new byte[] {5});
        assertThat(store.read(key)).hasValue(new byte[] {1, 2, 3});
        store.delete(key);
        assertThat(store.readSmall(key)).isEmpty();
        try (Stream<Path> left = Files.list(folder.resolve(key.path()).getParent())) {
            assertThat(left).isEmpty();
        }
    }

    @Test
    void deletingAClientLeavesTheOthers(@TempDir Path folder) {
        LocalAssetStore store = new LocalAssetStore(folder);
        UUID gone = UUID.randomUUID();
        AssetStore.Key one = key(gone);
        AssetStore.Key two = key(gone);
        AssetStore.Key other = key(UUID.randomUUID());
        for (AssetStore.Key key : new AssetStore.Key[] {one, two, other}) {
            store.put(key, new byte[] {1});
            store.putSmall(key, new byte[] {2});
        }

        store.deleteClient(gone);
        store.deleteClient(UUID.randomUUID());

        assertThat(folder.resolve(gone.toString())).doesNotExist();
        assertThat(store.read(other)).isPresent();
        assertThat(store.readSmall(other)).isPresent();
    }

    @Test
    void aFolderThatCannotBeUsedStopsIt(@TempDir Path folder) throws IOException {
        Path file = Files.writeString(folder.resolve("a-file"), "x");

        assertThatThrownBy(() -> new LocalAssetStore(file)).isInstanceOf(IllegalStateException.class).hasMessageContaining("assets.directory");
    }

    @Test
    void onlyAJpegOrPngWithinTheLimitsIsAPicture() throws IOException {
        for (String format : new String[] {"png", "jpg"}) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            ImageIO.write(new BufferedImage(30, 20, BufferedImage.TYPE_INT_RGB), format, out);
            assertThat(UploadedImage.inspect(out.toByteArray())).hasValueSatisfying(image -> {
                assertThat(image.width()).isEqualTo(30);
                assertThat(image.mime()).isEqualTo(format.equals("png") ? "image/png" : "image/jpeg");
            });
        }
        ByteArrayOutputStream gif = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(5, 5, BufferedImage.TYPE_INT_RGB), "gif", gif);
        ByteArrayOutputStream huge = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(5001, 5000, BufferedImage.TYPE_BYTE_BINARY), "png", huge);
        for (byte[] refused : new byte[][] {null, new byte[0], "<svg/>".getBytes(StandardCharsets.UTF_8), gif.toByteArray(), huge.toByteArray(),
                new byte[UploadedImage.MAX_BYTES + 1]}) {
            assertThat(UploadedImage.inspect(refused)).isEmpty();
        }
    }
}
