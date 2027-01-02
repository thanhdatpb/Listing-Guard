package com.thanhdatpb.listingguard.api.app.listings;

import com.thanhdatpb.listingguard.api.workspace.audit.ListingAuditor;
import com.thanhdatpb.listingguard.api.workspace.ListingEditor;
import com.thanhdatpb.listingguard.api.app.AppNavEnabled;
import com.thanhdatpb.listingguard.api.app.Coded;
import com.thanhdatpb.listingguard.api.app.Viewer;
import com.thanhdatpb.listingguard.api.app.listings.ListingPageView.Can;
import com.thanhdatpb.listingguard.api.app.listings.ListingPageView.Cell;
import com.thanhdatpb.listingguard.api.app.listings.ListingPageView.Column;
import com.thanhdatpb.listingguard.api.app.listings.ListingPageView.ColumnChoice;
import com.thanhdatpb.listingguard.api.app.listings.ListingPageView.Finding;
import com.thanhdatpb.listingguard.api.app.listings.ListingPageView.FindingGroup;
import com.thanhdatpb.listingguard.api.app.listings.ListingPageView.Findings;
import com.thanhdatpb.listingguard.api.app.listings.ListingPageView.Gate;
import com.thanhdatpb.listingguard.api.app.listings.ListingPageView.GateLine;
import com.thanhdatpb.listingguard.api.app.listings.ListingPageView.Head;
import com.thanhdatpb.listingguard.api.app.listings.ListingPageView.Header;
import com.thanhdatpb.listingguard.api.app.listings.ListingPageView.Links;
import com.thanhdatpb.listingguard.api.app.listings.ListingPageView.Marketplace;
import com.thanhdatpb.listingguard.api.app.listings.ListingPageView.Risk;
import com.thanhdatpb.listingguard.api.app.listings.ListingPageView.Row;
import com.thanhdatpb.listingguard.api.app.uspto.UsptoCheckView;
import com.thanhdatpb.listingguard.api.app.uspto.UsptoChecks;
import com.thanhdatpb.listingguard.api.app.web.AppWebRoutes;
import com.thanhdatpb.listingguard.api.check.CheckRequest;
import com.thanhdatpb.listingguard.api.console.ConsoleDates;
import com.thanhdatpb.listingguard.api.console.ConsoleMessages;
import com.thanhdatpb.listingguard.api.console.editor.EditorLimits;
import com.thanhdatpb.listingguard.api.console.workspace.EditorViews;
import com.thanhdatpb.listingguard.api.console.workspace.FamilyPageViews;
import com.thanhdatpb.listingguard.api.console.workspace.FindingsPanel;
import com.thanhdatpb.listingguard.api.console.workspace.WorkspaceAuditViews;
import com.thanhdatpb.listingguard.api.trademark.TrademarkCheckService;
import com.thanhdatpb.listingguard.api.trademark.tsdr.TsdrRecheck;
import com.thanhdatpb.listingguard.api.workspace.ListingStatusService;
import com.thanhdatpb.listingguard.api.workspace.ReviewHooks;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess.Actor;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceListings;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceListings.Marks;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceOverrides;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.SellerAccount;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ListingStatus;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.LiveStatus;
import com.thanhdatpb.listingguard.api.workspace.assets.ListingAssets;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditContexts;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditModels.StoredAudit;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditModels.StoredFinding;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditStore;
import com.thanhdatpb.listingguard.api.workspace.family.FamilyChanges;
import com.thanhdatpb.listingguard.api.workspace.family.FamilyChanges.RowChange;
import com.thanhdatpb.listingguard.api.workspace.family.FamilyModels.Family;
import com.thanhdatpb.listingguard.api.workspace.family.FamilyService;
import com.thanhdatpb.listingguard.api.workspace.family.FamilyVariations;
import com.thanhdatpb.listingguard.api.workspace.page.DraftChecker;
import com.thanhdatpb.listingguard.api.workspace.profile.RuleProfiles;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectPermissions.Operation;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Service;

/**
 * The page of one listing or one set, "Sửa listing" (ADR-094, step 7), read: the rows of its grid with what the checks say of each cell, the summary of the
 * findings by rule, the gate and what the person may do. It is the page of the Console that was the family's (ADR-069) for a set and, with every field shown,
 * for a listing that stands alone (ADR-068), made as one view model: {@link FamilyPageViews} reads the grid in batches whatever the number of children, so
 * the page stays within the statements of ADR-065, and {@link WorkspaceAccess} decides what the person may do. Nothing is written.
 */
@Service
@ConditionalOnExpression(AppNavEnabled.EXPRESSION + " && ${listing-guard.workspace.families.enabled:false} && ${listing-guard.workspace.listing-page.enabled:false}")
public class ListingPageScreen {

    private static final Pattern CELL = Pattern.compile("c-(\\d+)-(\\d+)");
    private static final List<String> WORST_FIRST = List.of("FIX", "WATCH", "PARTIAL", "NONE", "OK");

    private final WorkspaceAccess access;
    private final FamilyService families;
    private final FamilyPageViews views;
    private final WorkspaceListings listings;
    private final ListingStatusService statusService;
    private final ObjectProvider<AuditStore> audits;
    private final ObjectProvider<WorkspaceAuditViews> auditViews;
    private final ObjectProvider<DraftChecker> checker;
    private final ObjectProvider<EditorViews> editorViews;
    private final ObjectProvider<FamilyVariations> variations;
    private final ObjectProvider<ListingAssets> assets;
    private final ConsoleMessages messages;
    private final Environment environment;
    private final ObjectProvider<com.thanhdatpb.listingguard.api.workspace.alerts.ProjectAlerts> projectAlerts;
    private final ObjectProvider<UsptoChecks> uspto;
    private final ObjectProvider<ReviewHooks> review;
    private final TrademarkCheckService trademarks;
    private final ObjectProvider<AuditContexts> auditContexts;

    ListingPageScreen(WorkspaceAccess access, FamilyService families, FamilyPageViews views, WorkspaceListings listings, ListingStatusService statusService,
                      ObjectProvider<AuditStore> audits, ObjectProvider<WorkspaceAuditViews> auditViews, ObjectProvider<DraftChecker> checker,
                      ObjectProvider<EditorViews> editorViews, ObjectProvider<FamilyVariations> variations, ObjectProvider<ListingAssets> assets, ConsoleMessages messages,
                      Environment environment, ObjectProvider<com.thanhdatpb.listingguard.api.workspace.alerts.ProjectAlerts> projectAlerts,
                      ObjectProvider<UsptoChecks> uspto, ObjectProvider<ReviewHooks> review, TrademarkCheckService trademarks,
                      ObjectProvider<AuditContexts> auditContexts) {
        this.trademarks = trademarks;
        this.auditContexts = auditContexts;
        this.access = access;
        this.families = families;
        this.views = views;
        this.listings = listings;
        this.statusService = statusService;
        this.audits = audits;
        this.auditViews = auditViews;
        this.checker = checker;
        this.editorViews = editorViews;
        this.variations = variations;
        this.assets = assets;
        this.messages = messages;
        this.environment = environment;
        this.projectAlerts = projectAlerts;
        this.uspto = uspto;
        this.review = review;
    }

    /** The set a listing is in, or the listing that stands alone as a set of one: what the page is made of. */
    record Found(Actor actor, Listing listing, SellerAccount account, Family family) {

        boolean single() {
            return family.children().isEmpty();
        }
    }

    Optional<Found> find(Viewer viewer, UUID id) {
        return findListing(viewer, id).map(one -> {
            Listing listing = one.listing();
            Family family = families.familyOf(one.actor(), listing).orElseGet(() -> new Family(listing.accountId(), listing.sku(), listing, List.of()));
            return new Found(one.actor(), listing, one.account(), family);
        });
    }

    /** A listing the person may see, with its shop. */
    record FoundListing(Actor actor, Listing listing, SellerAccount account) {
    }

    /** The listing without the set it is in, for a screen that shows nothing of the set: one statement less than {@link #find}. */
    Optional<FoundListing> findListing(Viewer viewer, UUID id) {
        Actor actor = viewer.actor();
        return access.listing(actor, id)
                .flatMap(listing -> access.account(actor, listing.accountId()).map(account -> new FoundListing(actor, listing, account)));
    }

    /**
     * The listing {@code rowId} of the set {@code id} is in, or {@code id} itself, with its shop, for a request about one row: both listings in one statement and
     * the shop in one, so that an answer which also asks a model stays within the budget. The members of a set are those of {@code familyOf}.
     */
    Optional<FoundListing> findRow(Viewer viewer, UUID id, UUID rowId) {
        Actor actor = viewer.actor();
        Map<UUID, Listing> two = listings.findMany(actor.clientId(), List.of(id, rowId));
        Listing head = two.get(id);
        Listing row = two.get(rowId);
        if (head == null || row == null) {
            return Optional.empty();
        }
        // the shop says whether the person sees the row: a member of the set is of the same shop
        return access.account(actor, row.accountId()).filter(account -> id.equals(rowId) || inSet(head, row, account))
                .map(account -> new FoundListing(actor, row, account));
    }

    private static boolean inSet(Listing head, Listing row, SellerAccount account) {
        String parent = head.parentSku() != null ? head.parentSku() : head.sku();
        return "AMAZON".equals(account.marketplace().name()) && head.accountId().equals(row.accountId())
                && (parent.equals(row.sku()) || parent.equals(row.parentSku()));
    }

    /** The page of the set the listing is in, or of the listing itself; empty for a listing the person may not see. */
    public Optional<ListingPageView> page(Viewer viewer, UUID id) {
        return find(viewer, id).map(found -> page(found, viewer.trademarkReviewer()));
    }

    private ListingPageView page(Found found, boolean reviewer) {
        Actor actor = found.actor();
        Family family = found.family();
        Listing head = family.parent() != null ? family.parent() : family.children().get(0);
        UUID rootId = family.rootId();
        String focus = found.listing().id().equals(rootId) ? null : found.listing().id().toString();
        // the marks of the members say which children are new or stopped; they are read once and the page takes "needs to be exported again" from them
        FamilyVariations adding = found.single() ? null : variations.getIfAvailable();
        Map<UUID, Marks> marks = adding == null ? null : listings.marks(actor.clientId(), family.members().stream().map(Listing::id).toList());
        boolean exported = marks != null && marks.values().stream().anyMatch(FamilyChanges::exportedBefore);
        FamilyPageViews.Page page = views.build(actor, family, found.account(), FamilyPageViews.Typed.none(), Map.of(), focus, marks);
        Map<UUID, String> printed = printed(family);
        Map<UUID, String> names = PreviewVariants.of(family, null).names();
        List<Row> rows = page.rows().stream().map(row -> marked(row(row, printed.getOrDefault(row.id(), "")), marks, exported).named(names.getOrDefault(row.id(), ""))).toList();
        int pending = exported ? (int) rows.stream().filter(row -> row.added() || pendingChange(marks, row)).count() : 0;
        EditorViews editor = editorViews.getIfAvailable();
        EditorLimits limits = editor == null ? null : editor.limits(found.account(), head);
        Map<String, String> targets = new java.util.HashMap<>();
        page.choices().forEach(field -> targets.put(field.key(), field.target()));
        List<Column> columns = page.cols().stream().map(col -> counter(col, targets.get(col.key()), limits)).toList();
        Instant updated = family.members().stream().map(Listing::updatedAt).max(Comparator.naturalOrder()).orElse(head.updatedAt());
        UUID owner = family.parent() == null ? null : family.parent().ownerAccountId();
        Header header = new Header(found.account().name(), messages.get("workspace.marketplace." + found.account().marketplace().name().toLowerCase(Locale.ROOT)),
                page.projectName(), found.account().brand(), ListingLabels.status(messages, head.status()), page.ownerEmail(), owner == null ? null : owner.toString(),
                ConsoleDates.dateTime(messages, updated), lastChange(actor, family, page.emails()), page.divergent() > 0);
        Gate gate = new Gate(page.gateActive(), page.gate().stream().map(line -> new GateLine(line.id().toString(), line.sku(), line.reasons(), line.opened(),
                line.reason())).toList(), WorkspaceOverrides.REASON_MAX);
        FamilyPageViews.Head counts = page.head();
        Listing parent = family.parent();
        // a draft in a project that reviews is sent for review from the panel of the review, so "ready to export", which would only be refused, is not offered
        boolean mayStatus = parent != null && access.canEdit(actor, parent.accountId(), parent.ownerAccountId())
                && !(parent.status() == ListingStatus.DRAFT && reviewed(actor, parent.accountId()));
        Can can = new Can(page.anyEditable(), mayStatus, access.canChangeOwner(actor, found.account().id()), access.canOpenGate(actor, found.account().id())
                        && page.verdicts().values().stream().noneMatch(com.thanhdatpb.listingguard.api.workspace.ListingStatusService.Verdict::mandatoryBlock),
                access.can(actor, Operation.IMPORT, found.account().id(), null), access.can(actor, Operation.EXPORT, found.account().id(), owner),
                page.anyEditable() && checker.getIfAvailable() != null && page.auditOn(), adding != null && !family.orphan(),
                adding != null && adding.mayAdd(actor, family),
                adding != null && !family.orphan() && !family.children().isEmpty() && access.canEdit(actor, family.accountId(), parent.ownerAccountId()),
                assets.getIfAvailable() != null, found.single() && access.canChangeOwner(actor, found.account().id()),
                environment.getProperty(ListingPreviewScreen.FLAG, Boolean.class, false),
                // the Copilot answers no trademark reviewer: its routes are not on their list
                !reviewer && environment.getProperty(CopilotScreen.FLAG, Boolean.class, false));
        Links links = new Links(AppWebRoutes.LISTINGS.path(), exportAddress(), changesAddress());
        return new ListingPageView(rootId.toString(), found.single() ? "SINGLE" : "SET", family.parentSku() == null ? head.sku() : family.parentSku(),
                parent == null ? head.title() : parent.title(), header, whole(rows), gate,
                new Head(counts.children(), counts.clean(), counts.warning(), counts.error() + counts.newRisk(), counts.unchecked(), pending), columns, rows,
                can, focus, links, found.single() ? marketplace(head) : null, can.owner() ? owners(actor, found.account(), page.emails()) : List.of(),
                found.single() ? List.of() : choices(page),
                columns.stream().map(Column::key).filter(key -> "title".equals(targets.get(key))).findFirst().orElse(null));
    }

    /** Whether the listings of this account go to a review before they are exported (ADR-072); read with the grants of the request. */
    boolean reviewed(Actor actor, UUID accountId) {
        ReviewHooks hooks = review.getIfAvailable();
        return hooks != null && hooks.required(actor, accountId);
    }

    /** The text printed on the product of each member that has one (ADR-105). */
    static Map<UUID, String> printed(Family family) {
        Map<UUID, String> printed = new java.util.HashMap<>();
        family.members().stream().filter(member -> member.designText() != null).forEach(member -> printed.put(member.id(), member.designText()));
        return printed;
    }

    /** The people a listing of the account may be given to, in the order of their addresses. */
    private List<Coded> owners(Actor actor, SellerAccount account, Map<UUID, String> emails) {
        return emails.entrySet().stream().filter(entry -> access.mayBeResponsible(actor, account.id(), entry.getKey()))
                .sorted(Map.Entry.comparingByValue()).map(entry -> new Coded(entry.getKey().toString(), entry.getValue())).toList();
    }

    /** The columns of the template the person may show in the grid of a set, and which of them it shows now. */
    private static List<ColumnChoice> choices(FamilyPageViews.Page page) {
        return page.choices().stream().map(field -> new ColumnChoice(field.key(), field.header().isBlank() ? field.key() : field.header(),
                field.target() == null ? "" : field.target(), FamilyPageViews.fixedColumn(field) || page.chosen().contains(field.key()),
                FamilyPageViews.fixedColumn(field))).toList();
    }

    /** A column with the counter its field has: characters (code points) for a title, a bullet or a description, bytes for the search terms; no limit for any other. */
    private Column counter(FamilyPageViews.Col col, String target, EditorLimits limits) {
        String mode = null;
        Integer limit = null;
        if (target != null) {
            switch (target) {
                case "title" -> {
                    mode = "chars";
                    limit = limits == null ? null : limits.titleMax();
                }
                case "bullet_points" -> {
                    mode = "chars";
                    limit = limits == null ? null : limits.bulletLengthMax();
                }
                case "search_terms" -> {
                    mode = "bytes";
                    limit = limits == null ? null : limits.searchTermsMaxBytes();
                }
                case "description" -> mode = "chars";
                default -> {
                }
            }
        }
        return new Column(col.key(), col.header(), col.targetLabel(), col.longText(), col.extra(), col.required(), col.requiredTip(), col.listValues(), mode, limit);
    }

    private Marketplace marketplace(Listing listing) {
        var state = listing.marketplaceState();
        List<Coded> statuses = java.util.Arrays.stream(LiveStatus.values())
                .map(status -> new Coded(status.name(), messages.get("workspace.marketplace.state." + status.name().toLowerCase(Locale.ROOT)))).toList();
        return new Marketplace(state.itemId() == null ? "" : state.itemId(), state.storeName() == null ? "" : state.storeName(),
                state.liveStatus() == null ? "" : state.liveStatus().name(), statuses);
    }

    Row row(FamilyPageViews.GridRow row, String designText) {
        List<Cell> cells = row.cells().stream().map(cell -> new Cell(cell.name(), cell.value(), cell.mark(), cell.markLabel(), cell.editable())).toList();
        ListingStatus status = ListingStatus.valueOf(row.status().toUpperCase(Locale.ROOT));
        return new Row(row.id().toString(), row.sku(), row.parent(), row.title(), ListingLabels.status(messages, status), risk(row.auditCode()), row.version(),
                row.editable(), row.divergent(), row.stale(), row.otherTemplate(), row.needsExport(), row.errors(), row.warnings(), cells,
                row.findingsHref() != null, false, false, designText, "");
    }

    /** A child nobody exported yet in a set that was exported is {@code added}; a child that was stopped is {@code stopped}, exported or not. */
    private static Row marked(Row row, Map<UUID, Marks> marks, boolean exported) {
        if (marks == null) {
            return row;
        }
        Marks mark = marks.get(UUID.fromString(row.id()));
        return row.marked(exported && FamilyChanges.classify(mark) == RowChange.NEW, mark != null && mark.discontinuedAt() != null);
    }

    /** Whether a row changed or was stopped since the last export of the set (a new row is counted by {@code added}). */
    private static boolean pendingChange(Map<UUID, Marks> marks, Row row) {
        RowChange change = FamilyChanges.classify(marks.get(UUID.fromString(row.id())));
        return change == RowChange.CHANGED || change == RowChange.STOPPED;
    }

    private String changesAddress() {
        return AppWebRoutes.EXPORT.path() + "/changes";
    }

    private String exportAddress() {
        return AppWebRoutes.EXPORT.path() + "/sets";
    }

    // ------------------------------------------------------------------ what the checks say

    /** A check state in the words of the product. Only a full check is "Ổn": what was not fully checked or not checked at all never is. */
    Risk risk(String audit) {
        String code = switch (audit) {
            case "clean" -> "OK";
            case "warning" -> "WATCH";
            case "error", "new_risk" -> "FIX";
            case "incomplete" -> "PARTIAL";
            default -> "NONE";
        };
        return new Risk(code, messages.get("app.listing.risk." + code.toLowerCase(Locale.ROOT)));
    }

    /** The state of the whole page: the worst of its rows, so that one row not checked keeps the page from being "Ổn". */
    private Risk whole(List<Row> rows) {
        String code = rows.stream().map(row -> row.risk().code()).min(Comparator.comparingInt(WORST_FIRST::indexOf)).orElse("NONE");
        return new Risk(code, messages.get("app.listing.risk." + code.toLowerCase(Locale.ROOT)));
    }

    private String lastChange(Actor actor, Family family, Map<UUID, String> emails) {
        Optional<WorkspaceListings.LastChange> last = listings.lastChange(actor.clientId(), family.members().stream().map(Listing::id).toList());
        if (last.isEmpty()) {
            return null;
        }
        String when = ConsoleDates.dateTime(messages, last.get().changedAt());
        String who = last.get().changedBy() == null ? null : emails.get(last.get().changedBy());
        return who == null ? messages.get("workspace.last.change.time", when) : messages.get("workspace.last.change", who, when);
    }

    /**
     * The findings of one row, from its stored result: a result of the text the row has now. A row never checked, or changed since, has none and the answer says
     * so ({@code stale}), never an empty list that reads as "nothing found". Empty for a row that is not in the set.
     */
    public Optional<Findings> findings(Viewer viewer, UUID id, UUID rowId) {
        Optional<Found> found = find(viewer, id);
        AuditStore store = audits.getIfAvailable();
        WorkspaceAuditViews audit = auditViews.getIfAvailable();
        if (found.isEmpty() || store == null || audit == null) {
            return Optional.empty();
        }
        Actor actor = found.get().actor();
        Family family = found.get().family();
        Listing listing = family.members().stream().filter(member -> member.id().equals(rowId)).findFirst().orElse(null);
        if (listing == null) {
            return Optional.empty();
        }
        Optional<AuditStore.AuditAndFindings> read = store.auditAndFindings(actor.clientId(), rowId);
        if (read.isEmpty() || read.get().audit().picturesChanged() || !read.get().audit().inputHash().equals(statusService.inputHash(actor.clientId(), listing))) {
            return Optional.of(new Findings(risk("none"), null, read.isPresent(), false, 0, List.of(), false, null));
        }
        FamilyPageViews.Shown shown = views.shown(actor, family, found.get().account());
        int index = family.members().indexOf(listing);
        RuleProfiles.View profile = audit.profileOf(actor.clientId(), found.get().account());
        StoredAudit stored = read.get().audit();
        FindingsPanel panel = audit.panel(listing, found.get().account(), stored.inputHash(), read.get().findings(),
                FamilyPageViews.bindingsFor(index, listing, shown.shown(), Map.of(), shown.template()), profile, false, false,
                ConsoleDates.dateTime(messages, stored.auditedAt()), audit.state(stored.state()), stored.trademarkRan());
        UsptoChecks checks = uspto.getIfAvailable();
        Map<String, UsptoCheckView.Check> filings = checks == null ? Map.of() : checks.of(read.get().findings().stream().map(StoredFinding::serial).toList());
        return Optional.of(findingsOf(panel, shown, risk(stored.state().name().toLowerCase(Locale.ROOT)), panel.checkedAt(), stored.state().name().equals("NEW_RISK"),
                filings).withClasses(classesLine(actor, found.get().account(), listing)));
    }

    /** The Nice classes this listing is checked with and where they came from (ADR-134); null while none are determined. */
    String classesLine(Actor actor, SellerAccount account, Listing listing) {
        AuditContexts contexts = auditContexts.getIfAvailable();
        if (contexts == null || !trademarks.reducesNoise()) {
            return null;
        }
        return trademarks.listingClassesOf(new CheckRequest(account.marketplace().name(), listing.fields()),
                        contexts.defaultNiceClassesOf(actor.clientId(), account.projectId()))
                .map(classes -> messages.get("app.listing.classes", classes.classes().stream().map(String::valueOf).collect(Collectors.joining(", ")),
                        messages.get("app.listing.classes.source." + classes.source().name().toLowerCase(Locale.ROOT))))
                .orElse(null);
    }

    /**
     * The person has seen the new risks of a row: they stop being new and the row goes back to its error or warning state (the Console's rule). A row the
     * person may not change is a 403, one that is not in the set a 404; with nothing new to see the answer is REJECTED.
     */
    public Optional<ListingPageView.Answer> acknowledge(Viewer viewer, UUID id, UUID rowId) {
        Optional<Found> found = find(viewer, id);
        AuditStore store = audits.getIfAvailable();
        if (found.isEmpty() || store == null) {
            return Optional.empty();
        }
        Actor actor = found.get().actor();
        Listing listing = found.get().family().members().stream().filter(member -> member.id().equals(rowId)).findFirst().orElse(null);
        if (listing == null) {
            return Optional.empty();
        }
        if (!access.canEdit(actor, listing.accountId(), listing.ownerAccountId())) {
            throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.FORBIDDEN);
        }
        boolean seen = store.acknowledge(actor.clientId(), rowId);
        if (seen) {
            projectAlerts.ifAvailable(alerts -> alerts.seen(actor.clientId(), rowId));
        }
        return Optional.of(seen ? new ListingPageView.Answer("DONE", messages.get("workspace.audit.ack.saved"))
                : new ListingPageView.Answer("REJECTED", messages.get("app.listing.ack.nothing")));
    }

    /**
     * Asks the USPTO again about the filing a stored finding of a row names (ADR-113). Empty when that is off, and for a row or a finding the person does not
     * see.
     */
    public Optional<UsptoCheckView.Answer> askUspto(Viewer viewer, UUID id, UUID rowId, String serial) {
        UsptoChecks checks = uspto.getIfAvailable();
        AuditStore store = audits.getIfAvailable();
        if (checks == null || store == null || !TsdrRecheck.isSerial(serial)) {
            return Optional.empty();
        }
        return find(viewer, id).filter(found -> found.family().members().stream().anyMatch(member -> member.id().equals(rowId)))
                .flatMap(found -> store.auditAndFindings(found.actor().clientId(), rowId))
                .filter(read -> read.findings().stream().anyMatch(finding -> serial.equals(finding.serial())))
                .map(read -> checks.ask(viewer, serial));
    }

    /**
     * The findings of a panel (a stored result or the test of typed text) in the words and places the screen draws. {@code filings} is what is known at the
     * USPTO of the filings they name, by serial number.
     */
    Findings findingsOf(FindingsPanel panel, FamilyPageViews.Shown shown, Risk risk, String checkedAt, boolean newRisk, Map<String, UsptoCheckView.Check> filings) {
        List<FindingGroup> groups = new ArrayList<>();
        for (FindingsPanel.Group group : panel.groups()) {
            // the printed text is no column of the template: the page draws it on its own, under this key
            String column = ListingAuditor.DESIGN_TEXT_FIELD.equals(group.field()) ? ListingEditor.DESIGN_KEY : columnOf(group.inputId(), shown);
            List<Finding> items = group.entries().stream().map(entry -> {
                FindingsPanel.Item item = entry.primary();
                return new Finding(item.severity(), item.levelLabel(), item.message(), item.suggestion(), item.mark(), item.sourceLabel(), item.ruleId(),
                        entry.positioned() ? entry.start() : null, entry.positioned() ? entry.end() : null, entry.merged(), item.image(),
                        item.serial() == null ? null : filings.get(item.serial()));
            }).toList();
            groups.add(new FindingGroup(group.field(), group.label(), column, group.template(), items));
        }
        return new Findings(risk, checkedAt, false, panel.trademarkRan(), panel.total(), groups, newRisk, null);
    }

    /** The key of the column an input of the grid is in: the id of a cell is {@code c-<row>-<column>}. */
    private static String columnOf(String inputId, FamilyPageViews.Shown shown) {
        if (inputId == null) {
            return null;
        }
        Matcher matcher = CELL.matcher(inputId);
        if (!matcher.matches()) {
            return null;
        }
        int column = Integer.parseInt(matcher.group(2));
        return column < shown.shown().size() ? shown.shown().get(column).key() : null;
    }
}
