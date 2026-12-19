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
    private final Map<String, List<String>> aliases;
    private final Map<String, Map<String, String>> values;
    public AdsConfiguration(ObjectMapper mapper) throws IOException {
        try (var input = new ClassPathResource("ads/sp-policy.json").getInputStream()) {
            policy = mapper.readValue(input, Policy.class);
        }
        try (var input = new ClassPathResource("ads/sp-aliases.json").getInputStream()) {
            aliases = mapper.readValue(input, new TypeReference<>() {});
        }
        try (var input = new ClassPathResource("ads/sp-values.json").getInputStream()) {
            values = mapper.readValue(input, new TypeReference<>() {});
        }
    }
    public Policy defaults() { return policy; }
    public Map<String, List<String>> aliases() { return aliases; }
    public String value(String dialect, String key) {
        String value = values.getOrDefault(dialect, Map.of()).get(key);
        if (value == null) { throw AdsFailure.invalid("unsupported-value"); }
        return value;
    }
    public String key(String dialect, String value) {
        return values.getOrDefault(dialect, Map.of()).entrySet().stream()
            .filter(e -> e.getValue().equalsIgnoreCase(value)).map(Map.Entry::getKey).findFirst().orElse("");
    }
    public void validate(Policy p) {
        if (p == null || p.maxCampaigns() < 1 || p.brandKeywordLevel() == null
                || p.brandKeywordLevel() == Level.OK || p.exportRoles() == null || p.exportRoles().isEmpty()
                || !Set.of("ADMIN", "OWNER", "MEMBER").containsAll(p.exportRoles()) || p.marketplaces() == null) {
            throw AdsFailure.invalid("policy");
        }
        AdsNaming.validatePattern(p.namingPattern());
        if (p.marketplaces().keySet().stream().anyMatch(key->key==null || !key.matches("[A-Z0-9_-]{2,32}"))) { throw AdsFailure.invalid("policy"); }
        for (var l : p.marketplaces().values()) {
            if (l == null || l.currency() == null || !l.currency().matches("[A-Z]{3}") || l.budgetMin() == null || l.budgetMax() == null
                    || l.bidMin() == null || l.bidMax() == null || l.budgetMin().signum() <= 0 || l.bidMin().signum() <= 0
                    || l.budgetMax().compareTo(l.budgetMin()) < 0 || l.bidMax().compareTo(l.bidMin()) < 0) {
                throw AdsFailure.invalid("policy");
            }
        }
    }
}
