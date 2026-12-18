package com.thanhdatpb.listingguard.image.provenance;

import java.util.List;
import java.util.Locale;

/**
 * What the metadata of an image file says about AI, read from its bytes. Nothing here looks at pixels and nothing is verified: a C2PA manifest is only noted as
 * present, its signature is not checked.
 *
 * @param subjects          the keywords of XMP {@code dc:subject}
 * @param digitalSourceType the last segment of {@code Iptc4xmpExt:DigitalSourceType} (for example {@code trainedAlgorithmicMedia}), null when none
 * @param c2paPresent       the file carries a C2PA manifest (JUMBF in JPEG APP11, PNG {@code caBX}, WebP {@code C2PA})
 */
public record AiProvenance(List<String> subjects, String digitalSourceType, boolean c2paPresent) {

    /** The keyword Amazon US asks for on images with a photorealistic AI-generated person (unverified, see the ruleset). */
    public static final String SYNTHETIC_PERFORMER = "contains-synthetic-performer";

    public static final AiProvenance NONE = new AiProvenance(List.of(), null, false);

    public AiProvenance {
        subjects = List.copyOf(subjects);
    }

    public boolean hasKeyword(String keyword) {
        return subjects.stream().anyMatch(subject -> subject.strip().equalsIgnoreCase(keyword));
    }

    /** The source type says the picture is generated or composited by a trained model. */
    public boolean declaresAiSource() {
        return digitalSourceType != null && digitalSourceType.toLowerCase(Locale.ROOT).contains("trainedalgorithmicmedia");
    }
}
