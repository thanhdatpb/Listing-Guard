package com.thanhdatpb.listingguard.trademark.index;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

/**
 * Base + delta overlay by import_id (ADR-095 Step 3): queries are base + overlay - tombstones for
 * added, removed and changed marks; fuzzy lookup covers the overlay's added tokens too.
 */
class DeltaOverlayTest {

    private FuzzyTrademarkIndex base;

    @BeforeEach
    void setUp() {
        FuzzyTrademarkIndex.Builder builder = new FuzzyTrademarkIndex.Builder();
        builder.addMark(1, List.of("tundra"));
        builder.addMark(2, List.of("kestrel", "air"));
        builder.addMark(3, List.of("orchid", "maison"));
        base = builder.build(1);
    }

    private DeltaOverlay weeklyDelta() {
        DeltaOverlay delta = new DeltaOverlay(2);
        delta.addMarkTokens(20, List.of("zorvex"));
        delta.removeMark(1);
        delta.changeMark(3, 21, List.of("orchide", "maisonne"));
        return delta;
    }

    @Test
    void base_lookups_untouched_without_overlay() {
        assertThat(base.exactLookup("tundra")).containsExactly(1);
        assertThat(base.exactLookup("kestrel air")).containsExactly(2);
        assertThat(base.exactLookup("orchid maison")).containsExactly(3);
        assertThat(base.numRecords()).isEqualTo(3);
    }

    @Test
    void added_marks_are_found_through_the_overlay() {
        DeltaOverlay delta = weeklyDelta();

        assertThat(base.exactLookup("zorvex")).isEmpty();
        assertThat(base.exactLookup("zorvex", delta)).containsExactly(20);

        // the phrase key and the token keys of the added mark
        assertThat(delta.addedRecordIds("orchide maisonne")).containsExactly(21);
        assertThat(base.exactLookup("orchide maisonne", delta)).containsExactly(21);
    }

    @Test
    void removed_marks_are_tombstoned() {
        DeltaOverlay delta = weeklyDelta();

        assertThat(base.exactLookup("tundra")).containsExactly(1);
        assertThat(base.exactLookup("tundra", delta)).isEmpty();
        assertThat(delta.isTombstoned(1)).isTrue();
        assertThat(delta.tombstoneCount()).isEqualTo(2); // removed + changed-old
    }

    @Test
    void changed_marks_lose_the_old_text_and_gain_the_new() {
        DeltaOverlay delta = weeklyDelta();

        assertThat(base.exactLookup("orchid maison", delta)).isEmpty();
        assertThat(base.exactLookup("orchide maisonne", delta)).containsExactly(21);
        assertThat(base.exactLookup("orchid", delta)).isEmpty();
        assertThat(base.exactLookup("orchide", delta)).containsExactly(21);
    }

    @Test
    void overlay_lookup_combines_base_and_overlay() {
        DeltaOverlay delta = weeklyDelta();

        // "kestrel" is still live in the base, and the overlay does not change it
        assertThat(base.exactLookup("kestrel", delta)).containsExactly(2);
        assertThat(base.exactLookup("kestrel air", delta)).containsExactly(2);
    }

    @Test
    void fuzzy_lookup_covers_overlay_tokens() {
        DeltaOverlay delta = weeklyDelta();

        // base token ids are returned, overlay tokens get ids after numTokens
        int tundraId = onlyTokenId("tundra");
        assertThat(base.fuzzyTokenLookup("tundra", delta)).containsExactly(tundraId);

        int overlayId = base.numTokens(); // first added token id
        assertThat(base.fuzzyTokenLookup("zorvexx", delta)).containsExactly(overlayId);
        assertThat(base.fuzzyTokenLookup("zorvex", delta)).containsExactly(overlayId);
        // a 4-letter query has no budget: exact only, so no fuzzy hit for "zrvx"
        assertThat(base.fuzzyTokenLookup("zrvx", delta)).isEmpty();
        assertThat(base.tokenString(overlayId, delta)).isEqualTo("zorvex");
        assertThat(base.tokenString(tundraId, delta)).isEqualTo("tundra");
    }

    @Test
    void phonetic_lookup_covers_overlay_tokens_and_tombstones() {
        DeltaOverlay delta = weeklyDelta();

        assertThat(base.phoneticLookup("zorvex", delta)).contains(20);
        assertThat(base.candidateRecordIds("zorvex", delta)).contains(20);
        assertThat(base.phoneticLookup("tundra", delta)).isEmpty();
    }

    @Test
    void postings_for_token_respect_tombstones() {
        DeltaOverlay delta = weeklyDelta();

        int tundraId = onlyTokenId("tundra");
        assertThat(base.postingsFor(tundraId, null)).containsExactly(1);
        assertThat(base.postingsFor(tundraId, delta)).isEmpty();

        int orchidId = onlyTokenId("orchid");
        assertThat(base.postingsFor(orchidId, delta)).isEmpty();

        int overlayId = base.numTokens();
        assertThat(base.postingsFor(overlayId, delta)).containsExactly(20);
    }

    @Test
    void overlay_token_id_out_of_range_without_overlay() {
        assertThatThrownBy(() -> base.tokenString(base.numTokens(), null))
                .isInstanceOf(IndexOutOfBoundsException.class);
    }

    @Test
    void import_id_of_the_overlay() {
        assertThat(weeklyDelta().importId()).isEqualTo(2);
    }

    private int onlyTokenId(String token) {
        for (int keyId = 0; keyId < base.numTokens(); keyId++) {
            if (base.keyArena().getKey(keyId).equals(token)) {
                return keyId;
            }
        }
        throw new IllegalStateException("token not in the base index: " + token);
    }
}
