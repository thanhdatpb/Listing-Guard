package com.thanhdatpb.listingguard.trademark.index;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.Arrays;

/**
 * Unit tests for CSRPostings.
 */
class CSRPostingsTest {

    @Test
    void build_and_query_single_key() {
        CSRPostings.Builder builder = new CSRPostings.Builder(1);
        builder.add(0, 10);
        builder.add(0, 20);
        builder.add(0, 5);
        CSRPostings postings = builder.build();

        assertThat(postings.numKeys()).isEqualTo(1);
        assertThat(postings.totalPostings()).isEqualTo(3);
        assertThat(postings.postingCount(0)).isEqualTo(3);
        
        int[] result = postings.getPostings(0);
        assertThat(result).containsExactly(5, 10, 20); // sorted
    }

    @Test
    void build_multiple_keys() {
        CSRPostings.Builder builder = new CSRPostings.Builder(3);
        builder.add(0, 10);
        builder.add(0, 20);
        builder.add(1, 5);
        builder.add(2, 100);
        builder.add(2, 200);
        builder.add(2, 50);
        CSRPostings postings = builder.build();

        assertThat(postings.numKeys()).isEqualTo(3);
        assertThat(postings.totalPostings()).isEqualTo(6);
        
        assertThat(postings.getPostings(0)).containsExactly(10, 20);
        assertThat(postings.getPostings(1)).containsExactly(5);
        assertThat(postings.getPostings(2)).containsExactly(50, 100, 200);
    }

    @Test
    void empty_key_returns_empty_array() {
        CSRPostings.Builder builder = new CSRPostings.Builder(2);
        builder.add(0, 10);
        // key 1 has no postings
        CSRPostings postings = builder.build();

        assertThat(postings.postingCount(1)).isEqualTo(0);
        assertThat(postings.getPostings(1)).isEmpty();
    }

    @Test
    void large_number_of_postings() {
        CSRPostings.Builder builder = new CSRPostings.Builder(10);
        for (int i = 0; i < 10; i++) {
            for (int j = 0; j < 1000; j++) {
                builder.add(i, j * 10 + i);
            }
        }
        CSRPostings postings = builder.build();

        assertThat(postings.numKeys()).isEqualTo(10);
        assertThat(postings.totalPostings()).isEqualTo(10000);
        
        for (int i = 0; i < 10; i++) {
            assertThat(postings.postingCount(i)).isEqualTo(1000);
            int[] postingsArr = postings.getPostings(i);
            assertThat(postingsArr).hasSize(1000);
            // Verify sorted
            for (int j = 1; j < postingsArr.length; j++) {
                assertThat(postingsArr[j]).isGreaterThan(postingsArr[j - 1]);
            }
        }
    }

    @Test
    void serialization_roundtrip() throws IOException {
        CSRPostings.Builder builder = new CSRPostings.Builder(2);
        builder.add(0, 10);
        builder.add(0, 20);
        builder.add(1, 5);
        CSRPostings original = builder.build();

        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(baos)) {
            original.writeTo(out);
        }

        ByteArrayInputStream bais = new ByteArrayInputStream(baos.toByteArray());
        try (DataInputStream in = new DataInputStream(bais)) {
            CSRPostings deserialized = CSRPostings.readFrom(in);

            assertThat(deserialized.numKeys()).isEqualTo(original.numKeys());
            assertThat(deserialized.totalPostings()).isEqualTo(original.totalPostings());
            assertThat(deserialized.getPostings(0)).containsExactly(original.getPostings(0));
            assertThat(deserialized.getPostings(1)).containsExactly(original.getPostings(1));
        }
    }

    @Test
    void empty_postings() {
        CSRPostings postings = new CSRPostings.Builder(0).build();
        assertThat(postings.numKeys()).isEqualTo(0);
        assertThat(postings.totalPostings()).isEqualTo(0);
    }

    @Test
    void starts_array_correct_size() {
        CSRPostings.Builder builder = new CSRPostings.Builder(5);
        builder.add(0, 1);
        builder.add(2, 2);
        CSRPostings postings = builder.build();

        assertThat(postings.starts()).hasSize(6); // numKeys + 1
        assertThat(postings.starts()[0]).isEqualTo(0);
        assertThat(postings.starts()[5]).isEqualTo(postings.totalPostings());
    }

    @Test
    void duplicate_record_ids_allowed() {
        CSRPostings.Builder builder = new CSRPostings.Builder(1);
        builder.add(0, 10);
        builder.add(0, 10); // duplicate
        builder.add(0, 10); // duplicate
        CSRPostings postings = builder.build();

        assertThat(postings.getPostings(0)).containsExactly(10, 10, 10);
    }

    @Test
    void postings_are_sorted_per_key() {
        CSRPostings.Builder builder = new CSRPostings.Builder(2);
        builder.add(0, 100);
        builder.add(0, 10);
        builder.add(0, 50);
        builder.add(1, 5);
        builder.add(1, 200);
        CSRPostings postings = builder.build();

        int[] p0 = postings.getPostings(0);
        int[] p1 = postings.getPostings(1);
        
        for (int i = 1; i < p0.length; i++) {
            assertThat(p0[i]).isGreaterThan(p0[i - 1]);
        }
        for (int i = 1; i < p1.length; i++) {
            assertThat(p1[i]).isGreaterThan(p1[i - 1]);
        }
    }
}
