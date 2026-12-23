package com.thanhdatpb.listingguard.api.app.takedown;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import java.util.UUID;

/** The view models of "Đã bị gỡ" (ADR-119): what a lead said of a listing or a design check, the form to say it, and a picture that is like one taken down. */
public final class TakedownView {

    private TakedownView() {
    }

    /**
     * What was said of a listing or a check, newest first. {@code canRecord} says the person may add to it and take back; the form then starts with
     * {@code marketplace} and {@code today} (yyyy-MM-dd), the latest date accepted.
     */
    @Schema(name = "Takedowns")
    public record Takedowns(boolean canRecord, String marketplace, String today, int noteMax, List<Choice> reasons, List<Entry> entries) {
    }

    @Schema(name = "TakedownReason")
    public record Choice(String code, String label) {
    }

    /**
     * One line: {@code facts} says the marketplace, the day and the reason in words, {@code compared} how many pictures are compared with. {@code recorded} says
     * when, and by whom to a person who may record; {@code undone} says the same of its taking back, null while it counts.
     */
    @Schema(name = "TakedownEntry")
    public record Entry(String id, String facts, @Schema(nullable = true) String note, String compared, String recorded, @Schema(nullable = true) String undone) {
    }

    /**
     * What comparing a picture with those that were taken down came to: {@code level} is FIX (the same picture) or WATCH (one like it, or a picture not compared
     * yet). {@code href} opens what was taken down, only for a person who may see it.
     */
    @Schema(name = "TakenDownMatch")
    public record Match(String level, String levelLabel, String message, @Schema(nullable = true) String href) {
    }

    /**
     * What a lead says: {@code date} is yyyy-MM-dd; {@code pictures} are those of the listing that were taken down, left out for its designs. A listing that keeps
     * pictures but no design is refused without them.
     */
    @Schema(name = "TakedownReport")
    public record Report(String reason, String date, @Schema(nullable = true) String marketplace, @Schema(nullable = true) String note,
                         @Schema(nullable = true) List<UUID> pictures) {
    }
}
