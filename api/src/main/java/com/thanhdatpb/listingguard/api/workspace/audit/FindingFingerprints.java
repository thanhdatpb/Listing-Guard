package com.thanhdatpb.listingguard.api.workspace.audit;

import com.fasterxml.jackson.databind.JsonNode;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditModels.StoredFinding;
import com.thanhdatpb.listingguard.api.workspace.requirements.TemplateFinding;
import java.text.Normalizer;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * What the findings of one listing are about, by content (ADR-127): the pack and the rule, the field or the picture, and the words or the mark. The same finding has
 * the same fingerprint in every version of the check and at every place of its list, so what a person wrote about it is found again after a new catalog, a new
 * ruleset or a change elsewhere in the listing. Other words, another mark, another field or another picture have another one. The level is no part of it: whoever
 * compares two findings asks for it beside the fingerprint.
 *
 * <p>A fingerprint is a hash that begins with the listing, so it names no text and is the same for no other listing, of this client or of another.
 */
public final class FindingFingerprints {

    /** The pack of a verdict on something drawn on a picture (ADR-112): no finding of an audit, so it has no place in {@code workspace_listing_finding}. */
    public static final String OBJECTS_PACK = "design-objects";

    private static final String VERSION = "finding1";
    private static final Pattern INDEX = Pattern.compile("\\[\\d+]");
    private static final Pattern BLANKS = Pattern.compile("[\\s\\p{Z}]+");
    private static final Pattern INVISIBLE = Pattern.compile("\\p{Cf}+");

    private final UUID listingId;
    private final JsonNode fields;
    private final Map<String, String> data;
    private final Map<String, String> texts;

    /** @param designText the text the seller says is printed on the product, null for none */
    FindingFingerprints(UUID listingId, JsonNode fields, Map<String, String> data, String designText) {
        this.listingId = listingId;
        this.fields = fields;
        this.data = data == null ? Map.of() : data;
        this.texts = FieldTexts.of(fields);
        if (designText != null) {
            texts.put(ListingAuditor.DESIGN_TEXT_FIELD, designText);
        }
    }

    /** The findings of the check of {@code listing} as it is; the caller has seen that the check is of these very texts. */
    public static FindingFingerprints of(Listing listing) {
        return new FindingFingerprints(listing.id(), listing.fields(), listing.data(), listing.designText());
    }

    /** The words a finding stands on, as the listing has them; empty for one without a position. */
    public Optional<String> words(StoredFinding finding) {
        String text = finding.field() == null ? null : texts.get(finding.field());
        return !finding.hasSpan() || text == null || finding.spanStart() < 0 || finding.spanEnd() > text.length() || finding.spanStart() >= finding.spanEnd()
                ? Optional.empty() : Optional.of(text.substring(finding.spanStart(), finding.spanEnd())).filter(words -> !words.isBlank());
    }

    /**
     * The fingerprint of a finding; empty for one that cannot be told from another like it: a picture like a design that was taken down or one of two columns with the
     * same name, of a check that did not keep which it is, and a value outside the list of a column that is not there.
     */
    public Optional<String> of(StoredFinding finding) {
        if (ListingAuditor.TAKEDOWN_PACK.equals(finding.pack()) && (finding.about() == null || finding.assetId() == null)) {
            return Optional.empty();
        }
        String mark = finding.mark() == null ? "" : finding.mark();
        if (finding.assetId() != null) {
            // the text read from a picture is that of its bytes, which never change: the picture and the mark say it all
            return Optional.of(hash(finding.pack(), finding.ruleId(), "picture " + finding.assetId(), mark, Objects.toString(finding.about(), "")));
        }
        if (TemplateFinding.PACK.equals(finding.pack())) {
            String column = finding.about() != null ? finding.about() : TemplateFinding.decode(finding.message()).map(TemplateFinding::column).orElse(finding.field());
            String value = Objects.toString(data.get(column), "");
            boolean unclear = finding.about() == null && data.containsKey(column + "~2") || TemplateFinding.INVALID_VALUE.equals(finding.ruleId()) && value.isBlank();
            return unclear ? Optional.empty() : Optional.of(hash(finding.pack(), finding.ruleId(), "column " + column, mark, value));
        }
        String field = Objects.toString(finding.field(), "");
        // a finding of a field without a position is about all of the field, but a mark says itself what it is about
        String words = words(finding).orElseGet(() -> mark.isEmpty() ? whole(field) : "");
        return Optional.of(hash(finding.pack(), finding.ruleId(), "field " + INDEX.matcher(field).replaceAll("[]"), mark, words));
    }

    /** The fingerprint of something drawn on a picture of a listing, by the code of the object. */
    public static String ofObject(UUID listingId, UUID pictureId, String object) {
        return hash(listingId, OBJECTS_PACK, object, "picture " + pictureId, "", "");
    }

    /** The value of a field that is no text, a price for example, is what a finding of it is about too. */
    private String whole(String field) {
        String text = texts.get(field);
        JsonNode value = text != null || fields == null ? null : fields.get(field);
        return text != null ? text : value == null || value.isNull() ? "" : value.isValueNode() ? value.asText() : value.toString();
    }

    private String hash(String pack, String rule, String place, String mark, String words) {
        return hash(listingId, pack, rule, place, mark, words);
    }

    private static String hash(UUID listingId, String pack, String rule, String place, String mark, String words) {
        return AuditHasher.analysis(List.of(VERSION, listingId.toString(), pack, rule, place, normalized(mark), normalized(words)));
    }

    /** Words as a reader takes them: case, the width of a letter, invisible signs and the number of blanks make no other word; an accent does. */
    public static String normalized(String words) {
        String visible = INVISIBLE.matcher(Normalizer.normalize(words, Normalizer.Form.NFKC)).replaceAll("");
        return BLANKS.matcher(visible.toLowerCase(Locale.ROOT)).replaceAll(" ").strip();
    }
}
