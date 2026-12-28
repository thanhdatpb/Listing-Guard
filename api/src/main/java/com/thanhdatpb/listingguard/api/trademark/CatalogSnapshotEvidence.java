package com.thanhdatpb.listingguard.api.trademark;

import java.time.LocalDate;

/** Evidence of reviewed inputs captured in the same transaction as an immutable XML catalog import. */
public record CatalogSnapshotEvidence(String revision, LocalDate watermark, String manifestSha256, String scopeSha256,
                                      String coveragePrefixJson) {
}
