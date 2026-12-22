package com.thanhdatpb.listingguard.api.workspace.profile;

import com.thanhdatpb.listingguard.api.ruleset.ActiveRulesets;
import com.thanhdatpb.listingguard.api.workspace.audit.CloneLeftoverPack;
import com.thanhdatpb.listingguard.api.workspace.requirements.TemplateFinding;
import com.thanhdatpb.listingguard.ruleengine.config.RuleSettings;
import com.thanhdatpb.listingguard.ruleengine.config.RulesetConfig;
import com.thanhdatpb.listingguard.ruleengine.config.SourceStatus;
import com.thanhdatpb.listingguard.api.trademark.TrademarkRulesets;
import com.thanhdatpb.listingguard.trademark.config.RuleIds;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/**
 * The rules a project's profile has a level for (ADR-067 §2), read from the rulesets that are active now, from the pack {@code clone-leftover} and
 * from the scanner's rule ids. It adds nothing to a ruleset and changes no hash. It is built the first time it is asked (the rulesets are loaded
 * after the beans) and kept: the active rulesets do not change while the application runs.
 */
@Component
@RuleProfilesEnabled
public class RuleCatalog {

    public static final String LISTING_PACK = RulesetConfig.DEFAULT_PACK_ID;
    public static final String TRADEMARK_PACK = "trademark-risk";
    public static final String ANY = "ANY";
    /** The sentence every internal quality rule of the rulesets opens its source note with (ADR-039 §1). */
    static final String INTERNAL_NOTE = "Quy tắc chất lượng nội bộ của Listing Guard";
    private static final List<String> MARKETPLACES = List.of("ETSY", "AMAZON");

    /** The pack of the rules made from a template's own requirements (ADR-071): a pack of its own, not part of any marketplace ruleset. */
    public static final String TEMPLATE_PACK = TemplateFinding.PACK;

    private final ActiveRulesets rulesets;
    private final ObjectProvider<CloneLeftoverPack> clonePack;
    private final boolean templateRules;
    private final TrademarkRulesets trademarkRulesets;
    private volatile Map<String, RuleEntry> entries;

    /** The catalog without the rules of the template requirements: what it was before ADR-071. */
    public RuleCatalog(ActiveRulesets rulesets, ObjectProvider<CloneLeftoverPack> clonePack) {
        this(rulesets, clonePack, false, null);
    }

    @org.springframework.beans.factory.annotation.Autowired
    public RuleCatalog(ActiveRulesets rulesets, ObjectProvider<CloneLeftoverPack> clonePack,
                       @org.springframework.beans.factory.annotation.Value("${listing-guard.workspace.template-requirements.enabled:false}") boolean templateRules,
                       TrademarkRulesets trademarkRulesets) {
        this.rulesets = rulesets;
        this.clonePack = clonePack;
        this.templateRules = templateRules;
        this.trademarkRulesets = trademarkRulesets;
    }

    public static String key(String pack, String marketplace, String ruleId) {
        return pack + ":" + marketplace.toUpperCase(java.util.Locale.ROOT) + ":" + ruleId;
    }

    /** Every rule, the marketplace rules first (Amazon, Etsy), then the rules of the workspace, then the scanner's. */
    public List<RuleEntry> entries() {
        return List.copyOf(map().values());
    }

    public Optional<RuleEntry> find(String key) {
        return Optional.ofNullable(map().get(key));
    }

    public Optional<RuleEntry> find(String pack, String marketplace, String ruleId) {
        return find(key(pack, marketplace, ruleId));
    }

    private Map<String, RuleEntry> map() {
        Map<String, RuleEntry> built = entries;
        if (built == null) {
            synchronized (this) {
                if (entries == null) {
                    entries = build();
                }
                built = entries;
            }
        }
        return built;
    }

    private Map<String, RuleEntry> build() {
        List<RuleEntry> all = new ArrayList<>();
        for (String marketplace : MARKETPLACES) {
            rulesets.find(LISTING_PACK, marketplace).ifPresent(active -> {
                Map<String, RuleSettings> rules = new TreeMap<>(active.config().rules());
                rules.forEach((ruleId, settings) -> {
                    if (settings.enabled()) {
                        boolean internal = settings.source().status() == SourceStatus.UNVERIFIED && settings.source().note() != null
                                && settings.source().note().startsWith(INTERNAL_NOTE);
                        all.add(entry(LISTING_PACK, marketplace, ruleId, internal ? RuleEntry.Kind.INTERNAL : RuleEntry.Kind.PLATFORM,
                                RuleLevel.of(settings.severity()), settings.source().status(), settings.source().urls()));
                    }
                });
            });
        }
        RuleLevel cloneBase = clonePack.getIfAvailable() == null ? RuleLevel.WARNING : RuleLevel.of(clonePack.getIfAvailable().severity());
        all.add(entry(CloneLeftoverPack.PACK, ANY, CloneLeftoverPack.RULE_ID, RuleEntry.Kind.INTERNAL, cloneBase, SourceStatus.UNVERIFIED, List.of()));
        if (templateRules) {
            // ADR-071 §5: three rules of the Amazon template of the account; they are in the catalog only while the requirements are on, so a project's profile
            // has no row for them before
            all.add(entry(TEMPLATE_PACK, "AMAZON", TemplateFinding.REQUIRED_MISSING, RuleEntry.Kind.TEMPLATE, RuleLevel.ERROR, SourceStatus.VERIFIED, List.of()));
            all.add(entry(TEMPLATE_PACK, "AMAZON", TemplateFinding.INVALID_VALUE, RuleEntry.Kind.TEMPLATE, RuleLevel.ERROR, SourceStatus.VERIFIED, List.of()));
            all.add(entry(TEMPLATE_PACK, "AMAZON", TemplateFinding.CONDITIONAL_REVIEW, RuleEntry.Kind.TEMPLATE, RuleLevel.WARNING, SourceStatus.VERIFIED, List.of()));
        }
        List<String> trademark = new ArrayList<>(RuleIds.ALL);
        trademark.add(RuleIds.WATCHLIST_MATCH);
        if (trademarkRulesets != null && trademarkRulesets.ruleset().famousName() != null) {
            // ADR-115: only a ruleset that declares the rule shows it, so a project's profile has no row for it before
            trademark.add(RuleIds.FAMOUS_NAME);
        }
        for (String ruleId : trademark) {
            all.add(entry(TRADEMARK_PACK, ANY, ruleId, RuleEntry.Kind.TRADEMARK, null, null, List.of()));
        }
        all.sort(Comparator.comparingInt((RuleEntry e) -> e.kind() == RuleEntry.Kind.TRADEMARK ? 2 : e.pack().equals(LISTING_PACK) ? 0 : 1)
                .thenComparing(RuleEntry::marketplace).thenComparing(RuleEntry::ruleId));
        Map<String, RuleEntry> map = new LinkedHashMap<>();
        all.forEach(entry -> map.put(entry.key(), entry));
        return map;
    }

    private static RuleEntry entry(String pack, String marketplace, String ruleId, RuleEntry.Kind kind, RuleLevel base, SourceStatus status,
                                   List<String> urls) {
        RuleDefaults.Defaults defaults = RuleDefaults.of(kind, base, status);
        return new RuleEntry(key(pack, marketplace, ruleId), pack, marketplace, ruleId, kind, base, status, urls, defaults.defaultLevel(),
                defaults.maxLevel(), defaults.why());
    }
}
