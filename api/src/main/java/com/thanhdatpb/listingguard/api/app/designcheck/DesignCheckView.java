package com.thanhdatpb.listingguard.api.app.designcheck;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.thanhdatpb.listingguard.api.app.look.PictureObjectsView.PictureObjects;
import com.thanhdatpb.listingguard.api.app.takedown.TakedownView;
import com.thanhdatpb.listingguard.api.app.uspto.UsptoCheckView;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

/**
 * The view models of "Kiểm thiết kế" (ADR-111): the list of the checks the person sees with the form to send a design, and the page of one check with its
 * picture, the text read from it and what the trademark path found, by the three levels of the app. A picture is served by the application, never from a public
 * address; the name of an uploaded file is never read or kept.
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

    /** One choice of the list: ALL, a level (FIX, WATCH, OK) or UNFINISHED, which is any level, with how many of the checks shown it holds. */
    @Schema(name = "DesignCheckFilter")
    public record Filter(String code, String label, int count) {
    }

    @Schema(name = "DesignCheckProject")
    public record Project(String id, String name, boolean enabled, boolean everyone) {
    }

    /**
     * One check of the list. {@code level} is FIX, WATCH or OK and {@code levelLabel} its word; {@code readFull} is false while the text on the picture is not
     * read in full; {@code unfinished} is true while any part of the check did not run in full (the text on the picture, the trademark part, what is drawn, the
     * designs that were taken down). {@code uploader} is shown to whoever sees every check of the project, null otherwise.
     */
    @Schema(name = "DesignCheckRow")
    public record Row(String id, String name, String project, String marketplace, String level, String levelLabel, boolean unfinished,
                      boolean readFull, String readLabel, String createdAt, @Schema(nullable = true) String uploader) {
    }

    /**
     * The page of one check. {@code notes} say why it cannot be "Ổn" when it is not complete (the picture is not read in full, the trademark part did not run in
     * full); {@code groups} are the findings in the three levels, worst first, each group present even when empty. {@code pending} asks the screen to read the
     * page again while the picture is still waiting for the reading job or the look for objects. {@code objects} is null unless the objects of ADR-112 are
     * looked for; {@code level} is then the worse of the text and of the picture. {@code takedowns} and {@code takenDown} are null unless designs that were taken
     * down are kept (ADR-119); {@code takenDown} also when the picture is like none of them.
     */
    @Schema(name = "DesignCheckPage")
    public record Page(String id, String name, String projectId, String project, String marketplace, String level, String levelLabel, boolean complete,
                       List<String> notes, String readStatus, String readLabel, boolean readFull, List<Line> lines, @Schema(nullable = true) String typedText,
                       List<Group> groups, int width, int height, long kilobytes, String createdAt, String checkedAt, @Schema(nullable = true) String uploader,
                       boolean pending, boolean canRecheck, boolean canReadAgain, boolean canAttach,
                       @Schema(nullable = true) PictureObjects objects, @Schema(nullable = true) TakedownView.Takedowns takedowns,
                       @Schema(nullable = true) TakedownView.Match takenDown) {
    }

    /** A line of the text read; {@code unsure} when the reader had little confidence in it. */
    @Schema(name = "DesignCheckLine")
    public record Line(String text, boolean unsure) {
    }

    /** The findings of one level: FIX ("Cần sửa ngay"), WATCH ("Nên xem") or OK ("Ổn"; what the rules only note). */
    @Schema(name = "DesignCheckGroup")
    public record Group(String level, String label, List<Finding> findings) {
    }

    /**
     * One finding: its level word, what it says, where it was found ({@code where}: the typed text or the text on the picture), who said it ({@code source}: the
     * catalog, the watchlist, a rule), the mark and the suggestion if any. {@code uspto} is what is known at the USPTO of the filing it names (ADR-113); it is
     * left out of any other finding, and while people may not check it again.
     */
    @Schema(name = "DesignCheckFinding")
    public record Finding(String levelLabel, String message, String where, String source, @Schema(nullable = true) String mark,
                          @Schema(nullable = true) String suggestion,
                          @JsonInclude(JsonInclude.Include.NON_NULL) @Schema(nullable = true) UsptoCheckView.Check uspto) {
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
