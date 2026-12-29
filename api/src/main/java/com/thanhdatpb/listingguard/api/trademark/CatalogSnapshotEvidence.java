package com.thanhdatpb.listingguard.api.trademark;

import java.time.LocalDate;

/** Evidence of reviewed inputs captured in the same transaction as an immutable catalog import. */
public record CatalogSnapshotEvidence(String revision, LocalDate watermark, String manifestSha256, String scopeSha256,
                                      String coveragePrefixJson, String hfEvidenceJson, long expectedHfRecords) {
    public CatalogSnapshotEvidence(String revision, LocalDate watermark, String manifestSha256, String scopeSha256,
                                   String coveragePrefixJson) {
        this(revision, watermark, manifestSha256, scopeSha256, coveragePrefixJson, null, 0);
    }

    public boolean huggingFace() {
        return hfEvidenceJson != null;
    }

    public String sourceIdentity() {
        return huggingFace() ? "HF_RECONSTRUCTED" : "USPTO_XML";
    }
}
