package com.thanhdatpb.listingguard.api.app.designcheck;

import com.thanhdatpb.listingguard.api.listingreview.ContextAdvisory;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

/**
 * The evidence of one checked design (AI-MM01): everything that is known of one picture and its revision, each part with the {@code kind} it is. A
 * {@code TRADEMARK_FINDING} was found by the trademark check; an {@code OCR_OBSERVATION} is what a machine read; a {@code VISUAL_SIMILARITY} says that part of
 * the picture looks like something, never that it is that; a {@code MODEL_HYPOTHESIS} is a model's explanation of findings. It holds no level: how much was
 * analysed says nothing about the risk.
 */
public final class DesignEvidenceView {

    /** Changes when a field changes its meaning or leaves; a new field does not change it. */
    public static final String SCHEMA = "design-evidence-1";

    private DesignEvidenceView() {
    }

    /**
     * {@code state} is COMPLETE, PARTIAL or UNAVAILABLE and says how much was analysed, {@code gaps} why not all. {@code current} is false for an older
     * revision, and for a check compared with another catalog or ruleset than today's: its findings are then those of that day. {@code hypotheses} is null
     * unless an explanation was asked for and the design did not change while it was made.
     */
    @Schema(name = "DesignEvidence")
    public record Evidence(String schema, String checkId, String designId, int revision, boolean newest, boolean current, String state, List<Gap> gaps,
                           Asset asset, @Schema(nullable = true) String typedText, Reading reading, @Schema(nullable = true) Comparison comparison,
                           List<TrademarkFinding> findings, Visual visual, @Schema(nullable = true) Hypotheses hypotheses, String caveat) {
    }

    /** Why something was not analysed, or is not to be taken as it stands: a stable code and a sentence in the person's language. */
    @Schema(name = "DesignEvidenceGap")
    public record Gap(String code, String message) {
    }

    /** The picture: its content digest and size. A changed picture is another check with another id. */
    @Schema(name = "DesignEvidenceAsset")
    public record Asset(String sha256, String mime, int width, int height, long bytes) {
    }

    /**
     * What was read on the picture: NOT_READ, DONE, EMPTY, INCOMPLETE or FAILED, with the stored engine or model identifier.
     * {@code humanReview} is UNCONFIRMED, CONFIRMED or CONFIRMED_NO_TEXT, for this revision only.
     */
    @Schema(name = "DesignEvidenceReading")
    public record Reading(String kind, String status, @Schema(nullable = true) String engine, List<ReadLine> lines, String humanReview) {
    }

    /** {@code unsure} when the reader had little confidence in every occurrence; {@code regions} in pixels of the picture, empty when none were kept. */
    @Schema(name = "DesignEvidenceLine")
    public record ReadLine(String text, boolean unsure, int times, List<Region> regions) {
    }

    @Schema(name = "DesignEvidenceRegion")
    public record Region(int left, int top, int right, int bottom) {
    }

    /** What the findings were found with, and when. */
    @Schema(name = "DesignEvidenceComparison")
    public record Comparison(@Schema(nullable = true) String catalogVersion, String rulesetVersion, String checkedAt) {
    }

    /** A finding as the check keeps it; {@code reference} is its place among them, which an explanation points at. */
    @Schema(name = "DesignEvidenceFinding")
    public record TrademarkFinding(String kind, int reference, String pack, String ruleId, String level, String source, String field,
                                   @Schema(nullable = true) String mark, @Schema(nullable = true) String serialNumber) {
    }

    /** What the picture looks like: DONE, NOT_LOOKED, FAILED, STALE or NOT_ENABLED. */
    @Schema(name = "DesignEvidenceVisual")
    public record Visual(String status, @Schema(nullable = true) String model, @Schema(nullable = true) String listVersion, List<Signal> signals) {
    }

    /** An OBJECT of the published list, or a LOGO of the operator's gallery, that a part of the picture is like; {@code answered} once a person said what it is. */
    @Schema(name = "DesignEvidenceSignal")
    public record Signal(String kind, String type, String code, String label, @Schema(nullable = true) String serialNumber, boolean answered) {
    }

    @Schema(name = "DesignEvidenceHypotheses")
    public record Hypotheses(String kind, ContextAdvisory advisory) {
    }
}
