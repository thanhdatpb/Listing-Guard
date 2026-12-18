package com.thanhdatpb.listingguard.image;

import com.thanhdatpb.listingguard.image.provenance.AiProvenance;
import java.util.List;

public record ImageItemResult(int ordinal, String imageHash, ImageRole role, ImageSource source,
                              Completeness completeness, ImageMetadata metadata,
                              List<ImageFinding> findings, List<String> failedRules, AiProvenance provenance) {
    public ImageItemResult(int ordinal, String imageHash, ImageRole role, ImageSource source, Completeness completeness,
                           ImageMetadata metadata, List<ImageFinding> findings, List<String> failedRules) {
        this(ordinal, imageHash, role, source, completeness, metadata, findings, failedRules, AiProvenance.NONE);
    }

    public ImageItemResult {
        findings = List.copyOf(findings);
        failedRules = List.copyOf(failedRules);
    }
    public enum Completeness { COMPLETE, INCOMPLETE }
}
