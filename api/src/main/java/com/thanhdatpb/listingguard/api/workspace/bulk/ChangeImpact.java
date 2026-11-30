package com.thanhdatpb.listingguard.api.workspace.bulk;

import com.thanhdatpb.listingguard.api.check.CheckRequest;
import com.thanhdatpb.listingguard.api.trademark.TrademarkCheckService;
import com.thanhdatpb.listingguard.api.trademark.TrademarkRulesets;
import com.thanhdatpb.listingguard.api.trademark.watchlist.WatchlistModels.EntryInput;
import com.thanhdatpb.listingguard.api.trademark.watchlist.WatchlistService;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess.Actor;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceListings;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.SellerAccount;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.WorkspaceException;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.Marketplace;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditModels.StoredAudit;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditStore;
import com.thanhdatpb.listingguard.api.workspace.profile.RuleCatalog;
import com.thanhdatpb.listingguard.api.workspace.profile.RuleEntry;
import com.thanhdatpb.listingguard.api.workspace.profile.RuleLevel;
import com.thanhdatpb.listingguard.api.workspace.profile.RuleProfileService;
import com.thanhdatpb.listingguard.api.workspace.profile.RuleProfiles;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectPermissions.Operation;
import com.thanhdatpb.listingguard.api.workspace.queue.QueueEnabled;
import com.thanhdatpb.listingguard.api.workspace.queue.QueueModels.Exposure;
import com.thanhdatpb.listingguard.api.workspace.queue.QueueProperties;
import com.thanhdatpb.listingguard.api.workspace.queue.QueueStore;
import com.thanhdatpb.listingguard.trademark.TrademarkFinding;
import com.thanhdatpb.listingguard.trademark.TrademarkScanner;
import com.thanhdatpb.listingguard.trademark.normalize.TextNormalizer;
import com.thanhdatpb.listingguard.trademark.watchlist.Watchlist;
import com.thanhdatpb.listingguard.trademark.watchlist.WatchlistEntry;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

/**
 * The figures two changes that exist already would come to, shown before they are saved (ADR-073 §5): how many listings of a project a new watchlist entry would
 * report, and how many findings a new level of a rule would move. Both only read: they change nothing of how the watchlist or the profile is saved. The count of a
 * watchlist entry is the watchlist rule of the scanner alone, with no catalog, over at most {@code preview-max-listings} listings.
 */
@Service
@QueueEnabled
public class ChangeImpact {

    private static final Logger log = LoggerFactory.getLogger(ChangeImpact.class);

    private final WorkspaceAccess access;
    private final WorkspaceListings listings;
    private final AuditStore audits;
    private final QueueStore store;
    private final QueueProperties properties;
    private final TrademarkCheckService trademarks;
    private final WatchlistService watchlists;
    private final TrademarkScanner scanner;
    private final TextNormalizer normalizer;
    private final ObjectProvider<RuleProfileService> profileService;
    private final ObjectProvider<RuleProfiles> profiles;
    private final ObjectProvider<RuleCatalog> catalog;

    public ChangeImpact(WorkspaceAccess access, WorkspaceListings listings, AuditStore audits, QueueStore store, QueueProperties properties,
                        TrademarkCheckService trademarks, WatchlistService watchlists, TrademarkRulesets rulesets, ObjectProvider<RuleProfileService> profileService,
                        ObjectProvider<RuleProfiles> profiles, ObjectProvider<RuleCatalog> catalog) {
        this.access = access;
        this.listings = listings;
        this.audits = audits;
        this.store = store;
        this.properties = properties;
        this.trademarks = trademarks;
        this.watchlists = watchlists;
        this.scanner = TrademarkScanner.withoutCatalog(rulesets.ruleset());
        this.normalizer = new TextNormalizer(rulesets.ruleset().normalization());
        this.profileService = profileService;
        this.profiles = profiles;
        this.catalog = catalog;
    }

    /** One listing a new entry would report, and the field it would be reported in. */
    public record WatchHit(UUID listingId, String sku, String accountName, String field) {
    }

    /**
     * What a new entry of a project's watchlist would report.
     *
     * @param alreadyListed a form of the entry is already on the watchlist the project's listings are scanned with: nothing new would be reported
     * @param inProject     the live listings of the project (or of the account); more than the limit means nothing was read
     * @param newRisk       listings that would be reported as a new risk: audited before, so the next audit compares
     * @param neverAudited  listings that would be reported but have no audit yet, so nothing would be called new
     */
    public record WatchImpact(String mark, boolean alreadyListed, long inProject, boolean tooMany, int listings, int newRisk, int neverAudited, int sets,
                              int children, Map<Exposure, Integer> setsByExposure,
                              Map<Exposure, Integer> rowsByExposure, List<WatchHit> sample) {
    }

    /**
     * @param accountId one account of the project, or null for the whole project
     * @throws WorkspaceException {@code forbidden}, {@code listing.unknown}, {@code watch.mark} when the entry cannot be one of a watchlist
     */
    public WatchImpact watchlist(Actor actor, UUID projectId, UUID accountId, String mark, List<String> aliases) {
        if (!access.projects().canView(actor, projectId)) {
            throw new WorkspaceException("listing.unknown");
        }
        if (!access.projects().can(actor, Operation.MANAGE_WATCHLIST, projectId, null)) {
            throw new WorkspaceException("forbidden");
        }
        Map<UUID, SellerAccount> accounts = new HashMap<>();
        access.accounts(actor).stream().filter(a -> projectId.equals(a.projectId())).forEach(a -> accounts.put(a.id(), a));
        if (accountId != null && !accounts.containsKey(accountId)) {
            throw new WorkspaceException("listing.unknown");
        }
        List<EntryInput> entry = WatchlistService.clean(List.of(new EntryInput(mark, aliases, List.of(), null, null, true)));
        if (!watchlists.validate(entry).isEmpty()) {
            throw new WorkspaceException("watch.mark");
        }
        EntryInput clean = entry.get(0);
        Set<String> forms = new LinkedHashSet<>();
        forms.add(normalizer.normalizeMark(clean.mark()));
        clean.aliases().forEach(alias -> forms.add(normalizer.normalizeMark(alias)));
        boolean listed = watchlists.activeFor(actor.clientId(), projectId).watchlist().entries().stream().anyMatch(existing -> {
            if (forms.contains(normalizer.normalizeMark(existing.mark()))) {
                return true;
            }
            return existing.aliases().stream().anyMatch(alias -> forms.contains(normalizer.normalizeMark(alias)));
        });
        long inProject = store.countProjectListings(actor.clientId(), projectId, accountId);
        if (listed || inProject > properties.previewMaxListings()) {
            return new WatchImpact(clean.mark(), listed, inProject, !listed, 0, 0, 0, 0, 0, Map.of(), Map.of(), List.of());
        }
        List<UUID> ids = store.projectListings(actor.clientId(), projectId, accountId, properties.previewMaxListings());
        Map<UUID, Listing> found = listings.findMany(actor.clientId(), ids);
        Map<UUID, StoredAudit> audited = audits.audits(actor.clientId(), ids);
        Watchlist only = new Watchlist(watchlists.settings(),
                List.of(new WatchlistEntry(UUID.randomUUID().toString(), clean.mark(), clean.aliases(), List.of(), null, null)));
        List<WatchHit> hits = new ArrayList<>();
        Map<String, Listing> units = new java.util.LinkedHashMap<>();
        int fresh = 0;
        int never = 0;
        int children = 0;
        for (UUID id : ids) {
            Listing listing = found.get(id);
            SellerAccount account = listing == null ? null : accounts.get(listing.accountId());
            if (account == null) {
                continue;
            }
            String field;
            try {
                field = scanner.scan(trademarks.scanInput(new CheckRequest(account.marketplace().name(), listing.fields())), only).findings().stream()
                        .filter(f -> f.evidence().watchlist() != null).map(TrademarkFinding::evidence).map(e -> e.field()).findFirst().orElse(null);
            } catch (RuntimeException e) {
                // the listing is client data: only its id and the kind of failure are logged
                log.debug("Watchlist impact: listing {} was not read ({})", id, e.getClass().getSimpleName());
                continue;
            }
            if (field == null) {
                continue;
            }
            hits.add(new WatchHit(id, listing.sku(), account.name(), field));
            if (audited.containsKey(id)) {
                fresh++;
            } else {
                never++;
            }
            String family = account.marketplace() == Marketplace.AMAZON && listing.parentSku() != null ? listing.parentSku() : listing.sku();
            units.putIfAbsent(account.id() + "|" + family, listing);
            children += listing.parentSku() != null || account.marketplace() != Marketplace.AMAZON ? 1 : 0;
        }
        Map<Exposure, Integer> exposure = new EnumMap<>(Exposure.class);
        // a child follows the status of its set
        units.values().forEach(listing -> exposure.merge(Exposure.of(listing.status()), 1, Integer::sum));
        Map<Exposure, Integer> rowsBy = new EnumMap<>(Exposure.class);
        hits.forEach(hit -> rowsBy.merge(Exposure.of(found.get(hit.listingId()).status()), 1, Integer::sum));
        return new WatchImpact(clean.mark(), false, inProject, false, hits.size(), fresh, never, units.size(), children, exposure, rowsBy,
                hits.stream().limit(properties.sampleRows()).toList());
    }

    /**
     * What a new level of a rule would move among the stored findings of a project.
     *
     * @param changing    stored findings whose level would change (a rule turned off: they would go away)
     * @param newlyHeld   listings with no error now that would have one, so the gate would hold them back
     * @param released    listings whose errors are all this rule's, so the gate would let them go
     * @param offNow      the rule is off, so no finding of it is stored and the number is known only after the next audit
     */
    public record RuleImpact(RuleEntry entry, RuleLevel from, RuleLevel to, long findings, long changing, long listings, long sets, long newlyHeld,
                             long released, boolean offNow) {
    }

    /** @throws WorkspaceException {@code forbidden}, {@code listing.unknown}, {@code rules.rule.unknown}, {@code rules.level.invalid}, {@code rules.rule.locked} */
    public RuleImpact rule(Actor actor, UUID projectId, String ruleKey, String levelText) {
        RuleProfileService service = profileService.getIfAvailable();
        RuleProfiles view = profiles.getIfAvailable();
        RuleCatalog rules = catalog.getIfAvailable();
        if (service == null || view == null || rules == null || !access.projects().canView(actor, projectId)) {
            throw new WorkspaceException("listing.unknown");
        }
        if (!service.mayManage(actor, projectId)) {
            throw new WorkspaceException("forbidden");
        }
        RuleEntry entry = rules.find(ruleKey == null ? "" : ruleKey.strip()).orElseThrow(() -> new WorkspaceException("rules.rule.unknown"));
        if (entry.locked()) {
            throw new WorkspaceException("rules.rule.locked");
        }
        RuleLevel to = RuleLevel.parse(levelText).filter(entry::allows).orElseThrow(() -> new WorkspaceException("rules.level.invalid"));
        RuleLevel from = view.viewForDisplay(actor.clientId(), projectId).effective(entry).level();
        List<QueueStore.RuleFindings> rows = store.ruleFindings(actor.clientId(), projectId, entry.pack(), entry.marketplace(), entry.ruleId());
        String code = to.name().toLowerCase(java.util.Locale.ROOT);
        long findings = 0;
        long changing = 0;
        long listingsOfRule = 0;
        long sets = 0;
        long held = 0;
        long released = 0;
        for (QueueStore.RuleFindings row : rows) {
            findings += row.findings();
            if (!row.level().equals(code)) {
                changing += row.findings();
                listingsOfRule += row.listings();
                sets += row.sets();
                if (to == RuleLevel.ERROR) {
                    held += row.noError();
                } else if ("error".equals(row.level())) {
                    released += row.onlyThisRule();
                }
            }
        }
        return new RuleImpact(entry, from, to, findings, from == to ? 0 : changing, from == to ? 0 : listingsOfRule, from == to ? 0 : sets,
                from == to ? 0 : held, from == to ? 0 : released, from == RuleLevel.OFF);
    }
}
