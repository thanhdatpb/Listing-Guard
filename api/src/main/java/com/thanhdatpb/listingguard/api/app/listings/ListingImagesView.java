package com.thanhdatpb.listingguard.api.app.listings;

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
     * pictures a listing keeps and the two limits are the largest file and picture the server accepts.
     */
    @Schema(name = "ListingImages")
    public record Images(String id, String sku, boolean canEdit, boolean canAdd, int max, long maxMegabytes, long maxMegapixels, boolean aiDeclaration,
                         List<Image> items) {
    }

    /** A picture: its kind ({@code MOCKUP} or {@code DESIGN}) and the word for it, the type found in its bytes, its size in pixels and in kilobytes. */
    @Schema(name = "ListingImage")
    public record Image(String id, String kind, String kindLabel, String mime, int width, int height, long kilobytes,
                        @Schema(nullable = true) Boolean containsAiPerson, @Schema(nullable = true) ImageAiFinding aiFinding) {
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
