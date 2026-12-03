package com.thanhdatpb.listingguard.api.workspace.asset;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.util.unit.DataSize;

/** The start-up checks of the image store: no folder, or an image limit above the multipart limit, stops the application with a message that names the setting. */
class AssetConfigTest {

    @TempDir
    Path folder;

    private static AssetProperties properties(String dir, String maxBytes) {
        return new AssetProperties(true, dir, DataSize.parse(maxBytes), 25_000_000, 20, 2);
    }

    @Test
    void theStoreOnWithoutAFolderDoesNotStart() {
        assertThatThrownBy(() -> new AssetConfig().assetStore(properties("", "10MB"))).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("listing-guard.workspace.assets.local-dir");
        assertThatThrownBy(() -> new AssetConfig().assetStore(properties("   ", "10MB"))).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void theFolderIsCreatedAndUsed() throws Exception {
        Path target = folder.resolve("nested/assets");
        AssetStore store = new AssetConfig().assetStore(properties(target.toString(), "10MB"));
        assertThat(store.storage()).isEqualTo("LOCAL");
        assertThat(Files.isDirectory(target)).isTrue();
    }

    @Test
    void anImageLimitAboveTheMultipartLimitDoesNotStart() {
        MockEnvironment environment = new MockEnvironment().withProperty("spring.servlet.multipart.max-file-size", "5MB");
        assertThatThrownBy(() -> new AssetConfig().imageIntake(properties("x", "10MB"), environment)).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("spring.servlet.multipart.max-file-size");
        assertThat(new AssetConfig().imageIntake(properties("x", "5MB"), environment)).isNotNull();
    }

    @Test
    void theLimitsAreChecked() {
        assertThatThrownBy(() -> new AssetProperties(true, "x", DataSize.ofBytes(10), 1, 1, 1)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new AssetProperties(true, "x", DataSize.ofMegabytes(1), 0, 1, 1)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new AssetProperties(true, "x", DataSize.ofMegabytes(1), 1, 0, 1)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new AssetProperties(true, "x", DataSize.ofMegabytes(1), 1, 1, 0)).isInstanceOf(IllegalArgumentException.class);
    }
}
