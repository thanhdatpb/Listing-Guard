package com.thanhdatpb.listingguard.api.app.look;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import java.util.Map;

/** The view models of the listed objects seen in one picture (ADR-112), on "Kiểm thiết kế" and on the pictures of a listing. */
public final class PictureObjectsView {

    private PictureObjectsView() {
    }

    /**
     * One picture. {@code status} is DONE, FAILED or NOT_CHECKED; {@code level} is FIX, WATCH or OK, and never OK for a picture that was not looked at.
     * {@code note} says that in words. {@code logoNote} says whether the picture was compared with the gallery of logos (ADR-118); null while that search is
     * off. {@code pending} asks the screen to read the page again; {@code canLookAgain} offers a new try after a failure.
     */
    @Schema(name = "PictureObjects")
    public record PictureObjects(String status, String level, String levelLabel, String note, @Schema(nullable = true) String logoNote,
                                 boolean pending, boolean canLookAgain,
                                 List<SeenObject> objects) {

        PictureObjects with(List<SeenObject> others) {
            return new PictureObjects(status, level, levelLabel, note, logoNote, pending, canLookAgain, others);
        }
    }

    /**
     * An object the model reports. {@code headline} says only that it may be there. {@code answered} is true once every question has an answer; then
     * {@code answeredBy} and {@code answeredAt} say who and when. A logo of the gallery (ADR-118) also has {@code link}, its page of the USPTO. {@code number}
     * is that of its mark on a picture of a listing (ADR-123), null for one that has none; on "Kiểm thiết kế" the things to do have the numbers.
     */
    @Schema(name = "PictureObject")
    public record SeenObject(String code, String name, String headline, String level, String levelLabel, boolean canAnswer, boolean answered,
                             @Schema(nullable = true) String answeredBy, @Schema(nullable = true) String answeredAt, String fix,
                             List<ObjectQuestion> questions, @Schema(nullable = true) String link, @Schema(nullable = true) Integer number) {

        SeenObject numbered(int given) {
            return new SeenObject(code, name, headline, level, levelLabel, canAnswer, answered, answeredBy, answeredAt, fix, questions, link, given);
        }
    }

    /** A yes-or-no question about one object; {@code answer} is null until a person answered. */
    @Schema(name = "PictureObjectQuestion")
    public record ObjectQuestion(String code, String text, @Schema(nullable = true) Boolean answer) {
    }

    /** The answers a person sends about one object: every question of it, true for yes. */
    @Schema(name = "PictureObjectAnswers")
    public record ObjectAnswers(Map<String, Boolean> answers) {
    }
}
