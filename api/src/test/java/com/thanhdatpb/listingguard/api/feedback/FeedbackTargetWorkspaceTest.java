package com.thanhdatpb.listingguard.api.feedback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;
import org.junit.jupiter.api.Test;

/** The address of a finding of the workspace (ADR-068 §5) and what did not change for the others (ADR-034). */
class FeedbackTargetWorkspaceTest {

    private static final String HASH = "0123456789abcdef".repeat(4);

    @Test
    void anAddressOfACheckResultIsWhatItWas() {
        UUID id = UUID.randomUUID();
        FeedbackTarget target = new FeedbackTarget("listing-rules", id, 3);
        assertThat(target.audit()).isNull();
        assertThat(target.workspace()).isFalse();
        assertThat(target.key()).isEqualTo("listing-rules-" + id + "-3");
        assertThat(FeedbackTarget.listingRules(id, 3)).isEqualTo(target);
        assertThatThrownBy(() -> new FeedbackTarget("clone-leftover", id, 0)).as("that pack is the workspace's, not a stored check's").isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void anAddressOfAWorkspaceFindingNamesTheListingAndTheAuditedContent() {
        UUID listing = UUID.randomUUID();
        FeedbackTarget target = FeedbackTarget.workspace("clone-leftover", listing, 2, HASH);
        assertThat(target.workspace()).isTrue();
        assertThat(target.checkId()).isEqualTo(listing);
        // another content of the same listing is another address, so is another position
        assertThat(target.key()).isNotEqualTo(FeedbackTarget.workspace("clone-leftover", listing, 2, "f".repeat(64)).key());
        assertThat(target.key()).isNotEqualTo(FeedbackTarget.workspace("clone-leftover", listing, 3, HASH).key());
        assertThat(target.key()).isNotEqualTo(new FeedbackTarget("listing-rules", listing, 2).key());
        for (String pack : FeedbackTarget.WORKSPACE_PACKS) {
            assertThat(FeedbackTarget.workspace(pack, listing, 0, HASH).workspace()).isTrue();
        }
    }

    @Test
    void aBadHashOrAPackOfNoWorkspaceFindingIsRefused() {
        UUID listing = UUID.randomUUID();
        assertThatThrownBy(() -> FeedbackTarget.workspace("listing-rules", listing, 0, "not a hash")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> FeedbackTarget.workspace("listing-rules", listing, 0, HASH.toUpperCase())).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> FeedbackTarget.workspace("variation-checks", listing, 0, HASH)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> FeedbackTarget.workspace("phrase-screening", listing, 0, HASH)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> FeedbackTarget.workspace("listing-rules", listing, -1, HASH)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void theAuditOfAnAddressIsNeverPartOfAJsonBodyOfTheApi() throws Exception {
        UUID id = UUID.randomUUID();
        var mapper = new com.fasterxml.jackson.databind.ObjectMapper();
        // an address of a stored check result and one of the workspace both read as the three members the OpenAPI schema of this type has (ADR-022: the API is what it was)
        assertThat(mapper.readTree(mapper.writeValueAsString(new FeedbackTarget("listing-rules", id, 1))).fieldNames()).toIterable().containsExactlyInAnyOrder("pack", "checkId", "position");
        assertThat(mapper.readTree(mapper.writeValueAsString(FeedbackTarget.workspace("listing-rules", id, 1, HASH))).fieldNames()).toIterable()
                .containsExactlyInAnyOrder("pack", "checkId", "position");
    }
}
