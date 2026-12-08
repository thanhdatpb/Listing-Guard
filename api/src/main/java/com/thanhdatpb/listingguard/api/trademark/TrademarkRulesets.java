package com.thanhdatpb.listingguard.api.trademark;

import com.thanhdatpb.listingguard.api.ruleset.RulesetVersion;
import com.thanhdatpb.listingguard.api.ruleset.RulesetVersionRepository;
import com.thanhdatpb.listingguard.trademark.RiskScorer;
import com.thanhdatpb.listingguard.trademark.config.TrademarkRuleset;
import com.thanhdatpb.listingguard.trademark.config.TrademarkRulesetException;
import com.thanhdatpb.listingguard.trademark.config.TrademarkRulesetLoader;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ResourceLoader;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Loads the trademark ruleset and registers it in {@code ruleset_version} for each configured marketplace under the
 * pack {@code trademark-risk} (ADR-010). Like {@code ActiveRulesets}: startup fails if the ruleset is invalid or if
 * its version is already registered with another content hash. It is a separate registry because the text-check
 * path ({@code ActiveRulesets}, used by {@code /checks}) selects the pack {@code listing-rules} only and must not
 * see this one.
 */
@Component
public class TrademarkRulesets implements SmartInitializingSingleton {

    static final String SOURCE = "internal heuristics, unverified (ADR-009)";

    private final TrademarkProperties properties;
    private final TrademarkRiskScorerProperties riskScorer;
    private final TrademarkRuleset ruleset;
    private final RulesetVersionRepository versions;
    private final TransactionTemplate transactions;

    private volatile Map<String, Long> versionIdByMarketplace = Map.of();

    /** Without noise reduction (ADR-082): the configured ruleset, and no word list is read. */
    public TrademarkRulesets(TrademarkProperties properties, ResourceLoader resources,
                             RulesetVersionRepository versions, TransactionTemplate transactions) {
        this(properties, TrademarkNoiseProperties.OFF, null, TrademarkRiskScorerProperties.OFF, resources, versions,
                transactions);
    }

    /** Without the risk scorer (ADR-092): the noise flag decides, as before. */
    public TrademarkRulesets(TrademarkProperties properties, TrademarkNoiseProperties noise, CommonWordList commonWords,
                             ResourceLoader resources, RulesetVersionRepository versions, TransactionTemplate transactions) {
        this(properties, noise, commonWords, TrademarkRiskScorerProperties.OFF, resources, versions, transactions);
    }

    @Autowired
    public TrademarkRulesets(TrademarkProperties properties, TrademarkNoiseProperties noise, CommonWordList commonWords,
                             TrademarkRiskScorerProperties riskScorer, ResourceLoader resources,
                             RulesetVersionRepository versions, TransactionTemplate transactions) {
        this.properties = properties;
        this.riskScorer = riskScorer;
        this.versions = versions;
        this.transactions = transactions;
        String location = riskScorer.enabled() ? riskScorer.ruleset()
                : noise.enabled() ? noise.ruleset() : properties.ruleset();
        TrademarkRuleset loaded = read(resources, location);
        // 12d carries the noise section too, so either switch serves a ruleset that names the word list
        this.ruleset = noise.enabled() || riskScorer.enabled()
                ? withCommonWords(loaded, commonWords, riskScorer.enabled()
                        ? "listing-guard.trademark.risk-scorer.enabled"
                        : "listing-guard.trademark.noise-reduction.enabled")
                : loaded;
    }

    static TrademarkRuleset read(ResourceLoader resources, String location) {
        try {
            return TrademarkRulesetLoader.parse(resources.getResource(location).getContentAsString(StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new TrademarkRulesetException("Cannot read the trademark ruleset " + location, e);
        } catch (TrademarkRulesetException e) {
            throw new TrademarkRulesetException("Trademark ruleset " + location + ": " + e.getMessage(), e);
        }
    }

    /** Noise reduction never runs by halves: without exactly the list the ruleset names, the application does not start. */
    private static TrademarkRuleset withCommonWords(TrademarkRuleset loaded, CommonWordList commonWords,
                                                   String enabledSwitch) {
        String listVersion = loaded.noise().listVersion();
        Set<String> words = loaded.noise().declared() ? commonWords.stored(listVersion) : Set.of();
        try {
            return loaded.withCommonWords(words);
        } catch (TrademarkRulesetException e) {
            throw new IllegalStateException(enabledSwitch + " is true, but " + e.getMessage()
                    + (loaded.noise().declared() ? ". Load the list with the switch off: admin catalog common-words <file>" : ""), e);
        }
    }

    /**
     * The risk scorer v0 for the served ruleset, or null when the flag is off (ADR-092 §4): shadow mode is off
     * by default, and a ruleset without a {@code risk_scorer} section never scores even when the flag is on.
     * The step-3 data-bundle lookup is null until the {@code tm_*} tables exist: the scorer then reads the
     * distinctiveness signals the catalog already carries, and every bundle-only feature is neutral.
     */
    public RiskScorer riskScorer() {
        if (!riskScorer.enabled() || ruleset.riskScorer() == null) {
            return null;
        }
        return new RiskScorer(ruleset.riskScorer(), null);
    }

    @Override
    public void afterSingletonsInstantiated() {
        Map<String, Long> registered = new TreeMap<>();
        for (String marketplace : properties.marketplaces()) {
            registered.put(normalize(marketplace), register(marketplace, ruleset));
        }
        versionIdByMarketplace = Map.copyOf(registered);
    }

    /** The loaded ruleset; the same for every marketplace. */
    public TrademarkRuleset ruleset() {
        return ruleset;
    }

    /** @throws IllegalStateException if the ruleset is not registered for the marketplace */
    public long rulesetVersionId(String marketplace) {
        Long id = versionIdByMarketplace.get(normalize(marketplace));
        if (id == null) {
            throw new IllegalStateException("The trademark ruleset is not registered for marketplace " + marketplace);
        }
        return id;
    }

    /**
     * Records the ruleset for the marketplace, or confirms it is already recorded with the same content hash.
     *
     * @throws IllegalStateException if the version exists with a different hash
     */
    public long register(String marketplace, TrademarkRuleset toRegister) {
        try {
            return transactions.execute(status -> registerOrConfirm(normalize(marketplace), toRegister));
        } catch (DataIntegrityViolationException e) {
            // another instance inserted the same version between our read and write
            return transactions.execute(status -> registerOrConfirm(normalize(marketplace), toRegister));
        }
    }

    private long registerOrConfirm(String marketplace, TrademarkRuleset config) {
        Optional<RulesetVersion> existing = versions.findByPackIdAndMarketplaceCodeAndVersion(config.packId(),
                marketplace, config.version());
        if (existing.isPresent()) {
            RulesetVersion row = existing.get();
            if (!row.getContentHash().equals(config.contentHash())) {
                throw new IllegalStateException("Trademark ruleset " + config.version() + " (" + marketplace
                        + ") is already registered with content hash " + row.getContentHash()
                        + " but its content now hashes to " + config.contentHash()
                        + ". Do not edit a published ruleset; bump its version instead.");
            }
            return row.getId();
        }
        return versions.saveAndFlush(new RulesetVersion(config.packId(), marketplace, config.version(),
                config.contentHash(), config.checkedAt(), SOURCE)).getId();
    }

    private static String normalize(String marketplace) {
        return marketplace.trim().toUpperCase(Locale.ROOT);
    }
}
