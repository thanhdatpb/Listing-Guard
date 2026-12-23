package com.thanhdatpb.listingguard.api.app.listings;

import com.thanhdatpb.listingguard.api.app.look.PictureMark;
import com.thanhdatpb.listingguard.api.app.look.PictureObjectsView.PictureObjects;
import com.thanhdatpb.listingguard.api.app.takedown.TakedownView;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

/**
 * The view model of the pictures of a listing (ADR-094, step 7e): the mockups and designs kept with it, and what the person may do with them. A picture is
 * served by the application, never from a public address; its name is never read or kept.
 */
public final class ListingImagesView {

    private ListingImagesView() {
    }

    /**
     * The pictures of {@code sku}. {@code canEdit} says the person may add and remove, {@code canAdd} that there is room for one more; {@code max} is the most
     * pictures a listing keeps and the two limits are the largest file and picture the server accepts. {@code takedowns} is null unless designs that were taken
     * down are kept (ADR-119).
     */
    @Schema(name = "ListingImages")
    public record Images(String id, String sku, boolean canEdit, boolean canAdd, int max, long maxMegabytes, long maxMegapixels, boolean aiDeclaration,
                         boolean pending, List<Image> items, @Schema(nullable = true) TakedownView.Takedowns takedowns) {
    }

    /**
     * A picture: its kind ({@code MOCKUP} or {@code DESIGN}) and the word for it, the type found in its bytes, its size in pixels and in kilobytes.
     * {@code objects} is null unless the objects of ADR-112 are looked for, {@code takenDown} unless the picture is like one that was taken down (ADR-119).
     * {@code elsewhere} says to a person who may record a takedown in how many other listings the same file is used; null when in none. {@code marks} are the
     * places on the picture of what was found in its text and of the objects seen in it (ADR-123), with the {@code number} each of those has below it.
     */
    @Schema(name = "ListingImage")
    public record Image(String id, String kind, String kindLabel, String mime, int width, int height, long kilobytes,
                        @Schema(nullable = true) Boolean containsAiPerson, @Schema(nullable = true) ImageAiFinding aiFinding,
                        @Schema(nullable = true) ImageText text, @Schema(nullable = true) PictureObjects objects,
                        @Schema(nullable = true) TakedownView.Match takenDown, @Schema(nullable = true) String elsewhere, List<PictureMark> marks) {
    }

    /**
     * What was read from the text on a picture (ADR-104). {@code status} is DONE, EMPTY, INCOMPLETE, FAILED, UNREAD or OFF (unread, and reading is not
     * turned on) and {@code statusLabel} says it. {@code checked} is false until the listing's audit has seen this reading: {@code findings} is empty then.
     * {@code unplaced} says that something found has no mark because the picture was read before places were kept, to a person who may have it read again.
     */
    @Schema(name = "ListingImageText")
    public record ImageText(String status, String statusLabel, boolean canReread, List<ReadLine> lines, boolean checked, List<ReadFinding> findings,
                            @Schema(nullable = true) String unplaced) {
    }

    /** A line of the text read; {@code unsure} when the reader had little confidence in it. */
    @Schema(name = "ListingImageLine")
    public record ReadLine(String text, boolean unsure) {
    }

    /** A mark found in the text of a picture; {@code number} is that of its place on the picture, null for one that has none. */
    @Schema(name = "ListingImageTextFinding")
    public record ReadFinding(String severity, String level, String message, String source, @Schema(nullable = true) String mark,
                              @Schema(nullable = true) Integer number) {
    }

    /** What the AI-person disclosure says about a picture: {@code level} is ERROR or WARNING, {@code reason} a stable code. */
    @Schema(name = "ListingImageAiFinding")
    public record ImageAiFinding(String reason, String level, String levelLabel, String message) {
    }

    /** What an upload or a removal did: {@code DONE} or {@code REJECTED}, and {@code notice} says it in words. */
    @Schema(name = "ListingImageAnswer")
    public record ImageAnswer(String outcome, String notice) {
    }
}
