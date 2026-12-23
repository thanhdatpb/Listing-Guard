package com.thanhdatpb.listingguard.api.app.designcheck;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.thanhdatpb.listingguard.api.app.look.PictureMark;
import com.thanhdatpb.listingguard.api.app.look.PictureObjectsView.PictureObjects;
import com.thanhdatpb.listingguard.api.app.takedown.TakedownView;
import com.thanhdatpb.listingguard.api.app.uspto.UsptoCheckView;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

/**
 * The view models of "Kiểm thiết kế" (ADR-111, ADR-123): the list of the checks the person sees with the form to send a design, and the page of one check with
 * its picture, the numbered marks on it and the things to do that have the same numbers. A picture is served by the application, never from a public address; the
 * name of an uploaded file is never read or kept.
 */
public final class DesignCheckView {

    private DesignCheckView() {
    }

    /**
     * The list. {@code projects} are the projects the person may send a design to and read the checks of ({@code everyone} when they see every check of it, not
     * only their own); {@code canUpload} is false when none of them is switched on. The limits are those of a listing's picture and of the printed text;
     * {@code batchMax} is how many designs the form takes in one go, each sent by a request of its own. {@code items} are the newest checks, at most
     * {@code newest}, and {@code filters} count them; {@code cut} is true when there can be older ones that are neither shown nor counted.
     */
    @Schema(name = "DesignCheckList")
    public record Checks(List<Project> projects, boolean canUpload, long maxMegabytes, long maxMegapixels, int nameMax, int textMax, int batchMax,
                         boolean readingOn, boolean pending, boolean objectsOn, int newest, boolean cut, List<Filter> filters, List<Row> items) {
    }

    /** One choice of the list: a step of {@link Row} (FIX, ANSWER, CHECKING, OK) or ALL, with how many of the checks shown it holds. */
    @Schema(name = "DesignCheckFilter")
    public record Filter(String code, String label, int count) {
    }

    @Schema(name = "DesignCheckProject")
    public record Project(String id, String name, boolean enabled, boolean everyone) {
    }

    /**
     * One check of the list. {@code step} is where it stands: FIX (something to fix), ANSWER (a question to answer or something to look at), CHECKING (the machine
     * is still at work) or OK; {@code level} is FIX, WATCH or OK and {@code levelLabel} its word. {@code why} says in one sentence why it stands there and
     * {@code next} the one next step. {@code project} is left out when the person has one project only, {@code uploader} when they see only their own checks.
     */
    @Schema(name = "DesignCheckRow")
    public record Row(String id, String name, @JsonInclude(JsonInclude.Include.NON_NULL) @Schema(nullable = true) String project, String step, String level,
                      String levelLabel, String why, String next, String createdAt,
                      @JsonInclude(JsonInclude.Include.NON_NULL) @Schema(nullable = true) String uploader) {
    }

    /**
     * The page of one check. {@code heading} counts the {@code tasks}, which come in the order to do them; {@code marks} are those that have a place on the
     * picture, with the number of their task. {@code notes} say what did not run in full, so that the check cannot be "Ổn"; {@code clear} is what no problem was
     * found in. {@code pending} asks the screen to read the page again while the picture is still waiting for the reading job or the look for objects.
     * {@code objects} is null unless the objects of ADR-112 are looked for; {@code level} is then the worse of the text and of the picture. {@code takedowns} and
     * {@code takenDown} are null unless designs that were taken down are kept (ADR-119); {@code takenDown} also when the picture is like none of them.
     */
    @Schema(name = "DesignCheckPage")
    public record Page(String id, String name, String projectId, String project, String marketplace, String level, String levelLabel, boolean complete,
                       String heading, List<Task> tasks, List<PictureMark> marks, List<String> notes, Clear clear, String readStatus, String readLabel,
                       boolean readFull, List<Line> lines, @Schema(nullable = true) String typedText,
                       int width, int height, long kilobytes, String createdAt, String checkedAt, @Schema(nullable = true) String uploader,
                       boolean pending, boolean canRecheck, boolean canReadAgain, boolean canAttach,
                       @Schema(nullable = true) PictureObjects objects, @Schema(nullable = true) TakedownView.Takedowns takedowns,
                       @Schema(nullable = true) TakedownView.Match takenDown) {
    }

    /** A line of the text read; {@code unsure} when the reader had little confidence in it. */
    @Schema(name = "DesignCheckLine")
    public record Line(String text, boolean unsure) {
    }

    /**
     * One thing to do. {@code kind} is WORDS (a mark in the text, {@code title}), OBJECT (something seen in the picture; {@code object} is its code among the
     * {@code objects} of the page) or LIKE (the whole picture is like one that was taken down, see {@code takenDown}). {@code question} is true for an object that
     * waits for a person's answers. {@code where} says in which texts a mark stands, null for the other kinds.
     */
    @Schema(name = "DesignCheckTask")
    public record Task(int number, String kind, String level, String levelLabel, String title, boolean question, @Schema(nullable = true) String where,
                       List<Reason> reasons, @Schema(nullable = true) String object) {
    }

    /**
     * Why something is to do, by one source: what it says, who says it ({@code source}: the catalog, the watchlist, a list, a rule), how old that is
     * ({@code date}), what to do instead and the page of the USPTO. {@code uspto} is what is known at the USPTO of the filing it names (ADR-113); it is left out of
     * any other reason, and while people may not check it again.
     */
    @Schema(name = "DesignCheckReason")
    public record Reason(String message, String source, @Schema(nullable = true) String date, @Schema(nullable = true) String suggestion,
                         @Schema(nullable = true) String link,
                         @JsonInclude(JsonInclude.Include.NON_NULL) @Schema(nullable = true) UsptoCheckView.Check uspto) {
    }

    /** What no problem was found in: a line that counts it, what the rules only note, and the codes of the objects whose answers came to nothing. */
    @Schema(name = "DesignCheckClear")
    public record Clear(String label, List<Reason> notes, List<String> objects) {
    }

    /** The listings a design can be attached to: of its project, with this SKU, that the person may edit. */
    @Schema(name = "DesignCheckCandidates")
    public record Candidates(List<Candidate> items) {
    }

    @Schema(name = "DesignCheckCandidate")
    public record Candidate(String listingId, String sku, String account, String marketplace) {
    }

    /** What a send, a new check, a reading or an attachment did: {@code DONE} or {@code REJECTED}, said in {@code notice}; {@code id} is the check made or kept. */
    @Schema(name = "DesignCheckAnswer")
    public record Answer(String outcome, String notice, @Schema(nullable = true) String id, @Schema(nullable = true) String listingId) {
    }
}
