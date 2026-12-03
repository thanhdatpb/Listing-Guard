package com.thanhdatpb.listingguard.api.workspace.asset;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The local folder of the image store (ADR-081 §1.4): what is written is under the root, named by three UUIDs, and no key can leave the root. */
class LocalDirAssetStoreTest {

    @TempDir
    Path root;

    private static String key() {
        return UUID.randomUUID() + "/" + UUID.randomUUID() + "/" + UUID.randomUUID();
    }

    @Test
    void whatIsWrittenCanBeReadReplacedAndDeleted() throws IOException {
        LocalDirAssetStore store = new LocalDirAssetStore(root);
        String key = key();
        assertThat(store.storage()).isEqualTo("LOCAL");
        assertThat(store.get(key)).isEmpty();
        store.put(key, new byte[] {1, 2, 3});
        assertThat(store.get(key)).hasValueSatisfying(bytes -> assertThat(bytes).containsExactly(1, 2, 3));
        store.put(key, new byte[] {9});
        assertThat(store.get(key)).hasValueSatisfying(bytes -> assertThat(bytes).containsExactly(9));
        assertThat(store.delete(key)).isTrue();
        assertThat(store.delete(key)).isFalse();
        assertThat(store.get(key)).isEmpty();
    }

    @Test
    void theFileIsNamedByTheKeyUnderTheRootAndNothingStaysInTheTemporaryFolder() throws IOException {
        LocalDirAssetStore store = new LocalDirAssetStore(root);
        String key = key();
        store.put(key, new byte[] {1});
        assertThat(Files.exists(root.toRealPath().resolve(key))).isTrue();
        try (Stream<Path> files = Files.list(root.toRealPath().resolve(".tmp"))) {
            assertThat(files.toList()).isEmpty();
        }
        try (Stream<Path> all = Files.walk(root.toRealPath())) {
            List<String> names = all.filter(Files::isRegularFile).map(path -> path.getFileName().toString()).toList();
            assertThat(names).containsExactly(key.substring(key.lastIndexOf('/') + 1));
        }
    }

    @Test
    void aKeyThatIsNotThreeUuidsNeverReachesTheFileSystem() {
        LocalDirAssetStore store = new LocalDirAssetStore(root);
        UUID a = UUID.randomUUID();
        for (String bad : List.of("", "../../etc/passwd", "/etc/passwd", a + "/" + a + "/../" + a, a + "/" + a, a + "/" + a + "/" + a + "/" + a,
                a + "/" + a + "/photo.png", a + "\\" + a + "\\" + a, ".tmp/" + a + "/" + a, a.toString().toUpperCase() + "/" + a + "/" + a)) {
            assertThat(AssetStore.validKey(bad)).as(bad).isFalse();
            assertThatThrownBy(() -> store.put(bad, new byte[] {1})).as(bad).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> store.get(bad)).as(bad).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> store.delete(bad)).as(bad).isInstanceOf(IllegalArgumentException.class);
        }
        assertThat(AssetStore.validKey(key())).isTrue();
    }

    @Test
    void aTemporaryFileLeftByACrashIsClearedAtStart() throws IOException {
        new LocalDirAssetStore(root);
        Path leftover = root.toRealPath().resolve(".tmp").resolve("upload-1.part");
        Files.write(leftover, new byte[] {1});
        new LocalDirAssetStore(root);
        assertThat(Files.exists(leftover)).isFalse();
    }
}
