package com.thanhdatpb.listingguard.api.workspace.audit;

import com.thanhdatpb.listingguard.api.ruleset.ActiveRulesets;
import com.thanhdatpb.listingguard.api.trademark.TrademarkCatalogRuntime;
import com.thanhdatpb.listingguard.api.trademark.TrademarkRulesets;
import com.thanhdatpb.listingguard.api.trademark.watchlist.WatchlistService;
import com.thanhdatpb.listingguard.ruleengine.config.RulesetConfig;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.TreeSet;
import org.springframework.stereotype.Component;

/**
 * What decides an audit's result besides the listing's own text (ADR-061): the version of the ruleset of the marketplace, the version of the
 * trademark ruleset, the catalog being served, and the client's watchlist. When one of them changes, every listing that was audited with the
 * old one must be audited again; when none does, a listing whose text did not change is not. The context is read, never changed, and costs
 * one watchlist query.
 */
@Component
@AuditEnabled
public class AuditContexts {

    /**
     * @param catalogVersion   the catalog the client's checks are served from, null when none is served
     * @param watchlistVersion the hash of the client's enabled watchlist entries, null when it has none
     * @param watchlistRevision the revision of the list (0 when it has none)
     * @param catalogAvailability why the catalog is or is not served (ADR-063); it is not part of {@link #key()}
     * @param projectId       the project the context is for (ADR-066), null for none. Not part of {@link #key()}: what of the project matters is
     *                        {@code watchlistVersion}, the hash of the client's and the project's entries together, so a project's watchlist moves the key of
     *                        that project's accounts and of no others
     * @param cloneLeftover   the version and hash of the pack {@code clone-leftover} (ADR-039) when the comparison of a clone with its original is on, otherwise
     *                        null. It changes {@link #key()} (so a run is queued when the switch is turned on) but not {@link #analysisVersion}: only a clone's own
     *                        analysis version holds it ({@link #cloneAnalysisVersion})
     * @param ruleProfile     the token of the project's rule profile and its version (ADR-067) when the profiles are on and the account has a project,
     *                        otherwise null. Not null, it is part of {@link #key()} and {@link #analysisVersion}: another version audits that project's
     *                        listings again and no other project's. Null, both are what they were before ADR-067
     * @param niceClasses     the project's default Nice classes (ADR-082), as stored, when noise reduction is on and the project set some, otherwise null.
     *                        Not null, it is part of {@link #key()} and {@link #analysisVersion}, like the rule profile
     */
    public record Context(String marketplace, String rulesVersion, String trademarkRuleset, String catalogVersion, String watchlistVersion,
                          long watchlistRevision, CatalogAvailability catalogAvailability, String cloneLeftover, UUID projectId, String ruleProfile,
                          String niceClasses, Long catalogActivation, boolean commonWords) {

        /** A context whose catalog words were not counted, as every context was before ADR-134. */
        public Context(String marketplace, String rulesVersion, String trademarkRuleset, String catalogVersion, String watchlistVersion,
                       long watchlistRevision, CatalogAvailability catalogAvailability, String cloneLeftover, UUID projectId, String ruleProfile,
                       String niceClasses, Long catalogActivation) {
            this(marketplace, rulesVersion, trademarkRuleset, catalogVersion, watchlistVersion, watchlistRevision, catalogAvailability, cloneLeftover,
                    projectId, ruleProfile, niceClasses, catalogActivation, false);
        }

        public Context(String marketplace, String rulesVersion, String trademarkRuleset, String catalogVersion, String watchlistVersion,
                       long watchlistRevision, CatalogAvailability catalogAvailability, String cloneLeftover, UUID projectId, String ruleProfile,
                       String niceClasses) {
            this(marketplace, rulesVersion, trademarkRuleset, catalogVersion, watchlistVersion, watchlistRevision, catalogAvailability, cloneLeftover,
                    projectId, ruleProfile, niceClasses, null);
        }

        /** A context without default Nice classes: what every context was before ADR-082. */
        public Context(String marketplace, String rulesVersion, String trademarkRuleset, String catalogVersion, String watchlistVersion,
                       long watchlistRevision, CatalogAvailability catalogAvailability, String cloneLeftover, UUID projectId, String ruleProfile) {
            this(marketplace, rulesVersion, trademarkRuleset, catalogVersion, watchlistVersion, watchlistRevision, catalogAvailability, cloneLeftover,
                    projectId, ruleProfile, null);
        }

        /** The project's default Nice classes; empty when it has none or noise reduction is off. */
        public Set<Integer> defaultNiceClasses() {
            return com.thanhdatpb.listingguard.api.workspace.project.ProjectSettings.niceClasses(niceClasses).<Set<Integer>>map(classes -> classes)
                    .orElse(Set.of());
        }

        /** A context without a rule profile: what every context was before ADR-067. */
        public Context(String marketplace, String rulesVersion, String trademarkRuleset, String catalogVersion, String watchlistVersion,
                       long watchlistRevision, CatalogAvailability catalogAvailability, String cloneLeftover, UUID projectId) {
            this(marketplace, rulesVersion, trademarkRuleset, catalogVersion, watchlistVersion, watchlistRevision, catalogAvailability, cloneLeftover,
                    projectId, null);
        }

        /** A context without the comparison of clones: what every context was before ADR-039. */
        public Context(String marketplace, String rulesVersion, String trademarkRuleset, String catalogVersion, String watchlistVersion,
                       long watchlistRevision, CatalogAvailability catalogAvailability) {
            this(marketplace, rulesVersion, trademarkRuleset, catalogVersion, watchlistVersion, watchlistRevision, catalogAvailability, null, null);
        }

        /** A context that belongs to no project (ADR-066 is off, or the account has none). */
        public Context(String marketplace, String rulesVersion, String trademarkRuleset, String catalogVersion, String watchlistVersion,
                       long watchlistRevision, CatalogAvailability catalogAvailability, String cloneLeftover) {
            this(marketplace, rulesVersion, trademarkRuleset, catalogVersion, watchlistVersion, watchlistRevision, catalogAvailability, cloneLeftover,
                    null);
        }

        /** The catalog the client's checks are served from: ready, not set up (nothing is configured or activated), or not ready now. */
        public enum CatalogAvailability {
            READY, NOT_CONFIGURED, UNAVAILABLE
        }

        /** What a finished run records as the versions it used, in one cell. */
        public String rulesetVersions() {
            return "rules=" + rulesVersion + ";trademark=" + trademarkRuleset;
        }

        /** The key of the whole context: one value to compare with the one a run stored. Without the clone comparison it is what it always was. */
        public String key() {
            String base = baseKey();
            return cloneLeftover == null ? base : AuditHasher.analysis(List.of("ctx2", base, cloneLeftover));
        }

        /** The queue observes each activation while preserving the analysis context's fingerprint. */
        public String runKey() {
            return catalogActivation == null ? key() : AuditHasher.analysis(List.of(key(), "activation:" + catalogActivation));
        }

        private String baseKey() {
            List<String> parts = new java.util.ArrayList<>(List.of("ctx1", marketplace, rulesVersion, trademarkRuleset, String.valueOf(catalogVersion),
                    String.valueOf(watchlistVersion)));
            if (ruleProfile != null) {
                // ADR-067: only with a profile; without one the list, and so the key, is the one of before
                parts.add(ruleProfile);
            }
            if (niceClasses != null) {
                // ADR-082: only with default classes set; the classes are not in a listing's text, so without this a re-audit would keep the old result
                parts.add("nice:" + niceClasses);
            }
            if (commonWords) {
                // ADR-134: the words of a version counted after its listings were audited change what is found in them
                parts.add("common-words");
            }
            return AuditHasher.analysis(parts);
        }

        /** The analysis version of a listing audited under this context and this scope (the fields its template has). It ignores the clone comparison. */
        public String analysisVersion(Set<String> scopeFields) {
            return AuditHasher.analysis(List.of("analysis1", baseKey(), String.join(",", new TreeSet<>(scopeFields))));
        }

        /**
         * The analysis version of a clone while the comparison with its original is on: the version of its listing and scope, the pack, and what of the
         * original decides the result ({@code originalKey}: its template and content hash, or {@code none} when the original is gone). A clone is audited
         * again when the pack, its original or the original's template changes, and a listing that is no clone never carries this.
         */
        public String cloneAnalysisVersion(Set<String> scopeFields, String originalKey) {
            return AuditHasher.analysis(List.of("analysis1+clone", analysisVersion(scopeFields), String.valueOf(cloneLeftover), originalKey));
        }
    }

    private final ActiveRulesets rulesets;
    private final TrademarkRulesets trademarkRulesets;
    private final TrademarkCatalogRuntime catalog;
    private final WatchlistService watchlists;
    private final AuditProperties properties;
    private final CloneLeftoverPack clonePack;
    private final org.springframework.beans.factory.ObjectProvider<com.thanhdatpb.listingguard.api.workspace.profile.RuleProfiles> profiles;

    /** Read only with noise reduction on (ADR-082), for the project's default Nice classes. */
    private org.springframework.beans.factory.ObjectProvider<com.thanhdatpb.listingguard.api.workspace.project.ProjectStore> projects;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setProjects(org.springframework.beans.factory.ObjectProvider<com.thanhdatpb.listingguard.api.workspace.project.ProjectStore> projects) {
        this.projects = projects;
    }

    private String defaultNiceClasses(UUID clientId, UUID projectId) {
        var store = projectId == null || projects == null || !trademarkRulesets.ruleset().noise().declared() ? null : projects.getIfAvailable();
        if (store == null) {
            return null;
        }
        String value = store.settings(clientId, projectId).get(com.thanhdatpb.listingguard.api.workspace.project.ProjectSettings.DEFAULT_NICE_CLASSES);
        return value == null || value.isBlank() ? null : value;
    }

    public AuditContexts(ActiveRulesets rulesets, TrademarkRulesets trademarkRulesets, TrademarkCatalogRuntime catalog,
                         WatchlistService watchlists, AuditProperties properties, CloneLeftoverPack clonePack,
                         org.springframework.beans.factory.ObjectProvider<com.thanhdatpb.listingguard.api.workspace.profile.RuleProfiles> profiles) {
        this.profiles = profiles;
        this.properties = properties;
        this.clonePack = clonePack;
        this.rulesets = rulesets;
        this.trademarkRulesets = trademarkRulesets;
        this.catalog = catalog;
        this.watchlists = watchlists;
    }

    public Context of(UUID clientId, String marketplace) {
        return of(clientId, marketplace, null);
    }

    /** The context of a project's accounts (ADR-066): the watchlist is the client's and the project's together. */
    public Context of(UUID clientId, String marketplace, UUID projectId) {
        String code = marketplace.toUpperCase(java.util.Locale.ROOT);
        Served served = served(clientId);
        WatchlistService.Active watchlist = watchlists.activeFor(clientId, projectId);
        String watchlistVersion = watchlist.watchlist().isEmpty() ? null : watchlist.watchlist().contentHash();
        var ruleProfiles = projectId == null ? null : profiles.getIfAvailable();
        String ruleProfile = ruleProfiles == null ? null : ruleProfiles.token(clientId, projectId);
        return new Context(code, rulesVersion(code), trademarkRulesets.ruleset().version(), served.version(), watchlistVersion, watchlist.revision(),
                served.availability(), properties.cloneLeftover() ? clonePack.identity() : null, projectId, ruleProfile,
                defaultNiceClasses(clientId, projectId), served.activation(), served.version() != null && catalog.commonWordsCounted());
    }

    /** The default Nice classes of a project, as a context of it reads them (ADR-082); empty when it has none or findings are not lowered. */
    public java.util.Set<Integer> defaultNiceClassesOf(UUID clientId, UUID projectId) {
        return com.thanhdatpb.listingguard.api.workspace.project.ProjectSettings.niceClasses(defaultNiceClasses(clientId, projectId))
                .<java.util.Set<Integer>>map(classes -> classes).orElse(java.util.Set.of());
    }

    /**
     * The context of a design that has no listing (ADR-111): the project and the catalog served, with no statement. No analysis is kept for a design, so what only
     * goes into the key of one (the versions of the watchlists and of the rule profile, the default Nice classes, which printed text is never read with) is left out:
     * neither {@link Context#key()} nor {@link Context#analysisVersion} of it means anything.
     */
    public Context ofDesign(UUID clientId, String marketplace, UUID projectId) {
        String code = marketplace.toUpperCase(java.util.Locale.ROOT);
        Served served = served(clientId);
        return new Context(code, rulesVersion(code), trademarkRulesets.ruleset().version(), served.version(), null, 0, served.availability(), null, projectId);
    }

    private String rulesVersion(String marketplace) {
        return rulesets.find(RulesetConfig.DEFAULT_PACK_ID, marketplace).map(active -> active.config().version()).orElse("none");
    }

    /** The catalog the client's checks are served from: its version (null for none), why there is one or none, and its activation (null for the demo's and for none). */
    private record Served(String version, Context.CatalogAvailability availability, Long activation) {
    }

    private Served served(UUID clientId) {
        var demo = catalog.demoStatus(clientId);
        var runtime = catalog.operationsView();
        TrademarkCatalogRuntime.Status status = demo.orElseGet(() -> runtime.state() == TrademarkCatalogRuntime.State.READY
                ? new TrademarkCatalogRuntime.Status(runtime.state(), runtime.servingVersion()) : catalog.status());
        String version = status.state() == TrademarkCatalogRuntime.State.READY ? status.detail() : null;
        Context.CatalogAvailability availability = switch (status.state()) {
            case READY -> Context.CatalogAvailability.READY;
            // REFUSED is a catalog that is set up and cannot be served; "not evaluated" is a catalog not known yet: both may pass
            case REFUSED -> Context.CatalogAvailability.UNAVAILABLE;
            case DISABLED -> TrademarkCatalogRuntime.NOT_EVALUATED.equals(status.detail()) ? Context.CatalogAvailability.UNAVAILABLE
                    : Context.CatalogAvailability.NOT_CONFIGURED;
        };
        return new Served(version, availability, demo.isEmpty() && version != null ? runtime.servingActivationId() : null);
    }
}
