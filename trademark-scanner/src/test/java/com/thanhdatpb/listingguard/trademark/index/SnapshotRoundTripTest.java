package com.thanhdatpb.listingguard.trademark.index;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * Snapshot round trip of the whole index including the fuzzy part (ADR-095 Step 3): magic,
 * format version, CRC32C and atomic rename, then the loaded snapshot answers exact and fuzzy
 * lookups exactly like the in-memory one.
 */
class SnapshotRoundTripTest {

    @TempDir
    Path tempDir;

    private FuzzyTrademarkIndex buildSampleIndex() {
        FuzzyTrademarkIndex.Builder builder = new FuzzyTrademarkIndex.Builder();
        builder.addMark(10, List.of("tundra"));
        builder.addMark(11, List.of("kestrel", "air"));
        builder.addMark(12, List.of("poloberry", "labs"));
        builder.addMark(13, List.of("nike"));
        builder.addMark(14, List.of("orchid", "maison"));
        return builder.build(20261215);
    }

    @Test
    void snapshot_roundtrip_includes_the_fuzzy_part() throws IOException {
        FuzzyTrademarkIndex original = buildSampleIndex();
        Path file = tempDir.resolve("index.snap");
        original.writeSnapshot(file);

        // no temp file is left next to the snapshot
        try (var files = Files.list(tempDir)) {
            assertThat(files.map(p -> p.getFileName().toString()))
                    .containsExactly("index.snap");
        }

        FuzzyTrademarkIndex loaded = FuzzyTrademarkIndex.loadSnapshot(file);
        assertThat(loaded.importId()).isEqualTo(20261215);
        assertThat(loaded.numRecords()).isEqualTo(original.numRecords());
        assertThat(loaded.numTokens()).isEqualTo(original.numTokens());
        assertThat(loaded.numKeys()).isEqualTo(original.numKeys());
        assertThat(loaded.fuzzyIndex()).isNotNull();
        assertThat(loaded.fuzzyIndex().numRows()).isEqualTo(original.fuzzyIndex().numRows());
        assertThat(loaded.fuzzyIndex().totalDeletePostings())
                .isEqualTo(original.fuzzyIndex().totalDeletePostings());
        assertThat(loaded.hasPhoneticIndex()).isTrue();
        assertThat(loaded.phoneticKeyCount()).isEqualTo(original.phoneticKeyCount());
        assertThat(loaded.phoneticLookup("nyke")).contains(13);

        // exact lookups (tokens and phrase keys)
        assertThat(loaded.exactLookup("tundra")).containsExactly(10);
        assertThat(loaded.exactLookup("KESTREL AIR")).containsExactly(11);
        assertThat(loaded.exactLookup("orchid maison")).containsExactly(14);
        assertThat(loaded.exactLookup("nothing")).isEmpty();

        // fuzzy lookups, all three distance buckets
        assertThat(loaded.fuzzyTokenLookup("tuntra")).containsExactly(
                original.fuzzyTokenLookup("tuntra").toArray(Integer[]::new));
        assertThat(loaded.fuzzyTokenLookup("tuntra")).containsExactly(tokenIdOf(original, "tundra"));
        assertThat(loaded.fuzzyTokenLookup("polloberrx")).containsExactly(tokenIdOf(original, "poloberry"));
        assertThat(loaded.fuzzyTokenLookup("nike")).containsExactly(tokenIdOf(original, "nike"));
        assertThat(loaded.fuzzyTokenLookup("nikes")).containsExactly(tokenIdOf(original, "nike"));
        assertThat(loaded.fuzzyTokenLookup("bike")).isEmpty();
    }

    @Test
    void snapshot_detects_corruption() throws IOException {
        FuzzyTrademarkIndex original = buildSampleIndex();
        Path file = tempDir.resolve("index.snap");
        original.writeSnapshot(file);

        // flip one byte in the payload
        byte[] bytes = Files.readAllBytes(file);
        bytes[bytes.length / 2] ^= 0x01;
        Files.write(file, bytes);

        assertThatThrownBy(() -> FuzzyTrademarkIndex.loadSnapshot(file))
                .isInstanceOf(IOException.class)
                .hasMessageContaining("CRC32C");
    }

    @Test
    void snapshot_rejects_wrong_magic_and_format() throws IOException {
        Path file = tempDir.resolve("bad.snap");
        try (var out = Files.newOutputStream(file); DataOutputStream data = new DataOutputStream(out)) {
            data.writeInt(0xdeadbeef); // wrong magic
            data.writeInt(2);
            data.writeLong(0);
            data.writeInt(0);
        }
        assertThatThrownBy(() -> FuzzyTrademarkIndex.loadSnapshot(file))
                .isInstanceOf(IOException.class)
                .hasMessageContaining("magic");

        try (var out = Files.newOutputStream(file); DataOutputStream data = new DataOutputStream(out)) {
            data.writeInt(0x4C475449); // magic
            data.writeInt(99);        // unknown format version
            data.writeLong(0);
            data.writeInt(0);
        }
        assertThatThrownBy(() -> FuzzyTrademarkIndex.loadSnapshot(file))
                .isInstanceOf(IOException.class)
                .hasMessageContaining("format version");
    }

    private static int tokenIdOf(FuzzyTrademarkIndex index, String token) {
        for (int keyId = 0; keyId < index.numTokens(); keyId++) {
            if (index.keyArena().getKey(keyId).equals(token)) {
                return keyId;
            }
        }
        throw new IllegalStateException("token not in the index: " + token);
    }
}
