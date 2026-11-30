package com.thanhdatpb.listingguard.api.workspace.queue;

import com.thanhdatpb.listingguard.api.trademark.TrademarkRulesets;
import com.thanhdatpb.listingguard.api.trademark.tsdr.TsdrStatusStore;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess.Actor;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.SellerAccount;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.WorkspaceException;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditModels.StoredFinding;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditStore;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditTypes.Source;
import com.thanhdatpb.listingguard.api.workspace.profile.RuleCatalog;
import com.thanhdatpb.listingguard.api.workspace.profile.RuleEntry;
import com.thanhdatpb.listingguard.api.workspace.profile.RuleProfileProperties;
import com.thanhdatpb.listingguard.api.workspace.profile.RuleProfiles;
import com.thanhdatpb.listingguard.api.workspace.requirements.TemplateFinding;
import com.thanhdatpb.listingguard.trademark.normalize.TextNormalizer;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

/**
 * Why a finding is what it is (ADR-073 §7): the rule and where it comes from, the level it has in the project and why, what the catalog and the watchlist say
 * of a trademark, what the template says of a column, and what the project's people said about the rule. It reads one finding of a listing the person may see,
 * or, for a group of the queue, one of the group's findings without its listing; it shows no text of a listing.
 */
@Service
@QueueEnabled
public class EvidenceService {

    private static final int RECENT = 5;

    /** What a catalog and the TSDR overlay say of a mark. The catalog keeps no owner and no filing date; the official page of the serial has both. */
    public record Trademark(String mark, String serial, String catalogStatus, List<Integer> classes, String sourceId, String catalogVersion, String officialUrl,
                            String tsdrStatus, LocalDate tsdrDate, boolean inCatalog) {
    }

    /**
     * @param listingId the listing of the finding, null for the evidence of a group
     * @param message   the finding's stored sentence (a rule's may quote the listing), null for the evidence of a group
     * @param verdicts  {all, false positives, from the workspace} of the rule in the project, as the rule profile counts them
     */
    public record Evidence(UUID projectId, String pack, String marketplace, StoredFinding finding, UUID listingId, String sku, String message, RuleEntry entry,
                           RuleProfiles.Effective effective, Trademark trademark, QueueStore.WatchEntry watch, TemplateFinding template, long[] verdicts,
                           int feedbackDays, List<QueueStore.RecentVerdict> recent) {
    }

    private final WorkspaceAccess access;
    private final AuditStore audits;
    private final QueueStore store;
    private final ObjectProvider<RuleCatalog> catalog;
    private final ObjectProvider<RuleProfiles> profiles;
    private final ObjectProvider<RuleProfileProperties> profileProperties;
    private final ObjectProvider<TsdrStatusStore> tsdr;
    private final TextNormalizer normalizer;
    private final Clock clock;

    public EvidenceService(WorkspaceAccess access, AuditStore audits, QueueStore store, ObjectProvider<RuleCatalog> catalog, ObjectProvider<RuleProfiles> profiles,
                           ObjectProvider<RuleProfileProperties> profileProperties, ObjectProvider<TsdrStatusStore> tsdr, TrademarkRulesets rulesets, Clock clock) {
        this.access = access;
        this.audits = audits;
        this.store = store;
        this.catalog = catalog;
        this.profiles = profiles;
        this.profileProperties = profileProperties;
        this.tsdr = tsdr;
        this.normalizer = new TextNormalizer(rulesets.ruleset().normalization());
        this.clock = clock;
    }

    /**
     * The evidence of one stored finding of a listing the person may see.
     *
     * @throws WorkspaceException {@code listing.unknown} (a 404) for a listing the person may not see, {@code evidence.stale} when the result it was shown with
     *                            is gone
     */
    public Evidence of(Actor actor, UUID listingId, int position, String inputHash) {
        Listing listing = access.listing(actor, listingId).orElseThrow(() -> new WorkspaceException("listing.unknown"));
        SellerAccount account = access.account(actor, listing.accountId()).orElseThrow(() -> new WorkspaceException("listing.unknown"));
        AuditStore.AuditAndFindings stored = audits.auditAndFindings(actor.clientId(), listingId).orElseThrow(() -> new WorkspaceException("evidence.stale"));
        if (inputHash != null && !inputHash.equals(stored.audit().inputHash())) {
            throw new WorkspaceException("evidence.stale");
        }
        StoredFinding finding = stored.findings().stream().filter(f -> f.position() == position).findFirst()
                .orElseThrow(() -> new WorkspaceException("evidence.stale"));
        return build(actor, account.projectId(), account.marketplace().name(), finding, listing.id(), listing.sku(), finding.message());
    }

    /** The evidence of a group of the queue: that of its first finding, without the listing it is on. */
    public Evidence ofGroup(Actor actor, UUID projectId, QueueModels.Kind kind, String key) {
        if (!access.projects().canView(actor, projectId) || !kind.fixable()) {
            throw new WorkspaceException("listing.unknown");
        }
        QueueStore.HitListing hit = store.hitListings(actor.clientId(), projectId, kind, key).stream().findFirst()
                .orElseThrow(() -> new WorkspaceException("evidence.stale"));
        Evidence one = of(actor, hit.listingId(), hit.position().intValue(), hit.inputHash());
        return new Evidence(projectId, one.pack(), one.marketplace(), one.finding(), null, null, null, one.entry(), one.effective(), one.trademark(), one.watch(),
                one.template(), one.verdicts(), one.feedbackDays(), one.recent());
    }

    private Evidence build(Actor actor, UUID projectId, String market, StoredFinding finding, UUID listingId, String sku, String message) {
        UUID clientId = actor.clientId();
        String ruleMarket = "clone-leftover".equals(finding.pack()) ? RuleCatalog.ANY : market;
        RuleCatalog rules = catalog.getIfAvailable();
        RuleEntry entry = rules == null ? null : rules.find(finding.pack(), ruleMarket, finding.ruleId()).orElse(null);
        RuleProfiles view = profiles.getIfAvailable();
        RuleProfiles.Effective effective = view == null || projectId == null || entry == null || entry.locked() ? null
                : view.viewForDisplay(clientId, projectId).effective(entry);
        Trademark trademark = finding.source() == Source.RULE ? null : trademark(finding);
        QueueStore.WatchEntry watch = finding.watchlistEntry() == null ? null
                : store.watchEntries(clientId, List.of(finding.watchlistEntry())).get(finding.watchlistEntry());
        TemplateFinding template = TemplateFinding.PACK.equals(finding.pack()) ? TemplateFinding.decode(finding.message()).orElse(null) : null;
        RuleProfileProperties properties = profileProperties.getIfAvailable();
        int days = properties == null ? 90 : properties.feedbackDays();
        long[] verdicts = store.verdictCounts(clientId, projectId, finding.pack(), ruleMarket, finding.ruleId(), clock.instant().minus(Duration.ofDays(days)));
        List<QueueStore.RecentVerdict> recent = store.recentVerdicts(clientId, projectId, finding.pack(), ruleMarket, finding.ruleId(), RECENT);
        return new Evidence(projectId, finding.pack(), market, finding, listingId, sku, message, entry, effective, trademark, watch, template, verdicts, days, recent);
    }

    private Trademark trademark(StoredFinding finding) {
        Optional<QueueStore.CatalogEntry> found = finding.mark() == null ? Optional.empty()
                : store.catalogEntry(finding.catalogVersion(), normalizer.normalizeMark(finding.mark()));
        String serial = finding.serial();
        if (serial == null && found.isPresent() && found.get().sourceId() != null && found.get().sourceId().startsWith("uspto:")) {
            serial = found.get().sourceId().substring("uspto:".length());
        }
        TsdrStatusStore.Latest latest = null;
        TsdrStatusStore statuses = tsdr.getIfAvailable();
        if (statuses != null && serial != null) {
            latest = statuses.latestOk(List.of(serial)).get(serial);
        }
        return new Trademark(finding.mark(), serial, found.map(QueueStore.CatalogEntry::status).orElse(null),
                found.map(QueueStore.CatalogEntry::classes).orElse(List.of()), found.map(QueueStore.CatalogEntry::sourceId).orElse(null), finding.catalogVersion(),
                finding.tsdrUrl(), latest == null ? null : latest.statusDescription(), latest == null ? null : latest.statusDate(), found.isPresent());
    }
}
