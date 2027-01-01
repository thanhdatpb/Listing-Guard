package com.thanhdatpb.listingguard.api.workspace.audit;

import com.fasterxml.jackson.databind.JsonNode;
import com.thanhdatpb.listingguard.api.check.CheckRequest;
import com.thanhdatpb.listingguard.api.check.CheckResult;
import com.thanhdatpb.listingguard.api.check.CheckScope;
import com.thanhdatpb.listingguard.api.check.CheckService;
import com.thanhdatpb.listingguard.api.check.ScopedCheckResult;
import com.thanhdatpb.listingguard.api.console.reaudit.ReauditBaselines;
import com.thanhdatpb.listingguard.api.plan.PlanNotAllowedException;
import com.thanhdatpb.listingguard.api.plan.QuotaExceededException;
import com.thanhdatpb.listingguard.api.trademark.TrademarkCheckResult;
import com.thanhdatpb.listingguard.api.trademark.AppEvidence;
import com.thanhdatpb.listingguard.api.trademark.TrademarkCheckService;
import com.thanhdatpb.listingguard.api.trademark.TrademarkCheckService.VerificationScan;
import com.thanhdatpb.listingguard.trademark.AdjustmentReason;
import com.thanhdatpb.listingguard.api.trademark.TrademarkRulesets;
import com.thanhdatpb.listingguard.api.trademark.TrademarkUnavailableException;
import com.thanhdatpb.listingguard.api.workspace.EtsyFields;
import com.thanhdatpb.listingguard.api.workspace.ListingComparison;
import com.thanhdatpb.listingguard.api.workspace.StandardTargets;
import com.thanhdatpb.listingguard.api.workspace.StrictTrademarkVerification;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceListings.CustomizationRow;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Template;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.Marketplace;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.TemplateKind;
import com.thanhdatpb.listingguard.api.workspace.profile.RuleCatalog;
import com.thanhdatpb.listingguard.api.workspace.profile.RuleLevel;
import com.thanhdatpb.listingguard.api.workspace.profile.RuleProfiles;
import com.thanhdatpb.listingguard.api.workspace.requirements.RequirementModels;
import com.thanhdatpb.listingguard.api.workspace.requirements.TemplateChecks;
import com.thanhdatpb.listingguard.api.workspace.requirements.TemplateFinding;
import com.thanhdatpb.listingguard.image.ocr.ImageText;
import com.thanhdatpb.listingguard.api.workspace.requirements.TemplateMerge;
import com.thanhdatpb.listingguard.api.workspace.requirements.TemplateRequirementService;
import com.thanhdatpb.listingguard.api.workspace.takedown.TakenDownDesigns;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditContexts.Context;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditModels.NewFinding;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditModels.StoredAudit;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditModels.StoredFinding;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditTypes.Level;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditTypes.Source;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditTypes.State;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditTypes.TrademarkReason;
import com.thanhdatpb.listingguard.core.finding.Finding;
import com.thanhdatpb.listingguard.core.finding.Severity;
import com.thanhdatpb.listingguard.ruleengine.RuleRun;
import com.thanhdatpb.listingguard.trademark.Completeness;
import com.thanhdatpb.listingguard.trademark.Evidence;
import com.thanhdatpb.listingguard.trademark.TrademarkFinding;
import com.thanhdatpb.listingguard.trademark.ListingClasses;
import com.thanhdatpb.listingguard.trademark.TrademarkResult;
import com.thanhdatpb.listingguard.trademark.config.RuleIds;
import com.thanhdatpb.listingguard.trademark.watchlist.WatchlistMatch;
import com.thanhdatpb.listingguard.trademark.RiskLevel;
import com.thanhdatpb.listingguard.trademark.normalize.TextNormalizer;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Audits one listing of the workspace and stores the result (ADR-061). It calls the services Kiểm hàng loạt calls, with the listing's own
 * client: {@link CheckService#checkDetailed(UUID, CheckRequest, CheckScope)} under the content scope of the listing's template (ADR-052) and
 * {@link TrademarkCheckService#check}. Quota, plan packs, cache identity and retention are theirs. A rule's position is read from
 * {@link CheckService#evaluate}, which stores and counts nothing.
 *
 * <p>A listing whose input hash and analysis version are those of its stored audit is left alone. A listing whose trademark part did not run
 * is never clean ({@link State#INCOMPLETE}). Nothing here logs a listing's text: only ids, counts and the kind of a failure.
 */
@Component
@AuditEnabled
public class ListingAuditor {

    private static final Logger log = LoggerFactory.getLogger(ListingAuditor.class);
    private static final String RULES_PACK = "listing-rules";
    static final String TRADEMARK_PACK = "trademark-risk";

    public enum Outcome {
        /** the stored result already says what a new audit would */
        SKIPPED,
        AUDITED,
        /** the listing changed while it was audited; nothing was written */
        STALE,
        FAILED,
        /** the month's quota ran out: the run stops */
        QUOTA,
        /** the plan has no listing-rules pack: the run stops */
        PLAN
    }

    public record Result(Outcome outcome, StoredAudit audit) {
    }

    /** What one run knows about an account's listings before it starts on them; made once per account and template. */
    public static final class Env {
        final UUID clientId;
        final UUID accountId;
        final Marketplace marketplace;
        final Set<String> scopeFields;
        final Context context;
        final String analysisVersion;
        final Template template;
        final StrictTrademarkVerification.AuditInput verification;
        private final Supplier<Map<UUID, Instant>> entryTimes;
        /** The project's rule profile (ADR-067), read once for the run; null with the profiles off or for an account without a project. */
        final RuleProfiles.View profile;
        /** The requirements of the account's template (ADR-071), read once for the run; null with the requirements off or for a template that has none. */
        final RequirementModels.Snapshot requirements;

        /** The Nice classes of the project that a listing without a product type is read with (ADR-082 §1.2), as this run read them. */
        public Set<Integer> defaultNiceClasses() {
            return context.defaultNiceClasses();
        }

        Env(UUID clientId, UUID accountId, Marketplace marketplace, Template template, Set<String> scopeFields, Context context,
            Supplier<Map<UUID, Instant>> entryTimes, RuleProfiles.View profile, RequirementModels.Snapshot requirements,
            StrictTrademarkVerification.AuditInput verification) {
            this.verification = verification;
            this.profile = profile;
            this.requirements = requirements;
            this.template = template;
            this.clientId = clientId;
            this.accountId = accountId;
            this.marketplace = marketplace;
            this.scopeFields = Set.copyOf(scopeFields);
            this.context = context;
            this.analysisVersion = withRequirements(context.analysisVersion(scopeFields));
            this.entryTimes = entryTimes;
        }

        /**
         * The analysis version with the version of the template's requirements in it (ADR-071 §6): another version audits again the listings of that template and no
         * others. Without requirements it is the analysis version it always was.
         */
        String withRequirements(String analysis) {
            return requirements == null ? analysis : AuditHasher.analysis(List.of("analysis1+tplreq", analysis, template.id() + ":" + requirements.version()));
        }

        public Context context() {
            return context;
        }
    }

    private final CheckService checks;
    /** Without the pictures a finding of one could be neither seen nor put right, so none is made. */
    private final boolean picturesKept;
    private final TrademarkCheckService trademarks;
    private final AuditStore store;
    private final StrictTrademarkVerification verification;
    private final ReauditBaselines baselines;
    private final StandardTargets targets;
    private final EtsyFields etsyFields;
    private final AuditProperties properties;
    private final TextNormalizer normalizer;
    private final Clock clock;
    private final ListingComparison comparison;
    private final CloneLeftoverFinder cloneLeftovers;
    private final org.springframework.beans.factory.ObjectProvider<RuleProfiles> profiles;
    private final org.springframework.beans.factory.ObjectProvider<TemplateRequirementService> templateRequirements;
    /** Empty while the designs that were taken down are off (ADR-119). */
    private final org.springframework.beans.factory.ObjectProvider<TakenDownDesigns> takenDown;

    public ListingAuditor(CheckService checks, TrademarkCheckService trademarks, AuditStore store, ReauditBaselines baselines,
                          StrictTrademarkVerification verification,
                          StandardTargets targets, EtsyFields etsyFields, AuditProperties properties, TrademarkRulesets rulesets, Clock clock,
                          ListingComparison comparison, CloneLeftoverPack clonePack,
                          org.springframework.beans.factory.ObjectProvider<RuleProfiles> profiles,
                          org.springframework.beans.factory.ObjectProvider<TemplateRequirementService> templateRequirements,
                          org.springframework.beans.factory.ObjectProvider<TakenDownDesigns> takenDown,
                          @Value("${listing-guard.workspace.assets.enabled:false}") boolean picturesKept) {
        this.picturesKept = picturesKept;
        this.takenDown = takenDown;
        this.verification = verification;
        this.templateRequirements = templateRequirements;
        this.profiles = profiles;
        this.comparison = comparison;
        this.cloneLeftovers = new CloneLeftoverFinder(clonePack, targets);
        this.checks = checks;
        this.trademarks = trademarks;
        this.store = store;
        this.baselines = baselines;
        this.targets = targets;
        this.etsyFields = etsyFields;
        this.properties = properties;
        this.normalizer = new TextNormalizer(rulesets.ruleset().normalization());
        this.clock = clock;
    }

    /**
     * The listing fields a template has (ADR-052): the standard fields its confirmed mapping gives a column, or the fixed list of the Etsy
     * template. The SKU, the parent SKU, the variation theme and the attributes are not listing fields.
     */
    public Set<String> scopeFields(Marketplace marketplace, Template template) {
        Set<String> fields = new LinkedHashSet<>();
        if (template.kind() == TemplateKind.ETSY_FIELDS) {
            etsyFields.fields().stream().filter(f -> !f.equals("sku") && !f.equals("parent_sku")).forEach(fields::add);
            return fields;
        }
        for (String key : template.mapping().targets().values()) {
            targets.find(marketplace, key).ifPresent(target -> {
                switch (target.kind()) {
                    case TEXT, LIST, TEXT_OR_LIST, PRICE, INTEGER -> fields.add(target.key());
                    default -> {
                    }
                }
            });
        }
        return fields;
    }

    public Env env(UUID clientId, UUID accountId, Marketplace marketplace, Template template, Context context,
                   Supplier<Map<UUID, Instant>> entryTimes) {
        return env(clientId, accountId, marketplace, template, context, entryTimes, verificationInput(clientId, accountId, context));
    }

    StrictTrademarkVerification.AuditInput verificationInput(UUID clientId, UUID accountId, Context context) {
        return verification.auditInput(clientId, accountId, context);
    }

    Env env(UUID clientId, UUID accountId, Marketplace marketplace, Template template, Context context,
            Supplier<Map<UUID, Instant>> entryTimes, StrictTrademarkVerification.AuditInput verificationInput) {
        // ADR-067: the profile of the account's project, read once here. The context says whether there is one (its token is set only then)
        RuleProfiles ruleProfiles = context.ruleProfile() == null || context.projectId() == null ? null : profiles.getIfAvailable();
        RuleProfiles.View profile = ruleProfiles == null ? null : ruleProfiles.view(clientId, context.projectId());
        // ADR-071: the requirements of the account's Amazon template, read once here (from the cache, never from the file); null when they are off
        TemplateRequirementService requirementService = TemplateRequirementService.applies(template) ? templateRequirements.getIfAvailable() : null;
        RequirementModels.Snapshot requirements = requirementService == null ? null : requirementService.snapshot(clientId, template.id()).orElse(null);
        return new Env(clientId, accountId, marketplace, template, scopeFields(marketplace, template), context, entryTimes, profile, requirements,
                verificationInput);
    }

    /** Audits {@code listing} (a live listing of {@code env}'s client and account) and stores the result, unless it is already up to date. */
    public Result audit(Env env, Listing listing, UUID runId) {
        if (!listing.clientId().equals(env.clientId) || !listing.accountId().equals(env.accountId)) {
            throw new IllegalArgumentException("The listing does not belong to the client and the account of this audit.");
        }
        JsonNode fields = listing.fields();
        String inputHash = AuditHasher.input(fields, env.requirements == null ? null : TemplateChecks.signature(env.requirements, listing), listing.designText());
        // a clone is also compared with its original while the pack clone-leftover is on (ADR-039 §4); its analysis version then holds the pack and what
        // of the original decides the result, so it is audited again once when the switch is turned on and when its original changes. With the switch off,
        // or for a listing that is no clone, the analysis version is the one every listing had
        Optional<ListingComparison.Alignment> alignment = env.context.cloneLeftover() != null && listing.clonedFrom() != null
                ? comparison.aligned(env.clientId, listing, env.template) : Optional.empty();
        String analysisVersion = env.context.cloneLeftover() != null && listing.clonedFrom() != null
                ? env.withRequirements(env.context.cloneAnalysisVersion(env.scopeFields, alignment.map(a -> a.original().templateId() + ":" + a.original().contentHash()).orElse("none")))
                : env.analysisVersion;
        Optional<StoredAudit> prior = store.audit(env.clientId, listing.id());
        AuditStore.Pictures pictures = store.pictures(env.clientId, listing.id());
        List<TakenDownDesigns.Compared> alike = alike(env, listing);
        if (!alike.isEmpty()) {
            // only a listing with such a picture has another analysis version, so it is audited again when one comes, changes or goes
            analysisVersion = AuditHasher.analysis(List.of("analysis1+takedown", analysisVersion, signature(alike)));
        }
        // an audit stored before V60 has no trademark reason: it is made again once, so the gate knows why its trademark part did not run
        if (prior.isPresent() && prior.get().inputHash().equals(inputHash) && prior.get().analysisVersion().equals(analysisVersion)
                && prior.get().trademarkReason() != null && Objects.equals(prior.get().readingsHash(), pictures.readingsHash())
                && (!env.verification.required() || alreadyVerifiedThisRun(env, listing, runId, prior.get()))) {
            store.confirmContent(env.clientId, listing.id(), listing.version());
            return new Result(Outcome.SKIPPED, prior.get());
        }
        if (env.verification.required()) {
            store.invalidateVerification(env.clientId, listing.id());
        }
        CheckRequest request = new CheckRequest(env.marketplace.name(), fields);
        Map<String, String> texts = FieldTexts.of(fields);
        List<NewFinding> found = new ArrayList<>();
        String rulesAnalysis;
        boolean rulesComplete;
        try {
            ScopedCheckResult scoped = checks.checkDetailed(env.clientId, request, CheckScope.content(env.scopeFields));
            CheckResult result = scoped.result();
            rulesAnalysis = result.analysisVersion();
            rulesComplete = result.readiness() != null && !"INCOMPLETE".equals(result.readiness().status());
            ruleFindings(env, request, result, texts, found);
            alignment.ifPresent(a -> cloneFindings(env, a, listing, texts, found));
            templateFindings(env, listing, found);
            takenDownFindings(alike, found);
        } catch (QuotaExceededException e) {
            return new Result(Outcome.QUOTA, null);
        } catch (PlanNotAllowedException e) {
            return new Result(Outcome.PLAN, null);
        } catch (RuntimeException e) {
            // the listing is client data: only its id and the kind of failure are logged
            log.warn("Audit of listing {}: the rule check failed ({})", listing.id(), e.getClass().getSimpleName());
            return new Result(Outcome.FAILED, null);
        }

        boolean trademarkRan = false;
        boolean primaryVerified = false;
        VerificationScan snapshot = null;
        TrademarkReason trademarkReason = unavailableReason(env);
        UUID appCheckId = null;
        int omitted = 0;
        Set<String> referenced = Set.of();
        String trademarkAnalysis = null;
        String catalogVersion = env.context.catalogVersion();
        String watchlistVersion = env.context.watchlistVersion();
        if (trademarks.available(env.clientId, env.context.projectId())) {
            try {
                Set<String> spoken = trademarks.informationExamples().isPresent() ? store.marksSpokenOf(env.clientId, listing.id()) : Set.of();
                referenced = spoken;
                String scope = AuditHasher.analysis(List.of(listing.id().toString(), env.profile == null ? "" : String.valueOf(env.profile.version()),
                        AuditHasher.analysis(spoken.stream().sorted().toList())));
                var app = new AppEvidence(listing.id(), scope, mark -> env.profile != null && env.profile.allows(normalizer.normalizeMark(mark)),
                        mark -> spoken.contains("A:" + normalizer.normalizeMark(mark)) || spoken.contains("C:" + mark.toLowerCase(java.util.Locale.ROOT)),
                        ListingAuditor::loweredToInformation);
                // strict verification decides publication: no model has a say in what it reads (ADR-147)
                var checked = trademarks.checkApp(env.clientId, env.context.projectId(), request, null, env.context.defaultNiceClasses(), listing.designText(), app,
                        !env.verification.required());
                TrademarkCheckResult result = checked.result();
                appCheckId = result.checkId();
                omitted = checked.omitted();
                trademarkAnalysis = result.analysisVersion();
                trademarkRan = result.completeness() == Completeness.COMPLETE && result.catalogStatus() == TrademarkCheckResult.CatalogStatus.SERVED;
                trademarkReason = trademarkRan ? TrademarkReason.RAN
                        : result.catalogStatus() == TrademarkCheckResult.CatalogStatus.SERVED ? TrademarkReason.INCOMPLETE
                        : env.context.catalogAvailability() == Context.CatalogAvailability.UNAVAILABLE ? TrademarkReason.UNAVAILABLE
                        : TrademarkReason.WATCHLIST_ONLY;
                if (result.catalogStatus() == TrademarkCheckResult.CatalogStatus.SERVED) {
                    catalogVersion = result.catalogVersion();
                }
                if (result.watchlist() != null) {
                    watchlistVersion = result.watchlist().version();
                }
                trademarkFindings(env, result, texts, found);
                var required = env.verification.context();
                if (required != null && trademarkRan && required.catalogVersion().equals(result.catalogVersion())
                        && Objects.equals(required.watchlistVersion(), result.watchlist() == null ? null : result.watchlist().version())
                        && env.context.trademarkRuleset().equals(result.rulesetVersion()) && result.failedRuleIds().isEmpty()) {
                    snapshot = trademarks.verificationScan(env.clientId, env.context.projectId(), env.marketplace.name(),
                            required.catalogVersion(), required.watchlistVersion());
                    primaryVerified = !result.cached() || verifiedScan(env, snapshot.scan(request, env.context.defaultNiceClasses()));
                }
            } catch (QuotaExceededException e) {
                return new Result(Outcome.QUOTA, null);
            } catch (PlanNotAllowedException e) {
                // the plan has no trademark pack: the client has no trademark set-up, so the part did not run and the gate lets it pass (ADR-063)
                trademarkReason = TrademarkReason.NO_PLAN;
                log.debug("Audit of listing {}: no trademark part ({})", listing.id(), e.getClass().getSimpleName());
            } catch (TrademarkUnavailableException e) {
                // this part did not run; the listing is not called clean for it
                trademarkReason = TrademarkReason.UNAVAILABLE;
                trademarkRan = false;
                log.debug("Audit of listing {}: no trademark part ({})", listing.id(), e.getClass().getSimpleName());
            } catch (RuntimeException e) {
                log.warn("Audit of listing {}: the trademark check failed ({})", listing.id(), e.getClass().getSimpleName());
                return new Result(Outcome.FAILED, null);
            }
        }

        CustomizationRow custom = null;
        boolean requiredInputsComplete = false;
        try {
            var supplemental = new Supplemental(env.verification.required(), snapshot, null, classesOf(env, request));
            boolean designRead = designFindings(env, listing.designText(), texts, found, supplemental, onThePictures(pictures));
            boolean picturesRead = pictureFindings(env, pictures, found, supplemental, texts.values());
            boolean customRead = true;
            if (env.verification.required() && env.marketplace == Marketplace.AMAZON) {
                custom = verification.customization(listing);
                customRead = custom == null || customFindings(env, custom, found, snapshot);
            }
            requiredInputsComplete = designRead && picturesRead && customRead;
            if (!requiredInputsComplete && trademarkReason == TrademarkReason.RAN) {
                trademarkReason = TrademarkReason.INCOMPLETE;
                trademarkRan = false;
            }
        } catch (RuntimeException e) {
            log.warn("Audit of listing {}: the check of the printed text or the text on its pictures failed ({})", listing.id(), e.getClass().getSimpleName());
            return new Result(Outcome.FAILED, null);
        }

        Instant now = clock.instant();
        List<NewFinding> findings = markNew(env, listing, prior.orElse(null), inputHash, found, catalogVersion, watchlistVersion);
        boolean[] merged = mergedAway(findings);
        int errors = count(findings, merged, 3);
        int warnings = count(findings, merged, 2);
        int fresh = (int) findings.stream().filter(NewFinding::isNew).count();
        State state = fresh > 0 ? State.NEW_RISK : errors > 0 ? State.ERROR : warnings > 0 ? State.WARNING : !trademarkRan ? State.INCOMPLETE : State.CLEAN;
        boolean nothingNewlyNew = fresh == 0 || stillTheSameNewRisks(prior.orElse(null), inputHash, findings);
        StoredAudit audit = new StoredAudit(listing.id(), env.clientId, env.accountId, runId, state, inputHash, analysisVersion, rulesAnalysis,
                trademarkAnalysis, trademarkRan, listing.version(), catalogVersion, watchlistVersion, errors, warnings, fresh, now,
                nothingNewlyNew ? prior.map(StoredAudit::alertedAt).orElse(null) : null,
                fresh == 0 || nothingNewlyNew ? prior.map(StoredAudit::ackAt).orElse(null) : null, trademarkReason,
                env.profile == null ? null : env.profile.version(), env.requirements == null ? null : env.requirements.version(), pictures.readingsHash(), false);
        Set<String> protectedMarks = referenced;
        List<NewFinding> kept = kept(findings, () -> protectedMarks, omitted);
        if (prior.isPresent() && prior.get().inputHash().equals(inputHash)) {
            // the last moment at which the check an old verdict was given on is there to say what the verdict is about (ADR-127)
            store.fingerprintVerdicts(env.clientId, listing.id());
        }
        String verificationKey = rulesComplete && primaryVerified && requiredInputsComplete && trademarkReason == TrademarkReason.RAN
                ? verification.key(env.verification.context(), listing, env.template, custom) : null;
        boolean saved = store.save(audit, kept, verificationKey, appCheckId);
        return new Result(saved ? Outcome.AUDITED : Outcome.STALE, saved ? audit : null);
    }

    private boolean alreadyVerifiedThisRun(Env env, Listing listing, UUID runId, StoredAudit prior) {
        if (runId == null || !runId.equals(prior.runId()) || env.verification.context() == null
                || !prior.trademarkRan() || prior.trademarkReason() != TrademarkReason.RAN) {
            return false;
        }
        CustomizationRow custom = env.marketplace == Marketplace.AMAZON ? verification.customization(listing) : null;
        return store.hasVerification(env.clientId, listing.id(), runId, verification.key(env.verification.context(), listing, env.template, custom));
    }

    /**
     * Why the trademark part did not run when no check is made at all: {@code trademarks.available} is false, which means no catalog is served
     * and the client has no watchlist entry. A catalog that is being loaded or was refused may pass, so it holds the listing back; one that
     * nobody set up does not (ADR-063).
     */
    private static TrademarkReason unavailableReason(Env env) {
        return env.context.catalogAvailability() == Context.CatalogAvailability.UNAVAILABLE ? TrademarkReason.UNAVAILABLE
                : TrademarkReason.NOT_CONFIGURED;
    }

    // ------------------------------------------------------------------ the test of text that is not saved (ADR-068)

    /**
     * What the audit finds in a listing's content, with nothing stored, counted or cached: the test of text a person typed and has not saved. It uses the
     * run's {@link Env} (the project's rule levels, the allowlist, the watchlist of the client and the project, the content scope of the template) and the
     * same steps as {@link #audit}: the rules, the comparison with the original of a clone, the trademark scan. It does not ask the LLM judge (it only
     * lowers a level), so a trademark level may be lower once the text is saved, never higher. A finding is never "new": that needs the previous audit.
     *
     * @param listing the listing with the content to test (its {@code fields} and {@code data} are the typed ones)
     * @throws PlanNotAllowedException the plan has no listing-rules pack
     */
    public Draft evaluate(Env env, Listing listing) {
        if (!listing.clientId().equals(env.clientId) || !listing.accountId().equals(env.accountId)) {
            throw new IllegalArgumentException("The listing does not belong to the client and the account of this audit.");
        }
        JsonNode fields = listing.fields();
        CheckRequest request = new CheckRequest(env.marketplace.name(), fields);
        Map<String, String> texts = FieldTexts.of(fields);
        List<NewFinding> found = new ArrayList<>();
        RuleRun run = checks.evaluate(env.clientId, request, CheckScope.content(env.scopeFields));
        for (Finding finding : run.findings()) {
            Level level = ruleLevel(env, finding.ruleId(), finding.severity());
            if (level == null) {
                continue;
            }
            Integer start = null;
            Integer end = null;
            if (finding.field() != null && finding.matchStart() != null) {
                Optional<TextOffsets.Span> span = TextOffsets.fromRule(texts.get(finding.field()), finding.matchStart(), finding.matchEnd());
                if (span.isPresent()) {
                    start = span.get().start();
                    end = span.get().end();
                }
            }
            found.add(new NewFinding(RULES_PACK, finding.ruleId(), level, Source.RULE, finding.field(), start, end, null, null, null, null, null,
                    finding.message(), finding.suggestion(), false));
        }
        if (env.context.cloneLeftover() != null && listing.clonedFrom() != null) {
            comparison.aligned(env.clientId, listing, env.template).ifPresent(a -> cloneFindings(env, a, listing, texts, found));
        }
        templateFindings(env, listing, found);
        takenDownFindings(alike(env, listing), found);
        boolean trademarkRan = false;
        TrademarkReason reason = unavailableReason(env);
        if (trademarks.available(env.clientId, env.context.projectId())) {
            try {
                TrademarkResult result = trademarks.evaluateListing(env.clientId, env.context.projectId(), request, env.context.defaultNiceClasses(), listing.designText());
                boolean served = result.catalogVersion() != null;
                trademarkRan = result.completeness() == Completeness.COMPLETE && served;
                reason = trademarkRan ? TrademarkReason.RAN : served ? TrademarkReason.INCOMPLETE
                        : env.context.catalogAvailability() == Context.CatalogAvailability.UNAVAILABLE ? TrademarkReason.UNAVAILABLE : TrademarkReason.WATCHLIST_ONLY;
                for (TrademarkFinding finding : result.findings()) {
                    acceptTrademark(env, hit(finding, finding.evidence().field()), result.catalogVersion(), texts, found);
                }
            } catch (PlanNotAllowedException e) {
                reason = TrademarkReason.NO_PLAN;
            } catch (TrademarkUnavailableException e) {
                reason = TrademarkReason.UNAVAILABLE;
            }
        }
        AuditStore.Pictures pictures = store.pictures(env.clientId, listing.id());
        Supplemental supplemental = new Supplemental(false, null, null, classesOf(env, request));
        boolean designRead = designFindings(env, listing.designText(), texts, found, supplemental, onThePictures(pictures));
        if (!(pictureFindings(env, pictures, found, supplemental, texts.values()) && designRead) && reason == TrademarkReason.RAN) {
            reason = TrademarkReason.INCOMPLETE;
            trademarkRan = false;
        }
        List<NewFinding> kept = kept(found, Set::of);
        boolean[] mergedKept = mergedAway(kept);
        int errors = count(kept, mergedKept, 3);
        int warnings = count(kept, mergedKept, 2);
        State state = errors > 0 ? State.ERROR : warnings > 0 ? State.WARNING : !trademarkRan ? State.INCOMPLETE : State.CLEAN;
        return new Draft(kept, trademarkRan, reason, state, texts);
    }

    // ------------------------------------------------------------------ the text printed on the product (ADR-105)

    /** The field of a finding of the text the seller says is printed on the product. */
    public static final String DESIGN_TEXT_FIELD = "design_text";

    /**
     * How the texts beside the fields are scanned: {@code strict} asks for a verified scan of each, with the catalog and the watchlist of {@code snapshot}. {@code scans}
     * is null for a listing. For a design that has no listing (ADR-124) it says whether there is anything to scan with, asked once for all of its texts; no other part
     * of that check says that a scan failed, so this one does. {@code classes} are the Nice classes of the listing, or of the product named for a design, that the
     * printed text is checked with (ADR-134); null when none are determined.
     */
    private record Supplemental(boolean strict, VerificationScan snapshot, Boolean scans, ListingClasses classes) {

        /** Whether a scan that threw means that the trademark part did not run in full. */
        boolean failureCounts() {
            return strict || scans != null;
        }

        boolean canVerify() {
            return !strict || snapshot != null;
        }
    }

    /** Whether there is a catalog or a watchlist to scan these texts with. */
    private boolean scans(Env env, Supplemental supplemental) {
        return supplemental.scans() != null ? supplemental.scans() : trademarks.available(env.clientId, env.context.projectId());
    }

    /**
     * The marks in the text printed on the product, by the path of the test of unsaved text (the catalog, both watchlists, the allowlist; nothing stored,
     * no quota). Printed text is the most brand-like use of a word: a Nice class lowers it only with a ruleset that says the classes of the product count there
     * (ADR-134), and one ordinary English word is "Nên xem" with a ruleset that has the section {@code printed_text} (ADR-114). The scanner reads it as a title;
     * the finding and its sentences say {@code design_text}. Puts the text in {@code texts}. Returns false when it could not be checked in full. The text is never
     * logged.
     */
    private boolean designFindings(Env env, String designText, Map<String, String> texts, List<NewFinding> found, Supplemental supplemental, List<String> onThePicture) {
        if (designText == null) {
            return true;
        }
        // whose phrase or name it is may be said in a field of the listing or on a picture (ADR-122, ADR-129)
        List<String> beside = Stream.concat(texts.values().stream(), onThePicture.stream()).toList();
        texts.put(DESIGN_TEXT_FIELD, designText);
        if (!scans(env, supplemental)) {
            return !supplemental.strict();
        }
        com.fasterxml.jackson.databind.node.ObjectNode fields = com.fasterxml.jackson.databind.node.JsonNodeFactory.instance.objectNode();
        fields.put("title", designText);
        try {
            TrademarkResult result = printedScan(env, supplemental, fields, beside);
            for (TrademarkFinding finding : result.findings()) {
                Hit hit = hit(finding, DESIGN_TEXT_FIELD);
                acceptTrademark(env, hit.saying(onDesign(finding.message()), onDesign(finding.suggestion())), result.catalogVersion(), texts, found);
            }
            return supplemental.strict() ? supplemental.canVerify() && verifiedScan(env, result) : result.catalogVersion() == null || result.completeness() == Completeness.COMPLETE;
        } catch (PlanNotAllowedException | TrademarkUnavailableException e) {
            // the same failure of the check of the listing already said why the trademark part did not run
            log.debug("No trademark check of the printed text ({})", e.getClass().getSimpleName());
            return !supplemental.failureCounts();
        }
    }

    /** The scan of text printed on the product: what the seller typed and what was read from a picture; {@code beside} are the other texts of the listing or design. */
    private TrademarkResult printedScan(Env env, Supplemental supplemental, JsonNode fields, Collection<String> beside) {
        CheckRequest request = new CheckRequest(env.marketplace.name(), fields);
        return supplemental.snapshot() == null ? trademarks.evaluatePrinted(env.clientId, env.context.projectId(), request, supplemental.classes(), beside)
                : supplemental.snapshot().scanPrinted(request, supplemental.classes(), beside);
    }

    /** The Nice classes the printed text of a listing is checked with (ADR-134): those its fields are checked with; null when none are determined. */
    private ListingClasses classesOf(Env env, CheckRequest request) {
        return trademarks.listingClassesOf(request, env.context.defaultNiceClasses()).orElse(null);
    }

    private boolean verifiedScan(Env env, TrademarkResult result) {
        return env.verification.context() != null && result.completeness() == Completeness.COMPLETE
                && result.failedRuleIds().isEmpty()
                && env.verification.context().catalogVersion().equals(result.catalogVersion())
                && env.context.trademarkRuleset().equals(result.rulesetVersion());
    }

    private boolean customFindings(Env env, CustomizationRow custom, List<NewFinding> found, VerificationScan snapshot) {
        if (snapshot == null) {
            return false;
        }
        boolean complete = true;
        for (String value : custom.data().values().stream().filter(Objects::nonNull).distinct().sorted().toList()) {
            if (value.isBlank()) {
                continue;
            }
            var fields = com.fasterxml.jackson.databind.node.JsonNodeFactory.instance.objectNode();
            fields.put("description", value);
            TrademarkResult result = snapshot.scan(new CheckRequest(env.marketplace.name(), fields), null);
            complete &= verifiedScan(env, result);
            for (TrademarkFinding finding : result.findings()) {
                acceptTrademark(env, hit(finding, "amazon_custom"), result.catalogVersion(), Map.of(), found);
            }
        }
        return complete;
    }

    private static String onDesign(String sentence) {
        if (sentence == null) {
            return null;
        }
        String said = sentence.replace("ở title", "ở chữ in trên thiết kế");
        return said.startsWith("title ") ? "Chữ in trên thiết kế " + said.substring("title ".length()) : said;
    }

    // ------------------------------------------------------------------ the text on the pictures (ADR-104)

    /** The field of a finding of the text on a picture: it is no field of the listing, and the finding says which picture ({@code assetId}). */
    public static final String IMAGE_OCR_FIELD = "image_ocr";
    /** The pack of the notes about a picture that was not read in full. */
    public static final String PICTURE_PACK = "image-text";
    public static final String PICTURE_UNREAD = "image_text_unread";
    public static final String PICTURE_INCOMPLETE = "image_text_incomplete";

    /**
     * What the pictures of a listing add to its findings: the marks in the text read from each, by the path of the test of unsaved text (the catalog, the
     * watchlist of the client and of the project, the allowlist; nothing stored, no quota, no model), and a WARNING for a picture that was not read in
     * full. The text is scanned as it is, as text printed on the product ({@link #printedScan}): only one ordinary English word may be lowered, to "Nên xem"
     * (ADR-114). A picture read and holding no text adds nothing. Returns false when a text could not be checked in full. The text is never logged.
     */
    private boolean pictureFindings(Env env, AuditStore.Pictures pictures, List<NewFinding> found, Supplemental supplemental, Collection<String> beside) {
        if (!picturesKept) {
            return true;
        }
        boolean complete = true;
        boolean checks = scans(env, supplemental);
        List<String> read = onThePictures(pictures);
        for (int i = 0; i < pictures.items().size(); i++) {
            AuditStore.Picture picture = pictures.items().get(i);
            String note = picture.status() == null ? PICTURE_UNREAD
                    : picture.status().equals(ImageText.Status.FAILED.name()) || picture.status().equals(ImageText.Status.INCOMPLETE.name()) ? PICTURE_INCOMPLETE : null;
            if (note != null) {
                complete &= !supplemental.strict();
                found.add(new NewFinding(PICTURE_PACK, note, Level.WARNING, Source.RULE, IMAGE_OCR_FIELD, null, null, null, null, null, null, null,
                        "Chưa đọc hết chữ trên ảnh", null, false, picture.id()));
            }
            String text = read.get(i);
            if (!checks || text.isBlank()) {
                complete &= !supplemental.strict() || text.isBlank();
                continue;
            }
            try {
                // the other pictures of the listing stand beside this one as its fields do
                List<String> around = new ArrayList<>(read);
                around.remove(i);
                around.addAll(beside);
                complete &= scanPicture(env, picture.id(), text, found, supplemental, around);
            } catch (PlanNotAllowedException | TrademarkUnavailableException e) {
                complete &= !supplemental.failureCounts();
                log.debug("No trademark check of the text on a picture ({})", e.getClass().getSimpleName());
            }
        }
        return complete;
    }

    /** The text read from each picture, in the order of the pictures; empty for one that was not read or holds no text. */
    private List<String> onThePictures(AuditStore.Pictures pictures) {
        return picturesKept ? pictures.items().stream().map(picture -> ImageText.plain(picture.text())).toList() : List.of();
    }

    private boolean scanPicture(Env env, UUID picture, String text, List<NewFinding> found, Supplemental supplemental, Collection<String> beside) {
        // a stylised font loses the spaces of a mark: the marks the text writes that way are scanned with it, written with their spaces
        Set<String> joined = ImageText.joinedForms(text);
        Set<String> splits = ImageText.splits(joined);
        Set<String> restored = supplemental.snapshot() == null
                ? trademarks.marksWrittenWithoutSpaces(env.clientId, env.context.projectId(), env.marketplace.name(), joined, splits)
                : supplemental.snapshot().restoreSpaces(joined, splits);
        String scanned = restored.isEmpty() ? text : text + "\n" + String.join("\n", restored);
        com.fasterxml.jackson.databind.node.ObjectNode fields = com.fasterxml.jackson.databind.node.JsonNodeFactory.instance.objectNode();
        fields.put("description", scanned);
        TrademarkResult result = printedScan(env, supplemental, fields, beside);
        List<NewFinding> here = new ArrayList<>();
        for (TrademarkFinding finding : result.findings()) {
            acceptTrademark(env, hit(finding, IMAGE_OCR_FIELD), result.catalogVersion(), Map.of(IMAGE_OCR_FIELD, scanned), here);
        }
        // one finding a mark and picture, the worst: a mark written without its spaces is also near to itself
        Set<String> said = new HashSet<>();
        here.stream().sorted(Comparator.comparingInt((NewFinding f) -> -f.level().weight()))
                .filter(f -> said.add(f.mark() == null ? f.identity() : f.source() + "|" + f.mark().toLowerCase(java.util.Locale.ROOT)))
                .map(f -> onPicture(f, inTheText(f, text, scanned)).ofPicture(picture))
                .forEach(found::add);
        // without a served catalog only the watchlist was asked, which is what the text of the listing gets too
        return supplemental.strict() ? supplemental.canVerify() && verifiedScan(env, result) : result.catalogVersion() == null || result.completeness() == Completeness.COMPLETE;
    }

    /** The scanner was given the text as a description; its sentences are made to say where the text is. {@code at} is where in the text read it stands. */
    private static NewFinding onPicture(NewFinding f, ImageText.Part at) {
        return new NewFinding(f.pack(), f.ruleId(), f.level(), f.source(), f.field(), at == null ? null : at.start(), at == null ? null : at.end(), f.mark(),
                f.serial(), f.catalogVersion(), f.watchlistEntry(), f.tsdrUrl(), onPicture(f.message()), onPicture(f.suggestion()), f.isNew());
    }

    /**
     * Where a finding of {@code scanned} stands in the text read from the picture (ADR-123). The marks put behind that text with their spaces are not on the
     * picture: such a finding stands where the mark is written without them. Null when that is not known.
     */
    private static ImageText.Part inTheText(NewFinding f, String text, String scanned) {
        if (f.spanStart() == null || f.spanEnd() == null) {
            return null;
        }
        if (f.spanStart() < text.length()) {
            return new ImageText.Part(f.spanStart(), Math.min(f.spanEnd(), text.length()));
        }
        int from = scanned.lastIndexOf('\n', f.spanStart() - 1) + 1;
        int to = scanned.indexOf('\n', f.spanStart());
        return ImageText.glued(text, scanned.substring(from, to < 0 ? scanned.length() : to)).orElse(null);
    }

    private static String onPicture(String sentence) {
        if (sentence == null) {
            return null;
        }
        String said = sentence.replace("ở description", "ở chữ trên ảnh");
        return said.startsWith("description ") ? "Chữ trên ảnh " + said.substring("description ".length()) : said;
    }

    // ------------------------------------------------------------------ the pictures a marketplace took down (ADR-119)

    /** The pack of the findings about a picture that is, or looks like, one that was taken down. */
    public static final String TAKEDOWN_PACK = "taken-down-designs";
    public static final String TAKEN_DOWN_SAME = "taken_down_same";
    public static final String TAKEN_DOWN_NEAR = "taken_down_near";
    /** The field of such a finding: the picture itself, which the finding names ({@code assetId}). */
    public static final String PICTURE_FIELD = "picture";
    private static final java.time.format.DateTimeFormatter TAKEN_DOWN_DAY = java.time.format.DateTimeFormatter.ofPattern("dd/MM/yyyy");
    private static final java.util.regex.Pattern DAY = java.util.regex.Pattern.compile("[0-9]{2}/[0-9]{2}/[0-9]{4}");

    /** The pictures of the listing that are, or look like, one of the same client that was taken down. */
    private List<TakenDownDesigns.Compared> alike(Env env, Listing listing) {
        TakenDownDesigns designs = takenDown.getIfAvailable();
        return designs == null ? List.of() : designs.ofListing(env.clientId, listing.id()).stream().filter(TakenDownDesigns.Compared::alike).toList();
    }

    private static String signature(List<TakenDownDesigns.Compared> alike) {
        return String.join(",", alike.stream().map(one -> one.pictureId() + " " + one.state() + " " + one.entry()).toList());
    }

    /** The same picture is to be fixed first, and blocks "ready to export" like any finding of that level; one that looks like it is only shown. */
    private static void takenDownFindings(List<TakenDownDesigns.Compared> alike, List<NewFinding> found) {
        for (TakenDownDesigns.Compared one : alike) {
            boolean same = one.state() == TakenDownDesigns.State.SAME;
            found.add(new NewFinding(TAKEDOWN_PACK, same ? TAKEN_DOWN_SAME : TAKEN_DOWN_NEAR, same ? Level.ERROR : Level.WARNING, Source.RULE, PICTURE_FIELD, null,
                    null, null, null, null, null, null, (same ? "Giống thiết kế đã bị gỡ ngày " : "Gần giống thiết kế đã bị gỡ ngày ")
                    + TAKEN_DOWN_DAY.format(one.takenDownOn()), null, false, one.pictureId(), one.entry()));
        }
    }

    /** The day in the stored sentence of such a finding, for a screen that says it in another language. */
    public static Optional<java.time.LocalDate> takenDownDay(String message) {
        java.util.regex.Matcher day = DAY.matcher(message == null ? "" : message);
        return day.find() ? Optional.of(java.time.LocalDate.parse(day.group(), TAKEN_DOWN_DAY)) : Optional.empty();
    }

    // ------------------------------------------------------------------ a design before any listing (ADR-111)

    /**
     * The run of a design checked before any listing exists (ADR-111): the context of its project (the watchlists of the client and the project, the
     * allowlist of the project's rule profile) and the scanner of the marketplace the design is for. There is no account, template, listing rule or strict
     * verification.
     */
    public Env designEnv(UUID clientId, Marketplace marketplace, Context context) {
        RuleProfiles ruleProfiles = context.projectId() == null ? null : profiles.getIfAvailable();
        RuleProfiles.View profile = ruleProfiles == null ? null : ruleProfiles.view(clientId, context.projectId());
        return new Env(clientId, null, marketplace, null, Set.of(), context, Map::of, profile, null, new StrictTrademarkVerification.AuditInput(false, null));
    }

    /**
     * What the check of a design found (ADR-111): the findings, worst first, whether the trademark part ran in full over the texts there are ({@code false} when no
     * catalog is served or a scan was not complete) and whether the check is complete, for which the picture must also have been read in full. A design whose check
     * is not complete is never "Ổn".
     */
    public record DesignDraft(List<NewFinding> findings, boolean trademarkRan, boolean complete) {
    }

    /**
     * Checks a design that has no listing (ADR-111) by the two paths a listing's design goes through: the text the person typed as the text printed on the
     * product (ADR-105, field {@code design_text}) and the text read from the picture (ADR-104, field {@code image_ocr}, the finding naming {@code pictureId}).
     * The same scanner, rules, allowlist and watchlists, nothing stored, counted or logged.
     *
     * @param pictureStatus the status of the reading ({@code DONE}, {@code EMPTY}, {@code INCOMPLETE}, {@code FAILED}), null when it was not read
     */
    public DesignDraft checkDesign(Env env, String typedText, UUID pictureId, String pictureStatus, String pictureText) {
        return checkDesign(env, typedText, pictureId, pictureStatus, pictureText, null);
    }

    /** The same for a design whose product a person named (ADR-134): {@code product} are its classes, null when none was named. */
    public DesignDraft checkDesign(Env env, String typedText, UUID pictureId, String pictureStatus, String pictureText, ListingClasses product) {
        Map<String, String> texts = new LinkedHashMap<>();
        List<NewFinding> found = new ArrayList<>();
        Supplemental design = ofDesign(env, product);
        boolean typed = designFindings(env, typedText, texts, found, design, List.of(ImageText.plain(pictureText)));
        boolean picture = pictureFindings(env, new AuditStore.Pictures(null, List.of(new AuditStore.Picture(pictureId, pictureStatus, pictureText))), found, design,
                texts.values());
        boolean read = ImageText.hasConfidentText(pictureStatus, pictureText);
        // without a served catalog only the watchlists were asked: a listing in that case is not clean either (TrademarkReason.WATCHLIST_ONLY)
        boolean served = design.scans() && env.context.catalogVersion() != null;
        return new DesignDraft(kept(found, Set::of), typed && picture && served, typed && picture && served && read);
    }

    private Supplemental ofDesign(Env env, ListingClasses product) {
        try {
            VerificationScan scan = trademarks.designScan(env.clientId, env.context.projectId(), env.marketplace.name()).orElse(null);
            return new Supplemental(false, scan, scan != null, product);
        } catch (PlanNotAllowedException | TrademarkUnavailableException e) {
            // a text that has to be scanned meets the same again and says so; a design without any text needs no scan
            return new Supplemental(false, null, true, product);
        }
    }

    /** A finding of the scanner as the rules of the workspace take it. */
    private static Hit hit(TrademarkFinding finding, String field) {
        Evidence evidence = finding.evidence();
        boolean lowered = evidence.riskAdjustments().stream().anyMatch(a -> loweredToInformation(a.reason().code()));
        WatchlistMatch watchlist = evidence.watchlist();
        UUID entry = null;
        if (watchlist != null) {
            try {
                entry = UUID.fromString(watchlist.entryId());
            } catch (IllegalArgumentException e) {
                entry = null;
            }
        }
        String url = evidence.sourceLinks().isEmpty() ? null : evidence.sourceLinks().get(0).url();
        return new Hit(finding.ruleId(), finding.risk(), Source.valueOf(finding.source().name()), field, evidence.start(), evidence.end(),
                evidence.matchedMark(), watchlist != null ? watchlist.mark() : evidence.matchedMark(),
                watchlist != null ? watchlist.serialNumber() : serial(evidence.sourceIds()), entry, url, finding.message(), finding.suggestion(), lowered);
    }

    /**
     * The findings of one listing rule that come with a fix the rule engine has verified against the whole ruleset (ADR-014), under this run's content scope: what
     * a bulk "apply the rule's suggestion" applies (ADR-073 §6). Nothing is stored or counted.
     */
    public List<Finding> verifiedFixes(Env env, Listing listing, String ruleId) {
        RuleRun run = checks.evaluate(env.clientId, new CheckRequest(env.marketplace.name(), listing.fields()), CheckScope.content(env.scopeFields));
        return run.findings().stream().filter(f -> f.ruleId().equals(ruleId) && f.fix() != null && f.field() != null).toList();
    }

    /** Every finding of the listing rules that comes with a fix the rule engine verified (ADR-014), one rule run: what the Workbench offers as "apply the suggestion" (ADR-081 §2.8). */
    public List<Finding> verifiedFixes(Env env, Listing listing) {
        RuleRun run = checks.evaluate(env.clientId, new CheckRequest(env.marketplace.name(), listing.fields()), CheckScope.content(env.scopeFields));
        return run.findings().stream().filter(f -> f.fix() != null && f.field() != null).toList();
    }

    /** The result of {@link #evaluate}: the findings (worst first), whether the trademark part ran in full and why not, the state it would give, and the text of each field. */
    public record Draft(List<NewFinding> findings, boolean trademarkRan, TrademarkReason trademarkReason, State state, Map<String, String> texts) {
    }

    /** The level a finding of a rule has in this run, or null when it is not reported: ERROR and WARNING as ever, or the project's level (OFF is not reported). */
    private static Level ruleLevel(Env env, String ruleId, Severity severity) {
        if (env.profile == null) {
            return severity == Severity.ERROR ? Level.ERROR : severity == Severity.WARNING ? Level.WARNING : null;
        }
        return profileLevel(env, RuleCatalog.LISTING_PACK, env.marketplace.name(), ruleId, levelOf(severity));
    }

    // ------------------------------------------------------------------ the rules

    private void ruleFindings(Env env, CheckRequest request, CheckResult result, Map<String, String> texts, List<NewFinding> found) {
        // with a rule profile (ADR-067) every severity is read and the project's level decides; without one only ERROR and WARNING are, as ever
        List<CheckResult.FindingView> problems = result.findings().stream()
                .filter(f -> env.profile != null || f.severity() == Severity.ERROR || f.severity() == Severity.WARNING)
                .filter(f -> env.profile == null || profileLevel(env, RuleCatalog.LISTING_PACK, env.marketplace.name(), f.ruleId(), levelOf(f.severity())) != null)
                .toList();
        List<Finding> positioned = new ArrayList<>();
        if (problems.stream().anyMatch(f -> f.value() != null && f.field() != null)) {
            // the check API does not carry a position; the rule engine run that stores nothing does
            RuleRun run = checks.evaluate(env.clientId, request);
            positioned.addAll(run.findings());
        }
        Set<Integer> used = new HashSet<>();
        for (CheckResult.FindingView problem : problems) {
            Integer start = null;
            Integer end = null;
            if (problem.value() != null && problem.field() != null) {
                for (int i = 0; i < positioned.size(); i++) {
                    Finding candidate = positioned.get(i);
                    if (!used.contains(i) && candidate.matchStart() != null && candidate.ruleId().equals(problem.ruleId())
                            && Objects.equals(candidate.field(), problem.field()) && Objects.equals(candidate.value(), problem.value())) {
                        used.add(i);
                        Optional<TextOffsets.Span> span = TextOffsets.fromRule(texts.get(problem.field()), candidate.matchStart(), candidate.matchEnd());
                        if (span.isPresent()) {
                            start = span.get().start();
                            end = span.get().end();
                        }
                        break;
                    }
                }
            }
            Level level = env.profile == null ? (problem.severity() == Severity.ERROR ? Level.ERROR : Level.WARNING)
                    : profileLevel(env, RuleCatalog.LISTING_PACK, env.marketplace.name(), problem.ruleId(), levelOf(problem.severity()));
            found.add(new NewFinding(RULES_PACK, problem.ruleId(), level, Source.RULE,
                    problem.field(), start, end, null, null, null, null, null, problem.message(), problem.suggestion(), false));
        }
    }

    // ------------------------------------------------------------------ the project's rule profile (ADR-067)

    private static RuleLevel levelOf(Severity severity) {
        return RuleLevel.of(severity);
    }

    /**
     * The level a finding of a rule carries in this project, or null when the project turned the rule off. A rule the catalog does not know keeps the
     * level its ruleset gave it. Never asked for a trademark finding: the scanner's level is not read from a profile.
     */
    private static Level profileLevel(Env env, String pack, String marketplace, String ruleId, RuleLevel own) {
        RuleLevel level = env.profile.level(pack, marketplace, ruleId).orElse(own);
        return switch (level) {
            case OFF -> null;
            case INFO -> Level.INFO;
            case WARNING -> Level.WARNING;
            case ERROR -> Level.ERROR;
        };
    }

    // ------------------------------------------------------------------ the requirements of the account's template (ADR-071)

    /**
     * The findings of the three rules made from the template's own requirements, from the stored requirements of its version (never from the file): a required
     * column left empty, a value outside the column's list, a conditional column left empty. The level of each is the project's (default ERROR, ERROR, OFF).
     * Nothing is added when the template has no requirements, and the level of a rule the project turned off is not reported.
     */
    private void templateFindings(Env env, Listing listing, List<NewFinding> found) {
        if (env.requirements == null) {
            return;
        }
        found.addAll(TemplateChecks.evaluate(env.requirements, env.template, listing, ruleId -> templateLevel(env, ruleId)));
    }

    /** The level a rule of the pack {@code template-requirements} has in this run: the project's profile when there is one, else the default of the rule. */
    private static Level templateLevel(Env env, String ruleId) {
        RuleLevel own = TemplateFinding.CONDITIONAL_REVIEW.equals(ruleId) ? RuleLevel.OFF : RuleLevel.ERROR;
        RuleLevel level = env.profile == null ? own : env.profile.level(TemplateFinding.PACK, env.marketplace.name(), ruleId).orElse(own);
        return switch (level) {
            case OFF -> null;
            case INFO -> Level.INFO;
            case WARNING -> Level.WARNING;
            case ERROR -> Level.ERROR;
        };
    }

    /** The legacy {@code required_fields} findings that the template's own finding of the same field says again: counted once (ADR-071 §5). */
    private static boolean[] mergedAway(List<NewFinding> findings) {
        return TemplateMerge.mergedAway(findings, NewFinding::ruleId, NewFinding::field, f -> f.level().weight());
    }

    private static int count(List<NewFinding> findings, boolean[] merged, int weight) {
        int total = 0;
        for (int i = 0; i < findings.size(); i++) {
            if (!merged[i] && findings.get(i).level().weight() == weight) {
                total++;
            }
        }
        return total;
    }

    // ------------------------------------------------------------------ the comparison with the original (ADR-039 §4)

    /**
     * The values of the original that a clone still states, from the pack {@code clone-leftover}: a WARNING each, with the span of the old value in the
     * stored text of its field. It adds findings and changes none: the rule findings above are exactly what the check API gives.
     */
    private void cloneFindings(Env env, ListingComparison.Alignment alignment, Listing listing, Map<String, String> texts, List<NewFinding> found) {
        Level level = env.profile == null ? Level.WARNING
                : profileLevel(env, CloneLeftoverPack.PACK, RuleCatalog.ANY, CloneLeftoverPack.RULE_ID, RuleLevel.WARNING);
        if (level == null) {
            return;
        }
        for (CloneLeftoverFinder.Leftover leftover : cloneLeftovers.find(env.marketplace, alignment, listing, texts)) {
            found.add(new NewFinding(CloneLeftoverPack.PACK, CloneLeftoverPack.RULE_ID, level, Source.RULE, leftover.field(), leftover.start(),
                    leftover.end(), null, null, null, null, null, leftover.message(), leftover.suggestion(), false));
        }
    }

    // ------------------------------------------------------------------ the trademark part

    private void trademarkFindings(Env env, TrademarkCheckResult result, Map<String, String> texts, List<NewFinding> found) {
        for (TrademarkCheckResult.FindingView finding : result.findings()) {
            String mark = finding.watchlistEntry() != null ? finding.watchlistEntry().mark() : finding.mark();
            String serial = finding.watchlistEntry() != null ? finding.watchlistEntry().serialNumber() : serial(finding.sourceIds());
            String url = finding.sourceLinks().isEmpty() ? null : finding.sourceLinks().get(0).url();
            UUID entry = finding.watchlistEntry() == null ? null : finding.watchlistEntry().entryId();
            acceptTrademark(env, new Hit(finding.ruleId(), finding.risk(), Source.valueOf(finding.source().name()), finding.field(), finding.start(),
                    finding.end(), finding.mark(), mark, serial, entry, url, finding.message(), finding.suggestion(),
                    finding.riskAdjustments().stream().anyMatch(a -> loweredToInformation(a.reason()))), result.catalogVersion(), texts, found);
        }
    }

    /** One trademark finding as the two scans give it, before the rules of the workspace look at it: {@code catalogMark} is the mark of the catalog, {@code mark} what is shown. */
    private record Hit(String ruleId, RiskLevel risk, Source source, String field, int start, int end, String catalogMark, String mark, String serial,
                       UUID watchlistEntry, String url, String message, String suggestion, boolean lowered) {

        Hit saying(String newMessage, String newSuggestion) {
            return new Hit(ruleId, risk, source, field, start, end, catalogMark, mark, serial, watchlistEntry, url, newMessage, newSuggestion, lowered);
        }
    }

    /** The reasons that make a LOW finding information rather than nothing: what the listing is (ADR-082) or what the words are (ADR-130, ADR-138, ADR-139). */
    public static boolean loweredToInformation(String reason) {
        return AdjustmentReason.COMMON_WORD.code().equals(reason) || AdjustmentReason.OUTSIDE_PRODUCT_CLASSES.code().equals(reason)
                || AdjustmentReason.ORDINARY_WORD.code().equals(reason) || AdjustmentReason.ORDINARY_PHRASE.code().equals(reason)
                || AdjustmentReason.OTHER_SENSE.code().equals(reason) || AdjustmentReason.HISTORIC_NAME.code().equals(reason)
                || AdjustmentReason.SUPPLY_NAME.code().equals(reason);
    }

    /** What an audit keeps of what it found: the information findings capped (ADR-130), then the worst first and at most {@code max-findings}. */
    private List<NewFinding> kept(List<NewFinding> found, Supplier<Set<String>> spokenOf) {
        return kept(found, spokenOf, 0);
    }

    private List<NewFinding> kept(List<NewFinding> found, Supplier<Set<String>> spokenOf, int omitted) {
        List<NewFinding> capped = found;
        OptionalInt examples = trademarks.informationExamples();
        if (examples.isPresent() && (omitted > 0 || found.stream().filter(f -> f.level() == Level.INFO && TRADEMARK_PACK.equals(f.pack())).count() > examples.getAsInt())) {
            Set<String> names = spokenOf.get();
            capped = InformationFindings.capped(found, examples.getAsInt(), omitted, mark -> names.contains("A:" + normalizer.normalizeMark(mark))
                    || names.contains("C:" + mark.toLowerCase(java.util.Locale.ROOT)));
        }
        return capped.stream().sorted(Comparator.comparingInt((NewFinding f) -> -f.level().weight())).limit(properties.maxFindings()).toList();
    }

    /** What the audit and the test of unsaved text both do with a trademark finding: HIGH and MEDIUM only, the project's allowlist, the span in the stored text. */
    private void acceptTrademark(Env env, Hit hit, String catalogVersion, Map<String, String> texts, List<NewFinding> found) {
        // ADR-082 §1.2: with noise reduction on, a finding the listing's classes lowered to LOW is kept as INFO: in the panel, never marked, blocking or
        // alerted. Every other LOW finding is left out as before
        boolean info = hit.risk() == RiskLevel.LOW && hit.lowered() && trademarks.reducesNoise();
        if (!info && hit.risk() != RiskLevel.HIGH && hit.risk() != RiskLevel.MEDIUM) {
            return;
        }
        // ADR-067 §4: a catalog mark the project allows (with a reason and a history) is not reported for this project. Nothing else about a
        // trademark finding is read from the profile: its level is the scanner's, and a watchlist entry is never skipped. A name of the lists of
        // well-known names (ADR-115) is allowed the same way
        if (env.profile != null && hit.watchlistEntry() == null && (hit.source() == Source.CATALOG || RuleIds.FAMOUS_NAME.equals(hit.ruleId())) && hit.catalogMark() != null
                && env.profile.allows(normalizer.normalizeMark(hit.catalogMark()))) {
            return;
        }
        Integer start = null;
        Integer end = null;
        String text = hit.field() == null ? null : texts.get(hit.field());
        if (text != null) {
            Optional<TextOffsets.Span> span = TextOffsets.fromCanonical(text, hit.start(), hit.end());
            if (span.isPresent()) {
                start = span.get().start();
                end = span.get().end();
            }
        }
        found.add(new NewFinding(TRADEMARK_PACK, hit.ruleId(), info ? Level.INFO : hit.risk() == RiskLevel.HIGH ? Level.HIGH : Level.MEDIUM, hit.source(),
                hit.field(), start, end, hit.mark(), hit.serial(), hit.source() == Source.CATALOG ? catalogVersion : null, hit.watchlistEntry(),
                hit.url(), hit.message(), hit.suggestion(), false));
    }

    private static String serial(List<String> sourceIds) {
        for (String id : sourceIds) {
            int colon = id.indexOf(':');
            if (colon > 0 && id.startsWith("uspto:") && colon < id.length() - 1) {
                return id.substring(colon + 1);
            }
        }
        return null;
    }

    // ------------------------------------------------------------------ what is new (ADR-035)

    /**
     * A risk is new when the catalog mark or the watchlist entry behind it was not in what this listing's previous audit used, by the rules of
     * ADR-035 ({@link ReauditBaselines}). A listing never audited has nothing to compare with: everything is known. A new risk stays new while
     * the listing's text is unchanged and nobody has marked it seen, so the next audit does not clear it before anyone looked.
     */
    private List<NewFinding> markNew(Env env, Listing listing, StoredAudit prior, String inputHash, List<NewFinding> found, String catalogVersion,
                                     String watchlistVersion) {
        if (prior == null) {
            return found;
        }
        Set<String> marks = new LinkedHashSet<>();
        for (NewFinding f : found) {
            if (f.source() == Source.CATALOG && f.mark() != null) {
                marks.add(normalizer.normalizeMark(f.mark()));
            }
        }
        ReauditBaselines.Baseline baseline = baselines.since(env.clientId, prior.auditedAt(), prior.catalogVersion(), prior.watchlistVersion(),
                catalogVersion, watchlistVersion, marks, found.stream().anyMatch(f -> f.watchlistEntry() != null) ? env.entryTimes.get() : Map.of());
        Set<String> priorNew = new HashSet<>();
        if (prior.inputHash().equals(inputHash) && prior.ackAt() == null) {
            for (StoredFinding f : store.findings(env.clientId, listing.id())) {
                if (f.isNew()) {
                    priorNew.add(f.identity());
                }
            }
        }
        List<NewFinding> marked = new ArrayList<>(found.size());
        for (NewFinding f : found) {
            boolean fresh = false;
            if (f.source() == Source.CATALOG && f.mark() != null) {
                fresh = !baseline.catalogMarkKnown().test(normalizer.normalizeMark(f.mark()));
            } else if (f.source() == Source.WATCHLIST && f.watchlistEntry() != null) {
                fresh = !baseline.watchlistEntryKnown().test(f.watchlistEntry());
            }
            // a finding that only informs (ADR-082) is never news
            marked.add(f.withNew(f.level() != Level.INFO && (fresh || priorNew.contains(f.identity()))));
        }
        return marked;
    }

    /** True when every new risk of this audit was already new in the previous one, so the person already has the news about it. */
    private boolean stillTheSameNewRisks(StoredAudit prior, String inputHash, List<NewFinding> findings) {
        if (prior == null || prior.state() != State.NEW_RISK || !prior.inputHash().equals(inputHash)) {
            return false;
        }
        Set<String> before = new HashSet<>();
        for (StoredFinding f : store.findings(prior.clientId(), prior.listingId())) {
            if (f.isNew()) {
                before.add(f.identity());
            }
        }
        return findings.stream().filter(NewFinding::isNew).allMatch(f -> before.contains(f.identity()));
    }

    /** The findings of a listing by identity, newest audit; for a test and the page. */
    static Map<String, StoredFinding> byIdentity(List<StoredFinding> findings) {
        Map<String, StoredFinding> map = new LinkedHashMap<>();
        findings.forEach(f -> map.putIfAbsent(f.identity(), f));
        return map;
    }
}
