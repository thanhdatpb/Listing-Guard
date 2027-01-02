package com.thanhdatpb.listingguard.api.app.listings;

import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.thanhdatpb.listingguard.api.app.Viewer;
import com.thanhdatpb.listingguard.api.app.listings.ListingCheckView.Applied;
import com.thanhdatpb.listingguard.api.app.listings.ListingCheckView.Context;
import com.thanhdatpb.listingguard.api.app.listings.ListingCheckView.Counts;
import com.thanhdatpb.listingguard.api.app.listings.ListingCheckView.Estimate;
import com.thanhdatpb.listingguard.api.app.listings.ListingCheckView.Finding;
import com.thanhdatpb.listingguard.api.app.listings.ListingCheckView.Fix;
import com.thanhdatpb.listingguard.api.app.listings.ListingCheckView.FixAll;
import com.thanhdatpb.listingguard.api.app.listings.ListingCheckView.MappingStep;
import com.thanhdatpb.listingguard.api.app.listings.ListingCheckView.OpenFinding;
import com.thanhdatpb.listingguard.api.app.listings.ListingCheckView.Preview;
import com.thanhdatpb.listingguard.api.app.listings.ListingCheckView.Reported;
import com.thanhdatpb.listingguard.api.app.listings.ListingCheckView.Row;
import com.thanhdatpb.listingguard.api.app.listings.ListingCheckView.Sample;
import com.thanhdatpb.listingguard.api.app.listings.ListingCheckView.Scan;
import com.thanhdatpb.listingguard.api.check.CheckRequest;
import com.thanhdatpb.listingguard.api.check.CheckService;
import com.thanhdatpb.listingguard.api.console.ConsoleMessages;
import com.thanhdatpb.listingguard.api.console.bulk.BulkExport;
import com.thanhdatpb.listingguard.api.console.bulk.BulkProperties;
import com.thanhdatpb.listingguard.api.console.bulk.BulkResult;
import com.thanhdatpb.listingguard.api.console.bulk.BulkResult.Item;
import com.thanhdatpb.listingguard.api.console.bulk.BulkResult.Status;
import com.thanhdatpb.listingguard.api.console.bulk.QuickCheckMapping;
import com.thanhdatpb.listingguard.api.console.bulk.RowCheckService;
import com.thanhdatpb.listingguard.api.console.editor.EditorMarketplace;
import com.thanhdatpb.listingguard.api.feedback.FeedbackTarget;
import com.thanhdatpb.listingguard.api.feedback.FeedbackVerdict;
import com.thanhdatpb.listingguard.api.feedback.FindingFeedbackService;
import com.thanhdatpb.listingguard.api.feedback.Reviewer;
import com.thanhdatpb.listingguard.api.plan.PlanNotAllowedException;
import com.thanhdatpb.listingguard.api.plan.QuotaExceededException;
import com.thanhdatpb.listingguard.api.rewrite.ListingEvaluator;
import com.thanhdatpb.listingguard.api.rewrite.ListingRewriter;
import com.thanhdatpb.listingguard.api.rewrite.RewriteCandidate;
import com.thanhdatpb.listingguard.api.rewrite.RewriteFacts;
import com.thanhdatpb.listingguard.api.trademark.TrademarkCheckService;
import com.thanhdatpb.listingguard.api.trademark.TrademarkRulesets;
import com.thanhdatpb.listingguard.api.trademark.TrademarkUnavailableException;
import com.thanhdatpb.listingguard.api.workspace.audit.InformationFindings;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.ProjectRole;
import com.thanhdatpb.listingguard.core.finding.Severity;
import com.thanhdatpb.listingguard.ruleengine.RuleRun;
import com.thanhdatpb.listingguard.trademark.Completeness;
import com.thanhdatpb.listingguard.trademark.RiskLevel;
import com.thanhdatpb.listingguard.trademark.TrademarkResult;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Service;

/** Server-side checks, verified edits and exports for Quick Check's Listing tab (ADR-087). */
@Service
@ConditionalOnProperty(prefix = "listing-guard.console", name = "enabled", havingValue = "true")
public class ListingCheckScreen {

    private static final List<String> MARKETS = List.of("ETSY", "AMAZON");
    private static final Pattern TAG_FIELD = Pattern.compile("tags\\[(\\d+)]");
    private static final String TRADEMARK_ADR = "/docs/adr/ADR-053-pilot-onboarding-kit.md";
    private static final String SAMPLE_DATA = """
            SKU\tTitle\tDescription\tTags\tPrice\tQuantity\tCategory\tWho made\tWhen made
            MUG-001\tHand-thrown stoneware coffee mug\tA durable handmade mug with a soft blue glaze.\tstoneware,coffee,mug\t24.00\t5\tHome & Living\ti_did\tmade_to_order
            MUG-002\tCERAMIC Baseball coffee mug\tA baseball-themed ceramic mug.\tceramic,baseball,mug\t24.00\t5\tHome & Living\ti_did\tmade_to_order
            MUG-003\tMagnet therapy migraine cure with free shipping\tThis mug claims to cure migraines with magnet therapy.\tmagnet,therapy,cure\t24.00\t5\tHome & Living\ti_did\tmade_to_order
            MUG-004\tA very long listing title for a ceramic coffee cup that continues with extra descriptive words to demonstrate the title length warning in a sample listing\tA handmade ceramic coffee cup.\tceramic,coffee,cup\t24.00\t5\tHome & Living\ti_did\tmade_to_order
            MUG-005\tMinimalist ceramic coffee cup\tA minimalist ceramic coffee cup.\tmug,mug,ceramic\t24.00\t5\tHome & Living\ti_did\tmade_to_order
            MUG-006\tH4ppy v1b3s coffee cup\tThis gift is for [NAME] and has a handmade blue glaze.\th4ppy,v1b3s,cup\t24.00\t5\tHome & Living\ti_did\tmade_to_order
            MUG-007\tHandmade Ceramic Mug Mug with Blue Glaze\tA stoneware mug finished with a blue glaze.\tpersonalized,stoneware,gift\t24.00\t5\tHome & Living\ti_did\tmade_to_order
            MUG-008\tHandmade blue glaze cup\tA handmade mug with a blue glaze.\tblue,glaze,handmade\t24.00\t5\tHome & Living\ti_did\tmade_to_order
            """;

    public static final class Refusal extends RuntimeException {
        private final int status;
        private final String code;

        public Refusal(int status, String code) {
            super(code);
            this.status = status;
            this.code = code;
        }

        public int status() {
            return status;
        }

        public String code() {
            return code;
        }
    }

    private final RowCheckService rows;
    private final QuickCheckMapping mappings;
    private final ListingCheckResults results;
    private final ListingCheckMetrics metrics;
    private final FindingFeedbackService feedback;
    private final TrademarkRulesets rulesets;
    private final CheckService checks;
    private final TrademarkCheckService trademarks;
    private final ConsoleMessages messages;
    private final Environment environment;
    private final ObjectProvider<ListingRewriter> rewriters;
    private final int minutesPerFinding;
    private final int maxBytes;
    private final int maxRows;

    public ListingCheckScreen(RowCheckService rows, QuickCheckMapping mappings, ListingCheckResults results, ListingCheckMetrics metrics,
                              FindingFeedbackService feedback, TrademarkRulesets rulesets, CheckService checks,
                              TrademarkCheckService trademarks,
                              ConsoleMessages messages, Environment environment, ObjectProvider<ListingRewriter> rewriters,
                              @Value("${listing-guard.quick-check.minutes-per-finding:2}") int minutesPerFinding,
                              BulkProperties bulkProperties) {
        this.rows = rows;
        this.mappings = mappings;
        this.results = results;
        this.metrics = metrics;
        this.feedback = feedback;
        this.rulesets = rulesets;
        this.checks = checks;
        this.trademarks = trademarks;
        this.messages = messages;
        this.environment = environment;
        this.rewriters = rewriters;
        if (minutesPerFinding < 0) {
            throw new IllegalArgumentException("listing-guard.quick-check.minutes-per-finding must not be negative.");
        }
        this.minutesPerFinding = minutesPerFinding;
        this.maxBytes = Math.toIntExact(bulkProperties.maxBytes().toBytes());
        this.maxRows = bulkProperties.maxRows();
    }

    public Context context(Viewer viewer) {
        requireRole(viewer);
        List<ListingCheckView.Option> marketplaces = MARKETS.stream()
                .map(code -> new ListingCheckView.Option(code, messages.get(viewer.locale(),
                        "app.check.marketplace." + code.toLowerCase(Locale.ROOT)))).toList();
        Map<String, List<Integer>> types = rulesets.ruleset().productClasses().types();
        List<ListingCheckView.Option> productTypes = new ArrayList<>();
        productTypes.add(new ListingCheckView.Option("", messages.get(viewer.locale(), "app.check.type.none")));
        types.forEach((code, classes) -> productTypes.add(new ListingCheckView.Option(code,
                messages.get(viewer.locale(), "app.check.type.label",
                        messages.getOrDefault("app.check.type." + code, code),
                        classes.stream().map(String::valueOf).collect(Collectors.joining(", "))))));
        boolean rewrite = environment.getProperty("listing-guard.llm.rewrite.enabled", Boolean.class, false);
        return new Context(marketplaces, productTypes, "ETSY",
                types.containsKey("mug") ? "mug" : types.keySet().stream().findFirst().orElse(""), maxRows, rewrite,
                minutesPerFinding, "findings * minutesPerFinding", "/app-api/check/listings/scan",
                "/app-api/check/listings/sample", rulesets.ruleset().disclaimer(),
                messages.disclaimerNote(rulesets.ruleset().disclaimer()));
    }

    public Sample sample(Viewer viewer) {
        requireRole(viewer);
        return new Sample("ETSY", "mug", "TSV", 8, SAMPLE_DATA.stripTrailing());
    }

    public Scan scan(Viewer viewer, String session, String data, String marketplaceCode, String productType, Map<String, String> mapping) {
        requireRole(viewer);
        EditorMarketplace marketplace = marketplace(marketplaceCode);
        String type = productType == null ? "" : productType.strip();
        validateType(type);
        if (data == null || data.isBlank()) {
            throw new Refusal(400, "empty");
        }
        if (data.getBytes(StandardCharsets.UTF_8).length > maxBytes) {
            throw new Refusal(413, "size");
        }
        RowCheckService.Prepared prepared = prepare(data, marketplace, mapping);
        BulkResult result = run(viewer, marketplace, type, prepared);
        ListingCheckResults.Entry stored = results.store(owner(viewer, session), marketplace.code(), type, prepared, result, List.of());
        Scan response = view(viewer, stored, minutesPerFinding);
        metrics.record(viewer.clientId(), marketplace.code(), response.counts().total(), response.counts().ready(),
                response.counts().blocked(), 0);
        return response;
    }

    public Optional<String> export(Viewer viewer, String session, UUID id, String format, String part) {
        requireRole(viewer);
        if (!"csv".equalsIgnoreCase(format) && !"tsv".equalsIgnoreCase(format)) {
            throw new Refusal(400, "format");
        }
        boolean csv = "csv".equalsIgnoreCase(format);
        String selected = part == null ? "" : part.toLowerCase(Locale.ROOT);
        if (!"clean".equals(selected) && !"held".equals(selected)) {
            throw new Refusal(400, "part");
        }
        return results.find(owner(viewer, session), id).map(entry -> export(entry, csv, selected));
    }

    public Preview preview(Viewer viewer, String session, UUID id, int row, String fixCode) {
        requireRole(viewer);
        ListingCheckResults.Entry entry = entry(viewer, session, id);
        FixCandidate candidate = candidate(entry, row, fixCode);
        BulkResult.Row original = entry.result().rows().get(row - 1);
        ObjectNode before = candidate.input().listing().deepCopy();
        ObjectNode after = candidate.listing();
        // what the preview says is what the checks say now: the catalog and the rules may have moved since the scan
        Checked was = checked(viewer, entry, before);
        Checked now = checked(viewer, entry, after);
        if (!verified(candidate.item(), was, now)) {
            throw new Refusal(422, "fix-not-safe");
        }
        // the variation check compares the titles of a family and is not run again here, so its findings can be out of date
        boolean stale = original.detail().variation().kind() != BulkResult.Kind.NONE && !before.path("title").equals(after.path("title"));
        String verification = !now.marked() ? "TRADEMARK_NOT_CHECKED" : stale ? "VARIATIONS_NOT_CHECKED" : "RECHECKED";
        return new Preview(level(was, original, false), level(now, original, stale), before, after, true, verification,
                resolved(was, now), remaining(now, original), RewriteFacts.newWords(before, after));
    }

    /** One listing judged now: the rules, and the trademark check, absent when its pack or the catalog is not there. */
    private record Checked(RuleRun rules, Optional<TrademarkResult> marks) {

        ListingEvaluator.Evaluation evaluation() {
            return new ListingEvaluator.Evaluation(rules, marks.orElseThrow());
        }

        /** Whether the trademark check ran to the end: only then can a finding be said to be gone. */
        boolean marked() {
            return marks.map(result -> result.completeness() == Completeness.COMPLETE).orElse(false);
        }
    }

    private Checked checked(Viewer viewer, ListingCheckResults.Entry entry, ObjectNode listing) {
        RuleRun rules = evaluate(viewer, entry.marketplace(), listing);
        try {
            return new Checked(rules, Optional.of(trademarks.evaluate(viewer.clientId(),
                    new CheckRequest(entry.marketplace(), listing), entry.productType())));
        } catch (TrademarkUnavailableException | PlanNotAllowedException e) {
            return new Checked(rules, Optional.empty());
        }
    }

    /**
     * What may be shown as a verified change: the rules ran, the finding a rule fix is for is gone, and no trademark finding is new.
     * The words of a rewrite are a model's, so it must also pass what the rewriter asked of it, run again now, and add no rule finding.
     */
    private static boolean verified(Item fixed, Checked was, Checked now) {
        if (!now.rules().complete() || fixed != null && stillPresent(now.rules(), fixed)) {
            return false;
        }
        if (was.marks().isEmpty() || now.marks().isEmpty()) {
            return fixed != null;
        }
        if (fixed != null) {
            return was.evaluation().trademarkSignatures().containsAll(now.evaluation().trademarkSignatures());
        }
        return ListingRewriter.accepted(was.evaluation(), now.evaluation()) && ruleKeys(was.rules()).containsAll(ruleKeys(now.rules()));
    }

    private static Set<String> ruleKeys(RuleRun run) {
        return run.findings().stream().map(finding -> finding.ruleId() + "|" + finding.field()).collect(Collectors.toSet());
    }

    /**
     * A finding of a run: what it is about wherever it stands (a tag that moves keeps its value or its mark), whether it counts
     * towards a level, and how the preview names it.
     */
    private record Open(String about, boolean counts, OpenFinding finding) {
    }

    private static Stream<Open> open(Checked checked) {
        Stream<Open> rules = checked.rules().findings().stream().map(finding -> {
            String field = finding.field() == null ? "" : finding.field();
            String kind = field.replaceAll("\\[\\d+]", "");
            return new Open("listing-rules|" + finding.ruleId() + "|" + kind + (kind.equals(field) ? "" : "|" + finding.value()),
                    finding.severity() == Severity.ERROR || finding.severity() == Severity.WARNING,
                    new OpenFinding("listing-rules", finding.ruleId(), finding.severity().name().toLowerCase(Locale.ROOT), field,
                            clip(finding.message(), 240), null));
        });
        Stream<Open> marks = checked.marks().stream().flatMap(result -> result.findings().stream()).map(finding -> new Open(
                "trademark-risk|" + ListingEvaluator.Evaluation.signature(finding),
                finding.risk() == RiskLevel.HIGH || finding.risk() == RiskLevel.MEDIUM,
                new OpenFinding("trademark-risk", finding.ruleId(), finding.risk().name().toLowerCase(Locale.ROOT),
                        finding.evidence().field() == null ? "" : finding.evidence().field(), clip(finding.message(), 240),
                        finding.evidence().matchedMark() != null ? finding.evidence().matchedMark() : finding.evidence().normalizedToken())));
        return Stream.concat(rules, marks);
    }

    /** What counted before and is not found at all now; a finding that only dropped to a lower level is not gone. */
    private static List<OpenFinding> resolved(Checked was, Checked now) {
        Set<String> found = open(now).map(Open::about).collect(Collectors.toSet());
        // a tag changed where it stands can keep the finding of the same rule, although its value is another one
        Set<String> places = ruleKeys(now.rules());
        // without a complete trademark check now, none of its findings can be said to be gone
        return open(was).filter(Open::counts).filter(open -> now.marked() || !"trademark-risk".equals(open.finding().pack()))
                .filter(open -> !found.contains(open.about()))
                .filter(open -> !"listing-rules".equals(open.finding().pack())
                        || !places.contains(open.finding().ruleId() + "|" + open.finding().field()))
                .map(Open::finding).distinct().toList();
    }

    private static List<OpenFinding> remaining(Checked now, BulkResult.Row original) {
        Stream<OpenFinding> variation = original.detail().variation().items().stream()
                .filter(item -> "error".equals(item.level()) || "warning".equals(item.level()))
                .map(item -> new OpenFinding("variation", item.ruleId(), item.level(), item.field(), clip(item.message(), 240), null));
        return Stream.concat(open(now).filter(Open::counts).map(Open::finding), variation).distinct().toList();
    }

    public Applied apply(Viewer viewer, String session, UUID id, int row, String fixCode) {
        Preview preview = preview(viewer, session, id, row, fixCode);
        EditorMarketplace marketplace = marketplace(entry(viewer, session, id).marketplace());
        boolean ready = "READY".equals(preview.levelAfter());
        boolean blocked = "BLOCKED".equals(preview.levelAfter());
        metrics.record(viewer.clientId(), marketplace.code(), 1, ready ? 1 : 0, blocked ? 1 : 0, 1);
        return new Applied(true, preview.levelBefore(), preview.levelAfter(), preview.before(), preview.after());
    }

    public FixAll fixAll(Viewer viewer, String session, String data, String marketplaceCode, String productType, Map<String, String> mapping) {
        requireRole(viewer);
        EditorMarketplace marketplace = marketplace(marketplaceCode);
        String type = productType == null ? "" : productType.strip();
        validateType(type);
        if (data == null || data.isBlank()) {
            throw new Refusal(400, "empty");
        }
        if (data.getBytes(StandardCharsets.UTF_8).length > maxBytes) {
            throw new Refusal(413, "size");
        }
        RowCheckService.Prepared prepared = prepare(data, marketplace, mapping);
        BulkResult initial = run(viewer, marketplace, type, prepared);
        List<com.thanhdatpb.listingguard.api.console.bulk.BulkCheckService.Input> changed = new ArrayList<>(prepared.inputs());
        int applied = 0;
        for (int i = 0; i < initial.rows().size(); i++) {
            BulkResult.Row current = initial.rows().get(i);
            var input = changed.get(i);
            if (input.listing() == null || current.detail() == null) {
                continue;
            }
            ObjectNode working = input.listing().deepCopy();
            for (Item item : current.detail().rules().items()) {
                var workingInput = com.thanhdatpb.listingguard.api.console.bulk.BulkCheckService.Input.of(input.line(),
                        input.sku(), input.parentSku(), input.theme(), input.attributes(), working);
                FixCandidate candidate = candidate(workingInput, item, marketplace);
                if (candidate == null) {
                    continue;
                }
                RuleRun check = evaluate(viewer, marketplace.code(), candidate.listing());
                if (!stillPresent(check, item)) {
                    working = candidate.listing();
                    applied++;
                }
            }
            changed.set(i, com.thanhdatpb.listingguard.api.console.bulk.BulkCheckService.Input.of(input.line(), input.sku(),
                    input.parentSku(), input.theme(), input.attributes(), working));
        }
        BulkResult checked = rows.check(viewer.clientId(), marketplace, changed, prepared.header(),
                com.thanhdatpb.listingguard.api.check.CheckScope.FULL, type);
        ListingCheckResults.Entry stored = results.store(owner(viewer, session), marketplace.code(), type,
                rows.withInputs(prepared, changed), checked, List.of());
        Scan response = view(viewer, stored, minutesPerFinding);
        metrics.record(viewer.clientId(), marketplace.code(), response.counts().total(), response.counts().ready(),
                response.counts().blocked(), applied);
        return new FixAll(applied, response.rows());
    }

    public Reported report(Viewer viewer, String session, UUID id, int position, String reason) {
        requireRole(viewer);
        String note = reason == null ? "" : reason.strip();
        if (note.isEmpty() || note.codePointCount(0, note.length()) > FindingFeedbackService.MAX_NOTE_CHARS) {
            throw new Refusal(400, "reason");
        }
        ListingCheckResults.Entry entry = results.find(owner(viewer, session), id)
                .orElseThrow(() -> new Refusal(410, "expired"));
        FeedbackTarget target = results.target(owner(viewer, session), id, position)
                .orElseThrow(() -> new Refusal(404, "finding"));
        feedback.record(viewer.clientId(), Reviewer.account(viewer.accountId()), target, FeedbackVerdict.FALSE_POSITIVE, note);
        return new Reported(true);
    }

    /**
     * The table read for the check: with the mapping the person confirmed, or with the columns its header names. A header that names no listing field is a
     * refusal {@code columns}, and the person is sent to the mapping step; a confirmed mapping that cannot be run is a refusal {@code mapping}.
     */
    private RowCheckService.Prepared prepare(String data, EditorMarketplace marketplace, Map<String, String> mapping) {
        try {
            if (mapping != null && !mapping.isEmpty()) {
                QuickCheckMapping.Mapped mapped = mappings.mapped(data, marketplace, mapping);
                if (!mapped.problems().isEmpty()) {
                    throw new Refusal(400, "mapping");
                }
                return mapped.prepared();
            }
            RowCheckService.Prepared prepared = rows.prepareQuickCheck(data, marketplace);
            if (!rows.mappingProblems(prepared, marketplace).isEmpty()) {
                throw new Refusal(400, "columns");
            }
            return prepared;
        } catch (RowCheckService.Refusal e) {
            throw new Refusal(e.status(), e.code());
        }
    }

    /** The mapping step of the table: what each column is, as the account remembers it or as its header names it; with {@code mapping}, the reasons it cannot be run. */
    public MappingStep mapping(Viewer viewer, String data, String marketplaceCode, Map<String, String> mapping) {
        requireRole(viewer);
        EditorMarketplace marketplace = marketplace(marketplaceCode);
        if (data == null || data.isBlank()) {
            throw new Refusal(400, "empty");
        }
        if (data.getBytes(StandardCharsets.UTF_8).length > maxBytes) {
            throw new Refusal(413, "size");
        }
        try {
            QuickCheckMapping.Step step;
            if (mapping != null && !mapping.isEmpty()) {
                QuickCheckMapping.Mapped mapped = mappings.mapped(data, marketplace, mapping);
                step = mappings.again(mapped.prepared(), marketplace, mapped.problems());
            } else {
                step = mappings.step(data, marketplace, viewer.accountId());
            }
            return ListingCheckView.mappingStep(step);
        } catch (RowCheckService.Refusal e) {
            throw new Refusal(e.status(), e.code());
        }
    }

    private BulkResult run(Viewer viewer, EditorMarketplace marketplace, String type, RowCheckService.Prepared prepared) {
        try {
            return rows.check(viewer.clientId(), marketplace, prepared,
                    com.thanhdatpb.listingguard.api.check.CheckScope.FULL, type.isBlank() ? null : type);
        } catch (QuotaExceededException e) {
            throw new Refusal(429, "quota");
        } catch (PlanNotAllowedException e) {
            throw new Refusal(403, "plan");
        }
    }

    private Scan view(Viewer viewer, ListingCheckResults.Entry entry, int minutes) {
        List<Row> rowsOut = new ArrayList<>();
        int findingPosition = 0;
        long ready = 0;
        long warning = 0;
        long blocked = 0;
        long unreadable = 0;
        for (int i = 0; i < entry.result().rows().size(); i++) {
            BulkResult.Row resultRow = entry.result().rows().get(i);
            var input = entry.input().inputs().get(i);
            String level = level(resultRow);
            switch (level) {
                case "READY" -> ready++;
                case "WARNING" -> warning++;
                case "BLOCKED" -> blocked++;
                default -> unreadable++;
            }
            List<Finding> findings = new ArrayList<>();
            List<Fix> fixes = new ArrayList<>();
            if (resultRow.detail() != null) {
                for (Item item : allItems(resultRow)) {
                    int position = item.target() == null ? -1 : findingPosition++;
                    // the item that says how many information findings there are (ADR-130) has no finding of its own to report
                    String pack = item.target() != null ? item.target().pack()
                            : InformationFindings.TOTAL_RULE.equals(item.ruleId()) ? "trademark-risk" : "listing-rules";
                    findings.add(new Finding(position, pack, item.ruleId(), item.level(), item.field(),
                            item.spanStart(), item.spanEnd(), clip(item.message(), 240), clip(item.detail(), 120),
                            clip(item.explanation(), 240), "trademark-risk".equals(pack) ? TRADEMARK_ADR : null));
                    if (input.listing() != null && item.target() != null && "listing-rules".equals(pack) && item.fix() != null) {
                        FixCandidate candidate = candidate(input, item, marketplace(entry.marketplace()));
                        if (candidate != null && !stillPresent(evaluate(viewer, entry.marketplace(), candidate.listing()), item)) {
                            fixes.add(new Fix(fixCode(item), "A3", item.field(),
                                    item.fixValue() == null ? "REMOVE" : "REPLACE", clip(item.value(), 120),
                                    clip(item.fixValue(), 120), clip(item.fix(), 180)));
                        }
                    }
                }
            }
            entry.rewrites().stream().filter(option -> option.row() == resultRow.index()).map(ListingCheckResults.RewriteOption::view)
                    .forEach(fixes::add);
            rowsOut.add(new Row(resultRow.index(), resultRow.line(), level, findings, fixes));
        }
        Counts counts = new Counts(entry.result().rows().size(), (int) ready, (int) warning, (int) blocked, (int) unreadable);
        int findings = entry.result().rows().stream().mapToInt(BulkResult.Row::findings).sum();
        int minutesEstimated = Math.multiplyExact(findings, minutes);
        int cachedRows = (int) entry.result().rows().stream().filter(row -> row.detail() != null
                && (row.detail().rules().cached() || row.detail().trademark().cached() || row.detail().variation().cached())).count();
        return new Scan(entry.id(), entry.marketplace(), entry.productType(), counts, cachedRows,
                new Estimate(findings, minutesEstimated, "findings * minutesPerFinding"), rowsOut,
                "/app-api/check/listings/" + entry.id() + "/report");
    }

    private static List<Item> allItems(BulkResult.Row row) {
        return java.util.stream.Stream.of(row.detail().rules().items(), row.detail().trademark().items(),
                row.detail().variation().items()).flatMap(List::stream).toList();
    }

    private String export(ListingCheckResults.Entry entry, boolean csv, String part) {
        boolean clean = "clean".equals(part);
        char delimiter = csv ? ',' : '\t';
        List<String> header = entry.input().header() ? fit(entry.input().originalHeaders(), entry.input().labels().size()) : List.of();
        StringBuilder out = new StringBuilder();
        if (!header.isEmpty()) {
            List<String> columns = new ArrayList<>(header);
            if (!clean) {
                columns.add(messages.get("app.check.export.reason"));
            }
            append(out, columns, csv, delimiter);
        }
        for (int i = 0; i < entry.input().rows().size(); i++) {
            BulkResult.Row resultRow = entry.result().rows().get(i);
            String level = level(resultRow);
            if (clean != ("READY".equals(level) || "WARNING".equals(level))) {
                if (clean || !("BLOCKED".equals(level) || "UNREADABLE".equals(level))) {
                    continue;
                }
            }
            List<String> values = new ArrayList<>(fit(entry.input().rows().get(i).cells(), entry.input().labels().size()));
            if (!clean) {
                String reason = resultRow.main() == null
                        ? resultRow.detail() == null ? "" : resultRow.detail().problem()
                        : resultRow.main().message();
                values.add(reason == null ? "" : reason);
            }
            append(out, values, csv, delimiter);
        }
        return out.toString();
    }

    private static void append(StringBuilder out, List<String> cells, boolean csv, char delimiter) {
        out.append(cells.stream().map(cell -> {
            String safe = BulkExport.oneLine(cell == null ? "" : cell);
            return csv ? BulkExport.cell(safe) : BulkExport.defuse(safe).replace('\t', ' ');
        }).collect(Collectors.joining(String.valueOf(delimiter)))).append("\r\n");
    }

    private FixCandidate candidate(ListingCheckResults.Entry entry, int row, String code) {
        if (row < 1 || row > entry.result().rows().size()) {
            throw new Refusal(404, "row");
        }
        var resultRow = entry.result().rows().get(row - 1);
        if (resultRow.detail() == null) {
            throw new Refusal(404, "fix");
        }
        var input = entry.input().inputs().get(row - 1);
        Optional<FixCandidate> certain = resultRow.detail().rules().items().stream().filter(item -> item.fix() != null)
                .filter(item -> fixCode(item).equals(code))
                .map(item -> candidate(input, item, marketplace(entry.marketplace())))
                .filter(java.util.Objects::nonNull).findFirst();
        if (certain.isPresent()) {
            return certain.get();
        }
        return entry.rewrites().stream().filter(option -> option.row() == row)
                .filter(option -> option.view().code().equals(code))
                .map(option -> new FixCandidate(input, null, option.listing().deepCopy()))
                .findFirst().orElseThrow(() -> new Refusal(404, "fix"));
    }

    private record FixCandidate(com.thanhdatpb.listingguard.api.console.bulk.BulkCheckService.Input input, Item item,
                                ObjectNode listing) {
    }

    private FixCandidate candidate(com.thanhdatpb.listingguard.api.console.bulk.BulkCheckService.Input input, Item item,
                                   EditorMarketplace marketplace) {
        if (input.listing() == null || item.field() == null || item.value() == null) {
            return null;
        }
        ObjectNode listing = input.listing().deepCopy();
        if ("title".equals(item.field())) {
            if (!listing.path("title").asText("").strip().equals(item.value()) || item.fixValue() == null) {
                return null;
            }
            listing.put("title", item.fixValue());
        } else {
            Matcher tag = TAG_FIELD.matcher(item.field());
            if (!tag.matches()) {
                return null;
            }
            ArrayNode tags = listing.withArray("tags");
            int cleanedIndex = Integer.parseInt(tag.group(1));
            int rawIndex = rawTagIndex(tags, cleanedIndex, item.value());
            if (rawIndex < 0) {
                return null;
            }
            if (item.fixValue() == null) {
                tags.remove(rawIndex);
            } else {
                tags.set(rawIndex, com.fasterxml.jackson.databind.node.JsonNodeFactory.instance.textNode(item.fixValue()));
            }
        }
        return new FixCandidate(input, item, listing);
    }

    private static int rawTagIndex(ArrayNode tags, int cleanedIndex, String value) {
        int seen = 0;
        for (int raw = 0; raw < tags.size(); raw++) {
            if (tags.get(raw).asText().isBlank()) {
                continue;
            }
            if (seen++ == cleanedIndex) {
                return tags.get(raw).asText().strip().equals(value) ? raw : -1;
            }
        }
        return -1;
    }

    private static String fixCode(Item item) {
        String action = item.fixValue() == null ? "REMOVE" : "REPLACE";
        String identity = String.join("\u001f", item.ruleId(), item.field(), item.value(), action,
                item.fixValue() == null ? "" : item.fixValue());
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(identity.getBytes(StandardCharsets.UTF_8));
            return "A3-" + HexFormat.of().formatHex(digest, 0, 12);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is required by the Java runtime.", e);
        }
    }

    private RuleRun evaluate(Viewer viewer, String marketplace, ObjectNode listing) {
        return checks.evaluate(viewer.clientId(), new CheckRequest(marketplace, listing));
    }

    private static boolean stillPresent(RuleRun run, Item item) {
        return !run.complete() || run.findings().stream()
                .anyMatch(finding -> finding.ruleId().equals(item.ruleId()) && finding.field().equals(item.field()));
    }

    /**
     * The level of a listing from the checks run for a preview, with what the scan found about its variations. When those can be
     * out of date ({@code stale}), the listing is not called ready.
     */
    private static String level(Checked checked, BulkResult.Row original, boolean stale) {
        BulkResult.Variation variation = original.detail().variation();
        if (!checked.rules().complete() || has(checked.rules(), Severity.ERROR) || !checked.marked()
                || has(checked.marks().orElseThrow(), RiskLevel.HIGH)
                || variation.kind() == BulkResult.Kind.INCOMPLETE || variation.kind() == BulkResult.Kind.NOT_RUN
                || hasLevel(variation.items(), "error")) {
            return "BLOCKED";
        }
        if (stale || has(checked.rules(), Severity.WARNING) || has(checked.marks().orElseThrow(), RiskLevel.MEDIUM)
                || hasLevel(variation.items(), "warning")) {
            return "WARNING";
        }
        return "READY";
    }

    private static boolean has(RuleRun run, Severity severity) {
        return run.findings().stream().anyMatch(finding -> finding.severity() == severity);
    }

    private static boolean has(TrademarkResult result, RiskLevel risk) {
        return result.findings().stream().anyMatch(finding -> finding.risk() == risk);
    }

    private static String level(BulkResult.Row row) {
        if (row.status() == Status.UNREADABLE || row.status() == Status.EMPTY) {
            return "UNREADABLE";
        }
        if (row.status() == Status.NOT_CHECKED || row.detail() == null || !row.detail().rules().ran()) {
            return "BLOCKED";
        }
        BulkResult.Detail detail = row.detail();
        if ("INCOMPLETE".equals(detail.rules().readiness())
                || detail.trademark().kind() == BulkResult.Kind.INCOMPLETE
                || detail.variation().kind() == BulkResult.Kind.INCOMPLETE
                || detail.trademark().kind() == BulkResult.Kind.NOT_RUN
                || detail.variation().kind() == BulkResult.Kind.NOT_RUN
                || hasLevel(detail.rules().items(), "error") || hasLevel(detail.variation().items(), "error")
                || detail.trademark().items().stream().anyMatch(item -> "high".equals(item.level()))) {
            return "BLOCKED";
        }
        if (hasLevel(detail.rules().items(), "warning") || hasLevel(detail.variation().items(), "warning")
                || detail.trademark().items().stream().anyMatch(item -> "medium".equals(item.level()))) {
            return "WARNING";
        }
        return "READY";
    }

    private static boolean hasLevel(List<Item> items, String expected) {
        return items.stream().anyMatch(item -> expected.equals(item.level()));
    }

    public List<Fix> rewrite(Viewer viewer, String session, UUID id, int rowNumber) {
        requireRole(viewer);
        var entry = entry(viewer, session, id);
        if (!environment.getProperty("listing-guard.llm.rewrite.enabled", Boolean.class, false)) {
            throw new Refusal(404, "ai-disabled");
        }
        ListingRewriter rewriter = rewriters.getIfAvailable();
        if (rewriter == null || !rewriter.available()) {
            throw new Refusal(503, "ai-unavailable");
        }
        if (rowNumber < 1 || rowNumber > entry.result().rows().size()) {
            throw new Refusal(404, "expired");
        }
        BulkResult.Row row = entry.result().rows().get(rowNumber - 1);
        var input = entry.input().inputs().get(rowNumber - 1);
        if (input.listing() == null || row.detail() == null
                || row.status() != Status.ERROR && row.detail().trademark().items().isEmpty()) {
            throw new Refusal(422, "ai-insufficient");
        }
        var outcome = rewriter.suggest(viewer.clientId(), viewer.accountId(), entry.marketplace(), input.listing(), null);
        switch (outcome.status()) {
            case RATE_LIMITED -> throw new Refusal(429, "ai-limit");
            case UNAVAILABLE -> throw new Refusal(503, "ai-unavailable");
            case NONE_SAFE, NOT_NEEDED -> throw new Refusal(422, "ai-insufficient");
            case SUGGESTIONS -> { }
        }
        List<ListingCheckResults.RewriteOption> options = rewriteOptions(viewer, entry.marketplace(), row, input.listing(),
                outcome.candidates());
        if (options.isEmpty()) {
            throw new Refusal(422, "ai-insufficient");
        }
        if (!results.saveRewrites(owner(viewer, session), id, rowNumber, options)) {
            throw new Refusal(410, "expired");
        }
        return options.stream().map(ListingCheckResults.RewriteOption::view).toList();
    }

    private List<ListingCheckResults.RewriteOption> rewriteOptions(Viewer viewer, String marketplace, BulkResult.Row row,
                                                                   ObjectNode listing, List<RewriteCandidate> candidates) {
        List<ListingCheckResults.RewriteOption> options = new ArrayList<>();
        // A preview shows no rewrite that adds a rule finding of any level.
        Set<String> found = ruleKeys(evaluate(viewer, marketplace, listing));
        for (RewriteCandidate rewrite : candidates) {
            ObjectNode proposed = listing.deepCopy();
            if (rewrite.title() != null) {
                proposed.put("title", rewrite.title());
            }
            boolean valid = true;
            for (RewriteCandidate.TagChange change : rewrite.tags()) {
                ArrayNode tags = proposed.withArray("tags");
                int rawIndex = rawTagIndex(tags, change.index(), change.from());
                if (rawIndex < 0) {
                    valid = false;
                    break;
                }
                tags.set(rawIndex, com.fasterxml.jackson.databind.node.JsonNodeFactory.instance.textNode(change.to()));
            }
            if (!valid || !found.containsAll(ruleKeys(evaluate(viewer, marketplace, proposed)))) {
                continue;
            }
            String before = listing.path("title").asText("");
            String after = proposed.path("title").asText("");
            String code = rewriteCode(row.index(), rewrite.number(), proposed);
            Fix view = new Fix(code, "ADR-037", "title,tags", "REWRITE", clip(before, 120), clip(after, 120),
                    "Verified listing rewrite with " + rewrite.tags().size() + " tag replacement(s).");
            options.add(new ListingCheckResults.RewriteOption(row.index(), view, proposed));
        }
        return List.copyOf(options);
    }

    private static String rewriteCode(int row, int candidate, ObjectNode listing) {
        String identity = row + "\u001f" + candidate + "\u001f" + listing.toString();
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(identity.getBytes(StandardCharsets.UTF_8));
            return "ADR037-" + HexFormat.of().formatHex(digest, 0, 12);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is required by the Java runtime.", e);
        }
    }

    private void requireRole(Viewer viewer) {
        boolean allowed = viewer.admin() || viewer.owner()
                || viewer.has(ProjectRole.SELLER) || viewer.has(ProjectRole.LEAD);
        if (!allowed) {
            throw new Refusal(403, "forbidden");
        }
    }

    private EditorMarketplace marketplace(String code) {
        return EditorMarketplace.parse(code).orElseThrow(() -> new Refusal(400, "marketplace"));
    }

    private void validateType(String type) {
        if (!type.isBlank() && !rulesets.ruleset().productClasses().types().containsKey(type)) {
            throw new Refusal(400, "product-type");
        }
    }

    private static ListingCheckResults.Owner owner(Viewer viewer, String session) {
        return new ListingCheckResults.Owner(viewer.clientId(), viewer.accountId(), session);
    }

    private ListingCheckResults.Entry entry(Viewer viewer, String session, UUID id) {
        return results.find(owner(viewer, session), id).orElseThrow(() -> new Refusal(410, "expired"));
    }

    private static List<String> fit(List<String> cells, int size) {
        List<String> fitted = new ArrayList<>(cells);
        while (fitted.size() < size) {
            fitted.add("");
        }
        return List.copyOf(fitted.subList(0, size));
    }

    private static String clip(String text, int limit) {
        if (text == null || text.codePointCount(0, text.length()) <= limit) {
            return text;
        }
        return text.substring(0, text.offsetByCodePoints(0, limit - 1)) + "…";
    }
}
