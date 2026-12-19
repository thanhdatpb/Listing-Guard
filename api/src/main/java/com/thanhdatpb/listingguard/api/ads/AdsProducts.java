package com.thanhdatpb.listingguard.api.ads;

import java.util.*;
import org.springframework.core.env.Environment;
import static com.thanhdatpb.listingguard.api.ads.AdsModels.*;

/**
 * What differs between the ad products (ADR-102): which switch opens one, and which typed fields a row of it may carry. Only names of fields live here; the
 * column headers, labels and allowed values come from the alias and value files and from the account's own template.
 */
public final class AdsProducts {
    private AdsProducts() {}

    /** The typed fields of each row kind of a product. A field not listed here is refused. */
    private static final Map<Product, Map<Entity, List<String>>> FIELDS = Map.of(
            Product.SP, Map.of(),
            Product.SB, Map.of(
                    Entity.CAMPAIGN, List.of("budgetType", "adFormat", "landingPageUrl", "brandEntityId", "brandName", "headline", "logoAssetId",
                            "customImageAssetId", "videoAssetId"),
                    Entity.TARGET, List.of("targetingExpression")),
            Product.SD, Map.of(
                    Entity.CAMPAIGN, List.of("tactic", "costType", "budgetType"),
                    Entity.AD_GROUP, List.of("bidOptimisation"),
                    Entity.TARGET, List.of("targetingExpression", "audienceId")));

    /** Fields a new row cannot do without. */
    private static final Map<Product, Map<Entity, List<String>>> REQUIRED = Map.of(
            Product.SP, Map.of(),
            Product.SB, Map.of(Entity.CAMPAIGN, List.of("budgetType", "adFormat", "brandEntityId")),
            Product.SD, Map.of(Entity.CAMPAIGN, List.of("tactic", "costType"), Entity.AD_GROUP, List.of("bidOptimisation")));

    /** Fields whose value must come from the list of the template: nothing is invented here. */
    static final Set<String> LISTED = Set.of("budgetType", "adFormat", "tactic", "costType", "bidOptimisation");

    /** The fields that say which target a row means: an Update keeps them to find its ID. */
    static final Set<String> IDENTITY = Set.of("targetingExpression", "audienceId");

    public static List<String> fields(Product product, Entity entity) {
        return FIELDS.get(product).getOrDefault(entity, List.of());
    }

    static List<String> required(Product product, Entity entity) {
        return REQUIRED.get(product).getOrDefault(entity, List.of());
    }

    /** The lists a person may type while uploading a template whose file does not declare them. */
    static List<String> lists(Product product) {
        return switch (product) {
            case SP -> List.of("matchType", "biddingStrategy");
            case SB -> List.of("matchType", "budgetType", "adFormat");
            case SD -> List.of("tactic", "costType", "bidOptimisation", "budgetType");
        };
    }

    static boolean allows(Product product, Entity entity) {
        return switch (entity) {
            case CAMPAIGN, AD_GROUP, PRODUCT_AD -> true;
            case KEYWORD -> product != Product.SD;
            case TARGET -> product != Product.SP;
        };
    }

    public static boolean enabled(Environment environment, Product product) {
        return environment.getProperty("listing-guard.ads." + product.name().toLowerCase(Locale.ROOT) + ".enabled", Boolean.class, false);
    }

    /** The screen and its routes are there while any product is on. */
    public static boolean anyEnabled(Environment environment) {
        return Arrays.stream(Product.values()).anyMatch(product -> enabled(environment, product));
    }
}
