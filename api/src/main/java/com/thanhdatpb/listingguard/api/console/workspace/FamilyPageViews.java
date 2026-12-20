package com.thanhdatpb.listingguard.api.console.workspace;

import com.thanhdatpb.listingguard.api.console.ConsoleAccountRoles;
import com.thanhdatpb.listingguard.api.console.ConsoleDates;
import com.thanhdatpb.listingguard.api.console.ConsoleMessages;
import com.thanhdatpb.listingguard.api.workspace.ListingEditor;
import com.thanhdatpb.listingguard.api.workspace.ListingStatusService;
import com.thanhdatpb.listingguard.api.workspace.StandardTargets.Kind;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess.Actor;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceListings;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.SellerAccount;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Template;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTemplates;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditHasher;
import com.thanhdatpb.listingguard.api.workspace.requirements.TemplateFinding;
import com.thanhdatpb.listingguard.api.workspace.requirements.TemplateMerge;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditModels.StoredAudit;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditModels.StoredFinding;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditStore;
import com.thanhdatpb.listingguard.api.workspace.family.FamiliesEnabled;
import com.thanhdatpb.listingguard.api.workspace.family.FamilyModels.Family;
import com.thanhdatpb.listingguard.api.workspace.family.FamilyOps;
import com.thanhdatpb.listingguard.api.workspace.family.FamilyService;
import com.thanhdatpb.listingguard.api.workspace.family.WorkspaceFamilies;
import com.thanhdatpb.listingguard.api.workspace.page.DraftChecker;
import com.thanhdatpb.listingguard.api.workspace.profile.RuleProfiles;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/**
 * What the page of a family shows (ADR-069 §3): the columns of its grid, a row for the parent and each child with the cells as they are stored or as they were typed,
 * what the checks say of each cell (a mark that is a word and a shape), the summary of the findings by rule, the gate of the whole family and the figures of its head.
 * It reads in batches, whatever the number of children: the listings of the family (one statement), their audits (one), their findings (one), the gate's reasons
 * (one, when something holds a listing back) and the project's profile (one), so the page is held to the statements of ADR-065. Nothing is written. Every value is
 * printed by the template with {@code th:text} or {@code th:value}.
 */
@Component
@FamiliesEnabled
public class FamilyPageViews {

    /** The standard fields whose columns the grid shows without being asked: what a seller edits across a set, and the attributes that tell the children apart. */
    static final Set<String> DEFAULT_TARGETS = Set.of("title", "bullet_points", "search_terms", "description", "price", "quantity", "attribute", "variation_theme");
    /** The fields whose text is long: the grid opens them in the drawer. */
    static final Set<String> LONG_TARGETS = Set.of("bullet_points", "description", "search_terms");

    /** A column of the grid. {@code common} is the value every child has (null when they differ); {@code extra} is a column the person added. */
    public record Col(int index, String key, String header, String targetLabel, boolean multiline, boolean longText, boolean extra, boolean common, String commonValue,
               boolean required, String requiredTip, String listId, List<String> listValues) {

        /** A column of before the template requirements (ADR-071): not required, no list. */
        Col(int index, String key, String header, String targetLabel, boolean multiline, boolean longText, boolean extra, boolean common, String commonValue) {
            this(index, key, header, targetLabel, multiline, longText, extra, common, commonValue, false, null, null, null);
        }
    }

    /** One cell: where it is, what it holds, whether it differs from what is stored, and what the checks say of it ({@code mark} severe, caution or note, or null). */
    public record Cell(String id, String name, String value, boolean changed, boolean editable, String mark, String markLabel, String markText) {
    }

    /** A row of the grid. {@code rules} is the rules that found something in it, for the filter of the summary. */
    public record GridRow(UUID id, String sku, boolean parent, String title, String status, String statusLabel, String auditCode, String auditLabel, long version,
                   boolean editable, boolean divergent, boolean focus, boolean stale, boolean otherTemplate, int errors, int warnings, String rules,
                   List<Cell> cells, String findingsHref, boolean draft, boolean needsExport) {
    }

    /** A line of the summary of the findings: what was found, how many children it is in, and the rows. */
    public record RuleLine(String id, String severity, String levelLabel, String message, int rows, String field, boolean template) {

        RuleLine(String id, String severity, String levelLabel, String message, int rows, String field) {
            this(id, severity, levelLabel, message, rows, field, false);
        }
    }

    /** The members the gate holds back, and why. */
    public record GateLine(UUID id, String sku, List<String> reasons, boolean opened, String reason) {
    }

    /** The head of the page: how many children, and how many are in each check state. */
    public record Head(int children, int clean, int warning, int error, int newRisk, int unchecked) {
    }

    /** What the person typed, by row and column key (a row is a listing). */
    public record Typed(Map<UUID, Map<String, String>> values, Map<UUID, Long> versions) {

        public static Typed none() {
            return new Typed(Map.of(), Map.of());
        }
    }

    /** The page of a family: everything the template prints. */
    public record Page(Family family, SellerAccount account, Template template, List<Col> cols, List<GridRow> rows, List<RuleLine> rules, List<GateLine> gate,
                Head head, String parentStatus, Map<UUID, String> emails, Map<UUID, ListingStatusService.Verdict> verdicts, List<ListingEditor.Field> choices, Set<String> chosen,
                boolean gateActive, boolean auditOn, boolean anyEditable, boolean anyTyped, boolean otherTemplates, int divergent, String ownerEmail,
                String projectName, boolean draftChecked, Map<UUID, FindingsPanel> draftPanels, Map<UUID, Boolean> draftValid, boolean hasLists, boolean hasTemplateRules,
                boolean anyMissing, List<String> templateGate, boolean hasOtherRules) {
    }

    private final WorkspaceAccess access;
    private final WorkspaceTemplates templates;
    private final WorkspaceListings listings;
    private final ListingEditor editor;
    private final ListingStatusService statusService;
    private final ObjectProvider<AuditStore> auditStore;
    private final ObjectProvider<WorkspaceAuditViews> auditViews;
    private final ConsoleAccountRoles roles;
    private final ConsoleMessages messages;
    private final WorkspaceFamilies store;
    /** The requirements of the templates (ADR-071); absent while they are off, and then the grid is what it was. */
    private ObjectProvider<com.thanhdatpb.listingguard.api.workspace.requirements.TemplateRequirementService> requirements;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setRequirements(ObjectProvider<com.thanhdatpb.listingguard.api.workspace.requirements.TemplateRequirementService> requirements) {
        this.requirements = requirements;
    }

    FamilyPageViews(WorkspaceAccess access, WorkspaceTemplates templates, WorkspaceListings listings, ListingEditor editor, ListingStatusService statusService,
                    ObjectProvider<AuditStore> auditStore, ObjectProvider<WorkspaceAuditViews> auditViews, ConsoleAccountRoles roles, ConsoleMessages messages,
                    WorkspaceFamilies store) {
        this.access = access;
        this.templates = templates;
        this.listings = listings;
        this.editor = editor;
        this.statusService = statusService;
        this.auditStore = auditStore;
        this.auditViews = auditViews;
        this.roles = roles;
        this.messages = messages;
        this.store = store;
    }

    // ------------------------------------------------------------------ the columns

    /** The standard fields a column of the grid is never made of: what names the listing, what ties it to its family, and who is responsible for it. */
    private static boolean editableKind(ListingEditor.Field field) {
        Kind kind = field.kind();
        return !field.readOnly() && kind != Kind.SKU && kind != Kind.PARENT_SKU && kind != Kind.PARENT_CHILD && kind != Kind.OWNER;
    }

    /** The fields a person may show in the grid or leave out: every column of the template that a person can type into. */
    List<ListingEditor.Field> choices(Template template, SellerAccount account, Map<String, String> data) {
        List<ListingEditor.Field> found = new ArrayList<>();
        for (ListingEditor.Field field : editor.layout(template, account, data, false).all()) {
            if (editableKind(field)) {
                found.add(field);
            }
        }
        return found;
    }

    /** The key a preference of the grid is kept under. */
    static String columnsKey(UUID templateId) {
        return WorkspaceFamilies.COLUMNS_KEY + templateId;
    }

    /** The columns a person chose to add for this template (their order is the template's, so only the set is kept). */
    Set<String> chosen(Actor actor, UUID templateId) {
        String value = store.pref(actor.clientId(), actor.accountId(), columnsKey(templateId));
        Set<String> keys = new LinkedHashSet<>();
        if (value != null) {
            for (String key : value.split("\n")) {
                if (!key.isBlank()) {
                    keys.add(key);
                }
            }
        }
        return keys;
    }

    static String encode(java.util.Collection<String> keys) {
        return String.join("\n", keys);
    }

    /** The template of the family and the columns of its grid: the ones every grid has, the ones the person added, and all the ones they may add. */
    public record Shown(Template template, List<ListingEditor.Field> shown, List<ListingEditor.Field> choices, Set<String> chosen) {
    }

    /** A column every grid shows: the standard fields of a listing, which a person cannot leave out. */
    public static boolean fixedColumn(ListingEditor.Field field) {
        return field.target() != null && DEFAULT_TARGETS.contains(field.target());
    }

    /**
     * Keeps the columns a person chose to add to the grid of a family's template: only keys of the columns they may choose, each once. Returns how many were kept.
     */
    public int saveColumns(Actor actor, Family family, SellerAccount account, java.util.Collection<String> keys) {
        Shown layout = shown(actor, family, account);
        List<String> allowed = layout.choices().stream().map(ListingEditor.Field::key).toList();
        List<String> keep = new ArrayList<>();
        for (String key : keys) {
            if (allowed.contains(key) && !keep.contains(key)) {
                keep.add(key);
            }
        }
        store.putPref(actor.clientId(), actor.accountId(), columnsKey(layout.template().id()), encode(keep));
        return keep.size();
    }

    public Shown shown(Actor actor, Family family, SellerAccount account) {
        Listing first = family.parent() != null ? family.parent() : family.children().get(0);
        Template template = templates.find(actor.clientId(), first.templateId()).orElseThrow();
        Set<String> chosen = chosen(actor, template.id());
        List<ListingEditor.Field> choices = choices(template, account, first.data());
        List<ListingEditor.Field> shown = new ArrayList<>();
        // a family of one has no grid to keep short: the page of a listing that stands alone shows every field it has
        boolean alone = family.children().isEmpty();
        for (ListingEditor.Field field : choices) {
            if (alone || field.target() != null && DEFAULT_TARGETS.contains(field.target()) || chosen.contains(field.key())) {
                shown.add(field);
            }
        }
        return new Shown(template, shown, choices, chosen);
    }

    /** The rows of the grid as the operations see them: the values they show now, by column key. */
    public static List<FamilyOps.Row> opRows(Family family, List<ListingEditor.Field> shown, Typed typed) {
        List<FamilyOps.Row> rows = new ArrayList<>();
        for (Listing member : family.members()) {
            Map<String, String> values = new LinkedHashMap<>();
            for (ListingEditor.Field field : shown) {
                values.put(field.key(), valueOf(member, typed.values(), field.key()));
            }
            rows.add(new FamilyOps.Row(member.id(), member.sku(), family.parent() != null && member.id().equals(family.parent().id()), values));
        }
        return rows;
    }

    // ------------------------------------------------------------------ the page

    /** The person's typed values of a row, or nothing. */
    private static String valueOf(Listing listing, Map<UUID, Map<String, String>> typed, String key) {
        Map<String, String> row = typed.get(listing.id());
        if (row != null && row.containsKey(key)) {
            return row.get(key);
        }
        String stored = listing.data().get(key);
        return stored == null ? "" : stored;
    }

    /** The members that were exported or posted and have another content now: the answer of {@code needsReexport}, from marks that were read. */
    private static Set<UUID> staleOf(Map<UUID, com.thanhdatpb.listingguard.api.workspace.WorkspaceListings.Marks> marks) {
        Set<UUID> found = new java.util.HashSet<>();
        for (com.thanhdatpb.listingguard.api.workspace.WorkspaceListings.Marks m : marks.values()) {
            if ((m.status() == com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ListingStatus.EXPORTED
                    || m.status() == com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ListingStatus.LIVE) && m.exportedHash() != null && !m.exportedHash().equals(m.contentHash())) {
                found.add(m.id());
            }
        }
        return found;
    }

    private static String normalized(String text) {
        return text == null ? "" : text.replace("\r\n", "\n").replace('\r', '\n');
    }

    /**
     * What a draft test or a stored result says about a row, found in the order the page needs it: the findings by listing, the stored audits, and the gate. The
     * rows that were tested (a draft) have their own findings; the others have their stored ones when those are of the text they have now.
     */
    public Page build(Actor actor, Family family, SellerAccount account, Typed typed, Map<UUID, DraftChecker.Item> drafts, String focus) {
        return build(actor, family, account, typed, drafts, focus, null);
    }

    /**
     * Same, with the marks of the members when the caller read them already (ADR-070 reads them for its own chips): "needs to be exported again" is then known from them
     * and costs no statement of its own.
     */
    public Page build(Actor actor, Family family, SellerAccount account, Typed typed, Map<UUID, DraftChecker.Item> drafts, String focus,
                      Map<UUID, com.thanhdatpb.listingguard.api.workspace.WorkspaceListings.Marks> marks) {
        WorkspaceLabels labels = new WorkspaceLabels(messages);
        List<Listing> members = family.members();
        Shown layout = shown(actor, family, account);
        Template template = layout.template();
        Set<String> chosen = layout.chosen();
        List<ListingEditor.Field> choices = layout.choices();
        List<ListingEditor.Field> shown = layout.shown();
        // what the checks say, once for the page
        AuditStore audits = auditStore.getIfAvailable();
        WorkspaceAuditViews audit = auditViews.getIfAvailable();
        List<UUID> ids = members.stream().map(Listing::id).toList();
        AuditStore.AuditsAndFindings read = audits == null ? null : audits.auditsAndFindings(actor.clientId(), ids);
        Map<UUID, StoredAudit> stored = read == null ? Map.of() : read.audits();
        Map<UUID, List<StoredFinding>> findings = read == null ? Map.of() : read.findings();
        RuleProfiles.View profile = audit == null ? null : audit.profileOf(actor.clientId(), account);
        Map<UUID, ListingStatusService.Verdict> verdicts = statusService.verdictsRead(actor.clientId(), members, stored, findings,
                profile == null ? null : profile.version(), profile != null);
        // only a listing that was exported or posted can need to be exported again: a family still being written costs no statement for it
        boolean released = members.stream().anyMatch(m -> m.status() == com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ListingStatus.EXPORTED
                || m.status() == com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ListingStatus.LIVE);
        java.util.Set<UUID> reexport = !released ? java.util.Set.of() : marks != null ? staleOf(marks) : listings.needsReexport(actor.clientId(), ids);
        Set<UUID> divergent = FamilyService.divergent(family);

        // the values the rows show now (typed, else stored), for "common"
        List<FamilyOps.Row> opRows = opRows(family, shown, typed);
        List<Col> cols = new ArrayList<>();
        // ADR-071: which columns the template requires, from where, and which offer a list of valid values; null while the requirements are off
        TemplateHints hints = TemplateHints.of(requirements == null ? null : requirements.getIfAvailable(), actor.clientId(), template, messages);
        for (int i = 0; i < shown.size(); i++) {
            ListingEditor.Field field = shown.get(i);
            boolean multiline = field.multiline();
            boolean longText = multiline || field.target() != null && LONG_TARGETS.contains(field.target());
            String common = FamilyOps.commonValue(opRows, field.key());
            List<String> options = hints == null || longText ? null : hints.options(field.key());
            cols.add(new Col(i, field.key(), field.header().isBlank() ? field.key() : field.header(), field.target() == null ? "" : labels.target(field.target()), multiline,
                    longText, !(field.target() != null && DEFAULT_TARGETS.contains(field.target())), common != null, common == null ? "" : common,
                    hints != null && hints.required(field.key()), hints == null ? null : hints.requiredTip(field.key()), options == null ? null : "dl-" + i, options));
        }

        // the findings of each row: the draft of the test when the row was tested, else the stored result when it is of this text
        Map<UUID, List<StoredFinding>> rowFindings = new HashMap<>();
        Map<UUID, FindingsPanel> draftPanels = new LinkedHashMap<>();
        Map<UUID, Boolean> draftValid = new HashMap<>();
        Map<UUID, Boolean> stale = new HashMap<>();
        for (Listing member : members) {
            DraftChecker.Item draft = drafts.get(member.id());
            if (draft != null) {
                draftValid.put(member.id(), draft.valid());
                List<StoredFinding> found = new ArrayList<>();
                for (int i = 0; i < draft.findings().size(); i++) {
                    found.add(WorkspaceAuditViews.stored(i, draft.findings().get(i)));
                }
                rowFindings.put(member.id(), draft.valid() ? found : List.of());
                continue;
            }
            StoredAudit a = stored.get(member.id());
            boolean current = a != null && !a.picturesChanged() && a.inputHash().equals(statusService.inputHash(actor.clientId(), member));
            stale.put(member.id(), a != null && !current);
            rowFindings.put(member.id(), current ? findings.getOrDefault(member.id(), List.of()) : List.of());
        }

        List<GridRow> rows = new ArrayList<>();
        Map<String, int[]> ruleRows = new LinkedHashMap<>();
        Map<String, String[]> ruleText = new LinkedHashMap<>();
        Map<String, Set<UUID>> ruleOwners = new LinkedHashMap<>();
        int rowIndex = 0;
        boolean anyEditable = false;
        boolean anyTyped = false;
        boolean otherTemplates = false;
        boolean anyMissing = false;
        for (Listing member : members) {
            boolean parent = family.parent() != null && member.id().equals(family.parent().id());
            boolean sameTemplate = member.templateId().equals(template.id());
            boolean editable = sameTemplate && access.canEdit(actor, member.accountId(), member.ownerAccountId());
            otherTemplates |= !sameTemplate;
            anyEditable |= editable;
            // where the input of a field is: the cell of its column, in this row
            Function<String, FindingsPanel.Binding> bindings = bindingsFor(rowIndex, member, shown, typed.values(), template);
            DraftChecker.Item draft = drafts.get(member.id());
            List<StoredFinding> mine = rowFindings.getOrDefault(member.id(), List.of());
            Map<String, Integer> weightOfCell = new HashMap<>();
            int errors = 0;
            int warnings = 0;
            Set<String> ruleIds = new LinkedHashSet<>();
            boolean[] mergedAway = TemplateMerge.mergedAway(mine, StoredFinding::ruleId, StoredFinding::field, f -> f.level().weight());
            for (StoredFinding finding : mine) {
                int weight = finding.level().weight();
                errors += !mergedAway[mine.indexOf(finding)] && weight == 3 ? 1 : 0;
                warnings += !mergedAway[mine.indexOf(finding)] && weight == 2 ? 1 : 0;
                if (finding.level() != com.thanhdatpb.listingguard.api.workspace.audit.AuditTypes.Level.INFO) {
                    // a finding of the template's requirements is one line for each column (ADR-071): "missing item_type_keyword in 12 children"
                    String ruleKey = finding.pack() + ":" + finding.ruleId() + (finding.mark() == null ? "" : ":" + finding.mark().toLowerCase(Locale.ROOT))
                            + (TemplateFinding.PACK.equals(finding.pack()) && finding.field() != null ? ":" + finding.field() : "");
                    ruleIds.add(ruleId(ruleKey));
                    if (TemplateFinding.REQUIRED_MISSING.equals(finding.ruleId())) {
                        // ADR-071: the filter "only the rows that miss a required column" is a rule of its own
                        ruleIds.add(MISSING_REQUIRED);
                        anyMissing = true;
                    }
                    ruleRows.computeIfAbsent(ruleKey, k -> new int[] {0, 0});
                    ruleOwners.computeIfAbsent(ruleKey, k -> new LinkedHashSet<>()).add(member.id());
                    int[] counts = ruleRows.get(ruleKey);
                    counts[0] = Math.max(counts[0], weight);
                    ruleText.putIfAbsent(ruleKey, new String[] {audit == null ? finding.message() : audit.text(finding), finding.field() == null ? "" : finding.field(),
                            TemplateFinding.PACK.equals(finding.pack()) ? "template" : "", finding.message()});
                }
                FindingsPanel.Binding binding = finding.field() == null || finding.field().isEmpty() ? null : bindings.apply(finding.field());
                if (binding != null && finding.level() != com.thanhdatpb.listingguard.api.workspace.audit.AuditTypes.Level.INFO) {
                    weightOfCell.merge(binding.inputId(), weight, Math::max);
                }
            }
            List<Cell> cells = new ArrayList<>();
            for (Col col : cols) {
                ListingEditor.Field field = shown.get(col.index());
                String value = valueOf(member, typed.values(), field.key());
                String before = member.data().getOrDefault(field.key(), "");
                boolean changed = !normalized(value).equals(normalized(before));
                anyTyped |= changed;
                String id = cellId(rowIndex, col.index());
                Integer weight = weightOfCell.get(id);
                String mark = weight == null ? null : weight >= 3 ? "severe" : weight == 2 ? "caution" : "note";
                cells.add(new Cell(id, "v." + member.id() + "." + field.key(), value, changed, editable, mark,
                        mark == null ? null : messages.get("workspace.family.mark." + mark), mark == null ? null : messages.get("workspace.family.mark." + mark + ".short")));
            }
            StoredAudit a = stored.get(member.id());
            String auditCode = draft != null ? (draft.valid() ? draft.state().name().toLowerCase(Locale.ROOT) : "incomplete") : a == null ? "none"
                    : stale.getOrDefault(member.id(), false) ? "none" : a.state().name().toLowerCase(Locale.ROOT);
            String auditLabel = draft != null && !draft.valid() ? messages.get("workspace.audit.state.incomplete") : messages.get("workspace.audit.state." + auditCode);
            if (draft != null && audit != null && draft.valid()) {
                FindingsPanel panel = audit.panel(member, account, null, mine, bindings, profile, true, false, ConsoleDates.dateTime(messages, java.time.Instant.now()),
                        audit.state(draft.state()), draft.trademarkRan());
                draftPanels.put(member.id(), panel);
            }
            rows.add(new GridRow(member.id(), member.sku(), parent, member.title(), member.status().name().toLowerCase(Locale.ROOT), labels.status(member.status()),
                    auditCode, auditLabel, typed.versions().getOrDefault(member.id(), member.version()), editable, divergent.contains(member.id()), member.id().toString().equals(focus), stale.getOrDefault(member.id(), false),
                    !sameTemplate, errors, warnings, String.join(" ", ruleIds), cells,
                    mine.isEmpty() || draft != null ? null : "/console/workspace/families/" + family.rootId() + "/findings/" + member.id(), draft != null,
                    reexport.contains(member.id())));
            rowIndex++;
        }

        List<RuleLine> rules = new ArrayList<>();
        for (Map.Entry<String, int[]> rule : ruleRows.entrySet()) {
            int weight = rule.getValue()[0];
            String severity = weight >= 3 ? "severe" : weight == 2 ? "caution" : "note";
            String[] text = ruleText.get(rule.getKey());
            boolean ofTemplate = "template".equals(text[2]);
            int owners = ruleOwners.get(rule.getKey()).size();
            // "Missing item_type_keyword in 12 children": one line for each column and rule of the template
            String line = ofTemplate ? TemplateFinding.decode(text[3]).map(t -> messages.get("workspace.tpl.family." + t.rule(), t.column(), owners)).orElse(text[0]) : text[0];
            rules.add(new RuleLine(ruleId(rule.getKey()), severity, messages.get("workspace.family.mark." + severity + ".short"), line, owners, text[1], ofTemplate));
        }
        rules.sort(java.util.Comparator.<RuleLine>comparingInt(r -> "severe".equals(r.severity()) ? 0 : "caution".equals(r.severity()) ? 1 : 2)
                .thenComparing(java.util.Comparator.comparingInt(RuleLine::rows).reversed()));

        List<GateLine> gate = new ArrayList<>();
        for (Listing member : members) {
            ListingStatusService.Verdict verdict = verdicts.get(member.id());
            if (verdict != null && !verdict.blocks().isEmpty()) {
                List<String> reasons = new ArrayList<>(verdict.blocks().stream().map(labels::block).toList());
                var previous = stored.get(member.id());
                if (verdict.mandatoryBlock() && previous != null && previous.trademarkRan() && previous.auditedAt() != null
                        && previous.catalogVersion() != null) {
                    reasons.add(messages.get("workspace.trademark.last_scan", ConsoleDates.dateTime(messages, previous.auditedAt()),
                            previous.catalogVersion()));
                }
                gate.add(new GateLine(member.id(), member.sku(), List.copyOf(reasons), verdict.opened() != null && !verdict.mandatoryBlock(),
                        verdict.opened() == null || verdict.mandatoryBlock() ? null : verdict.opened().reason()));
            }
        }

        int clean = 0;
        int warning = 0;
        int error = 0;
        int newRisk = 0;
        int unchecked = 0;
        for (Listing member : family.children()) {
            GridRow row = rows.stream().filter(r -> r.id().equals(member.id())).findFirst().orElseThrow();
            switch (row.auditCode()) {
                case "clean" -> clean++;
                case "warning" -> warning++;
                case "error" -> error++;
                case "new_risk" -> newRisk++;
                default -> unchecked++;
            }
        }
        Map<UUID, String> emails = roles.emails(actor.clientId());
        Listing head = family.parent();
        String ownerEmail = head == null || head.ownerAccountId() == null ? null : emails.get(head.ownerAccountId());
        String projectName = null;
        var rules2 = access.projects();
        if (rules2 != null && account.projectId() != null) {
            projectName = rules2.visibleProjects(actor).stream().filter(p -> p.id().equals(account.projectId())).map(p -> p.name()).findFirst().orElse(null);
        }
        return new Page(family, account, template, cols, rows, rules, gate, new Head(family.children().size(), clean, warning, error, newRisk, unchecked),
                head == null ? null : labels.status(head.status()), emails, verdicts, choices, chosen,
                statusService.gateActive() || verdicts.values().stream().anyMatch(ListingStatusService.Verdict::requiresTrademarkVerification), audit != null, anyEditable, anyTyped,
                otherTemplates, divergent.size(), ownerEmail, projectName, !drafts.isEmpty(), draftPanels, draftValid,
                cols.stream().anyMatch(c -> c.listId() != null), rules.stream().anyMatch(RuleLine::template), anyMissing,
                rules.stream().filter(r -> r.template() && "severe".equals(r.severity())).map(RuleLine::message).toList(), rules.stream().anyMatch(r -> !r.template()));
    }

    /**
     * Where the input of a field of a finding is in the grid: the cell of the column that has the field, in the row of the listing. A field of several columns (the
     * bullets) is the n-th column that has text; a list inside one column (search terms) is that column, as a whole; a field no shown column has is nowhere (null).
     */
    static Function<String, FindingsPanel.Binding> bindingsFor(int row, Listing member, List<ListingEditor.Field> shown, Map<UUID, Map<String, String>> typed) {
        return bindingsFor(row, member, shown, typed, null);
    }

    /**
     * The same, and a finding of the template's requirements that sits in a column without a standard field ({@code col:<index of the template's column>}, ADR-071) is
     * the cell of that column.
     */
    public static Function<String, FindingsPanel.Binding> bindingsFor(int row, Listing member, List<ListingEditor.Field> shown, Map<UUID, Map<String, String>> typed,
                                                                      Template template) {
        Map<String, List<Integer>> colsOfTarget = new LinkedHashMap<>();
        for (int i = 0; i < shown.size(); i++) {
            String target = shown.get(i).target();
            if (target != null) {
                colsOfTarget.computeIfAbsent(target, t -> new ArrayList<>()).add(i);
            }
        }
        return path -> {
            if (path.startsWith("col:") && template != null) {
                try {
                    int index = Integer.parseInt(path.substring(4));
                    String key = template.columns().stream().filter(c -> c.index() == index).map(c -> c.key()).findFirst().orElse(null);
                    for (int i = 0; key != null && i < shown.size(); i++) {
                        if (shown.get(i).key().equals(key)) {
                            return new FindingsPanel.Binding(cellId(row, i), false);
                        }
                    }
                } catch (NumberFormatException e) {
                    return null;
                }
                return null;
            }
            int bracket = path.indexOf('[');
            String base = bracket < 0 ? path : path.substring(0, bracket);
            List<Integer> columns = colsOfTarget.get(base);
            if (columns == null || columns.isEmpty()) {
                return null;
            }
            if (bracket < 0) {
                return new FindingsPanel.Binding(cellId(row, columns.get(0)), false);
            }
            int index;
            try {
                index = Integer.parseInt(path.substring(bracket + 1, path.length() - 1));
            } catch (NumberFormatException e) {
                return null;
            }
            if (columns.size() == 1) {
                return new FindingsPanel.Binding(cellId(row, columns.get(0)), true);
            }
            List<Integer> filled = columns.stream().filter(c -> !valueOf(member, typed, shown.get(c).key()).isBlank()).toList();
            return index < filled.size() ? new FindingsPanel.Binding(cellId(row, filled.get(index)), false) : null;
        };
    }

    /** The id of a cell of the grid in the page: the row and the column. */
    static String cellId(int row, int col) {
        return "c-" + row + "-" + col;
    }

    /** The id of the filter "only the rows that miss a column the template requires" (ADR-071): a row that has such a finding carries it among its rules. */
    static final String MISSING_REQUIRED = "tplmissing";

    /** A short id of a rule line, safe in an attribute (the summary and the rows say it the same way). */
    static String ruleId(String key) {
        return "r" + Integer.toHexString(key.hashCode());
    }
}
