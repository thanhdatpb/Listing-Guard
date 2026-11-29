package com.thanhdatpb.listingguard.api.workspace.profile;

import com.thanhdatpb.listingguard.api.trademark.TrademarkRulesets;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditHasher;
import com.thanhdatpb.listingguard.trademark.normalize.TextNormalizer;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * What the audit and the gate read of a project's rule profile (ADR-067 §6): the effective level of a rule, the marks the project allows and the
 * version that goes into the analysis key. It reads; {@link RuleProfileService} writes. A project that has no profile yet gets one first
 * ({@link RuleProfileSeeder}), so a read always answers from a stored profile.
 */
@Component
@RuleProfilesEnabled
public class RuleProfiles {

    /** The effective level of one rule and why it is not the ruleset's own level, when it is not. */
    public record Effective(RuleLevel level, RuleLevel base, String reason, String defaultWhy) {

        public boolean changed() {
            return base != null && level != base;
        }
    }

    /** A project's profile as one audit run reads it: read once, used for every listing of the run. */
    public static final class View {

        private final UUID projectId;
        private final int version;
        private final Map<String, RuleProfileStore.LevelRow> levels;
        private final Map<String, String> allowedMarks;
        private final RuleCatalog catalog;

        View(UUID projectId, int version, Map<String, RuleProfileStore.LevelRow> levels, Map<String, String> allowedMarks, RuleCatalog catalog) {
            this.projectId = projectId;
            this.version = version;
            this.levels = levels;
            this.allowedMarks = allowedMarks;
            this.catalog = catalog;
        }

        public UUID projectId() {
            return projectId;
        }

        public int version() {
            return version;
        }

        /** The effective level of a rule of the catalog; empty for a rule the catalog does not know and for a locked rule. */
        public Optional<Effective> effective(String key) {
            return catalog.find(key).filter(entry -> !entry.locked()).map(entry -> effective(entry));
        }

        public Effective effective(RuleEntry entry) {
            RuleProfileStore.LevelRow row = levels.get(entry.key());
            if (row == null) {
                return new Effective(entry.defaultLevel(), entry.base(), null, entry.defaultWhy());
            }
            // a level above what the rule allows now (the catalog changed under a stored level) counts as the highest allowed
            RuleLevel level = row.level().atMost(entry.maxLevel()) ? row.level() : entry.maxLevel();
            return new Effective(level, entry.base(), row.reason(), level == entry.defaultLevel() ? entry.defaultWhy() : null);
        }

        /** The level a finding of this rule carries, or empty when the rule is off (no finding is made) or unknown to the catalog (it keeps its own level). */
        public Optional<RuleLevel> level(String pack, String marketplace, String ruleId) {
            return effective(RuleCatalog.key(pack, marketplace, ruleId)).map(Effective::level);
        }

        /** Whether the project allows a catalog mark, by its normalized form. */
        public boolean allows(String markNorm) {
            return markNorm != null && allowedMarks.containsKey(markNorm);
        }

        /** What goes into the analysis key of the project's accounts. */
        public String token() {
            return RuleProfiles.token(projectId, version);
        }
    }

    public static String token(UUID projectId, int version) {
        return AuditHasher.analysis(List.of("ruleprofile1", String.valueOf(projectId), String.valueOf(version)));
    }

    private final RuleProfileStore store;
    private final RuleProfileSeeder seeder;
    private final RuleCatalog catalog;
    private final TextNormalizer normalizer;

    public RuleProfiles(RuleProfileStore store, RuleProfileSeeder seeder, RuleCatalog catalog, TrademarkRulesets trademarkRulesets) {
        this.store = store;
        this.seeder = seeder;
        this.catalog = catalog;
        this.normalizer = new TextNormalizer(trademarkRulesets.ruleset().normalization());
    }

    /** The profile of a project, made first when the project has none. */
    public View view(UUID clientId, UUID projectId) {
        RuleProfileStore.Snapshot snapshot = store.snapshot(clientId, projectId).orElseGet(() -> {
            seeder.ensure(clientId, projectId);
            return store.snapshot(clientId, projectId).orElseThrow(() -> new IllegalStateException("No rule profile for project " + projectId));
        });
        Map<String, String> marks = new HashMap<>();
        snapshot.allowed().forEach(row -> marks.put(row.markNorm(), row.markLabel()));
        return new View(projectId, snapshot.version(), snapshot.levels(), marks, catalog);
    }

    /**
     * The profile of a project for a page that shows levels (ADR-068 §8): the version and the levels, in one statement, and no allowlist, so
     * {@link View#allows} is always false. Never use it to audit; {@link #view} is for that.
     */
    public View viewForDisplay(UUID clientId, UUID projectId) {
        return store.snapshotForDisplay(clientId, projectId).map(snapshot -> new View(projectId, snapshot.version(), snapshot.levels(), Map.of(), catalog))
                .orElseGet(() -> view(clientId, projectId));
    }

    /** What goes into the analysis key of a project's accounts (the profile is made first when the project has none). */
    public String token(UUID clientId, UUID projectId) {
        Integer version = store.version(clientId, projectId).orElse(null);
        if (version == null) {
            seeder.ensure(clientId, projectId);
            version = store.version(clientId, projectId).orElse(null);
        }
        return version == null ? null : token(projectId, version);
    }

    /** The version of the profile of a project, null when it has none (the project is not known or the profile was not made). */
    public Integer version(UUID clientId, UUID projectId) {
        return store.version(clientId, projectId).orElse(null);
    }

    /** The version of each project's profile for the project of every seller account of the client; an account without a project is absent. */
    public Map<UUID, Integer> versionsByAccount(UUID clientId) {
        return store.versionsByAccount(clientId);
    }

    /** The form of a mark the allowlist keeps and compares: the scanner's own normalization. */
    public String normalizeMark(String mark) {
        return mark == null ? null : normalizer.normalizeMark(mark);
    }

    /** The marks of the allowlist as a set, for a test. */
    Set<String> allowedNorms(UUID clientId, UUID projectId) {
        Set<String> norms = new HashSet<>();
        store.allowed(clientId, projectId, true).forEach(row -> norms.add(row.markNorm()));
        return norms;
    }
}
