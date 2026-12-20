package com.thanhdatpb.listingguard.api.console.workspace;

import com.thanhdatpb.listingguard.api.console.ConsoleDates;
import com.thanhdatpb.listingguard.api.console.ConsoleMessages;
import com.thanhdatpb.listingguard.api.workspace.ListingContent;
import com.thanhdatpb.listingguard.api.workspace.ListingEditor;
import com.thanhdatpb.listingguard.api.workspace.ListingStatusService;
import com.thanhdatpb.listingguard.api.workspace.StandardTargets.Kind;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess.Actor;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceListings;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.SellerAccount;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Template;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTemplates;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ListingRole;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditModels.StoredAudit;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditModels.StoredFinding;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditStore;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditTypes.Level;
import com.thanhdatpb.listingguard.api.workspace.requirements.TemplateMerge;
import com.thanhdatpb.listingguard.api.workspace.review.ReviewEnabled;
import com.thanhdatpb.listingguard.api.workspace.review.ReviewModels.RowState;
import com.thanhdatpb.listingguard.api.workspace.review.ReviewModels.Rows;
import com.thanhdatpb.listingguard.api.workspace.review.ReviewModels.Unit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/**
 * The three parts of the page of a review (ADR-072 §6): the rows of the set by what waits (new, changed) and what is approved; the grid of the differences, cell by
 * cell, against the version each row was approved in; and what the checks found. The approved version is the version of the history whose content hash is the
 * approved hash; a row never approved is compared with nothing and says so, and a row whose approved version the history no longer keeps says that instead of
 * guessing. Only the columns that differ are shown unless all are asked for. The histories of the changed rows are read in one statement, the results in one.
 */
@Component
@ReviewEnabled
public class ReviewPageViews {

    /** A cell of the grid of differences: the cell as the grid prints it, what it held when approved (null: nothing to compare), and the way to write about it. */
    record DiffCell(FamilyPageViews.Cell cell, String before, ReviewConsole.CellNote note) {
    }

    public record Column(String key, String header, boolean longText) {
    }

    /** The same page without the markup of the console, for the screen of the app: a cell by its column, a finding by the column it is in. */
    public record PlainCell(String value, String before, String mark, String markLabel) {
    }

    public record PlainFinding(String severity, String level, String message, String column, String evidence) {
    }

    /** {@code hash} is the content an approval of this row is of, null for a row that waits for none. */
    public record PlainRow(UUID id, String sku, boolean parent, String group, String groupLabel, String basis, String hash, boolean inGrid,
                           int errors, int warnings, int openComments, List<PlainCell> cells, List<PlainFinding> findings) {
    }

    public record Plain(List<Column> columns, List<PlainRow> rows, int unapproved, int fresh, int changed, List<String> blockedRows, boolean mandatoryBlock,
                        Map<String, String> headerOf) {
    }

    /** What the checks found in a row, in a word: the level and the sentence, and the cell it is in. */
    record Found(String severity, String level, String message, String href, String evidence) {
    }

    /** A row of the page. {@code group} is new, changed, approved or stopped; {@code basis} says what the row is compared with. */
    record Row(UUID id, String sku, boolean parent, String group, String groupLabel, String basis, List<DiffCell> cells, List<Found> findings, int errors,
               int warnings, int openComments, boolean inGrid, boolean focus) {
    }

    record Group(String code, String label, List<Row> rows) {
    }

    record Page(List<Column> columns, List<Row> rows, Map<UUID, String> seen, int unapproved, int fresh, int changed, boolean allColumns, boolean blocked,
                List<String> blockedRows, Map<String, String> headerOf, boolean mandatoryBlock) {

        public List<Row> grid() {
            return rows.stream().filter(Row::inGrid).toList();
        }

        /** The rows by what they wait for, the ones that wait first; a group nothing is in is left out. */
        public List<Group> groups() {
            return java.util.stream.Stream.of("new", "changed", "approved", "stopped").map(code -> rows.stream().filter(r -> r.group().equals(code)).toList())
                    .filter(found -> !found.isEmpty()).map(found -> new Group(found.get(0).group(), found.get(0).groupLabel(), found)).toList();
        }
    }

    private final WorkspaceListings listings;
    private final WorkspaceTemplates templates;
    private final ListingEditor editor;
    private final ListingStatusService statusService;
    private final ObjectProvider<AuditStore> auditStore;
    private final ObjectProvider<WorkspaceAuditViews> auditViews;
    private final ConsoleMessages messages;

    ReviewPageViews(WorkspaceListings listings, WorkspaceTemplates templates, ListingEditor editor, ListingStatusService statusService,
                    ObjectProvider<AuditStore> auditStore, ObjectProvider<WorkspaceAuditViews> auditViews, ConsoleMessages messages) {
        this.listings = listings;
        this.templates = templates;
        this.editor = editor;
        this.statusService = statusService;
        this.auditStore = auditStore;
        this.auditViews = auditViews;
        this.messages = messages;
    }

    Page build(Actor actor, Unit unit, SellerAccount account, Map<UUID, RowState> states, boolean allColumns, UUID focus, Map<UUID, Integer> openByRow,
               Map<String, ReviewConsole.CellNote> notes, String here) {
        Rows parts = Rows.of(unit.members(), states);
        Listing head = unit.root() != null ? unit.root() : unit.members().get(0);
        Template template = templates.find(actor.clientId(), head.templateId()).orElseThrow();
        List<ListingEditor.Field> fields = editor.layout(template, account, head.data(), false).all().stream()
                .filter(f -> f.kind() != Kind.SKU && f.kind() != Kind.OWNER).toList();
        // the version each changed row was approved in: the one of its history whose content is the approved content (the histories of all of them in one statement)
        Map<UUID, Map<String, String>> approved = new HashMap<>();
        if (!parts.changed().isEmpty()) {
            Map<UUID, List<WorkspaceListings.Past>> pasts = listings.pasts(actor.clientId(), parts.changed().stream().map(Listing::id).toList());
            for (Listing row : parts.changed()) {
                String wanted = states.get(row.id()).approvedHash();
                pasts.getOrDefault(row.id(), List.of()).stream().filter(past -> matches(past, row.role(), wanted)).findFirst()
                        .ifPresent(past -> approved.put(row.id(), past.data()));
            }
        }
        Set<UUID> fresh = ids(parts.fresh());
        Set<UUID> changed = ids(parts.changed());
        Set<UUID> stopped = ids(parts.stopped());
        List<Listing> inGrid = new ArrayList<>(parts.unapproved());
        unit.members().stream().filter(m -> m.id().equals(focus) && !fresh.contains(m.id()) && !changed.contains(m.id())).findFirst().ifPresent(inGrid::add);
        // which columns the grid shows: the ones that differ in some row that waits, or every one that holds anything
        Set<String> shownKeys = new LinkedHashSet<>();
        for (ListingEditor.Field field : fields) {
            for (Listing row : inGrid) {
                String now = value(row.data(), field.key());
                String before = approved.containsKey(row.id()) ? value(approved.get(row.id()), field.key()) : "";
                boolean waits = fresh.contains(row.id()) || changed.contains(row.id());
                // what ties a row to its parent says nothing to a reviewer unless it changed since the approval
                if (!allColumns && (field.kind() == Kind.PARENT_SKU || field.kind() == Kind.PARENT_CHILD) && !approved.containsKey(row.id())) {
                    continue;
                }
                if (allColumns || !waits ? !now.isEmpty() || !before.isEmpty() : !now.equals(before)) {
                    shownKeys.add(field.key());
                    break;
                }
            }
        }
        List<ListingEditor.Field> shown = fields.stream().filter(f -> shownKeys.contains(f.key())).toList();
        Map<String, String> headerOf = new LinkedHashMap<>();
        fields.forEach(f -> headerOf.put(f.key(), f.header().isBlank() ? f.key() : f.header()));
        List<Column> columns = shown.stream().map(f -> new Column(f.key(), headerOf.get(f.key()),
                f.multiline() || f.target() != null && FamilyPageViews.LONG_TARGETS.contains(f.target()))).toList();

        AuditStore store = auditStore.getIfAvailable();
        WorkspaceAuditViews audit = auditViews.getIfAvailable();
        AuditStore.AuditsAndFindings read = store == null ? null : store.auditsAndFindings(actor.clientId(), unit.members().stream().map(Listing::id).toList());
        Map<UUID, StoredAudit> audits = read == null ? Map.of() : read.audits();
        Map<UUID, List<StoredFinding>> found = read == null ? Map.of() : read.findings();
        var profile = audit == null ? null : audit.profileOf(actor.clientId(), account);
        Map<UUID, ListingStatusService.Verdict> verdicts = statusService.verdictsRead(actor.clientId(), parts.unapproved(), audits, found,
                profile == null ? null : profile.version(), profile != null);
        List<String> blockedRows = parts.unapproved().stream().filter(l -> !verdicts.get(l.id()).mayGo()).map(l -> {
            var verdict = verdicts.get(l.id());
            String reasons = verdict.blocks().stream().filter(ListingStatusService.Block::mandatory)
                    .map(b -> messages.get("workspace.block." + b.name().toLowerCase(java.util.Locale.ROOT)))
                    .collect(java.util.stream.Collectors.joining(", "));
            return reasons.isEmpty() ? l.sku() : l.sku() + " — " + reasons;
        }).toList();
        boolean mandatoryBlock = verdicts.values().stream().anyMatch(ListingStatusService.Verdict::mandatoryBlock);

        List<Row> rows = new ArrayList<>();
        int index = 0;
        for (Listing member : unit.members()) {
            boolean waits = fresh.contains(member.id()) || changed.contains(member.id());
            boolean gridRow = inGrid.stream().anyMatch(l -> l.id().equals(member.id()));
            String group = stopped.contains(member.id()) ? "stopped" : fresh.contains(member.id()) ? "new" : changed.contains(member.id()) ? "changed" : "approved";
            StoredAudit a = audits.get(member.id());
            List<StoredFinding> mine = a != null && !a.picturesChanged() && a.inputHash().equals(statusService.inputHash(actor.clientId(), member)) ? found.getOrDefault(member.id(), List.of())
                    : List.of();
            Function<String, FindingsPanel.Binding> bindings = FamilyPageViews.bindingsFor(index, member, shown, Map.of(), template);
            Map<String, Integer> weights = new HashMap<>();
            List<Found> lines = new ArrayList<>();
            int errors = 0;
            int warnings = 0;
            boolean[] mergedAway = TemplateMerge.mergedAway(mine, StoredFinding::ruleId, StoredFinding::field, f -> f.level().weight());
            for (int i = 0; i < mine.size(); i++) {
                StoredFinding finding = mine.get(i);
                int weight = finding.level().weight();
                if (mergedAway[i] || finding.level() == Level.INFO) {
                    continue;
                }
                errors += weight == 3 ? 1 : 0;
                warnings += weight == 2 ? 1 : 0;
                FindingsPanel.Binding binding = finding.field() == null || finding.field().isEmpty() ? null : bindings.apply(finding.field());
                if (binding != null) {
                    weights.merge(binding.inputId(), weight, Math::max);
                }
                String severity = weight >= 3 ? "severe" : "caution";
                lines.add(new Found(severity, messages.get("workspace.family.mark." + severity), audit == null ? finding.message() : audit.text(finding),
                        gridRow ? "#" + (binding != null ? binding.inputId() : "row-" + member.id()) : here + "?row=" + member.id() + "#row-" + member.id(),
                        audit == null ? null : audit.evidenceHref(member.id(), finding, a.inputHash())));
            }
            List<DiffCell> cells = new ArrayList<>();
            if (gridRow) {
                for (int c = 0; c < shown.size(); c++) {
                    String key = shown.get(c).key();
                    String now = value(member.data(), key);
                    Map<String, String> was = approved.get(member.id());
                    String before = was == null || value(was, key).equals(now) ? null : value(was, key);
                    String id = FamilyPageViews.cellId(index, c);
                    Integer weight = weights.get(id);
                    String mark = weight == null ? null : weight >= 3 ? "severe" : "caution";
                    // the mark of a finding names the cell, so the cell always has its id here: findings and comments go to it
                    FamilyPageViews.Cell cell = new FamilyPageViews.Cell(id, null, now, false, false, mark, mark == null ? null : messages.get("workspace.family.mark." + mark),
                            mark == null ? null : messages.get("workspace.family.mark." + mark + ".short"));
                    ReviewConsole.CellNote kept = notes.get(member.id() + "|" + key);
                    String write = here + "?row=" + member.id() + "&col=" + java.net.URLEncoder.encode(key, java.nio.charset.StandardCharsets.UTF_8) + "#review-comment-form";
                    ReviewConsole.CellNote note = new ReviewConsole.CellNote(ReviewConsole.anchor(member.id(), key), kept == null ? 0 : kept.open(), write,
                            kept == null ? messages.get("lrv.cell.write") : String.valueOf(kept.open()),
                            kept == null ? messages.get("lrv.cell.write.aria", member.sku(), headerOf.get(key)) : kept.aria(), member.id().toString(), key);
                    cells.add(new DiffCell(cell, before, note));
                }
            }
            RowState state = states.getOrDefault(member.id(), RowState.none(member.id()));
            String basis = "new".equals(group) ? messages.get("lrv.basis.never")
                    : "changed".equals(group) && !approved.containsKey(member.id()) ? messages.get("lrv.basis.gone")
                    : state.approvedAt() != null ? messages.get("lrv.basis.approved", ConsoleDates.dateTime(messages, state.approvedAt()))
                    : messages.get("lrv.basis.never");
            rows.add(new Row(member.id(), member.sku(), unit.family() && unit.root() != null && member.id().equals(unit.root().id()), group,
                    messages.get("lrv.group." + group), basis, cells, lines, errors, warnings, openByRow.getOrDefault(member.id(), 0), gridRow,
                    member.id().equals(focus)));
            index++;
        }
        return new Page(columns, rows, parts.unapprovedHashes(), parts.unapproved().size(), parts.fresh().size(), parts.changed().size(), allColumns,
                !blockedRows.isEmpty(), blockedRows, headerOf, mandatoryBlock);
    }

    public Plain plain(Actor actor, Unit unit, SellerAccount account, Map<UUID, RowState> states, boolean allColumns, UUID focus,
                       Map<UUID, Integer> openByRow) {
        Page page = build(actor, unit, account, states, allColumns, focus, openByRow, Map.of(), "");
        List<PlainRow> rows = new ArrayList<>();
        for (Row row : page.rows()) {
            Map<String, String> columnOfCell = new HashMap<>();
            List<PlainCell> cells = new ArrayList<>();
            for (int i = 0; i < row.cells().size(); i++) {
                DiffCell cell = row.cells().get(i);
                columnOfCell.put("#" + cell.cell().id(), page.columns().get(i).key());
                cells.add(new PlainCell(cell.cell().value(), cell.before(), cell.cell().mark(), cell.cell().markLabel()));
            }
            List<PlainFinding> findings = row.findings().stream()
                    .map(f -> new PlainFinding(f.severity(), f.level(), f.message(), columnOfCell.get(f.href()), f.evidence())).toList();
            rows.add(new PlainRow(row.id(), row.sku(), row.parent(), row.group(), row.groupLabel(), row.basis(), page.seen().get(row.id()),
                    row.inGrid(), row.errors(), row.warnings(), row.openComments(), cells, findings));
        }
        return new Plain(page.columns(), rows, page.unapproved(), page.fresh(), page.changed(), page.blockedRows(), page.mandatoryBlock(), page.headerOf());
    }

    private static Set<UUID> ids(List<Listing> rows) {
        Set<UUID> ids = new LinkedHashSet<>();
        rows.forEach(r -> ids.add(r.id()));
        return ids;
    }

    private static String value(Map<String, String> data, String key) {
        String found = data.get(key);
        return found == null ? "" : found.replace("\r\n", "\n");
    }

    /** The history keeps no role, so a version is the approved one when its content hashes to the approved hash with the row's role now, or with another. */
    private static boolean matches(WorkspaceListings.Past past, ListingRole now, String wanted) {
        if (ListingContent.hash(past.data(), now, past.designText()).equals(wanted)) {
            return true;
        }
        for (ListingRole role : ListingRole.values()) {
            if (role != now && ListingContent.hash(past.data(), role, past.designText()).equals(wanted)) {
                return true;
            }
        }
        return false;
    }
}
