package com.thanhdatpb.listingguard.api.workspace.page;

import com.thanhdatpb.listingguard.api.feedback.FeedbackTarget;
import com.thanhdatpb.listingguard.api.feedback.FeedbackVerdict;
import com.thanhdatpb.listingguard.api.feedback.FindingFeedbackService;
import com.thanhdatpb.listingguard.api.feedback.FindingNotFoundException;
import com.thanhdatpb.listingguard.api.feedback.InvalidFeedbackException;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess.Actor;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.SellerAccount;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditModels.StoredAudit;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditModels.StoredFinding;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditStore;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/**
 * Verdicts on the findings of the listing workspace (ADR-068 §5): "Correct", "False positive" and "Not useful" on a finding of the latest audit of a
 * listing. A finding is addressed by the listing, the hash of the content that was audited, the pack, the rule and its position; one verdict per
 * person per finding, changed by giving another. The listing is read through {@link WorkspaceAccess}, so a listing of another client or of a project
 * the person does not see is {@link FindingNotFoundException} (a 404), and the rule, the source and the level are those of the stored finding, never
 * the form's. Nothing of the listing's text is stored, and the note is never logged. Feedback changes no finding, audit, rule or gate.
 */
@Service
@ListingPageAuditEnabled
public class WorkspaceFindingFeedback {

    private final WorkspaceAccess access;
    private final AuditStore audits;
    private final JdbcTemplate jdbc;
    private final Clock clock;

    /** Whoever counts verdicts (ADR-074) hears of one. */
    private org.springframework.context.ApplicationEventPublisher events;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setEvents(org.springframework.context.ApplicationEventPublisher events) {
        this.events = events;
    }

    public WorkspaceFindingFeedback(WorkspaceAccess access, AuditStore audits, JdbcTemplate jdbc, Clock clock) {
        this.access = access;
        this.audits = audits;
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /** What the person gave last; the page shows it again. */
    public record Stored(FeedbackVerdict verdict, String note, boolean created) {
    }

    /**
     * Stores the verdict of {@code actor} on the finding {@code target} names.
     *
     * @throws FindingNotFoundException the listing is not one the person sees, it has no audit of that content, or no such finding
     * @throws InvalidFeedbackException the note is over the limit
     */
    public Stored record(Actor actor, FeedbackTarget target, FeedbackVerdict verdict, String note) {
        if (!target.workspace()) {
            throw new FindingNotFoundException();
        }
        Listing listing = access.listing(actor, target.checkId()).orElseThrow(FindingNotFoundException::new);
        SellerAccount account = access.account(actor, listing.accountId()).orElseThrow(FindingNotFoundException::new);
        StoredAudit audit = audits.audit(actor.clientId(), listing.id()).orElseThrow(FindingNotFoundException::new);
        if (!audit.inputHash().equals(target.audit())) {
            throw new FindingNotFoundException();
        }
        StoredFinding finding = audits.findings(actor.clientId(), listing.id()).stream()
                .filter(f -> f.position() == target.position() && f.pack().equals(target.pack())).findFirst().orElseThrow(FindingNotFoundException::new);
        return recordRead(actor, listing, account, audit, finding, verdict, note);
    }

    /**
     * {@link #record} for a caller that has already read, as {@code actor}, the listing and its account through {@link WorkspaceAccess}, its latest audit and the
     * finding of that audit: the same row, without reading them again.
     *
     * @throws InvalidFeedbackException the note is over the limit
     */
    public Stored recordRead(Actor actor, Listing listing, SellerAccount account, StoredAudit audit, StoredFinding finding, FeedbackVerdict verdict, String note) {
        String cleaned = FindingFeedbackService.cleanNote(note);
        boolean created = Boolean.TRUE.equals(jdbc.queryForObject(WRITE + " RETURNING (xmax = 0)", Boolean.class,
                row(actor, account, new Judged(listing, audit, finding), verdict, cleaned, Timestamp.from(clock.instant()))));
        touched(actor, listing);
        return new Stored(verdict, cleaned, created);
    }

    /** One verdict of one person on one finding; {@code analysis_version} is that of the check the verdict was given on, so a later verdict takes the later one. */
    private static final String WRITE = """
            INSERT INTO workspace_finding_verdict (client_id, listing_id, account_id, input_hash, finding_position, pack_id, rule_id, marketplace,
                source, finding_level, analysis_version, verdict, note, created_at, updated_at)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            ON CONFLICT (client_id, listing_id, input_hash, pack_id, rule_id, finding_position, account_id)
            DO UPDATE SET verdict = EXCLUDED.verdict, note = EXCLUDED.note, analysis_version = EXCLUDED.analysis_version, source = EXCLUDED.source,
                finding_level = EXCLUDED.finding_level, updated_at = GREATEST(workspace_finding_verdict.created_at, EXCLUDED.updated_at)""";

    private static Object[] row(Actor actor, SellerAccount account, Judged judged, FeedbackVerdict verdict, String note, Timestamp now) {
        StoredFinding finding = judged.finding();
        // the rules of the clone comparison are not a marketplace's: the profile keys them under "ANY" (ADR-067), and so does this table
        String marketplace = "clone-leftover".equals(finding.pack()) ? "ANY" : account.marketplace().name();
        return new Object[] {actor.clientId(), judged.listing().id(), actor.accountId(), judged.audit().inputHash(), finding.position(), finding.pack(), finding.ruleId(),
                marketplace, finding.source().name(), finding.level().code(), judged.audit().analysisVersion(), verdict.name(), note, now, now};
    }

    private void touched(Actor actor, Listing listing) {
        if (events != null) {
            events.publishEvent(new com.thanhdatpb.listingguard.api.workspace.WorkspaceEvents.DataTouched(actor.clientId(), listing.accountId(), listing.id()));
        }
    }

    /** A finding of the check a listing has now, as the caller has read them. */
    public record Judged(Listing listing, StoredAudit audit, StoredFinding finding) {
    }

    /**
     * The same verdict, with the same words, on every one of these findings of listings of one seller account (ADR-125): all or none, in one batch. The caller has read
     * them as {@link #recordRead} says.
     *
     * @throws InvalidFeedbackException the note is over the limit
     */
    @org.springframework.transaction.annotation.Transactional
    public void recordAll(Actor actor, SellerAccount account, List<Judged> findings, FeedbackVerdict verdict, String note) {
        String cleaned = FindingFeedbackService.cleanNote(note);
        Timestamp now = Timestamp.from(clock.instant());
        jdbc.batchUpdate(WRITE, findings.stream().map(judged -> row(actor, account, judged, verdict, cleaned, now)).toList());
        findings.stream().map(Judged::listing).distinct().forEach(listing -> touched(actor, listing));
    }

    /** Why somebody of the client keeps what a finding points at: the finding by its place in the check of its listing, the verdict, the words, who and when. */
    public record Reason(UUID listingId, String pack, String rule, int position, FeedbackVerdict verdict, String note, String by, Instant at) {
    }

    /**
     * The reasons people wrote with a verdict "right" or "wrong" on the findings of the check these listings have now, the latest first. One of an earlier text, or of
     * an earlier version of the check, is not there: its finding may be another one by now. One statement, none without a listing.
     */
    public List<Reason> reasons(UUID clientId, Collection<UUID> listingIds) {
        return listingIds.isEmpty() ? List.of() : jdbc.query("""
                SELECT v.listing_id, v.pack_id, v.rule_id, v.finding_position, v.verdict, v.note, v.updated_at,
                    COALESCE(NULLIF(btrim(p.display_name), ''), p.email) AS person
                FROM workspace_finding_verdict v
                JOIN workspace_listing_audit a ON a.listing_id = v.listing_id AND a.client_id = v.client_id AND a.input_hash = v.input_hash
                    AND a.analysis_version = v.analysis_version
                JOIN account p ON p.id = v.account_id AND p.client_id = v.client_id
                WHERE v.client_id = ? AND v.listing_id = ANY (?) AND v.note IS NOT NULL AND v.verdict IN ('CORRECT', 'FALSE_POSITIVE')
                ORDER BY v.updated_at DESC, v.id DESC""", (rs, n) -> new Reason(rs.getObject("listing_id", UUID.class), rs.getString("pack_id"), rs.getString("rule_id"),
                rs.getInt("finding_position"), FeedbackVerdict.valueOf(rs.getString("verdict")), rs.getString("note"), rs.getString("person"),
                rs.getTimestamp("updated_at").toInstant()), clientId, listingIds.toArray(UUID[]::new));
    }

    /**
     * The verdicts one person gave on the findings of one listing's current audit, by {@link FeedbackTarget#key()}: one statement. A verdict of an
     * earlier text of the listing (another input hash), or of a finding that is not at the same position with the same rule any more, is not there.
     */
    public Map<String, FindingFeedbackService.Mine> mine(UUID clientId, UUID accountId, UUID listingId, String inputHash, List<StoredFinding> findings) {
        Map<String, FindingFeedbackService.Mine> out = new HashMap<>();
        if (findings.isEmpty() || inputHash == null) {
            return out;
        }
        Map<String, StoredFinding> byAddress = new HashMap<>();
        findings.forEach(f -> byAddress.put(f.pack() + "|" + f.ruleId() + "|" + f.position(), f));
        jdbc.query("SELECT pack_id, rule_id, finding_position, verdict, note FROM workspace_finding_verdict "
                + "WHERE client_id = ? AND account_id = ? AND listing_id = ? AND input_hash = ?", rs -> {
            StoredFinding f = byAddress.get(rs.getString("pack_id") + "|" + rs.getString("rule_id") + "|" + rs.getInt("finding_position"));
            if (f != null) {
                out.put(FeedbackTarget.workspace(f.pack(), listingId, f.position(), inputHash).key(),
                        new FindingFeedbackService.Mine(FeedbackVerdict.valueOf(rs.getString("verdict")), rs.getString("note")));
            }
        }, clientId, accountId, listingId, inputHash);
        return out;
    }
}
