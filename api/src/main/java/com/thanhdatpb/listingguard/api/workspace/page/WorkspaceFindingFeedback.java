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
import com.thanhdatpb.listingguard.api.workspace.audit.AuditHasher;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditModels.StoredAudit;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditModels.StoredFinding;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditStore;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditTypes.Level;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditTypes.Source;
import com.thanhdatpb.listingguard.api.workspace.audit.FindingFingerprints;
import com.thanhdatpb.listingguard.api.workspace.requirements.TemplateFinding;
import com.thanhdatpb.listingguard.image.look.DesignObjects;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Verdicts on the findings of the listing workspace (ADR-068 §5): "Correct", "False positive" and "Not useful" on a finding of the latest audit of a
 * listing. The listing is read through {@link WorkspaceAccess}, so a listing of another client or of a project the person does not see is {@link
 * FindingNotFoundException} (a 404), and the rule, the source and the level are those of the stored finding, never the form's. Nothing of the listing's
 * text is stored, and the note is never logged. Feedback changes no finding, audit, rule or gate.
 *
 * <p>A verdict is found again by what it is about ({@link FindingFingerprints}, ADR-127), at the level it was given at or a lower one, whatever version of
 * the check says it now and wherever it stands. The last verdict of a person on the same thing counts. A row from before the fingerprints is found by its
 * place, and only in the very check it was given on.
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
    @Transactional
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
    @Transactional
    public Stored recordRead(Actor actor, Listing listing, SellerAccount account, StoredAudit audit, StoredFinding finding, FeedbackVerdict verdict, String note) {
        String cleaned = FindingFeedbackService.cleanNote(note);
        Subject subject = Subject.of(audit, finding, FindingFingerprints.of(listing));
        jdbc.update(MAKE_ROOM, room(actor, subject));
        boolean created = Boolean.TRUE.equals(jdbc.queryForObject(WRITE + " RETURNING (xmax = 0)", Boolean.class,
                row(actor, account, subject, verdict, cleaned, Timestamp.from(clock.instant()))));
        touched(actor, account, listing.id());
        return new Stored(verdict, cleaned, created);
    }

    /** One verdict of one person on one finding; {@code analysis_version} is that of the check the verdict was given on, so a later verdict takes the later one. */
    private static final String WRITE = """
            INSERT INTO workspace_finding_verdict (client_id, listing_id, account_id, input_hash, finding_position, pack_id, rule_id, marketplace,
                source, finding_level, analysis_version, verdict, note, created_at, updated_at, fingerprint)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            ON CONFLICT (client_id, listing_id, input_hash, pack_id, rule_id, finding_position, account_id)
            DO UPDATE SET verdict = EXCLUDED.verdict, note = EXCLUDED.note, analysis_version = EXCLUDED.analysis_version, source = EXCLUDED.source,
                finding_level = EXCLUDED.finding_level, fingerprint = EXCLUDED.fingerprint,
                updated_at = GREATEST(workspace_finding_verdict.created_at, EXCLUDED.updated_at)""";

    /**
     * After a new version of the check another finding can stand at the place of one the person judged before. The place is part of the key of the table, but no more
     * than that once a row has its fingerprint: the earlier verdict makes room and stays, at a place no finding has.
     */
    private static final int NO_PLACE = 1_000_000;
    private static final String MAKE_ROOM = """
            UPDATE workspace_finding_verdict v SET finding_position = (SELECT GREATEST(%d, max(o.finding_position) + 1) FROM workspace_finding_verdict o
                WHERE o.client_id = v.client_id AND o.listing_id = v.listing_id AND o.input_hash = v.input_hash AND o.pack_id = v.pack_id
                    AND o.rule_id = v.rule_id AND o.account_id = v.account_id)
            WHERE v.client_id = ? AND v.listing_id = ? AND v.input_hash = ? AND v.pack_id = ? AND v.rule_id = ? AND v.finding_position = ? AND v.account_id = ?
                AND v.fingerprint IS DISTINCT FROM ? AND v.fingerprint IS NOT NULL""".formatted(NO_PLACE);

    private static Object[] room(Actor actor, Subject subject) {
        return new Object[] {actor.clientId(), subject.listingId(), subject.content(), subject.pack(), subject.rule(), subject.position(), actor.accountId(),
                subject.fingerprint()};
    }

    private static Object[] row(Actor actor, SellerAccount account, Subject subject, FeedbackVerdict verdict, String note, Timestamp now) {
        String marketplace = OF_A_MARKETPLACE.contains(subject.pack()) ? account.marketplace().name() : "ANY";
        return new Object[] {actor.clientId(), subject.listingId(), actor.accountId(), subject.content(), subject.position(), subject.pack(), subject.rule(), marketplace,
                subject.source().name(), subject.level().code(), subject.version(), verdict.name(), note, now, now, subject.fingerprint()};
    }

    private void touched(Actor actor, SellerAccount account, UUID listingId) {
        if (events != null) {
            events.publishEvent(new com.thanhdatpb.listingguard.api.workspace.WorkspaceEvents.DataTouched(actor.clientId(), account.id(), listingId));
        }
    }

    /** The rules of the other packs are not a marketplace's: the profile keys those it knows under "ANY" (ADR-067), and so does this table. */
    private static final Set<String> OF_A_MARKETPLACE = Set.of("listing-rules", "trademark-risk", TemplateFinding.PACK);

    /**
     * What a verdict is about, as the caller has read it: a finding of the check a listing has now, or something drawn on one of its pictures. {@code content} is the
     * hash of what was looked at, the text of the listing or the picture; {@code fingerprint} says what it is about in every other check too, null when that cannot
     * be told (then the verdict counts for this one check).
     */
    public record Subject(UUID listingId, String pack, String rule, int position, Level level, Source source, String content, String version, String fingerprint) {

        public static Subject of(StoredAudit audit, StoredFinding finding, FindingFingerprints fingerprints) {
            return new Subject(audit.listingId(), finding.pack(), finding.ruleId(), finding.position(), finding.level(), finding.source(), audit.inputHash(),
                    audit.analysisVersion(), fingerprints.of(finding).orElse(null));
        }

        /** An object of the short list drawn on a picture, to look at ("Nên xem") after its questions were answered. */
        public static Subject ofObject(UUID listingId, UUID pictureId, String sha256, String object) {
            return new Subject(listingId, FindingFingerprints.OBJECTS_PACK, object, 0, Level.WARNING, Source.RULE, sha256,
                    AuditHasher.analysis(List.of(FindingFingerprints.OBJECTS_PACK, DesignObjects.VERSION)), FindingFingerprints.ofObject(listingId, pictureId, object));
        }

        /** Whether a verdict given at {@code given} still speaks for it: at the same level or a lower one, never at a higher. */
        private boolean covered(String given) {
            return Level.of(given).map(Level::weight).orElse(0) >= level.weight();
        }
    }

    /**
     * The same verdict, with the same words, on everything a cause is about, in listings of one seller account (ADR-125): all or none, in one batch. The caller has
     * read them as {@link #recordRead} says.
     *
     * @throws InvalidFeedbackException the note is over the limit
     */
    @Transactional
    public void recordAll(Actor actor, SellerAccount account, List<Subject> subjects, FeedbackVerdict verdict, String note) {
        String cleaned = FindingFeedbackService.cleanNote(note);
        Timestamp now = Timestamp.from(clock.instant());
        jdbc.batchUpdate(MAKE_ROOM, subjects.stream().map(subject -> room(actor, subject)).toList());
        jdbc.batchUpdate(WRITE, subjects.stream().map(subject -> row(actor, account, subject, verdict, cleaned, now)).toList());
        subjects.stream().map(Subject::listingId).distinct().forEach(listing -> touched(actor, account, listing));
    }

    /** Why somebody of the client keeps what is found: the verdict, the words, who and when. */
    public record Reason(FeedbackVerdict verdict, String note, String by, Instant at) {
    }

    /** The last verdict of one person on one thing. */
    private record Given(UUID accountId, String level, FeedbackVerdict verdict, String note, String by, Instant at) {
    }

    /**
     * The reasons people wrote with a verdict "right" or "wrong" on these subjects, the latest first; a subject nobody wrote one for is not in the map. One statement,
     * none without a subject.
     */
    public Map<Subject, List<Reason>> reasons(UUID clientId, Collection<Subject> subjects) {
        Map<Subject, List<Reason>> reasons = new HashMap<>();
        given(clientId, null, subjects).forEach((subject, given) -> {
            List<Reason> mine = given.stream().filter(one -> one.note() != null && one.verdict() != FeedbackVerdict.NOT_USEFUL)
                    .map(one -> new Reason(one.verdict(), one.note(), one.by(), one.at())).toList();
            if (!mine.isEmpty()) {
                reasons.put(subject, mine);
            }
        });
        return reasons;
    }

    /** The verdicts one person gave on the findings of one listing's current audit, by {@link FeedbackTarget#key()}, found as {@link #reasons} finds them: one statement. */
    public Map<String, FindingFeedbackService.Mine> mine(UUID clientId, UUID accountId, Listing listing, StoredAudit audit, List<StoredFinding> findings) {
        FindingFingerprints fingerprints = FindingFingerprints.of(listing);
        Map<String, FindingFeedbackService.Mine> mine = new HashMap<>();
        given(clientId, accountId, findings.stream().filter(finding -> FeedbackTarget.WORKSPACE_PACKS.contains(finding.pack()))
                .map(finding -> Subject.of(audit, finding, fingerprints)).toList()).forEach((subject, given) -> mine.put(
                FeedbackTarget.workspace(subject.pack(), subject.listingId(), subject.position(), subject.content()).key(),
                new FindingFeedbackService.Mine(given.get(0).verdict(), given.get(0).note())));
        return mine;
    }

    /**
     * What people said of these subjects and still counts, the last word of each person, the latest first; of one person when {@code accountId} is given.
     *
     * <p>A row with a fingerprint is found by it; one without is found by its place, in the check it was given on. The last word is asked for before the level: who
     * said something else at a higher level has taken back what they said before.
     */
    private Map<Subject, List<Given>> given(UUID clientId, UUID accountId, Collection<Subject> subjects) {
        if (subjects.isEmpty()) {
            return Map.of();
        }
        Map<String, Map<UUID, Given>> said = new HashMap<>();
        jdbc.query("""
                SELECT v.listing_id, v.pack_id, v.rule_id, v.finding_position, v.input_hash, v.analysis_version, v.fingerprint, v.finding_level, v.verdict, v.note,
                    v.updated_at, v.account_id, COALESCE(NULLIF(btrim(p.display_name), ''), p.email) AS person
                FROM workspace_finding_verdict v JOIN account p ON p.id = v.account_id AND p.client_id = v.client_id
                WHERE v.client_id = ? AND v.listing_id = ANY (?) AND (?::uuid IS NULL OR v.account_id = ?)
                ORDER BY v.updated_at DESC, v.id DESC""", (RowCallbackHandler) rs -> {
            Given one = new Given(rs.getObject("account_id", UUID.class), rs.getString("finding_level"), FeedbackVerdict.valueOf(rs.getString("verdict")),
                    rs.getString("note"), rs.getString("person"), rs.getTimestamp("updated_at").toInstant());
            String fingerprint = rs.getString("fingerprint");
            String key = fingerprint != null ? fingerprint : place(rs.getObject("listing_id", UUID.class), rs.getString("pack_id"), rs.getString("rule_id"),
                    rs.getInt("finding_position"), rs.getString("input_hash"), rs.getString("analysis_version"));
            said.computeIfAbsent(key, k -> new HashMap<>()).putIfAbsent(one.accountId(), one);
        }, clientId, subjects.stream().map(Subject::listingId).distinct().toArray(UUID[]::new), accountId, accountId);
        Map<Subject, List<Given>> given = new HashMap<>();
        for (Subject subject : subjects) {
            Map<UUID, Given> last = new HashMap<>(said.getOrDefault(place(subject.listingId(), subject.pack(), subject.rule(), subject.position(), subject.content(),
                    subject.version()), Map.of()));
            said.getOrDefault(subject.fingerprint(), Map.of()).forEach((account, one) -> last.merge(account, one, (a, b) -> a.at().isAfter(b.at()) ? a : b));
            List<Given> counts = last.values().stream().filter(one -> subject.covered(one.level())).sorted(Comparator.comparing(Given::at).reversed()).toList();
            if (!counts.isEmpty()) {
                given.put(subject, counts);
            }
        }
        return given;
    }

    private static String place(UUID listingId, String pack, String rule, int position, String content, String version) {
        return listingId + "|" + pack + "|" + rule + "|" + position + "|" + content.strip() + "|" + version.strip();
    }
}
