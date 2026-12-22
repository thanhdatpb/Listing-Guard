package com.thanhdatpb.listingguard.trademark.rules;

import com.thanhdatpb.listingguard.trademark.AdjustmentReason;
import com.thanhdatpb.listingguard.trademark.ListingClasses;
import com.thanhdatpb.listingguard.trademark.config.NoiseReduction;
import com.thanhdatpb.listingguard.trademark.config.PrintedText;
import com.thanhdatpb.listingguard.trademark.MatchType;
import com.thanhdatpb.listingguard.trademark.RiskAdjustment;
import com.thanhdatpb.listingguard.trademark.RiskLevel;
import com.thanhdatpb.listingguard.trademark.catalog.CatalogMark;
import com.thanhdatpb.listingguard.trademark.config.Templates;
import com.thanhdatpb.listingguard.trademark.config.TrademarkRuleset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Lowers the level of a catalog finding when the ruleset says the match is less likely to matter (ADR-009, "Product
 * classes and generic words"). Two independent reasons, both read from the ruleset:
 *
 * <ul>
 *   <li>{@code outside_product_classes}: the request named a product type, the mark has Nice classes and none of them
 *       is one of the product type's. The level drops by {@code out_of_class_downgrade_levels}, never below LOW. A mark
 *       with no Nice class is not lowered.
 *   <li>{@code common_word}: the mark is one of {@code generic_words} and the match has no context. Context is an
 *       exact or phrase match in one of {@code context_fields} (the word is presented as the product's own brand).
 *       Anything else (another field, or a fuzzy match) is capped at {@code max_risk_without_context}.
 *   <li>{@code product_type_word} (FP-1, ADR-088): the mark is a common word that names the listing's own product
 *       type — its Nice classes share one with the listing's — so the word describes the goods instead of standing as
 *       a brand. A HIGH exact match of one word drops to MEDIUM. Only a ruleset that declares the note has the rule.
 *   <li>{@code common_word} in text printed on the product (ADR-114): one ordinary English word that equals a mark drops from
 *       HIGH to MEDIUM. Only a ruleset with the section {@code printed_text} has the rule.
 * </ul>
 *
 * <p>Each reason is computed from the level the rule assigned, never from the other reason's result, so the order of the
 * checks changes nothing, and each adjustment states the original level. The finding takes the lowest level.
 */
final class RiskAdjustments {

    /** The level a finding ends with and the reasons it is lower than its rule's level (empty when it is not). */
    record Outcome(RiskLevel risk, List<RiskAdjustment> adjustments) {
    }

    private RiskAdjustments() {
    }

    static Outcome of(ScanContext context, CatalogMark mark, MatchType type, String fieldName, RiskLevel base) {
        TrademarkRuleset ruleset = context.ruleset();
        List<RiskAdjustment> adjustments = new ArrayList<>();
        RiskLevel risk = base;

        Set<Integer> productClasses = context.productClasses();
        NoiseReduction noise = ruleset.noise();
        // ADR-082: in the fields the section exempts (brand, shop_name) neither classes nor a common word lower anything
        boolean exempt = noise.declared() && noise.exempts(fieldName);
        boolean outside = productClasses != null && !mark.niceClasses().isEmpty()
                && mark.niceClasses().stream().noneMatch(productClasses::contains);
        if (outside && !exempt) {
            TrademarkRuleset.ProductClasses settings = ruleset.productClasses();
            RiskLevel to = RiskLevel.values()[Math.max(0, base.ordinal() - settings.downgradeLevels())];
            if (to != base) {
                ListingClasses listing = context.listingClasses();
                String note = listing == null
                        ? Templates.fill(settings.note(), Map.of("mark", mark.display(),
                                "mark_classes", numbers(mark.niceClasses()),
                                "product_type", context.productType(),
                                "product_classes", numbers(productClasses.stream().sorted().toList()),
                                "from", base.name(), "to", to.name()))
                        : listingNote(noise, noise.classNote(), mark, listing, productClasses, base, to);
                adjustments.add(new RiskAdjustment(AdjustmentReason.OUTSIDE_PRODUCT_CLASSES, base, to, note));
                risk = lowest(risk, to);
            }
        }

        // ADR-082 §1.2, all of: an exact match of one word; a common word that is not protected; the listing's classes
        // known, the mark's known and none shared; not in the brand or shop name; not on the watchlist
        if (outside && !exempt && type == MatchType.EXACT && mark.tokenCount() == 1 && noise.isCommon(mark.normalized())
                && !context.inBrand(mark.normalized()) && !context.watched(mark.normalized()) && base != RiskLevel.LOW) {
            adjustments.add(new RiskAdjustment(AdjustmentReason.COMMON_WORD, base, RiskLevel.LOW,
                    listingNote(noise, noise.wordNote(), mark, context.listingClasses(), productClasses, base, RiskLevel.LOW)));
            risk = RiskLevel.LOW;
        }

        // FP-1 (ADR-088), the complement of the rule above: a common word that names the listing's own product type.
        // All of: an exact match of one word; a common word that is not protected; the listing's classes known, the
        // mark's known and at least one shared; not in the brand or shop name; not on the watchlist. A HIGH finding
        // drops to MEDIUM ("Nên xem"). A ruleset that does not declare the note (2026-12b) never fires this rule, so
        // its behaviour is unchanged; a multi-word label match is never lowered by it.
        if (!noise.productTypeWordNote().isBlank() && !exempt && type == MatchType.EXACT && mark.tokenCount() == 1
                && productClasses != null && !mark.niceClasses().isEmpty()
                && mark.niceClasses().stream().anyMatch(productClasses::contains)
                && noise.isCommon(mark.normalized()) && !context.inBrand(mark.normalized())
                && !context.watched(mark.normalized()) && base == RiskLevel.HIGH) {
            adjustments.add(new RiskAdjustment(AdjustmentReason.PRODUCT_TYPE_WORD, base, RiskLevel.MEDIUM,
                    listingNote(noise, noise.productTypeWordNote(), mark, context.listingClasses(), productClasses, base,
                            RiskLevel.MEDIUM)));
            risk = lowest(risk, RiskLevel.MEDIUM);
        }

        // ADR-114: a word printed on a product. All of: an exact match of one word; an ordinary English word that neither list protects;
        // not on the watchlist. "Cần sửa ngay" becomes "Nên xem", never less: a printed text names no product class that could lower it more
        PrintedText printed = ruleset.printed();
        if (context.printed() && printed.declared() && type == MatchType.EXACT && mark.tokenCount() == 1 && base == RiskLevel.HIGH
                && printed.isOrdinary(mark.normalized()) && !noise.protectedWords().contains(mark.normalized())
                && !context.watched(mark.normalized())) {
            adjustments.add(new RiskAdjustment(AdjustmentReason.COMMON_WORD, base, RiskLevel.MEDIUM,
                    Templates.fill(printed.note(), Map.of("mark", mark.display()))));
            risk = lowest(risk, RiskLevel.MEDIUM);
        }

        TrademarkRuleset.GenericWords generic = ruleset.genericWords();
        if (generic.words().contains(mark.normalized()) && !hasContext(generic, type, fieldName)) {
            RiskLevel to = lowest(base, generic.maxRiskWithoutContext());
            if (to != base) {
                adjustments.add(new RiskAdjustment(AdjustmentReason.COMMON_WORD, base, to,
                        Templates.fill(generic.note(), Map.of("mark", mark.display(),
                                "context_fields", String.join(", ", generic.contextFields()),
                                "from", base.name(), "to", to.name()))));
                risk = lowest(risk, to);
            }
        }
        return new Outcome(risk, adjustments);
    }

    /** @param listing null when the classes are those of a request's product type */
    private static String listingNote(NoiseReduction noise, String template, CatalogMark mark, ListingClasses listing,
                                      Set<Integer> classes, RiskLevel from, RiskLevel to) {
        boolean byDefault = listing != null && listing.source() == ListingClasses.Source.PROJECT_DEFAULT;
        return Templates.fill(template, Map.of("mark", mark.display(),
                "mark_classes", numbers(mark.niceClasses()),
                "product_classes", numbers(classes.stream().sorted().toList()),
                "class_source", byDefault ? noise.fromProjectDefault() : noise.fromProductType(),
                "from", from.name(), "to", to.name()));
    }

    /** An exact or phrase match in a field the ruleset lists: the word stands as the product's own brand. */
    private static boolean hasContext(TrademarkRuleset.GenericWords generic, MatchType type, String fieldName) {
        if (type != MatchType.EXACT && type != MatchType.PHRASE) {
            return false;
        }
        int bracket = fieldName.indexOf('[');
        return generic.contextFields().contains(bracket < 0 ? fieldName : fieldName.substring(0, bracket));
    }

    private static RiskLevel lowest(RiskLevel a, RiskLevel b) {
        return a.ordinal() <= b.ordinal() ? a : b;
    }

    private static String numbers(List<Integer> values) {
        return values.stream().map(String::valueOf).collect(Collectors.joining(", "));
    }
}
