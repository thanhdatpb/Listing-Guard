package com.thanhdatpb.listingguard.trademark.index;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Random;
import java.util.Set;

/**
 * Unit tests for OpenAddressingIntMap.
 */
class OpenAddressingIntMapTest {

    @Test
    void put_and_get_single_entry() {
        OpenAddressingIntMap.Builder builder = new OpenAddressingIntMap.Builder(10);
        int hash = 12345;
        builder.put(hash, 42);
        OpenAddressingIntMap map = builder.build();

        assertThat(map.getKeyId(hash)).isEqualTo(42);
        assertThat(map.size()).isEqualTo(1);
    }

    @Test
    void get_missing_key_returns_minus_one() {
        OpenAddressingIntMap.Builder builder = new OpenAddressingIntMap.Builder(10);
        builder.put(100, 1);
        OpenAddressingIntMap map = builder.build();

        assertThat(map.getKeyId(999)).isEqualTo(-1);
    }

    @Test
    void multiple_entries() {
        OpenAddressingIntMap.Builder builder = new OpenAddressingIntMap.Builder(100);
        builder.put(100, 0);
        builder.put(200, 1);
        builder.put(300, 2);
        OpenAddressingIntMap map = builder.build();

        assertThat(map.getKeyId(100)).isEqualTo(0);
        assertThat(map.getKeyId(200)).isEqualTo(1);
        assertThat(map.getKeyId(300)).isEqualTo(2);
        assertThat(map.size()).isEqualTo(3);
    }

    @Test
    void collision_handling() {
        // Force a collision by using a small capacity
        OpenAddressingIntMap.Builder builder = new OpenAddressingIntMap.Builder(2);
        // These will likely collide with small capacity
        builder.put(1, 0);
        builder.put(2, 1);
        OpenAddressingIntMap map = builder.build();

        // Both should be retrievable
        assertThat(map.getKeyId(1)).isEqualTo(0);
        assertThat(map.getKeyId(2)).isEqualTo(1);
    }

    @Test
    void fnv1a_consistency() {
        byte[] data = "test".getBytes(StandardCharsets.UTF_8);
        int hash1 = OpenAddressingIntMap.fnv1a(data);
        int hash2 = OpenAddressingIntMap.fnv1a(data);
        assertThat(hash1).isEqualTo(hash2);
    }

    @Test
    void fnv1a_different_inputs_different_hashes() {
        int hash1 = OpenAddressingIntMap.fnv1a("apple".getBytes(StandardCharsets.UTF_8));
        int hash2 = OpenAddressingIntMap.fnv1a("google".getBytes(StandardCharsets.UTF_8));
        assertThat(hash1).isNotEqualTo(hash2);
    }

    @Test
    void serialization_roundtrip() throws IOException {
        OpenAddressingIntMap.Builder builder = new OpenAddressingIntMap.Builder(10);
        builder.put(100, 0);
        builder.put(200, 1);
        OpenAddressingIntMap original = builder.build();

        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(baos)) {
            original.writeTo(out);
        }

        ByteArrayInputStream bais = new ByteArrayInputStream(baos.toByteArray());
        try (DataInputStream in = new DataInputStream(bais)) {
            OpenAddressingIntMap deserialized = OpenAddressingIntMap.readFrom(in);

            assertThat(deserialized.capacity()).isEqualTo(original.capacity());
            assertThat(deserialized.size()).isEqualTo(original.size());
            assertThat(deserialized.getKeyId(100)).isEqualTo(original.getKeyId(100));
            assertThat(deserialized.getKeyId(200)).isEqualTo(original.getKeyId(200));
        }
    }

    @Test
    void empty_map() {
        OpenAddressingIntMap map = new OpenAddressingIntMap.Builder(10).build();
        assertThat(map.size()).isEqualTo(0);
        assertThat(map.getKeyId(123)).isEqualTo(-1);
    }

    @Test
    void many_entries_no_data_loss() {
        OpenAddressingIntMap.Builder builder = new OpenAddressingIntMap.Builder(1000);
        Set<Integer> hashes = new HashSet<>();
        Random random = new Random(42);
        
        for (int i = 0; i < 500; i++) {
            int hash = random.nextInt(1000000);
            while (hashes.contains(hash)) {
                hash = random.nextInt(1000000);
            }
            hashes.add(hash);
            builder.put(hash, i);
        }
        
        OpenAddressingIntMap map = builder.build();
        assertThat(map.size()).isEqualTo(500);
        
        for (int hash : hashes) {
            assertThat(map.getKeyId(hash)).isNotEqualTo(-1);
        }
    }

    @Test
    void fnv1a_offset_basis() {
        // FNV-1a offset basis
        int hash = OpenAddressingIntMap.fnv1a(new byte[0]);
        assertThat(hash).isEqualTo(0x811C9DC5);
    }

    @Test
    void put_duplicate_hash_overwrites() {
        OpenAddressingIntMap.Builder builder = new OpenAddressingIntMap.Builder(10);
        builder.put(100, 0);
        // Putting same hash - implementation overwrites the existing entry
        builder.put(100, 1);
        OpenAddressingIntMap map = builder.build();
        
        // Same hash overwrites, size remains 1
        assertThat(map.size()).isEqualTo(1);
        // Last write wins
        assertThat(map.getKeyId(100)).isEqualTo(1);
    }
}
