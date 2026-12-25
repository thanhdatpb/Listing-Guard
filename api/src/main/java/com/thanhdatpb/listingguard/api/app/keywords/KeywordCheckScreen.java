package com.thanhdatpb.listingguard.api.app.keywords;

import com.thanhdatpb.listingguard.api.app.Coded;
import com.thanhdatpb.listingguard.api.app.Viewer;
import com.thanhdatpb.listingguard.api.app.keywords.KeywordCheckView.Detail;
import com.thanhdatpb.listingguard.api.app.keywords.KeywordCheckView.Mark;
import com.thanhdatpb.listingguard.api.app.keywords.KeywordCheckView.Past;
import com.thanhdatpb.listingguard.api.app.keywords.KeywordCheckView.PastPage;
import com.thanhdatpb.listingguard.api.app.keywords.KeywordCheckView.Reason;
import com.thanhdatpb.listingguard.api.app.keywords.KeywordCheckView.Use;
import com.thanhdatpb.listingguard.api.app.web.AppWebRoutes;
import com.thanhdatpb.listingguard.api.console.ConsoleDates;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.ProjectRole;
import com.thanhdatpb.listingguard.api.app.keywords.KeywordCheckView.Context;
import com.thanhdatpb.listingguard.api.app.keywords.KeywordCheckView.Group;
import com.thanhdatpb.listingguard.api.app.keywords.KeywordCheckView.Line;
import com.thanhdatpb.listingguard.api.app.keywords.KeywordCheckView.Option;
import com.thanhdatpb.listingguard.api.app.keywords.KeywordCheckView.Reported;
import com.thanhdatpb.listingguard.api.app.keywords.KeywordCheckView.Result;
import com.thanhdatpb.listingguard.api.app.keywords.KeywordCheckView.Summary;
import com.thanhdatpb.listingguard.api.console.ConsoleMessages;
import com.thanhdatpb.listingguard.api.console.workspace.TrademarkSentences;
import com.thanhdatpb.listingguard.api.console.bulk.BulkExport;
import com.thanhdatpb.listingguard.api.console.bulk.DelimitedText;
import com.thanhdatpb.listingguard.api.console.phrase.PhraseConsoleResults;
import com.thanhdatpb.listingguard.api.console.phrase.PhraseConsoleResults.Owner;
import com.thanhdatpb.listingguard.api.console.phrase.PhraseInputTable;
import com.thanhdatpb.listingguard.api.feedback.FeedbackFindings;
import com.thanhdatpb.listingguard.api.feedback.FeedbackSource;
import com.thanhdatpb.listingguard.api.feedback.FeedbackVerdict;
import com.thanhdatpb.listingguard.api.feedback.FindingFeedbackService;
import com.thanhdatpb.listingguard.api.phrase.PhraseScreeningProperties;
import com.thanhdatpb.listingguard.api.phrase.PhraseScreeningRequest;
import com.thanhdatpb.listingguard.api.phrase.PhraseScreeningRequest.PhraseInput;
import com.thanhdatpb.listingguard.api.phrase.PhraseScreeningResponse;
import com.thanhdatpb.listingguard.api.phrase.PhraseScreeningService;
import com.thanhdatpb.listingguard.api.trademark.TrademarkCatalogRuntime;
import com.thanhdatpb.listingguard.api.trademark.TrademarkRulesets;
import com.thanhdatpb.listingguard.trademark.RiskLevel;
import com.thanhdatpb.listingguard.trademark.config.RuleIds;
import com.thanhdatpb.listingguard.trademark.Completeness;
import com.thanhdatpb.listingguard.trademark.PhraseScreening.Source;
import com.thanhdatpb.listingguard.trademark.PhraseScreening.Verdict;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.regex.Pattern;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.stream.Collectors;
import com.thanhdatpb.listingguard.trademark.normalize.TextNormalizer;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/**
 * The keyword check of "Kiểm nhanh" (ADR-086): what the form offers, the run (the phrase screening of ADR-055, as the Console runs it, with no check in the
 * browser), the three groups of the answer, the sheets of each group and the "Báo nhầm" of one finding (ADR-034). A phrase that could not be checked in full is
 * never "Dùng được": it is in "Cần xem". The answer is kept 59 minutes in memory, for the account and the session that asked, and nowhere else.
 */
@Service
@ConditionalOnExpression("${listing-guard.console.enabled:false} && ${listing-guard.phrase-screening.enabled:false}")
public class KeywordCheckScreen {

    static final String BLOCK = "BLOCK";
    static final String REVIEW = "REVIEW";
    static final String CLEAR = "CLEAR";
    static final String UNCHECKED = "UNCHECKED";
    static final List<String> GROUPS = List.of(BLOCK, REVIEW, CLEAR, UNCHECKED);
    private static final int INPUT_BYTES = 1024 * 1024;
    private static final int MAX_KEPT = 64;
    private static final List<String> MARKETPLACES = List.of("ETSY", "AMAZON");

    /** A refusal of the form: {@code status} is the HTTP status and {@code code} the stable name of why (the screen has a sentence for each). */
    public static class Refusal extends RuntimeException {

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

    private final PhraseScreeningService service;
    private final PhraseScreeningProperties properties;
    private final TrademarkRulesets rulesets;
    private final PhraseConsoleResults results;
    private final FindingFeedbackService feedback;
    private final TrademarkCatalogRuntime runtime;
    private final ConsoleMessages messages;
    private final Environment environment;
    private final JdbcTemplate jdbc;
    private final PhraseCheckHistory history;
    private final ObjectProvider<PhraseUsage> usage;
    private final TrademarkSentences sentences;
    /** The product type of each kept result, so a sheet gives the reasons the screen did. Bounded like the results. */
    private final Map<UUID, String> types = new LinkedHashMap<>();

    public KeywordCheckScreen(PhraseScreeningService service, PhraseScreeningProperties properties, TrademarkRulesets rulesets, PhraseConsoleResults results,
                              FindingFeedbackService feedback, TrademarkCatalogRuntime runtime, ConsoleMessages messages, Environment environment,
                              JdbcTemplate jdbc, PhraseCheckHistory history, ObjectProvider<PhraseUsage> usage, TrademarkSentences sentences) {
        this.sentences = sentences;
        this.history = history;
        this.usage = usage;
        this.service = service;
        this.properties = properties;
        this.rulesets = rulesets;
        this.results = results;
        this.feedback = feedback;
        this.runtime = runtime;
        this.messages = messages;
        this.environment = environment;
        this.jdbc = jdbc;
    }

    public Context context(Viewer viewer) {
        Locale locale = viewer.locale();
        var productTypes = rulesets.ruleset().productClasses().types();
        List<Option> options = new ArrayList<>();
        options.add(new Option("", messages.get(locale, "app.check.type.none")));
        productTypes.forEach((code, classes) -> options.add(new Option(code, messages.get(locale, "app.check.type.label",
                messages.getOrDefault("app.check.type." + code, code), classes.stream().map(String::valueOf).collect(Collectors.joining(", "))))));
        String type = productTypes.containsKey("apparel") ? "apparel" : "";
        List<Option> marketplaces = MARKETPLACES.stream().map(code -> new Option(code, messages.get(locale, "app.check.marketplace." + code.toLowerCase(Locale.ROOT)))).toList();
        // with neither a catalog nor a watchlist the service has nothing to check against, and says so; the form says it first
        String state = runtime.ready() || runtime.demoStatus(viewer.clientId()).isPresent() ? "READY" : "NO_CATALOG";
        return new Context(state, properties.maxPhrases(), options, type, marketplaces, "ETSY", "/app-api/check/keywords");
    }

    // ------------------------------------------------------------------ the run

    public Result run(Viewer viewer, String session, String data, String marketplace, String productType) {
        return run(viewer, session, data, marketplace, productType, null, null);
    }

    /** The columns of a table in {@code data} and the ones taken when the person chose none; no column when the text is one phrase a line. */
    public KeywordCheckView.Columns columns(Viewer viewer, String data) {
        if (data == null || data.isBlank() || data.getBytes(StandardCharsets.UTF_8).length > INPUT_BYTES) {
            return new KeywordCheckView.Columns(List.of(), -1, -1);
        }
        String first = data.lines().findFirst().orElse("");
        if (first.indexOf(',') < 0 && first.indexOf('\t') < 0) {
            return new KeywordCheckView.Columns(List.of(), -1, -1);
        }
        try {
            PhraseInputTable table = PhraseInputTable.read(data);
            List<Option> columns = new ArrayList<>();
            for (int i = 0; i < table.headers().size(); i++) {
                String header = table.headers().get(i);
                columns.add(new Option(String.valueOf(i), header.isEmpty() ? messages.get(viewer.locale(), "app.check.column.n", i + 1) : header));
            }
            int phrase = table.guess(false);
            int volume = table.guess(true);
            return new KeywordCheckView.Columns(columns, phrase, volume == phrase ? -1 : volume);
        } catch (DelimitedText.FormatException | IllegalArgumentException notATable) {
            return new KeywordCheckView.Columns(List.of(), -1, -1);
        }
    }

    /**
     * The run with the columns the person chose ({@code null}: the ones the server guesses). A choice is read only when the text is a table; a column
     * outside the table is a refusal, as it is in the Console.
     */
    public Result run(Viewer viewer, String session, String data, String marketplace, String productType, Integer phraseColumn, Integer volumeColumn) {
        if (data == null || data.isBlank()) {
            throw new Refusal(400, "empty");
        }
        if (data.getBytes(StandardCharsets.UTF_8).length > INPUT_BYTES) {
            throw new Refusal(413, "size");
        }
        String market = marketplace == null || marketplace.isBlank() ? "ETSY" : marketplace.toUpperCase(Locale.ROOT);
        if (!MARKETPLACES.contains(market)) {
            throw new Refusal(400, "marketplace");
        }
        String type = productType == null || productType.isBlank() ? null : productType;
        if (type != null && !rulesets.ruleset().productClasses().types().containsKey(type)) {
            throw new Refusal(400, "type");
        }
        List<PhraseInput> input = phraseColumn == null && volumeColumn == null ? parse(data) : chosen(data, phraseColumn, volumeColumn);
        if (input.isEmpty()) {
            throw new Refusal(400, "empty");
        }
        if (input.size() > properties.maxPhrases()) {
            throw new Refusal(400, "too-many-phrases");
        }
        PhraseScreeningResponse response = service.screenConsole(viewer.clientId(), viewer.accountId(), new PhraseScreeningRequest(input, market, type));
        PhraseConsoleResults.Result stored = results.store(owner(viewer, session), response);
        synchronized (types) {
            types.put(stored.id(), type == null ? "" : type);
            while (types.size() > MAX_KEPT) {
                types.remove(types.keySet().iterator().next());
            }
        }
        List<Group> groups = groups(viewer.locale(), stored, classes(type));
        LocalDate source = sourceDate(response.catalogVersion());
        history.record(viewer.clientId(), viewer.accountId(), market, response.catalogVersion(), source,
                stored.rows().stream().map(row -> new PhraseCheckHistory.Entry(row.view().text(), level(groupOf(row)))).toList());
        var summary = response.summary();
        return new Result(stored.id(), market, date(source), response.completeness() == Completeness.COMPLETE,
                messages.disclaimerNote(response.disclaimer()), new Summary(response.phrases().size(), summary.duplicates(), summary.dropped(), summary.fuzzySkipped()),
                groups, "/app-api/check/keywords/" + stored.id() + "/sheet", "/app-api/check/keywords/" + stored.id() + "/report");
    }

    private static Owner owner(Viewer viewer, String session) {
        return new Owner(viewer.clientId(), viewer.accountId(), session);
    }

    /**
     * A file of Cerebro or Magnet is a table with a keyword column (and a volume column); anything else is one phrase a line. The same reading the Console's
     * page of phrase screening gives, so the two never count differently.
     */
    private static List<PhraseInput> parse(String text) {
        String first = text.lines().findFirst().orElse("");
        if (first.indexOf(',') >= 0 || first.indexOf('\t') >= 0) {
            try {
                PhraseInputTable table = PhraseInputTable.read(text);
                int phrase = table.guess(false);
                if (phrase >= 0) {
                    int volume = table.guess(true);
                    return table.values(phrase, volume == phrase ? -1 : volume);
                }
            } catch (DelimitedText.FormatException | IllegalArgumentException notATable) {
                // one phrase a line, below
            }
        }
        return text.lines().map(String::strip).filter(line -> !line.isEmpty()).map(line -> new PhraseInput(line, null)).toList();
    }

    private static List<PhraseInput> chosen(String text, Integer phraseColumn, Integer volumeColumn) {
        PhraseInputTable table;
        try {
            table = PhraseInputTable.read(text);
        } catch (DelimitedText.FormatException | IllegalArgumentException notATable) {
            throw new Refusal(400, "mapping");
        }
        int phrase = phraseColumn == null ? -1 : phraseColumn;
        int volume = volumeColumn == null ? -1 : volumeColumn;
        int size = table.headers().size();
        if (phrase < 0 || phrase >= size || volume < -1 || volume >= size || phrase == volume) {
            throw new Refusal(400, "mapping");
        }
        return table.values(phrase, volume);
    }

    private Set<Integer> classes(String type) {
        if (type == null || type.isEmpty()) {
            return Set.of();
        }
        var classes = rulesets.ruleset().productClasses().types().get(type);
        return classes == null ? Set.of() : new TreeSet<>(classes);
    }

    private LocalDate sourceDate(String version) {
        return version == null ? null
                : jdbc.query("SELECT source_date FROM trademark_catalog_version WHERE version = ?", (rs, n) -> rs.getObject(1, LocalDate.class), version)
                        .stream().findFirst().orElse(null);
    }

    private String date(LocalDate date) {
        return date == null ? null : messages.date(date.atStartOfDay(messages.zone()).toInstant());
    }

    // ------------------------------------------------------------------ the groups

    /** Which group a phrase is in: only a phrase checked in full and clear is "Ổn"; one with nothing found but not checked in full is "Chưa kiểm". */
    static String groupOf(PhraseConsoleResults.Row row) {
        var view = row.view();
        if (view.verdict() == Verdict.BLOCK) {
            return BLOCK;
        }
        if (view.completeness() != Completeness.COMPLETE) {
            return row.findings().isEmpty() ? UNCHECKED : REVIEW;
        }
        return view.verdict() == Verdict.CLEAR ? CLEAR : REVIEW;
    }

    private List<Group> groups(Locale locale, PhraseConsoleResults.Result result, Set<Integer> classes) {
        Map<String, List<Line>> lines = new LinkedHashMap<>();
        GROUPS.forEach(code -> lines.put(code, new ArrayList<>()));
        for (int i = 0; i < result.rows().size(); i++) {
            PhraseConsoleResults.Row row = result.rows().get(i);
            lines.get(groupOf(row)).add(line(locale, row, classes, i));
        }
        return GROUPS.stream().map(code -> new Group(code, messages.get(locale, "app.check.group." + code.toLowerCase(Locale.ROOT)), lines.get(code).size(),
                lines.get(code))).toList();
    }

    private Line line(Locale locale, PhraseConsoleResults.Row row, Set<Integer> classes, int index) {
        var view = row.view();
        boolean clear = groupOf(row).equals(CLEAR);
        if (clear) {
            return new Line(view.text(), view.searchVolume(), null, null, null, null, false, index);
        }
        if (row.findings().isEmpty()) {
            return new Line(view.text(), view.searchVolume(), null, messages.get(locale, "app.check.reason.unchecked"), null, null, true, index);
        }
        PhraseConsoleResults.Finding entry = row.findings().get(0);
        var finding = entry.view();
        String mark = finding.mark();
        String match = finding.source() == Source.RULE || mark == null ? null
                : mark + " · " + messages.get(locale, finding.source() == Source.WATCHLIST ? "app.check.match.watchlist"
                        : RuleIds.FAMOUS_NAME.equals(finding.ruleId()) ? "app.check.match.famous" : "app.check.match.registered");
        String url = finding.sourceLinks().stream().map(link -> link.url()).findFirst().orElse(null);
        return new Line(view.text(), view.searchVolume(), match, reason(locale, finding, classes), url, entry.target().position(), false, index);
    }

    private String reason(Locale locale, PhraseScreeningResponse.PhraseFindingView finding, Set<Integer> classes) {
        String base;
        if (finding.source() == Source.WATCHLIST) {
            base = messages.get(locale, "app.check.reason.watchlist");
        } else if (finding.source() == Source.RULE) {
            return messages.ruleExplanation(locale, finding.ruleId());
        } else if (RuleIds.FAMOUS_NAME.equals(finding.ruleId())) {
            // ADR-138: a name of the lists says so; it is no claim about a registration
            base = messages.get(locale, finding.risk() == RiskLevel.HIGH ? "app.check.reason.famous" : "app.check.reason.famous-review");
        } else {
            String mark = finding.mark() == null ? "" : finding.mark();
            base = switch (finding.matchType()) {
                case EXACT -> messages.get(locale, "app.check.reason.exact");
                case PHRASE -> messages.get(locale, "app.check.reason.phrase", Math.max(2, mark.strip().split("\\s+").length));
                case FUZZY -> messages.get(locale, "app.check.reason.fuzzy", finding.matchedAlias() == null ? mark : finding.matchedAlias());
                case PLURAL -> messages.get(locale, "app.check.reason.plural");
                case SOUND_ALIKE -> messages.get(locale, "app.check.reason.sound-alike",
                        finding.matchedAlias() == null ? mark : finding.matchedAlias());
                case WORD_ORDER_VARIANT -> messages.get(locale, "app.check.reason.word-order");
                case CONTEXT -> messages.ruleExplanation(locale, finding.ruleId());
            };
        }
        // ADR-130: a finding lower because of its words says why, in place of how it matched
        if (finding.source() == Source.CATALOG) {
            base = sentences.fresh(locale, finding.mark(), TrademarkSentences.codes(finding.riskAdjustments()), finding.risk()).orElse(base);
        }
        return classes.isEmpty() ? base : base + messages.get(locale, "app.check.reason.class", classes.stream().map(String::valueOf).collect(Collectors.joining(", ")));
    }

    // ------------------------------------------------------------------ the drawer of a phrase and the past checks

    private static final Pattern SERIAL = Pattern.compile("uspto:([0-9]{8})");

    static String level(String group) {
        return switch (group) {
            case BLOCK -> "FIX";
            case REVIEW -> "WATCH";
            case CLEAR -> "OK";
            default -> "UNCHECKED";
        };
    }

    private Coded coded(Locale locale, String level) {
        return new Coded(level, messages.get(locale, "app.level." + level.toLowerCase(Locale.ROOT)));
    }

    /**
     * The drawer of one phrase of an answer: the marks of the catalog that answer was checked against (the ones of its findings, and one written exactly as
     * the phrase, live or dead), why the level was given, and the listings that use the phrase.
     *
     * @throws Refusal {@code expired} (410), {@code finding} (404)
     */
    public Detail detail(Viewer viewer, String session, UUID id, int index) {
        PhraseConsoleResults.Result result = results.find(owner(viewer, session), id).orElseThrow(() -> new Refusal(410, "expired"));
        if (index < 0 || index >= result.rows().size()) {
            throw new Refusal(404, "finding");
        }
        PhraseConsoleResults.Row row = result.rows().get(index);
        Locale locale = viewer.locale();
        String type;
        synchronized (types) {
            type = types.get(id);
        }
        Set<Integer> classes = classes(type);
        TextNormalizer normalizer = new TextNormalizer(rulesets.ruleset().normalization());
        Set<String> wanted = new LinkedHashSet<>();
        wanted.add(normalizer.normalizeMark(row.view().text()));
        row.findings().stream().map(finding -> finding.view().mark()).filter(Objects::nonNull).forEach(mark -> wanted.add(normalizer.normalizeMark(mark)));
        List<Reason> reasons = row.findings().stream().map(finding -> new Reason(finding.view().ruleId(), reason(locale, finding.view(), classes))).toList();
        if (reasons.isEmpty() && UNCHECKED.equals(groupOf(row))) {
            reasons = List.of(new Reason(UNCHECKED, messages.get(locale, "app.check.reason.unchecked")));
        }
        String version = result.response().catalogVersion();
        PhraseUsage search = usage.getIfAvailable();
        List<Use> uses = null;
        boolean more = false;
        if (search != null) {
            PhraseUsage.Found found = search.find(viewer.actor(), row.view().text(), normalizer::normalizeMark);
            more = found.more();
            uses = found.listings().stream().map(use -> use(locale, use)).toList();
        }
        return new Detail(row.view().text(), coded(locale, level(groupOf(row))), date(sourceDate(version)), marks(locale, version, wanted), reasons, uses, more);
    }

    private Use use(Locale locale, PhraseUsage.Use use) {
        String market = messages.getOrDefault("queue.market." + use.marketplace().toLowerCase(Locale.ROOT), use.marketplace());
        String places = use.places().stream().map(place -> messages.get(locale, "app.check.place." + place)).collect(Collectors.joining(", "));
        return new Use(use.id().toString(), use.sku(), use.title(), use.account() + " · " + market,
                messages.get(locale, "workspace.status." + use.status().toLowerCase(Locale.ROOT)), coded(locale, use.level()), places,
                AppWebRoutes.LISTINGS.path() + "/" + use.id());
    }

    private List<Mark> marks(Locale locale, String version, Set<String> normalized) {
        if (version == null || normalized.isEmpty()) {
            return List.of();
        }
        record Entry(String display, String classes, String status, String serial) {
        }
        List<Entry> entries = jdbc.query("SELECT e.display, array_to_string(e.nice_classes, ', ') AS classes, e.status, array_to_string(e.source_ids, ',') AS sources "
                + "FROM trademark_entry e JOIN trademark_catalog_version v ON v.id = e.catalog_version_id WHERE v.version = ? AND e.normalized = ANY (?) "
                + "ORDER BY e.normalized", (rs, n) -> {
                    var match = SERIAL.matcher(Objects.requireNonNullElse(rs.getString("sources"), ""));
                    return new Entry(rs.getString("display"), rs.getString("classes"), rs.getString("status"), match.find() ? match.group(1) : null);
                }, version, normalized.toArray(String[]::new));
        String[] serials = entries.stream().map(Entry::serial).filter(Objects::nonNull).distinct().toArray(String[]::new);
        Map<String, String> owners = new HashMap<>();
        if (serials.length > 0) {
            jdbc.query("SELECT o.serial_no, string_agg(o.raw_owner_name, '; ' ORDER BY o.raw_owner_name) AS names FROM tm_owner o WHERE o.bundle_id = "
                    + "(SELECT id FROM tm_data_bundle WHERE catalog_version = ? ORDER BY imported_at DESC LIMIT 1) AND o.serial_no = ANY (?) GROUP BY o.serial_no",
                    (org.springframework.jdbc.core.RowCallbackHandler) rs -> owners.put(rs.getString("serial_no"), rs.getString("names")), version, serials);
        }
        return entries.stream().map(entry -> new Mark(entry.display(), entry.serial(), entry.serial() == null ? null : owners.get(entry.serial()), entry.classes(),
                "REGISTERED".equals(entry.status()) || "PENDING".equals(entry.status()),
                messages.get(locale, "app.check.status." + entry.status().toLowerCase(Locale.ROOT)), entry.serial() == null ? null
                        : "https://tsdr.uspto.gov/#caseNumber=" + entry.serial() + "&caseSearchType=US_APPLICATION&caseType=DEFAULT&searchType=statusSearch"))
                .toList();
    }

    /** The past checks of the client, for the people who check, as the history of the listing checks. */
    public PastPage past(Viewer viewer, String query, int page) {
        if (!(viewer.admin() || viewer.owner() || viewer.has(ProjectRole.SELLER) || viewer.has(ProjectRole.LEAD))) {
            throw new Refusal(403, "forbidden");
        }
        String text = query == null ? "" : query.strip();
        int number = Math.max(1, page);
        PhraseCheckHistory.Page found = history.find(viewer.clientId(), text.length() > 120 ? text.substring(0, 120) : text, number);
        Locale locale = viewer.locale();
        List<Past> rows = found.rows().stream().map(row -> new Past(row.phrase(), coded(locale, row.level()),
                messages.get(locale, "app.check.marketplace." + row.marketplace().toLowerCase(Locale.ROOT)), date(row.catalogDate()), row.email(),
                ConsoleDates.dateTime(messages, row.checkedAt()))).toList();
        return new PastPage(rows, found.total(), number, (int) Math.max(1, (found.total() + PhraseCheckHistory.PAGE_SIZE - 1) / PhraseCheckHistory.PAGE_SIZE),
                history.retentionDays());
    }

    // ------------------------------------------------------------------ the sheets

    /**
     * The phrases of a group (or of all) as text to paste into a Sheet (tab-separated: phrase, group, reason) or to download (comma-separated: phrase, volume,
     * group, reason). A cell that could run as a formula is defused. Empty when the result has expired.
     */
    public Optional<String> sheet(Viewer viewer, String session, UUID id, String group, boolean csv) {
        return results.find(owner(viewer, session), id).map(result -> {
            Locale locale = viewer.locale();
            String type;
            synchronized (types) {
                type = types.get(id);
            }
            List<Group> groups = groups(locale, result, classes(type));
            String wanted = group == null ? "ALL" : group.toUpperCase(Locale.ROOT);
            StringBuilder out = new StringBuilder();
            List<String> head = csv ? List.of(messages.get(locale, "app.check.col.phrase"), messages.get(locale, "app.check.col.volume"),
                    messages.get(locale, "app.check.col.group"), messages.get(locale, "app.check.col.reason"))
                    : List.of(messages.get(locale, "app.check.col.phrase"), messages.get(locale, "app.check.col.group"), messages.get(locale, "app.check.col.reason"));
            line(out, csv, head);
            for (Group item : groups) {
                if (!wanted.equals("ALL") && !wanted.equals(item.code())) {
                    continue;
                }
                for (Line row : item.rows()) {
                    String reason = row.reason() == null ? "" : row.reason();
                    line(out, csv, csv ? List.of(row.phrase(), row.volume() == null ? "" : row.volume().toString(), item.label(), reason)
                            : List.of(row.phrase(), item.label(), reason));
                }
            }
            return out.toString();
        });
    }

    private static void line(StringBuilder out, boolean csv, List<String> cells) {
        out.append(cells.stream().map(cell -> {
            String safe = BulkExport.defuse(BulkExport.oneLine(cell == null ? "" : cell));
            return csv ? BulkExport.cell(safe) : safe.replace('\t', ' ');
        }).collect(Collectors.joining(csv ? "," : "\t"))).append(csv ? "\r\n" : "\n");
    }

    // ------------------------------------------------------------------ "Báo nhầm"

    /**
     * Records that a finding of this answer is wrong, with the reader's short reason, as the Console does (ADR-034: no new mechanism, the note is the reader's
     * own words).
     *
     * @throws Refusal {@code expired} (410), {@code finding} (404), {@code reason} (400)
     */
    public Reported report(Viewer viewer, String session, UUID id, int position, String reason) {
        String note = reason == null ? "" : reason.strip();
        if (note.isEmpty() || note.codePointCount(0, note.length()) > FindingFeedbackService.MAX_NOTE_CHARS) {
            throw new Refusal(400, "reason");
        }
        PhraseConsoleResults.Result result = results.find(owner(viewer, session), id).orElseThrow(() -> new Refusal(410, "expired"));
        var entry = result.rows().stream().flatMap(row -> row.findings().stream()).filter(item -> item.target().position() == position).findFirst()
                .orElseThrow(() -> new Refusal(404, "finding"));
        var view = entry.view();
        var metadata = new FeedbackFindings.Resolved(result.response().marketplace(), result.response().analysisVersion(), view.ruleId(),
                FeedbackSource.valueOf(view.source().name()), view.risk().name(), result.response().rulesetVersion(), result.response().catalogVersion(), null);
        feedback.recordPhrase(viewer.clientId(), viewer.accountId(), entry.target(), FeedbackVerdict.FALSE_POSITIVE, metadata, note);
        return new Reported(true);
    }
}
