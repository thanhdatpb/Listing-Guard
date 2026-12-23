package com.thanhdatpb.listingguard.api.app.listings;

import com.thanhdatpb.listingguard.api.app.Coded;
import com.thanhdatpb.listingguard.api.app.listings.ListingPageView.Risk;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

/**
 * The view model of the tab "Xem trước" of a listing (ADR-121): one saved listing as the product page of its marketplace draws it, the pictures of its
 * gallery, and what the checks say of it. Every value is one the listing holds; what it does not hold is null or empty and named in {@code missing}, and
 * nothing is filled in for it. Never read by another product: internal like the rest of {@code /app-api}.
 *
 * @param id           the listing or set of the address
 * @param marketplace  {@code AMAZON} or {@code ETSY}: the selling account decides
 * @param layout       the layout an Amazon page starts with, null for Etsy
 * @param layouts      the layouts a person may choose, empty for Etsy
 * @param row          the listing drawn, one of {@code rows}
 * @param rows         the parent and the children of a set, or the listing that stands alone
 * @param pictures     the mockups in the order the seller gave them, never a design; those of the parent for a child without any of its own
 * @param pictureNote  why there is no picture, or that they are the pictures of the parent; null when they are the listing's own
 * @param buttonNote   why nobody can tell which button the page has; null when the listing tells, and for Etsy
 */
@Schema(name = "ListingPreview")
public record ListingPreviewView(String id, String marketplace, @Schema(nullable = true) String layout, List<Coded> layouts, String row, List<RowChoice> rows,
                                 Product product, List<Picture> pictures, @Schema(nullable = true) String pictureNote,
                                 @Schema(nullable = true) String buttonNote, List<VariantGroup> variants,
                                 Check check, List<Issue> issues, List<Mark> marks, List<MissingField> missing, Labels labels) {

    /** A listing that can be drawn: its SKU, and what tells it from the other children when its columns say so. */
    @Schema(name = "ListingPreviewRow")
    public record RowChoice(String id, String sku, boolean parent, String name) {
    }

    /**
     * What the listing says, as the seller wrote it. {@code seller} is the name of the selling account. {@code place} is the category path the listing has (the
     * product type of an Amazon listing, the category of an Etsy one). {@code price} is the text of the file: no currency is kept with it.
     * {@code customized} says whether the listing has an Amazon Custom row, and is null when nothing says so.
     */
    @Schema(name = "ListingPreviewProduct")
    public record Product(String seller, @Schema(nullable = true) String marketplaceId, @Schema(nullable = true) String title,
                          @Schema(nullable = true) String brand, @Schema(nullable = true) String price, @Schema(nullable = true) String quantity,
                          List<String> bullets, @Schema(nullable = true) String description, List<String> tags, List<String> materials,
                          @Schema(nullable = true) String whoMade, @Schema(nullable = true) String whenMade, List<String> place,
                          @Schema(nullable = true) String productType, @Schema(nullable = true) String searchTerms,
                          @Schema(nullable = true) String itemHighlights, @Schema(nullable = true) String personalization,
                          @Schema(nullable = true) Boolean customized, List<Attribute> attributes) {
    }

    /** An attribute column of the row: its name as words and its value. */
    @Schema(name = "ListingPreviewAttribute")
    public record Attribute(String name, String value) {
    }

    /** A picture of the gallery; {@code url} is an address of the application. */
    @Schema(name = "ListingPreviewPicture")
    public record Picture(String id, String url, int width, int height) {
    }

    /**
     * One thing the children differ by. {@code code} is COLOR, SIZE, STYLE, OTHER (then {@code name} is the column's) or SKU, the children whose columns do not
     * tell them apart.
     */
    @Schema(name = "ListingPreviewVariantGroup")
    public record VariantGroup(String code, String name, List<Variant> items) {
    }

    @Schema(name = "ListingPreviewVariant")
    public record Variant(String name, boolean selected) {
    }

    /**
     * What the last check says. {@code state} is CURRENT, PARTIAL (not everything was checked), STALE (the listing changed after it), NONE or OFF;
     * {@code level} is one of the three levels, and null when the check does not allow one to be named; {@code line} says the state in a sentence, and
     * {@code sharedLine} that the pictures of the parent, which this child is drawn with, were not checked in full.
     */
    @Schema(name = "ListingPreviewCheck")
    public record Check(String state, @Schema(nullable = true) Risk level, String line, @Schema(nullable = true) String sharedLine) {
    }

    /**
     * A finding. {@code zone} is TEXT or IMAGE, {@code level} FIX or WATCH; {@code field} is the name of the field, with the number the pictures tab gives a
     * picture when it is about one; {@code marked} says that the text it is about is marked on the page, and
     * {@code tab} is where it is put right: CONTENT or IMAGES of the listing {@code row}, which is the parent for a picture of the parent.
     */
    @Schema(name = "ListingPreviewIssue")
    public record Issue(int number, String zone, String level, String levelLabel, String field, String message, @Schema(nullable = true) String suggestion,
                        boolean marked, String tab, String row) {
    }

    /**
     * The place of an issue in a text of the product: {@code field} is title, bullets, description or tags, {@code index} the bullet or tag, and
     * {@code start} and {@code end} count UTF-16 units, the end not included.
     */
    @Schema(name = "ListingPreviewMark")
    public record Mark(int issue, String field, int index, int start, int end, String level) {
    }

    /** A field the page of the marketplace shows and the listing does not have. */
    @Schema(name = "ListingPreviewMissing")
    public record MissingField(String field, String label) {
    }

    /** The words of Listing Guard inside the frame, which has no way to ask for them; the rest of its text is the marketplace's own. */
    @Schema(name = "ListingPreviewLabels")
    public record Labels(String missing, String noPicture, String noVideo, String noAplus, String picture, String morePictures, String zoom, String tapZoom,
                         String hiddenFields, String searchTerms, String itemHighlights, String productType, String category, String quantity, String details) {
    }
}
