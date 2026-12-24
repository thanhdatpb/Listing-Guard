package com.thanhdatpb.listingguard.api.feedback;

import com.thanhdatpb.listingguard.api.plan.Pack;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * The address of one stored finding, as a client already sees it (ADR-034): the pack, the id of the stored result and the
 * finding's index in that result's {@code findings}, in the order {@code GET} returns them. No response needs an id of its own.
 *
 * @param pack     one of {@link #PACKS}, or (with {@code audit}) one of {@link #WORKSPACE_PACKS}
 * @param checkId  the stored result; for a finding of the listing workspace (ADR-068) the id of the listing
 * @param position the index of the finding in the result, from 0
 * @param audit    null for every finding of a stored check result; for a finding of the listing workspace the hash of the content that was audited
 *                 (64 hexadecimal characters), which makes the address "this finding of this content of this listing". Never part of a JSON body or of
 *                 the OpenAPI schema of this type: the workspace's addresses are the Console's, the API's are what they were (ADR-022)
 */
public record FeedbackTarget(String pack, UUID checkId, int position,
                             @com.fasterxml.jackson.annotation.JsonIgnore @io.swagger.v3.oas.annotations.media.Schema(hidden = true) String audit) {

    public static final String PHRASE_PACK = "phrase-screening";

    /** The packs whose findings can be answered: they store their findings (V37 {@code ck_finding_verdict_pack}). */
    public static final List<String> PACKS = List.of(Pack.LISTING_RULES.id(), Pack.TRADEMARK_RISK.id(),
            Pack.VARIATION_CHECKS.id());

    /** The packs whose findings the listing workspace stores and a person may answer (V116 {@code ck_workspace_finding_verdict_pack}, which also takes what is drawn). */
    public static final List<String> WORKSPACE_PACKS = List.of(Pack.LISTING_RULES.id(), Pack.TRADEMARK_RISK.id(), "clone-leftover", "template-requirements",
            "taken-down-designs");

    private static final java.util.regex.Pattern HASH = java.util.regex.Pattern.compile("[0-9a-f]{64}");

    public FeedbackTarget {
        Objects.requireNonNull(pack, "pack");
        Objects.requireNonNull(checkId, "checkId");
        if (audit != null) {
            if (!WORKSPACE_PACKS.contains(pack) || !HASH.matcher(audit).matches()) {
                throw new IllegalArgumentException("Feedback is not taken for this pack");
            }
        } else if (!PACKS.contains(pack) && !PHRASE_PACK.equals(pack)) {
            throw new IllegalArgumentException("Feedback is not taken for this pack");
        }
        if (position < 0) {
            throw new IllegalArgumentException("A finding index is never negative");
        }
    }

    /** The address of a finding of a stored check result: what every target was before the workspace had findings of its own. */
    public FeedbackTarget(String pack, UUID checkId, int position) {
        this(pack, checkId, position, null);
    }

    /** True for a finding of the listing workspace (ADR-068): {@code checkId} is a listing and {@code audit} the hash of its audited content. */
    public boolean workspace() {
        return audit != null;
    }

    /** The key of a map of verdicts by finding, and the HTML id of the widget ({@code fb-listing-rules-<uuid>-3}). */
    public String key() {
        return audit == null ? pack + "-" + checkId + "-" + position : pack + "-" + checkId + "-" + position + "-w" + audit.substring(0, 8);
    }

    /** The address of a finding of a listing of the workspace, as audited (ADR-068). */
    public static FeedbackTarget workspace(String pack, UUID listingId, int position, String inputHash) {
        return new FeedbackTarget(pack, listingId, position, inputHash);
    }

    public static FeedbackTarget listingRules(UUID checkId, int position) {
        return new FeedbackTarget(Pack.LISTING_RULES.id(), checkId, position);
    }

    public static FeedbackTarget trademark(UUID checkId, int position) {
        return new FeedbackTarget(Pack.TRADEMARK_RISK.id(), checkId, position);
    }

    public static FeedbackTarget variation(UUID checkId, int position) {
        return new FeedbackTarget(Pack.VARIATION_CHECKS.id(), checkId, position);
    }
}
