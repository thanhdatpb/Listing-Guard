package com.thanhdatpb.listingguard.api.ads;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.core.type.TypeReference;
import java.io.IOException;
import java.util.*;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import static com.thanhdatpb.listingguard.api.ads.AdsModels.*;

/** Versioned defaults are data; account administrators may replace the policy. No implicit non-US limits. */
@Component
@AdsEnabled
public class AdsConfiguration {
    private final Policy policy;
    private final Map<Product, Map<String, List<String>>> aliases = new EnumMap<>(Product.class);
    private final Map<Product, Map<String, Map<String, String>>> values = new EnumMap<>(Product.class);
    public AdsConfiguration(ObjectMapper mapper) throws IOException {
        try (var input = new ClassPathResource("ads/sp-policy.json").getInputStream()) {
            policy = mapper.readValue(input, Policy.class);
        }
        for (Product product : Product.values()) {
            String prefix = "ads/" + product.name().toLowerCase(Locale.ROOT);
            try (var input = new ClassPathResource(prefix + "-aliases.json").getInputStream()) {
                aliases.put(product, mapper.readValue(input, new TypeReference<Map<String, List<String>>>() {}));
            }
            try (var input = new ClassPathResource(prefix + "-values.json").getInputStream()) {
                values.put(product, mapper.readValue(input, new TypeReference<Map<String, Map<String, String>>>() {}));
            }
        }
    }
    public Policy defaults() { return policy; }
    public Map<String, List<String>> aliases(Product product) { return aliases.get(product); }
    public boolean knows(Product product, String dialect) { return values.get(product).containsKey(dialect); }
    public String value(Product product, String dialect, String key) {
        String value = values.get(product).getOrDefault(dialect, Map.of()).get(key);
        if (value == null) { throw AdsFailure.invalid("unsupported-value"); }
        return value;
    }
    /** The kind an entity label stands for; "" for a label this product does not know. */
    public String key(Product product, String dialect, String value) {
        String found = values.get(product).getOrDefault(dialect, Map.of()).entrySet().stream()
            .filter(e -> e.getValue().equalsIgnoreCase(value)).map(Map.Entry::getKey).findFirst().orElse("");
        return found.equals("AUDIENCE_TARGET") ? "TARGET" : found;
    }
    public void validate(Policy p) {
        if (p == null || p.maxCampaigns() < 1 || p.brandKeywordLevel() == null
                || p.brandKeywordLevel() == Level.OK || p.marketplaces() == null) {
            throw AdsFailure.invalid("policy");
        }
        AdsNaming.validatePattern(p.namingPattern());
        if (p.marketplaces().keySet().stream().anyMatch(key->key==null || !key.matches("[A-Z0-9_-]{2,32}"))) { throw AdsFailure.invalid("policy"); }
        var all = new ArrayList<>(p.marketplaces().values());
        for (var e : p.productLimits().entrySet()) {
            if (!Set.of("SB", "SD").contains(e.getKey()) || e.getValue() == null
                    || e.getValue().keySet().stream().anyMatch(key->key==null || !key.matches("[A-Z0-9_-]{2,32}"))) { throw AdsFailure.invalid("policy"); }
            all.addAll(e.getValue().values());
        }
        for (var l : all) {
            if (l == null || l.currency() == null || !l.currency().matches("[A-Z]{3}") || l.budgetMin() == null || l.budgetMax() == null
                    || l.bidMin() == null || l.bidMax() == null || l.budgetMin().signum() <= 0 || l.bidMin().signum() <= 0
                    || l.budgetMax().compareTo(l.budgetMin()) < 0 || l.bidMax().compareTo(l.bidMin()) < 0) {
                throw AdsFailure.invalid("policy");
            }
        }
    }
}
