package com.thanhdatpb.listingguard.api.app.listings;

import com.thanhdatpb.listingguard.api.app.Coded;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import java.util.Map;

/**
 * The view models of making listings (ADR-094, step 7f): a new listing typed into the columns of the newest template of an account, and the clone of listings
 * into the same or another account of the marketplace. The words, the problems of each listing and what may be written are decided on the server; the screens
 * only draw them. Every text in them is the person's own.
 */
public final class ListingCreateView {

    private ListingCreateView() {
    }

    /**
     * The form of a new listing. Without an account chosen {@code accounts} are the accounts the person may create in and nothing else is set; with one,
     * {@code fields} are the standard columns of its template and {@code extra} the columns that are the account's own. {@code problem} says why the form cannot be
     * used (the account is off, it has no template); {@code skuPattern} says the project makes the SKU when it is left empty. {@code design} is the design the
     * listing is made of (ADR-124), null for a listing made without one: only the accounts of its project are there then, and an only one is chosen by itself.
     */
    @Schema(name = "ListingNew")
    public record NewForm(List<Coded> accounts, Coded account, String marketplace, List<NewField> fields, List<NewField> extra, boolean skuPattern, String problem,
                          @Schema(nullable = true) NewDesign design) {
    }

    /** The design a new listing is made of: the check its picture is read from, and its name. */
    @Schema(name = "ListingNewDesign")
    public record NewDesign(String id, String name) {
    }

    /** A column of the form: the key the value is sent by, its header, the standard field it is (empty for none) and whether it is a long text. */
    @Schema(name = "ListingNewField")
    public record NewField(String key, String header, String target, boolean multiline) {
    }

    /** What is typed: the account and the value of each column by its key; {@code design} is the design the listing is made of, left out for none. */
    @Schema(name = "ListingNewBody")
    public record NewBody(String account, Map<String, String> values, @Schema(nullable = true) String design) {
    }

    /** What a creation or a clone did: {@code DONE} or {@code REJECTED}; {@code open} is the listing to open, null when the person goes back to the list. */
    @Schema(name = "ListingMade")
    public record Made(String outcome, String notice, String open, String account, int count) {
    }

    /**
     * What to clone and how. {@code skuMode} is {@code project} (the SKU patterns of the project), {@code pattern} (from the old SKU: prefix, replace, suffix,
     * number) or {@code manual} (one typed SKU for each listing, by its id in {@code manual}). {@code map} gives the column of the target for a column of the
     * original that has no partner, by the key of the original.
     */
    @Schema(name = "ListingCloneBody")
    public record CloneBody(List<String> ids, String target, boolean family, boolean custom, String skuMode, String prefix, String suffix, String find,
                            String replace, String numberFrom, String numberWidth, Map<String, String> manual, Map<String, String> map) {
    }

    /**
     * What a clone would write; nothing is written. {@code canWrite} is false while there is a problem. {@code projectSku} says the SKU patterns of the project can
     * make the SKUs, {@code amazon} that the Custom rows can be copied ({@code customizations} of them).
     */
    @Schema(name = "ListingClonePreview")
    public record ClonePreview(String source, Coded target, List<Coded> targets, boolean sameAccount, boolean amazon, boolean projectSku, String skuMode,
                               boolean canWrite, int max, int pairs, int customizations, List<CloneItem> items, List<CloneUnmapped> unmapped, List<Coded> free,
                               List<String> notices, List<String> problems) {
    }

    /** One listing of the clone: its SKU now and as a clone, the problems that stop it, and the parent it will stand under. */
    @Schema(name = "ListingCloneItem")
    public record CloneItem(String id, String sku, String newSku, String title, String role, List<String> problems, String parent) {
    }

    /** A column of the original with values and no partner in the target; {@code chosen} is the column of the target the person gave it, empty to leave it out. */
    @Schema(name = "ListingCloneUnmapped")
    public record CloneUnmapped(String key, String header, String target, int filled, String chosen) {
    }
}
