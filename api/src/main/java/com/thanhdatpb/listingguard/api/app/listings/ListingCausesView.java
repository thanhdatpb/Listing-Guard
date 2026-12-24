package com.thanhdatpb.listingguard.api.app.listings;

import com.thanhdatpb.listingguard.api.app.Coded;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

/**
 * The view models of "what is left to do" of a listing or a set (ADR-125), {@code GET /app-api/listings/{id}/causes}: one card for each cause, with every place it
 * stands in, and what the person can do about it. The words, the order and what may be done are decided here.
 */
public final class ListingCausesView {

    private ListingCausesView() {
    }

    /**
     * @param title      how many things are left, or that nothing was found or that the check is not complete: never that a listing is fine
     * @param left       how many of the causes still ask for something
     * @param notes      what was not checked, and always that a machine can miss something
     * @param canRecheck whether the person can ask for the check of what was not checked
     * @param pending    whether a check still runs: the screen asks again
     * @param verdicts   the two things a person can say of a finding they keep, with a reason
     * @param rows       the ids of the rows, in the order of the page: the causes and places name a row by its place in this list
     * @param causes     the worst first, those that ask for nothing more last
     * @param more       that there are more causes than these, null when there are not
     */
    @Schema(name = "ListingCauses")
    public record Causes(String title, int left, List<String> notes, boolean canRecheck, boolean pending, List<Coded> verdicts, List<String> rows, List<Cause> causes,
                         @Schema(nullable = true) String more) {
    }

    /**
     * One cause. {@code id} is what the browser names it by when it asks for a change; the server works the cause out again then. {@code level} is FIX or WATCH.
     *
     * @param where      how many places in how many rows
     * @param state      what was done about it already (a reason was given, a designer was asked), null for nothing
     * @param rows       the rows it stands in
     * @param places     the first places; {@code morePlaces} says how many more there are
     * @param actions    what the person can do, the first is the one to offer
     * @param kept       the reasons people gave for leaving it as it is, the latest first
     * @param done       whether it asks for nothing more
     */
    @Schema(name = "ListingCause")
    public record Cause(String id, String level, String levelLabel, String title, String where, @Schema(nullable = true) String state, List<CauseReason> reasons,
                        List<Integer> rows, List<CausePlace> places, @Schema(nullable = true) String morePlaces, List<CauseAction> actions, List<CauseKept> kept,
                        boolean done) {
    }

    /** Why it was found: the words, where they come from, and the day of the data. {@code link} is the page of the register. */
    @Schema(name = "ListingCauseReason")
    public record CauseReason(String message, String source, @Schema(nullable = true) String date, @Schema(nullable = true) String suggestion,
                              @Schema(nullable = true) String link) {
    }

    /**
     * One place: a cell ({@code column}, with the characters of it when they are known), a picture ({@code picture}), or a whole row when there is neither.
     * {@code text} is what stands there when the card does not say it.
     */
    @Schema(name = "ListingCausePlace")
    public record CausePlace(int row, String label, @Schema(nullable = true) String column, @Schema(nullable = true) Integer start, @Schema(nullable = true) Integer end,
                             @Schema(nullable = true) String picture, @Schema(nullable = true) String text) {
    }

    /**
     * What can be done: {@code REPLACE} (a phrase in every text), {@code FILL} (a missing column in every row), {@code GOTO} (the first place), {@code PICTURE} (the
     * page of the pictures), {@code KEEP} (leave it, with a reason), {@code ASK} (give the design back to its designer) or {@code DESIGN} (open the design).
     *
     * @param value  what the form of the action begins with
     * @param max    the most characters of what the person writes, null for an action without a text
     * @param design the design it is about, for {@code ASK} and {@code DESIGN}
     */
    @Schema(name = "ListingCauseAction")
    public record CauseAction(String code, String label, @Schema(nullable = true) String hint, @Schema(nullable = true) String value, @Schema(nullable = true) Integer max,
                              @Schema(nullable = true) String design) {
    }

    /** A reason somebody gave for leaving a finding as it is. {@code line} says who, when and whether they called the finding right. */
    @Schema(name = "ListingCauseKept")
    public record CauseKept(String text, String line) {
    }

    /** Leaves a cause as it is: {@code verdict} is one of {@link Causes#verdicts}, {@code note} the reason. */
    @Schema(name = "ListingCauseKeep")
    public record CauseKeep(String cause, String verdict, String note) {
    }
}
