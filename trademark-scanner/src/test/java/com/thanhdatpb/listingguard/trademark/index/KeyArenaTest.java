package com.thanhdatpb.listingguard.trademark.index;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.thanhdatpb.listingguard.trademark.normalize.EnhancedNormalizer;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Random;

/**
 * Unit tests for KeyArena.
 */
class KeyArenaTest {

    @Test
    void addKey_and_getKey_roundtrip() {
        KeyArena.Builder builder = new KeyArena.Builder();
        int id1 = builder.addKey("apple");
        int id2 = builder.addKey("google");
        int id3 = builder.addKey("microsoft");

        KeyArena arena = builder.build();

        assertThat(arena.size()).isEqualTo(3);
        assertThat(arena.getKey(id1)).isEqualTo("apple");
        assertThat(arena.getKey(id2)).isEqualTo("google");
        assertThat(arena.getKey(id3)).isEqualTo("microsoft");
    }

    @Test
    void addKey_duplicate_adds_both() {
        KeyArena.Builder builder = new KeyArena.Builder();
        int id1 = builder.addKey("apple");
        int id2 = builder.addKey("apple");

        // Builder doesn't deduplicate, just adds both
        assertThat(id2).isEqualTo(id1 + 1);
    }

    @Test
    void getKeyBytes_returns_correct_bytes() {
        KeyArena.Builder builder = new KeyArena.Builder();
        int id = builder.addKey("test");
        KeyArena arena = builder.build();

        byte[] bytes = arena.getKeyBytes(id);
        assertThat(bytes).isEqualTo("test".getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void serialization_roundtrip() throws IOException {
        KeyArena.Builder builder = new KeyArena.Builder();
        builder.addKey("apple");
        builder.addKey("google");
        builder.addKey("microsoft");
        KeyArena original = builder.build();

        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(baos)) {
            original.writeTo(out);
        }

        ByteArrayInputStream bais = new ByteArrayInputStream(baos.toByteArray());
        try (DataInputStream in = new DataInputStream(bais)) {
            KeyArena deserialized = KeyArena.readFrom(in);

            assertThat(deserialized.size()).isEqualTo(original.size());
            assertThat(deserialized.getKey(0)).isEqualTo(original.getKey(0));
            assertThat(deserialized.getKey(1)).isEqualTo(original.getKey(1));
            assertThat(deserialized.getKey(2)).isEqualTo(original.getKey(2));
        }
    }

    @Test
    void empty_arena() {
        KeyArena arena = new KeyArena.Builder().build();
        assertThat(arena.size()).isEqualTo(0);
    }

    @Test
    void non_ascii_key() {
        KeyArena.Builder builder = new KeyArena.Builder();
        int id = builder.addKey("café");
        KeyArena arena = builder.build();

        assertThat(arena.getKey(id)).isEqualTo("café");
    }
}
