package com.thanhdatpb.listingguard.api.workspace.audit;

import com.thanhdatpb.listingguard.api.check.NormalizerRegistry;
import com.thanhdatpb.listingguard.api.trademark.TrademarkCatalogLock;
import com.thanhdatpb.listingguard.api.trademark.TrademarkCatalogRuntime;
import com.thanhdatpb.listingguard.api.trademark.TrademarkCheckService;
import com.thanhdatpb.listingguard.api.trademark.TrademarkRulesets;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccounts;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceListings;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.SellerAccount;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTemplates;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditModels.NewFinding;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditTypes.Level;
import com.thanhdatpb.listingguard.trademark.config.TrademarkRuleset;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/** Experiment used only by the detached catalog-shadow profile. There is no production queue consumer. */
final class CatalogShadow {
    private static final int POPULATION = 5000;
    private static final int PAGE = 20;
    private static final int MAX_FAILURES = 3;
    private static final Duration BUDGET = Duration.ofMinutes(3);
    private static final String CREATED_SCOPE = """
            FROM workspace_listing l
            JOIN workspace_template t ON t.id = l.template_id AND t.client_id = l.client_id
            LEFT JOIN workspace_template_requirement_set r ON r.template_id = t.id AND r.client_id = l.client_id
            LEFT JOIN workspace_listing parent ON parent.id = l.cloned_from AND parent.client_id = l.client_id
            LEFT JOIN workspace_customization custom ON custom.client_id = l.client_id
                 AND custom.account_id = l.account_id AND custom.sku = l.sku
            """;
    // Freeze identities and evidence hashes, never the listing, template file, buyer or OCR text.
    private static final String STAMP = """
            encode(sha256(convert_to(jsonb_build_array(l.version, l.content_hash, l.readings_hash, l.design_text,
                l.template_id, t.version, t.mapping, r.version, parent.content_hash, l.status, l.owner_account_id,
                custom.content_hash)::text,
                'UTF8')), 'hex')
            """;

    record Request(long comparisonId, UUID client, UUID account, String experiment, int batches) {
        Request {
            if (comparisonId <= 0 || client == null || account == null || experiment == null
                    || !experiment.matches("[a-zA-Z0-9][a-zA-Z0-9_-]{0,39}") || batches < 1 || batches > 50) {
                throw new IllegalArgumentException("Supply comparison, tenant, account, experiment and 1–50 batches.");
            }
        }
    }

    record Report(long id, String state, String reason, long population, long processed, long candidates,
                  long incomplete, long affected, long foundCandidates, long findings, long foundFindings,
                  long critical, long foundCritical, long unexpectedFindings, long alertPreviews, int attempts, int failures,
                  long durationMillis, String servingVerification, String activationObservation, String fallback,
                  Extended extended, Telemetry telemetry) {
        Double candidateRecall() { return ratio(foundCandidates, affected); }
        Double findingRecall() { return ratio(foundFindings, findings); }
        Double criticalRecall() { return ratio(foundCritical, critical); }
        Double scanReduction() { return ratio(processed - candidates, processed); }
        String proposedGate() {
            return "COMPLETE".equals(state) && incomplete == 0 && affected > 0 && critical > 0
                    && candidateRecall() >= 0.995 && foundCritical == critical && foundFindings == findings
                    && unexpectedFindings == 0 && scanReduction() >= 0.70
                    && extended != null && extended.foundCandidates() == extended.affected()
                    && extended.evidence().found() == extended.evidence().expected()
                    && extended.metadata().found() == extended.metadata().expected()
                    && extended.risk().found() == extended.risk().expected() ? "FIXTURE_TARGETS_MET" : "NO_GO";
        }
        private static Double ratio(long numerator, long denominator) {
            return denominator == 0 ? null : (double) numerator / denominator;
        }
    }

    record Extended(long affected, long foundCandidates, ShadowEvidence.Counts evidence,
                    ShadowEvidence.Counts metadata, ShadowEvidence.Counts risk) {}
    record Breakdown(String reason, String field, long count) {}
    record Telemetry(long candidateSqlCalls, long candidateSqlNanos, long pictureSqlCalls, long pictureSqlNanos,
                     long evidenceSqlCalls, long evidenceSqlNanos,
                     long candidateNanos, long fullANanos, long fullBNanos, long candidateScanNanos, long batchNanos,
                     List<Breakdown> breakdown) {}

    private record Pair(String previous, String candidate, long previousId, long candidateId) {}
    private record Run(long id, String state, String key, int failures) {}
    private enum PreviewKind { CHANGED_EVIDENCE, NEW_RELEVANT, NEW_CRITICAL }
    private record Subject(UUID id, String expected, String current, boolean hasCustomization) {}
    private record Before(Listing listing, ShadowCandidates.Selection selection, boolean incompleteInput,
                          ListingAuditor.Draft reference, long candidateNanos, long pictureSqlNanos, long fullANanos) {}
    private record Evaluated(Before before, ListingAuditor.Draft full, ListingAuditor.Draft shadow,
                             long fullBNanos, long candidateScanNanos) {}

    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final TrademarkCatalogLock lock;
    private final TrademarkCatalogRuntime runtime;
    private final ListingAuditor auditor;
    private final AuditContexts contexts;
    private final WorkspaceAccounts accounts;
    private final WorkspaceListings listings;
    private final WorkspaceTemplates templates;
    private final AuditStore auditStore;
    private final TrademarkRuleset ruleset;
    private final NormalizerRegistry normalizers;
    private final String configuration;

    CatalogShadow(JdbcTemplate jdbc, PlatformTransactionManager transactions, TrademarkCatalogLock lock,
                  TrademarkCatalogRuntime runtime, ListingAuditor auditor, AuditContexts contexts, WorkspaceAccounts accounts,
                  WorkspaceListings listings, WorkspaceTemplates templates, AuditStore auditStore, TrademarkRulesets rulesets,
                  NormalizerRegistry normalizers, String configuration) {
        this.jdbc = jdbc;
        this.tx = new TransactionTemplate(transactions);
        this.tx.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        this.tx.setTimeout(90);
        this.lock = lock;
        this.runtime = runtime;
        this.auditor = auditor;
        this.contexts = contexts;
        this.accounts = accounts;
        this.listings = listings;
        this.templates = templates;
        this.auditStore = auditStore;
        this.ruleset = rulesets.ruleset();
        this.configuration = configuration;
        this.normalizers = normalizers;
    }

    Report run(Request request) {
        try (var catalog = lock.tryAcquire().orElseThrow(() -> new IllegalStateException("Catalog operation busy."));
             var heavy = lock.tryAcquireHeavy(TrademarkCatalogLock.Job.SHADOW)
                     .orElseThrow(() -> new IllegalStateException("Heavy job slot busy; retry later."))) {
            try {
                return runLocked(request);
            } finally {
                runtime.evaluate();
            }
        }
    }

    private Report runLocked(Request request) {
        Run existing = find(request);
        if (existing != null && Set.of("COMPLETE", "STALE", "BLOCKED").contains(existing.state())) {
            return report(request, existing.id());
        }
        SellerAccount seller = seller(request);
        Pair pair = pair(request.comparisonId());
        if (pair == null) {
            if (!Boolean.TRUE.equals(jdbc.queryForObject(
                    "SELECT EXISTS (SELECT 1 FROM trademark_catalog_comparison WHERE id = ?)",
                    Boolean.class, request.comparisonId()))) {
                throw new IllegalArgumentException("Comparison unavailable. Keep the existing full audit.");
            }
            String reason = jdbc.queryForObject("SELECT reason FROM trademark_catalog_comparison WHERE id = ?", String.class,
                    request.comparisonId());
            String code = reason != null && reason.matches("[A-Z_]{1,64}") ? reason : "COMPARISON_UNAVAILABLE";
            long id = existing == null ? insert(request, seller, "NO_COMPARISON", "BLOCKED", code, observation())
                    : mark(existing.id(), "STALE", code);
            return report(request, id);
        }

        long sqlStart = System.nanoTime();
        var events = jdbc.query("""
                SELECT event_id, serial, previous_evidence->>'normalized_mark' AS before_mark,
                    candidate_evidence->>'normalized_mark' AS after_mark
                FROM trademark_catalog_change_preview WHERE comparison_id = ? ORDER BY serial LIMIT ?
                """, (rs, row) -> new ShadowCandidates.Event(rs.getString(1), rs.getString(2), rs.getString(3),
                rs.getString(4)), request.comparisonId(), ShadowCandidates.MAX_EVENTS + 1);
        long sqlNanos = System.nanoTime() - sqlStart;
        var hints = new ShadowCandidates(ruleset, runtime.scorerEnabled(), events);

        Run run = existing == null ? tx.execute(status -> initialize(request, seller, pair, hints)) : existing;
        if ("BLOCKED".equals(run.state()) || run.failures() >= MAX_FAILURES) {
            return report(request, run.id());
        }
        jdbc.update("""
                UPDATE trademark_shadow_run SET attempts = attempts + 1, updated_at = now(),
                    candidate_sql_calls = coalesce(candidate_sql_calls, 0) + 1,
                    candidate_sql_nanos = coalesce(candidate_sql_nanos, 0) + ? WHERE id = ?
                """, sqlNanos, run.id());
        long deadline = System.nanoTime() + BUDGET.toNanos();
        try {
            for (int i = 0; i < request.batches() && System.nanoTime() < deadline; i++) {
                if (Boolean.TRUE.equals(tx.execute(status -> {
                    long start = System.nanoTime();
                    boolean finished = batch(request, run, pair, hints);
                    jdbc.update("""
                            UPDATE trademark_shadow_run SET batch_nanos = coalesce(batch_nanos, 0) + ? WHERE id = ?
                            """, System.nanoTime() - start, run.id());
                    return finished;
                }))) {
                    break;
                }
            }
        } catch (RuntimeException failure) {
            jdbc.update("""
                    UPDATE trademark_shadow_run SET failures = failures + 1, state = 'FAILED',
                        reason = 'BATCH_FAILED', updated_at = now() WHERE id = ?
                    """, run.id());
            // Input and row values from a failed SQL or scan must not be printed by the operator CLI.
            return report(request, run.id());
        }
        return report(request, run.id());
    }

    private Run initialize(Request request, SellerAccount seller, Pair pair, ShadowCandidates hints) {
        String observation = observation();
        long id = insert(request, seller, contextKey(seller, pair), "CHECKPOINTED",
                hints.scopeFallback(), observation);
        int count = jdbc.update("""
                INSERT INTO trademark_shadow_listing (run_id, listing_id, input_stamp, previous_audit_run, seller_id)
                SELECT ?, l.id, %s, official.run_id, l.owner_account_id
                %s LEFT JOIN workspace_listing_audit official ON official.client_id = l.client_id AND official.listing_id = l.id
                WHERE l.client_id = ? AND l.account_id = ? AND l.deleted_at IS NULL AND l.discontinued_at IS NULL
                ORDER BY l.id LIMIT ?
                """.formatted(STAMP, CREATED_SCOPE), id, request.client(), request.account(), POPULATION + 1);
        if (count > POPULATION) {
            jdbc.update("DELETE FROM trademark_shadow_listing WHERE run_id = ?", id);
            mark(id, "BLOCKED", "POPULATION_LIMIT");
        }
        return find(request);
    }

    private boolean batch(Request request, Run run, Pair pair, ShadowCandidates hints) {
        SellerAccount seller = seller(request);
        if (!run.key().equals(contextKey(seller, pair))) {
            mark(run.id(), "STALE", "CONTEXT_OR_ACTIVATION_CHANGED");
            return true;
        }
        var cursor = jdbc.queryForObject("SELECT cursor_id FROM trademark_shadow_run WHERE id = ?", UUID.class, run.id());
        List<Subject> page = subjects(request, run.id(), cursor);
        if (page.stream().anyMatch(row -> !row.expected().equals(row.current()))) {
            mark(run.id(), "STALE", "LISTING_EVIDENCE_CHANGED");
            return true;
        }
        if (!page.isEmpty()) {
            evaluatePage(request, run.id(), seller, pair, hints, page);
            jdbc.update("""
                    UPDATE trademark_shadow_run SET cursor_id = ?, state = 'CHECKPOINTED', updated_at = now(),
                        reason = ? WHERE id = ?
                    """, page.getLast().id(), hints.scopeFallback(), run.id());
        }
        if (page.size() == PAGE) {
            return false;
        }
        boolean drift = Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM trademark_shadow_listing s
                    LEFT JOIN (SELECT l.id, %s AS stamp %s
                               WHERE l.client_id = ? AND l.account_id = ?
                                 AND l.deleted_at IS NULL AND l.discontinued_at IS NULL) current ON current.id = s.listing_id
                    WHERE s.run_id = ? AND s.input_stamp IS DISTINCT FROM current.stamp)
                """.formatted(STAMP, CREATED_SCOPE), Boolean.class, request.client(), request.account(), run.id()));
        mark(run.id(), drift ? "STALE" : "COMPLETE",
                drift ? "LISTING_EVIDENCE_CHANGED" : hints.scopeFallback());
        return true;
    }

    private List<Subject> subjects(Request request, long run, UUID cursor) {
        return jdbc.query("""
                WITH page AS MATERIALIZED (
                    SELECT listing_id, input_stamp FROM trademark_shadow_listing
                    WHERE run_id = ? AND (?::uuid IS NULL OR listing_id > ?)
                    ORDER BY listing_id LIMIT ?
                )
                SELECT p.listing_id, p.input_stamp, current.stamp, current.has_customization FROM page p
                LEFT JOIN LATERAL (
                    SELECT %s AS stamp, custom.id IS NOT NULL AS has_customization %s WHERE l.id = p.listing_id AND l.client_id = ? AND l.account_id = ?
                      AND l.deleted_at IS NULL AND l.discontinued_at IS NULL
                ) current ON true ORDER BY p.listing_id
                """.formatted(STAMP, CREATED_SCOPE), (rs, row) -> new Subject(rs.getObject(1, UUID.class), rs.getString(2),
                rs.getString(3), rs.getBoolean(4)), run, cursor, cursor, PAGE, request.client(), request.account());
    }

    private void evaluatePage(Request request, long run, SellerAccount seller, Pair pair, ShadowCandidates hints, List<Subject> page) {
        AuditContexts.Context previous = context(seller, pair.previous(), pair.previousId());
        var before = new ArrayList<Before>(page.size());
        for (Subject subject : page) {
            Listing listing = listings.find(request.client(), subject.id()).orElseThrow();
            long start = System.nanoTime();
            var pictures = auditStore.pictures(request.client(), subject.id());
            long pictureSqlNanos = System.nanoTime() - start;
            var normalized = normalizers.get(seller.marketplace().name()).normalize(listing.fields());
            var input = TrademarkCheckService.input(normalized, null);
            var fields = new ArrayList<ShadowCandidates.Field>();
            input.tags().forEach(tag -> fields.add(new ShadowCandidates.Field("tags", tag)));
            input.bulletPoints().forEach(bullet -> fields.add(new ShadowCandidates.Field("bullet_points", bullet)));
            fields.add(new ShadowCandidates.Field("title", input.title()));
            fields.add(new ShadowCandidates.Field("brand", input.brand()));
            fields.add(new ShadowCandidates.Field("description", input.description()));
            fields.add(new ShadowCandidates.Field("search_terms", input.searchTerms()));
            var selected = hints.select(fields, listing.designText(), pictures, subject.hasCustomization());
            boolean incompleteInput = subject.hasCustomization() || ShadowCandidates.unread(pictures);
            long candidateNanos = System.nanoTime() - start;
            start = System.nanoTime();
            var old = auditor.evaluate(env(seller, listing, previous), listing);
            before.add(new Before(listing, selected, incompleteInput, old, candidateNanos, pictureSqlNanos, System.nanoTime() - start));
        }
        AuditContexts.Context candidate = context(seller, pair.candidate(), pair.candidateId());
        var evaluated = new ArrayList<Evaluated>(before.size());
        var serials = new HashSet<String>();
        for (Before old : before) {
            var env = env(seller, old.listing(), candidate);
            long start = System.nanoTime();
            var fullReference = auditor.evaluate(env, old.listing());
            long fullNanos = System.nanoTime() - start;
            start = System.nanoTime();
            var shadow = old.selection().selected() ? auditor.evaluate(env, old.listing()) : null;
            evaluated.add(new Evaluated(old, fullReference, shadow, fullNanos, shadow == null ? 0 : System.nanoTime() - start));
            serials.addAll(ShadowEvidence.serials(findings(old.reference())));
            serials.addAll(ShadowEvidence.serials(findings(fullReference)));
            if (shadow != null) {
                serials.addAll(ShadowEvidence.serials(findings(shadow)));
            }
        }
        Set<String> changed = changedEvidence(run, request.comparisonId(), serials);
        evaluated.forEach(result -> recordResult(run, seller, hints, result, changed));
    }

    private Set<String> changedEvidence(long run, long comparison, Set<String> serials) {
        if (serials.isEmpty()) {
            return Set.of();
        }
        long start = System.nanoTime();
        var changed = jdbc.query("""
                SELECT serial FROM trademark_catalog_change_preview
                WHERE comparison_id = ? AND serial = ANY (?)
                  AND previous_evidence IS NOT NULL AND candidate_evidence IS NOT NULL
                  AND previous_fingerprint IS DISTINCT FROM candidate_fingerprint
                """, ps -> {
                    ps.setLong(1, comparison);
                    ps.setArray(2, ps.getConnection().createArrayOf("text", serials.toArray()));
                }, (rs, row) -> rs.getString(1));
        jdbc.update("""
                UPDATE trademark_shadow_run SET evidence_sql_calls = coalesce(evidence_sql_calls, 0) + 1,
                    evidence_sql_nanos = coalesce(evidence_sql_nanos, 0) + ? WHERE id = ?
                """, System.nanoTime() - start, run);
        return Set.copyOf(changed);
    }

    private ListingAuditor.Env env(SellerAccount account, Listing listing, AuditContexts.Context context) {
        var template = templates.find(account.clientId(), listing.templateId()).orElseThrow();
        return auditor.env(account.clientId(), account.id(), account.marketplace(), template, context, Map::of);
    }

    private void recordResult(long run, SellerAccount seller, ShadowCandidates hints, Evaluated evaluated,
                              Set<String> changedSerials) {
        Before old = evaluated.before();
        ListingAuditor.Draft full = evaluated.full();
        ListingAuditor.Draft shadow = evaluated.shadow();
        boolean incomplete = old.incompleteInput() || !old.reference().trademarkRan() || !full.trademarkRan()
                || (shadow != null && !shadow.trademarkRan())
                || full.findings().stream().anyMatch(f -> ListingAuditor.PICTURE_PACK.equals(f.pack()));
        Map<String, NewFinding> previous = findings(old.reference());
        Map<String, NewFinding> after = findings(full);
        Map<String, NewFinding> incremental = shadow == null ? previous : findings(shadow);
        Set<String> expected = ShadowEvidence.symmetricDifference(previous.keySet(), after.keySet());
        Set<String> found = ShadowEvidence.symmetricDifference(previous.keySet(), incremental.keySet());
        int reference = incomplete ? 0 : expected.size();
        int matches = incomplete ? 0 : (int) expected.stream().filter(found::contains).count();
        int unexpected = incomplete ? 0 : (int) found.stream().filter(key -> !expected.contains(key)).count();
        int critical = incomplete ? 0 : (int) after.keySet().stream().filter(expected::contains)
                .filter(key -> after.get(key).level() == Level.HIGH).count();
        int matchedCritical = incomplete ? 0 : (int) after.keySet().stream().filter(expected::contains)
                .filter(key -> after.get(key).level() == Level.HIGH && found.contains(key)).count();
        var fullDelta = ShadowEvidence.compare(previous, after, incomplete ? Set.of() : changedSerials);
        var shadowDelta = ShadowEvidence.compare(previous, incremental, incomplete || shadow == null ? Set.of() : changedSerials);
        var evidence = ShadowEvidence.counts(fullDelta.evidence(), shadowDelta.evidence());
        var metadata = ShadowEvidence.counts(fullDelta.metadata(), shadowDelta.metadata());
        var risk = ShadowEvidence.riskCounts(fullDelta, shadowDelta);
        UUID listing = old.listing().id();
        jdbc.update("""
                UPDATE trademark_shadow_listing SET selected = ?, incomplete = ?, affected = ?, reference_findings = ?,
                    matched_findings = ?, reference_critical = ?, matched_critical = ?, unexpected_findings = ?, result_fingerprint = ?,
                    shadow_fingerprint = ?, extended_affected = ?, evidence_expected = ?, evidence_found = ?,
                    metadata_expected = ?, metadata_found = ?, risk_expected = ?, risk_found = ?,
                    candidate_reason = ?, candidate_field = ?, candidate_nanos = ?, picture_sql_nanos = ?, full_a_nanos = ?, full_b_nanos = ?,
                    candidate_scan_nanos = ? WHERE run_id = ? AND listing_id = ?
                """, old.selection().selected(), incomplete, reference > 0, reference, matches, critical, matchedCritical,
                unexpected, AuditHasher.analysis(new TreeSet<>(after.keySet())),
                shadow == null ? null : AuditHasher.analysis(new TreeSet<>(incremental.keySet())),
                !incomplete && fullDelta.affected(), incomplete ? 0 : evidence.expected(), incomplete ? 0 : evidence.found(),
                incomplete ? 0 : metadata.expected(), incomplete ? 0 : metadata.found(),
                incomplete ? 0 : risk.expected(), incomplete ? 0 : risk.found(),
                old.selection().reason().name(), old.selection().field(), old.candidateNanos(), old.pictureSqlNanos(), old.fullANanos(),
                evaluated.fullBNanos(), evaluated.candidateScanNanos(), run, listing);

        if (!incomplete && shadow != null && seller.projectId() != null) {
            Map<String, PreviewKind> previews = new LinkedHashMap<>();
            incremental.forEach((key, f) -> {
                if (f.level().weight() >= 2) {
                    PreviewKind kind = previous.containsKey(key) ? PreviewKind.CHANGED_EVIDENCE
                            : f.level() == Level.HIGH ? PreviewKind.NEW_CRITICAL : PreviewKind.NEW_RELEVANT;
                    hints.relatedEvents(f).forEach(id -> previews.merge(id, kind,
                            (a, b) -> a.compareTo(b) >= 0 ? a : b));
                }
            });
            jdbc.batchUpdate("""
                    INSERT INTO trademark_shadow_alert_preview (run_id, listing_id, event_id, kind)
                    VALUES (?, ?, ?, ?) ON CONFLICT DO NOTHING
                    """, previews.entrySet().stream().map(event -> new Object[] {run, listing, event.getKey(), event.getValue().name()}).toList());
        }
    }

    private static Map<String, NewFinding> findings(ListingAuditor.Draft draft) {
        Map<String, NewFinding> result = new LinkedHashMap<>();
        for (NewFinding f : draft.findings()) {
            if (ListingAuditor.TRADEMARK_PACK.equals(f.pack())) {
                result.put(AuditHasher.analysis(List.of(f.identity(), f.level().name(), Objects.toString(f.serial(), ""),
                        Objects.toString(f.assetId(), ""), Objects.toString(f.spanStart(), ""), Objects.toString(f.spanEnd(), ""))), f);
            }
        }
        return result;
    }

    private AuditContexts.Context context(SellerAccount seller, String version, long catalogId) {
        if (runtime.serveForPreview(version).state() != TrademarkCatalogRuntime.State.READY
                || runtime.serving(seller.marketplace().name()).catalogVersionId() != catalogId) {
            throw new IllegalStateException("The isolated scanner could not read this catalog generation.");
        }
        var context = contexts.of(seller.clientId(), seller.marketplace().name(), seller.projectId());
        if (!version.equals(context.catalogVersion())) {
            throw new IllegalStateException("The account resolves a different catalog than the experiment.");
        }
        return context;
    }

    private String contextKey(SellerAccount seller, Pair pair) {
        var a = context(seller, pair.previous(), pair.previousId());
        String left = runtime.serving(seller.marketplace().name()).fingerprint().value();
        var b = context(seller, pair.candidate(), pair.candidateId());
        String right = runtime.serving(seller.marketplace().name()).fingerprint().value();
        return AuditHasher.analysis(List.of("shadow-v2", a.key(), left, b.key(), right, Objects.toString(seller.projectId(), ""),
                Long.toString(head()), configuration));
    }

    private long head() {
        return jdbc.queryForObject("SELECT coalesce(max(id), 0) FROM trademark_catalog_activation", Long.class);
    }

    private SellerAccount seller(Request request) {
        return accounts.find(request.client(), request.account()).filter(SellerAccount::enabled)
                .orElseThrow(() -> new IllegalArgumentException("The enabled account was not found in the selected tenant."));
    }

    private Pair pair(long comparison) {
        return jdbc.query("""
                SELECT c.previous_version, c.candidate_version, a.catalog_id, b.catalog_id
                FROM trademark_catalog_comparison c
                JOIN trademark_catalog_snapshot a ON a.catalog_id = (c.previous_evidence->>'catalog_id')::bigint
                JOIN trademark_catalog_snapshot b ON b.catalog_id = (c.candidate_evidence->>'catalog_id')::bigint
                WHERE c.id = ? AND c.status = 'COMPLETE' AND c.schema_version = 1
                  AND a.complete AND b.complete AND a.source_identity = 'USPTO_XML' AND b.source_identity = a.source_identity
                  AND a.comparison_scope = b.comparison_scope AND b.watermark >= a.watermark
                  AND a.coverage_prefix->>a.watermark::text = b.coverage_prefix->>a.watermark::text
                """, (rs, row) -> new Pair(rs.getString(1), rs.getString(2), rs.getLong(3), rs.getLong(4)), comparison)
                .stream().findFirst().orElse(null);
    }

    private Run find(Request request) {
        return jdbc.query("""
                SELECT id, state, context_key, failures FROM trademark_shadow_run
                WHERE comparison_id = ? AND client_id = ? AND account_id = ? AND experiment = ?
                """, (rs, row) -> new Run(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getInt(4)), request.comparisonId(), request.client(), request.account(), request.experiment()).stream().findFirst().orElse(null);
    }

    private String observation() {
        String db = jdbc.query("SELECT catalog_version FROM trademark_catalog_activation ORDER BY id DESC LIMIT 1",
                (rs, row) -> rs.getString(1)).stream().findFirst().orElse(null);
        String local = runtime.operationsView().servingVersion();
        if (db == null || local == null) {
            return "DB_HEAD_OR_LOCAL_SCANNER_UNOBSERVED";
        }
        return db.equals(local) ? "LOCAL_SCANNER_MATCHES_DB_HEAD" : "LOCAL_SCANNER_DIFFERS_FROM_DB_HEAD";
    }

    private long insert(Request request, SellerAccount seller, String key, String state, String reason, String observation) {
        return jdbc.queryForObject("""
                INSERT INTO trademark_shadow_run
                    (comparison_id, client_id, account_id, project_id, experiment, context_key, activation_head, state, reason, serving_observation)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?) RETURNING id
                """, Long.class, request.comparisonId(), request.client(), request.account(), seller.projectId(),
                request.experiment(), key, head(), state, reason, observation);
    }

    private long mark(long id, String state, String reason) {
        jdbc.update("UPDATE trademark_shadow_run SET state = ?, reason = ?, updated_at = now() WHERE id = ?", state, reason, id);
        return id;
    }

    Report status(Request request) {
        seller(request);
        Run run = find(request);
        if (run == null) {
            throw new IllegalArgumentException("This experiment was not found in the selected scope.");
        }
        return report(request, run.id());
    }

    private Report report(Request request, long run) {
        // The operator can ask for status during a batch. Read counters and breakdown at one checkpoint.
        return tx.execute(status -> reportAtCheckpoint(request, run));
    }

    private Report reportAtCheckpoint(Request request, long run) {
        var breakdown = jdbc.query("""
                SELECT s.candidate_reason, s.candidate_field, count(*)
                FROM trademark_shadow_listing s JOIN trademark_shadow_run r ON r.id = s.run_id
                WHERE r.id = ? AND r.client_id = ? AND r.account_id = ? AND s.selected
                  AND s.candidate_reason IS NOT NULL
                GROUP BY s.candidate_reason, s.candidate_field ORDER BY s.candidate_reason, s.candidate_field
                """, (rs, row) -> new Breakdown(rs.getString(1), rs.getString(2), rs.getLong(3)), run, request.client(), request.account());
        return jdbc.queryForObject("""
                SELECT r.state, r.reason, r.attempts, r.failures, r.serving_observation,
                    (extract(epoch FROM r.updated_at - r.created_at) * 1000)::bigint AS elapsed,
                    count(s.listing_id) AS population, count(s.selected) AS processed,
                    count(*) FILTER (WHERE s.selected) AS candidates, count(*) FILTER (WHERE s.incomplete) AS incomplete,
                    count(*) FILTER (WHERE s.affected) AS affected, count(*) FILTER (WHERE s.affected AND s.selected) AS found,
                    coalesce(sum(s.reference_findings), 0) AS ref, coalesce(sum(s.matched_findings), 0) AS matched,
                    coalesce(sum(s.reference_critical), 0) AS critical, coalesce(sum(s.matched_critical), 0) AS matched_critical,
                    coalesce(sum(s.unexpected_findings), 0) AS unexpected,
                    (SELECT count(*) FROM trademark_shadow_alert_preview p WHERE p.run_id = r.id) AS alerts,
                    count(s.extended_affected) AS measured,
                    count(*) FILTER (WHERE s.extended_affected) AS extended_affected,
                    count(*) FILTER (WHERE s.extended_affected AND s.selected) AS extended_found,
                    sum(s.evidence_expected) AS evidence_expected, sum(s.evidence_found) AS evidence_found,
                    sum(s.metadata_expected) AS metadata_expected, sum(s.metadata_found) AS metadata_found,
                    sum(s.risk_expected) AS risk_expected, sum(s.risk_found) AS risk_found,
                    r.candidate_sql_calls, r.candidate_sql_nanos, r.evidence_sql_calls, r.evidence_sql_nanos, r.batch_nanos,
                    sum(s.candidate_nanos) AS candidate_nanos, sum(s.full_a_nanos) AS full_a_nanos,
                    count(s.picture_sql_nanos) AS picture_sql_calls, sum(s.picture_sql_nanos) AS picture_sql_nanos,
                    sum(s.full_b_nanos) AS full_b_nanos, sum(s.candidate_scan_nanos) AS candidate_scan_nanos
                FROM trademark_shadow_run r LEFT JOIN trademark_shadow_listing s ON s.run_id = r.id
                WHERE r.id = ? AND r.client_id = ? AND r.account_id = ? GROUP BY r.id
                """, (rs, row) -> new Report(run, rs.getString("state"), rs.getString("reason"), rs.getLong("population"),
                rs.getLong("processed"), rs.getLong("candidates"), rs.getLong("incomplete"), rs.getLong("affected"), rs.getLong("found"),
                rs.getLong("ref"), rs.getLong("matched"), rs.getLong("critical"), rs.getLong("matched_critical"), rs.getLong("unexpected"), rs.getLong("alerts"),
                rs.getInt("attempts"), rs.getInt("failures"), rs.getLong("elapsed"),
                "ISOLATED_SCANNER_ONLY", rs.getString("serving_observation"), "KEEP_EXISTING_FULL_AUDIT",
                rs.getLong("measured") == 0 ? null : new Extended(rs.getLong("extended_affected"), rs.getLong("extended_found"),
                        new ShadowEvidence.Counts(rs.getInt("evidence_expected"), rs.getInt("evidence_found")),
                        new ShadowEvidence.Counts(rs.getInt("metadata_expected"), rs.getInt("metadata_found")),
                        new ShadowEvidence.Counts(rs.getInt("risk_expected"), rs.getInt("risk_found"))),
                rs.getObject("candidate_sql_calls") == null ? null : new Telemetry(rs.getLong("candidate_sql_calls"),
                        rs.getLong("candidate_sql_nanos"), rs.getLong("picture_sql_calls"), rs.getLong("picture_sql_nanos"),
                        rs.getLong("evidence_sql_calls"), rs.getLong("evidence_sql_nanos"),
                        rs.getLong("candidate_nanos"), rs.getLong("full_a_nanos"), rs.getLong("full_b_nanos"),
                        rs.getLong("candidate_scan_nanos"), rs.getLong("batch_nanos"), List.copyOf(breakdown))),
                run, request.client(), request.account());
    }
}
