package com.thanhdatpb.listingguard.api.console.workspace;

import com.thanhdatpb.listingguard.api.console.ConsoleDates;
import com.thanhdatpb.listingguard.api.console.ConsoleMessages;
import com.thanhdatpb.listingguard.api.console.FindingSources;
import com.thanhdatpb.listingguard.api.feedback.FeedbackTarget;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.SellerAccount;
import com.thanhdatpb.listingguard.api.workspace.profile.RuleCatalog;
import com.thanhdatpb.listingguard.api.workspace.requirements.TemplateFinding;
import com.thanhdatpb.listingguard.api.workspace.requirements.TemplateMerge;
import com.thanhdatpb.listingguard.api.workspace.profile.RuleEntry;
import com.thanhdatpb.listingguard.api.workspace.profile.RuleProfiles;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditEnabled;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditModels.AuditView;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditModels.StoredAudit;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditModels.StoredFinding;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditStore;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditTypes.State;
import com.thanhdatpb.listingguard.api.workspace.audit.FieldTexts;
import com.thanhdatpb.listingguard.api.workspace.audit.ListingAuditor;
import com.thanhdatpb.listingguard.api.workspace.audit.WorkspaceHighlights;
import com.thanhdatpb.listingguard.trademark.config.RuleIds;
import java.util.ArrayList;
import java.util.Locale;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/**
 * What the workspace pages show of the background audit (ADR-061): the word and the shape of a listing's state, and the detail page's
 * content with its marked text and its table of findings. Every string is a message of both languages; every piece of listing text is
 * printed by the page with {@code th:text}.
 */
@Component
@AuditEnabled
public class WorkspaceAuditViews {

    /** The state of one row of the list: the css and sprite code, and the word. */
    public record StateView(String code, String label) {
    }

    /** One piece of a field; {@code tip} is the id of the tooltip of a marked piece. */
    public record SegmentView(String text, int finding, String tone, String severity, String tip) {

        public boolean marked() {
            return finding >= 0;
        }
    }

    public record FieldView(String path, String label, List<SegmentView> segments, boolean flagged, String flagSeverity, String flagLevel) {
    }

    /** One finding of the table; {@code number} is the 1-based number the marked text and the tooltip refer to. */
    public record FindingRow(int number, String tip, String level, String tone, String severity, String levelLabel, String fieldLabel,
                             String mark, String source, String rule, String serial, String tsdrUrl, boolean fresh, boolean positioned,
                             String message, String suggestion, boolean knownPlace, String ruleSource, String levelNote) {

        /** A finding of a page without rule profiles (ADR-067): no source line and no note on the level. */
        public FindingRow(int number, String tip, String level, String tone, String severity, String levelLabel, String fieldLabel, String mark,
                          String source, String rule, String serial, String tsdrUrl, boolean fresh, boolean positioned, String message,
                          String suggestion, boolean knownPlace) {
            this(number, tip, level, tone, severity, levelLabel, fieldLabel, mark, source, rule, serial, tsdrUrl, fresh, positioned, message, suggestion,
                    knownPlace, null, null);
        }
    }

    public record Detail(StateView state, String audited, boolean trademarkRan, String catalogVersion, List<FieldView> fields,
                         List<FindingRow> findings, boolean hasNew, int errors, int warnings) {
    }

    private final AuditStore store;
    private final ConsoleMessages messages;
    private final ObjectProvider<RuleProfiles> profiles;
    private final ObjectProvider<RuleCatalog> catalog;
    private final ObjectProvider<FindingSources> sources;

    /** Why a trademark finding is lower because of its words (ADR-130), in the language of the request. */
    private final TrademarkSentences sentences;

    public WorkspaceAuditViews(AuditStore store, ConsoleMessages messages, ObjectProvider<RuleProfiles> profiles, ObjectProvider<RuleCatalog> catalog,
                               ObjectProvider<FindingSources> sources, TrademarkSentences sentences) {
        this.sentences = sentences;
        this.store = store;
        this.messages = messages;
        this.profiles = profiles;
        this.catalog = catalog;
        this.sources = sources;
    }

    public StateView state(State state) {
        String code = state.name().toLowerCase(Locale.ROOT);
        return new StateView(code, messages.get("workspace.audit.state." + code));
    }

    /** The state of a listing that was never audited. */
    public StateView none() {
        return new StateView("none", messages.get("workspace.check.none"));
    }

    public StateView of(AuditView view) {
        return view == null ? none() : state(view.state());
    }

    /** The detail page's audit parts, or empty when the listing has no audit yet. */
    public Optional<Detail> detail(UUID clientId, Listing listing) {
        return detail(clientId, listing, null);
    }

    /**
     * The same, with the source and the project's level of each rule finding when the rule profiles are on and the account has a project (ADR-067 §7):
     * where the rule comes from (the marketplace's policy with its link and how well it is backed, or an internal rule of the project), and, when the level
     * is not the one the ruleset gave, the level the project set and why.
     */
    public Optional<Detail> detail(UUID clientId, Listing listing, SellerAccount account) {
        Optional<StoredAudit> audit = store.audit(clientId, listing.id());
        if (audit.isEmpty()) {
            return Optional.empty();
        }
        List<StoredFinding> findings = store.findings(clientId, listing.id());
        Map<String, String> texts = FieldTexts.of(listing.fields());
        if (listing.designText() != null) {
            texts.put(com.thanhdatpb.listingguard.api.workspace.audit.ListingAuditor.DESIGN_TEXT_FIELD, listing.designText());
        }
        List<WorkspaceHighlights.Field> highlighted = WorkspaceHighlights.build(texts, findings);
        List<FieldView> fields = new ArrayList<>();
        for (WorkspaceHighlights.Field field : highlighted) {
            List<SegmentView> segments = new ArrayList<>();
            for (WorkspaceHighlights.Segment segment : field.segments()) {
                segments.add(new SegmentView(segment.text(), segment.finding(), segment.tone(),
                        segment.marked() ? WorkspaceHighlights.severity(segment.tone()) : "", segment.marked() ? tip(segment.finding()) : ""));
            }
            boolean flagged = !field.flagged().isEmpty();
            fields.add(new FieldView(field.path(), fieldLabel(field.path()), List.copyOf(segments), flagged,
                    flagged ? WorkspaceHighlights.severity(field.flagTone()) : "", flagged ? messages.get("reaudit.level." + field.flagTone()) : ""));
        }
        RuleProfiles ruleProfiles = account == null || account.projectId() == null ? null : profiles.getIfAvailable();
        RuleProfiles.View profile = ruleProfiles == null ? null : ruleProfiles.view(clientId, account.projectId());
        RuleCatalog rules = profile == null ? null : catalog.getIfAvailable();
        FindingSources findingSources = profile == null ? null : sources.getIfAvailable();
        List<FindingRow> rows = new ArrayList<>();
        for (int i = 0; i < findings.size(); i++) {
            StoredFinding f = findings.get(i);
            String[] described = describe(f, account, profile, rules, findingSources);
            String ruleSource = described[0];
            String levelNote = described[1];
            final int index = i;
            boolean inText = f.field() != null && texts.containsKey(f.field());
            boolean marked = fields.stream().anyMatch(field -> field.segments().stream().anyMatch(s -> s.finding() == index));
            rows.add(new FindingRow(i + 1, tip(i), f.level().name().toLowerCase(Locale.ROOT), f.level().code(), WorkspaceHighlights.severity(f.level().code()),
                    messages.get("reaudit.level." + f.level().code()), f.field() == null ? "" : fieldLabel(f), f.mark(),
                    sourceLabel(f), f.ruleId(), f.serial(), f.tsdrUrl(),
                    f.isNew(), marked, text(f), f.suggestion(), inText, ruleSource, levelNote));
        }
        StoredAudit a = audit.get();
        return Optional.of(new Detail(state(a.state()), ConsoleDates.dateTime(messages, a.auditedAt()), a.trademarkRan(), a.catalogVersion(), fields,
                List.copyOf(rows), a.newCount() > 0, a.errorCount(), a.warningCount()));
    }

    /** Whether the findings have an evidence drawer (ADR-073): only while the work queue is on. */
    private boolean evidenceOn;

    @org.springframework.beans.factory.annotation.Autowired
    void setEvidence(ObjectProvider<com.thanhdatpb.listingguard.api.workspace.queue.EvidenceService> evidence) {
        this.evidenceOn = evidence.getIfAvailable() != null;
    }

    /** The address of the evidence of a stored finding of a listing, or null while the work queue is off. */
    String evidenceHref(UUID listingId, StoredFinding f, String inputHash) {
        return evidenceOn && inputHash != null ? "/console/workspace/evidence?listing=" + listingId + "&position=" + f.position() + "&hash=" + inputHash : null;
    }

    /** The same two lines for the evidence of a finding (ADR-073 §7): the source of a finding of a rule and why its level in the project is not the ruleset's. */
    String[] sourceAndLevel(UUID clientId, StoredFinding f, String marketplace, UUID projectId) {
        RuleProfiles ruleProfiles = projectId == null ? null : profiles.getIfAvailable();
        RuleProfiles.View profile = ruleProfiles == null ? null : ruleProfiles.viewForDisplay(clientId, projectId);
        return describe(f, marketplace, profile, profile == null ? null : catalog.getIfAvailable(), profile == null ? null : sources.getIfAvailable());
    }

    /** The source line and the note on the level of a finding of a rule (ADR-067 §7); both null for a finding that is not a rule's or a project without a profile. */
    private String[] describe(StoredFinding f, SellerAccount account, RuleProfiles.View profile, RuleCatalog rules, FindingSources findingSources) {
        return describe(f, account == null ? null : account.marketplace().name(), profile, rules, findingSources);
    }

    private String[] describe(StoredFinding f, String accountMarket, RuleProfiles.View profile, RuleCatalog rules, FindingSources findingSources) {
        String ruleSource = null;
        String levelNote = null;
        // ADR-071: a finding of the template's own requirements always says where it comes from, with the profiles on or off
        Optional<TemplateFinding> fromTemplate = TemplateFinding.PACK.equals(f.pack()) ? TemplateFinding.decode(f.message()) : Optional.empty();
        if (fromTemplate.isPresent()) {
            ruleSource = templateSource(fromTemplate.get());
        }
        if (rules != null && f.source() == com.thanhdatpb.listingguard.api.workspace.audit.AuditTypes.Source.RULE) {
            String market = RuleCatalog.LISTING_PACK.equals(f.pack()) || RuleCatalog.TEMPLATE_PACK.equals(f.pack()) ? accountMarket : RuleCatalog.ANY;
            RuleEntry entry = rules.find(f.pack(), market, f.ruleId()).orElse(null);
            if (entry != null && !entry.locked()) {
                if (entry.kind() == RuleEntry.Kind.TEMPLATE) {
                    // the source is the file (or the person) and was said above
                    ruleSource = ruleSource == null ? messages.get("rules.source.template") : ruleSource;
                } else if (entry.kind() == RuleEntry.Kind.INTERNAL) {
                    ruleSource = messages.get("rules.source.internal");
                } else {
                    String line = findingSources == null ? null : findingSources.listingRule(market, f.ruleId());
                    ruleSource = line == null ? messages.get("rules.source.platform") : messages.get("rules.source.platform.line", line);
                }
                RuleProfiles.Effective effective = profile.effective(entry);
                if (effective.changed()) {
                    String why = effective.reason() != null ? effective.reason() : messages.get("rules.why." + effective.defaultWhy());
                    levelNote = messages.get("rules.level.note", messages.get("rules.level." + effective.base().code()),
                            messages.get("rules.level." + effective.level().code()), why);
                }
            }
        }
        return new String[] {ruleSource, levelNote};
    }

    /** The profile of the account's project when the profiles are on and the account has one, for a page that shows levels (one statement, no allowlist); null otherwise. */
    public RuleProfiles.View profileOf(java.util.UUID clientId, SellerAccount account) {
        RuleProfiles ruleProfiles = account == null || account.projectId() == null ? null : profiles.getIfAvailable();
        return ruleProfiles == null ? null : ruleProfiles.viewForDisplay(clientId, account.projectId());
    }

    /** A finding the test of unsaved text found, in the shape of a stored one (no id; the position is its place in the test's list). */
    public static StoredFinding stored(int position, com.thanhdatpb.listingguard.api.workspace.audit.AuditModels.NewFinding f) {
        return new StoredFinding(0, position, f.pack(), f.ruleId(), f.level(), f.source(), f.field(), f.spanStart(), f.spanEnd(), f.mark(), f.serial(),
                f.catalogVersion(), f.watchlistEntry(), f.tsdrUrl(), f.message(), f.suggestion(), f.isNew(), f.assetId(), f.about());
    }

    /**
     * The panel of findings of a listing or of a row of a grid (ADR-068 §4b).
     *
     * @param listing   the listing the findings are about (for the address of the feedback)
     * @param account   its seller account
     * @param inputHash the hash of the content that was audited, for the address of the feedback; null for a test of unsaved text, which has none
     * @param findings  the findings, in the order of the audit
     * @param bindings  where the input of a field is on the page, by the path of the field ({@code bullet_points[1]}); a field not in it has no link to scroll to
     * @param profile   the project's rule profile ({@link #profileOf}), or null
     * @param draft     true for the test of unsaved text: marked "not saved", and no feedback widget
     * @param stale     true when the stored result is of text that has changed since: no place is marked and there is no feedback widget
     */
    public FindingsPanel panel(Listing listing, SellerAccount account, String inputHash, List<StoredFinding> findings, java.util.function.Function<String, FindingsPanel.Binding> bindings,
                               RuleProfiles.View profile, boolean draft, boolean stale, String checkedAt, StateView state, boolean trademarkRan) {
        RuleCatalog rules = profile == null ? null : catalog.getIfAvailable();
        FindingSources findingSources = profile == null ? null : sources.getIfAvailable();
        boolean addressable = !draft && !stale && inputHash != null;
        List<FindingsPanel.Group> groups = new ArrayList<>();
        int number = 0;
        int errors = 0;
        int warnings = 0;
        // a legacy "required field" that the template's own finding of the same field says again is counted once (ADR-071 §5)
        boolean[] merged = TemplateMerge.mergedAway(findings, StoredFinding::ruleId, StoredFinding::field, f -> f.level().weight());
        for (int i = 0; i < findings.size(); i++) {
            StoredFinding f = findings.get(i);
            errors += !merged[i] && f.level().weight() == 3 ? 1 : 0;
            warnings += !merged[i] && f.level().weight() == 2 ? 1 : 0;
        }
        for (Map.Entry<String, List<Integer>> field : FindingsPanel.byField(findings).entrySet()) {
            String path = field.getKey();
            FindingsPanel.Binding binding = path.isEmpty() ? null : bindings.apply(path);
            List<FindingsPanel.Entry> entries = new ArrayList<>();
            for (List<Integer> indexes : FindingsPanel.entries(findings, field.getValue())) {
                List<FindingsPanel.Item> items = new ArrayList<>();
                for (int index : indexes) {
                    StoredFinding f = findings.get(index);
                    String[] described = describe(f, account, profile, rules, findingSources);
                    FeedbackTarget target = addressable && FeedbackTarget.WORKSPACE_PACKS.contains(f.pack())
                            ? FeedbackTarget.workspace(f.pack(), listing.id(), f.position(), inputHash) : null;
                    items.add(new FindingsPanel.Item(++number, f.level().name().toLowerCase(Locale.ROOT), WorkspaceHighlights.severity(f.level().code()),
                            messages.get("reaudit.level." + f.level().code()), path.isEmpty() ? "" : fieldLabel(f), text(f), f.suggestion(), f.mark(),
                            sourceLabel(f), f.ruleId(), described[0], described[1],
                            f.isNew() && !draft, f.serial(), f.tsdrUrl(), target, addressable ? evidenceHref(listing.id(), f, inputHash) : null,
                            f.assetId() == null ? null : f.assetId().toString()));
                }
                StoredFinding head = findings.get(indexes.get(0));
                boolean place = !stale && binding != null && !binding.whole() && head.hasSpan() && FindingsPanel.marks(head);
                entries.add(new FindingsPanel.Entry(List.copyOf(items), place ? head.spanStart() : null, place ? head.spanEnd() : null));
            }
            boolean ofTemplate = field.getValue().stream().anyMatch(index -> TemplateFinding.PACK.equals(findings.get(index).pack()));
            groups.add(new FindingsPanel.Group(path, path.isEmpty() ? messages.get("workspace.page.findings.general") : fieldLabel(findings.get(field.getValue().get(0)), path),
                    binding == null ? null : binding.inputId(), binding != null && binding.whole(), List.copyOf(entries), ofTemplate));
        }
        return new FindingsPanel(draft, stale, checkedAt, state, errors, warnings, trademarkRan, List.copyOf(groups), findings.size());
    }

    // ------------------------------------------------------------------ the findings of the template's requirements (ADR-071 §6)

    /**
     * The sentence of a finding in the language of the request: the text of a finding of the template's pack is made from its facts, that of a trademark finding the
     * words lowered is its reason, any other is the stored text.
     */
    public String text(StoredFinding f) {
        if (RuleCatalog.TRADEMARK_PACK.equals(f.pack())) {
            return sentences.stored(f.ruleId(), f.message(), f.mark(), f.about()).orElse(f.message());
        }
        if (ListingAuditor.PICTURE_PACK.equals(f.pack())) {
            // the note of a picture nobody has read says why when reading is not turned on
            boolean off = !readingOn && ListingAuditor.PICTURE_UNREAD.equals(f.ruleId());
            return messages.get("workspace.image.note." + f.ruleId() + (off ? ".off" : ""));
        }
        if (ListingAuditor.TAKEDOWN_PACK.equals(f.pack())) {
            return ListingAuditor.takenDownDay(f.message()).map(day -> takenDown(messages, ListingAuditor.TAKEN_DOWN_SAME.equals(f.ruleId()), day)).orElse(f.message());
        }
        Optional<TemplateFinding> facts = TemplateFinding.PACK.equals(f.pack()) ? TemplateFinding.decode(f.message()) : Optional.empty();
        if (facts.isEmpty()) {
            return f.message();
        }
        TemplateFinding t = facts.get();
        // the message of each rule is the key "workspace.tpl.finding." and its id; the column and the word of the file are its arguments
        return messages.get("workspace.tpl.finding." + t.rule(), t.column(), t.raw() == null ? "—" : t.raw());
    }

    /** "Giống thiết kế đã bị gỡ ngày ...", or that a picture may look like it (ADR-119), in the language of the request. */
    public static String takenDown(ConsoleMessages messages, boolean same, java.time.LocalDate day) {
        return messages.get(same ? "app.takedown.same" : "app.takedown.near", java.time.format.DateTimeFormatter.ofPattern(messages.get("format.date"),
                org.springframework.context.i18n.LocaleContextHolder.getLocale()).format(day));
    }

    /** One mark found in the text of a picture, in the words of the request. */
    public record PictureLine(String severity, String level, String message, String source, String mark) {
    }

    public PictureLine pictureLine(StoredFinding f) {
        return new PictureLine(WorkspaceHighlights.severity(f.level().code()), messages.get("reaudit.level." + f.level().code()), text(f), sourceLabel(f),
                f.mark());
    }

    /** Where a finding comes from: the text on a picture says so, whatever found it there (ADR-104). */
    String sourceLabel(StoredFinding f) {
        return messages.get("workspace.audit.source." + (ListingAuditor.TAKEDOWN_PACK.equals(f.pack()) ? "taken_down"
                : ListingAuditor.IMAGE_OCR_FIELD.equals(f.field()) ? f.field()
                : RuleIds.FAMOUS_NAME.equals(f.ruleId()) ? f.ruleId() : f.source().name().toLowerCase(Locale.ROOT)));
    }

    /**
     * Where a finding comes from in one line, for a card that speaks of every place it was found in (ADR-125): the template and the sheet that ask for it, else the kind
     * of source, with the policy behind a rule of the marketplace when its ruleset names one.
     */
    public String source(StoredFinding f, String marketplace) {
        Optional<TemplateFinding> template = TemplateFinding.PACK.equals(f.pack()) ? TemplateFinding.decode(f.message()) : Optional.empty();
        if (template.isPresent()) {
            return templateSource(template.get());
        }
        FindingSources known = RuleCatalog.LISTING_PACK.equals(f.pack()) ? sources.getIfAvailable() : null;
        String line = known == null ? null : known.listingRule(marketplace, f.ruleId());
        return line == null ? sourceLabel(f) : sourceLabel(f) + ". " + line;
    }

    /** Whether pictures are read: only with an AI sidecar configured. */
    private boolean readingOn;

    @org.springframework.beans.factory.annotation.Autowired
    void setSidecar(@org.springframework.beans.factory.annotation.Value("${listing-guard.ai.sidecar.base-url:}") String baseUrl) {
        this.readingOn = !baseUrl.isBlank();
    }

    /** Where a requirement comes from: "Template X v3, sheet S, chữ gốc 'Required'", or the person's mark and its reason. */
    String templateSource(TemplateFinding t) {
        String name = t.template() == null || t.template().isBlank() ? "—" : t.template();
        String version = String.valueOf(t.version());
        if (t.manual()) {
            return messages.get("workspace.tpl.source.manual", t.by() == null ? "—" : t.by(), t.reason() == null ? "" : t.reason());
        }
        String sheet = t.sheet() == null || t.sheet().isBlank() ? "—" : t.sheet();
        if (TemplateFinding.INVALID_VALUE.equals(t.rule())) {
            return messages.get("workspace.tpl.source.list", name, version, sheet);
        }
        return messages.get("workspace.tpl.source.read", name, version, sheet, t.raw() == null ? "—" : t.raw());
    }

    /** The label of a finding's field: the header of the column for a finding that has no standard field ({@code col:3}), else the label of the field. */
    String fieldLabel(StoredFinding f) {
        return fieldLabel(f, f.field());
    }

    String fieldLabel(StoredFinding f, String path) {
        if (path != null && path.startsWith("col:")) {
            return TemplateFinding.decode(f.message()).map(TemplateFinding::column).orElse(path);
        }
        return fieldLabel(path);
    }

    private static String tip(int findingIndex) {
        return "lg-tip-" + (findingIndex + 1);
    }

    /** {@code tags[2]} is "Tag 3" and {@code title} is "Title", in the language of the request. */
    public String fieldLabel(String path) {
        int bracket = path.indexOf('[');
        String base = bracket < 0 ? path : path.substring(0, bracket);
        String label = messages.getOrDefault("workspace.audit.field." + base, base);
        if (bracket > 0 && path.endsWith("]")) {
            try {
                return label + " " + (Integer.parseInt(path.substring(bracket + 1, path.length() - 1)) + 1);
            } catch (NumberFormatException e) {
                return label;
            }
        }
        return label;
    }
}
