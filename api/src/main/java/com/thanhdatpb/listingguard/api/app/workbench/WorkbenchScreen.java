package com.thanhdatpb.listingguard.api.app.workbench;

import com.thanhdatpb.listingguard.api.app.Coded;
import com.thanhdatpb.listingguard.api.app.workbench.AuditPanelView.Fix;
import com.thanhdatpb.listingguard.api.app.workbench.AuditPanelView.Hit;
import com.thanhdatpb.listingguard.api.app.workbench.AuditPanelView.Nice;
import com.thanhdatpb.listingguard.api.app.workbench.AuditPanelView.Ocr;
import com.thanhdatpb.listingguard.api.app.workbench.AuditPanelView.Picture;
import com.thanhdatpb.listingguard.api.app.workbench.WorkbenchView.Can;
import com.thanhdatpb.listingguard.api.app.workbench.WorkbenchView.Editor;
import com.thanhdatpb.listingguard.api.app.workbench.WorkbenchView.Top;
import com.thanhdatpb.listingguard.api.check.CheckRequest;
import com.thanhdatpb.listingguard.api.console.ConsoleDates;
import com.thanhdatpb.listingguard.api.console.ConsoleMessages;
import com.thanhdatpb.listingguard.api.console.ConsoleUser;
import com.thanhdatpb.listingguard.api.console.workspace.ConsoleWorkspaceEditorController.FieldView;
import com.thanhdatpb.listingguard.api.console.workspace.ConsoleWorkspaceEditorController.GroupView;
import com.thanhdatpb.listingguard.api.console.workspace.ConsoleWorkspaceListingController.GateView;
import com.thanhdatpb.listingguard.api.console.workspace.FindingsPanel;
import com.thanhdatpb.listingguard.api.console.workspace.WorkbenchEditorParts;
import com.thanhdatpb.listingguard.api.console.workspace.WorkspaceAuditViews;
import com.thanhdatpb.listingguard.api.feedback.FindingFeedbackService;
import com.thanhdatpb.listingguard.api.trademark.TrademarkCheckService;
import com.thanhdatpb.listingguard.api.workspace.ListingEditor;
import com.thanhdatpb.listingguard.api.workspace.ListingStatusService;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess.Actor;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceListings;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.ListingFilter;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.SellerAccount;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Template;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTemplates;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ListingRole;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ListingStatus;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.Marketplace;
import com.thanhdatpb.listingguard.api.workspace.assets.ListingAssets;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditModels.NewFinding;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditModels.StoredAudit;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditModels.StoredFinding;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditStore;
import com.thanhdatpb.listingguard.api.workspace.audit.FieldTexts;
import com.thanhdatpb.listingguard.api.workspace.audit.ListingAuditor;
import com.thanhdatpb.listingguard.api.workspace.audit.WorkspaceHighlights;
import com.thanhdatpb.listingguard.api.workspace.page.DraftCheckLimiter;
import com.thanhdatpb.listingguard.api.workspace.page.DraftChecker;
import com.thanhdatpb.listingguard.api.workspace.page.WorkspaceFindingFeedback;
import com.thanhdatpb.listingguard.api.workspace.profile.RuleProfiles;
import com.thanhdatpb.listingguard.api.workspace.workbench.WorkbenchEnabled;
import com.thanhdatpb.listingguard.api.workspace.workbench.WorkbenchProperties;
import com.thanhdatpb.listingguard.core.finding.Finding;
import com.thanhdatpb.listingguard.core.finding.FixAction;
import com.thanhdatpb.listingguard.image.ocr.OcrReader;
import com.thanhdatpb.listingguard.image.ocr.OcrReading;
import com.thanhdatpb.listingguard.image.sidecar.SidecarState;
import java.time.Clock;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;
import java.util.function.Function;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

/**
 * The questions the Workbench (ADR-081 §2) asks, answered as records (ADR-080 rule 1: the logic is here, the controller and the templates are thin). Everything it reads
 * is read through the services the page of ADR-068 uses, so who may see what is {@link WorkspaceAccess}'s and {@link com.thanhdatpb.listingguard.api.workspace.project.ProjectAccess}'s,
 * never a rule of its own: a listing the person may not see is a 404, a listing they may see and not edit is shown without a way to save, to check or to read a picture.
 *
 * <p>The live check ({@link #live}) is {@link DraftChecker#evaluate} (the same levels, watchlist, allowlist and content scope as the audit) behind {@link DraftCheckLimiter}
 * with the Workbench's own ceiling and gap: **nothing is written**. Nothing of a listing, a picture or the text read from one is logged.
 */
@Service
@WorkbenchEnabled
public class WorkbenchScreen {

    /** Lines the engine is less sure of than this are kept, and shown as such in the answer that has them. */
    public static final double LOW_CONFIDENCE = 0.6;

    /** The characters of a title shown in the left column. */
    private static final int TITLE_CHARS = 80;

    /** The longest text a person may have in an input: more is refused as the editor does. */
    public static final String SIG_PATTERN = "[A-Za-z0-9_-]{0,64}";

    /** The text the engine returned, with the lines that it is less sure of, for the answer of the reading that has just been made. */
    public record Reading(UUID assetId, List<String> lines, List<Integer> uncertain) {
    }

    /** Everything the page of one listing prints. */
    public record Opened(Top top, Can can, SidebarView sidebar, Editor editor, AuditPanelView audit) {
    }

    /** The middle and the right column of one listing (a switch of SKU, a save). */
    public record Panes(Top top, Can can, Editor editor, AuditPanelView audit) {
    }

    /**
     * The pictures of one listing and the findings of their text, which is all that a new picture or a reading changes: the inputs are not read again, so what
     * the person typed stays. {@code reading} is the reading that has just been made, null when none was.
     */
    public record Pictures(UUID listingId, boolean canChange, AuditPanelView.Ocr ocr, Reading reading) {
    }

    /** The answer to a live check: the panel of the typed text and the places to mark in the inputs, by input id. */
    public record Live(AuditPanelView audit, Map<String, String> marks, String sig, UUID listingId) {
    }

    /** Why a person has to wait for a reading of a picture: {@code retryAfterSeconds} and whether the cause is the person's own count or the one reading at a time. */
    public static final class OcrBusy extends RuntimeException {

        private final long retryAfterSeconds;
        private final boolean ownLimit;

        OcrBusy(long retryAfterSeconds, boolean ownLimit) {
            super("The reading of pictures is busy");
            this.retryAfterSeconds = retryAfterSeconds;
            this.ownLimit = ownLimit;
        }

        public long retryAfterSeconds() {
            return retryAfterSeconds;
        }

        /** True for the five a minute of the person (a 429), false for the one reading at a time of the process (a 503). */
        public boolean ownLimit() {
            return ownLimit;
        }
    }

    private final WorkspaceAccess access;
    private final WorkspaceTemplates templates;
    private final WorkspaceListings listings;
    private final WorkbenchEditorParts parts;
    private final ListingStatusService statusService;
    private final ObjectProvider<WorkspaceAuditViews> auditViews;
    private final ObjectProvider<AuditStore> auditStore;
    private final ObjectProvider<DraftChecker> draftChecker;
    private final ObjectProvider<ListingAuditor> auditor;
    private final ObjectProvider<WorkspaceFindingFeedback> feedback;
    private final ObjectProvider<TrademarkCheckService> trademarks;
    private final ObjectProvider<ListingAssets> assets;
    private final DraftCheckLimiter limiter;
    private final WorkbenchReports reports;
    private final OcrReader ocrReader;
    private final ListingEditor editor;
    private final ConsoleMessages messages;
    private final WorkbenchProperties properties;
    private final Clock clock;
    private final Semaphore reading = new Semaphore(1);
    private final Map<UUID, Deque<Long>> readings = new ConcurrentHashMap<>();

    public WorkbenchScreen(WorkspaceAccess access, WorkspaceTemplates templates, WorkspaceListings listings, WorkbenchEditorParts parts,
                           ListingStatusService statusService, ObjectProvider<WorkspaceAuditViews> auditViews, ObjectProvider<AuditStore> auditStore,
                           ObjectProvider<DraftChecker> draftChecker, ObjectProvider<ListingAuditor> auditor,
                           ObjectProvider<WorkspaceFindingFeedback> feedback, ObjectProvider<TrademarkCheckService> trademarks, ObjectProvider<ListingAssets> assets, DraftCheckLimiter limiter,
                           OcrReader ocrReader, ListingEditor editor, ConsoleMessages messages, WorkbenchProperties properties, Clock clock, WorkbenchReports reports) {
        this.reports = reports;
        this.access = access;
        this.templates = templates;
        this.listings = listings;
        this.parts = parts;
        this.statusService = statusService;
        this.auditViews = auditViews;
        this.auditStore = auditStore;
        this.draftChecker = draftChecker;
        this.auditor = auditor;
        this.feedback = feedback;
        this.trademarks = trademarks;
        this.assets = assets;
        this.limiter = limiter;
        this.ocrReader = ocrReader;
        this.editor = editor;
        this.messages = messages;
        this.properties = properties;
        this.clock = clock;
    }

    // ------------------------------------------------------------------ who and what

    /** The listing the person sees, with what the page needs of its account and template; a listing they may not see is a 404. */
    private record Subject(Actor actor, Listing listing, SellerAccount account, Template template, boolean canEdit) {
    }

    private Subject subject(ConsoleUser user, UUID id) {
        Subject s = seen(user, id);
        Template template = templates.find(s.actor().clientId(), s.listing().templateId()).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        return new Subject(s.actor(), s.listing(), s.account(), template, s.canEdit());
    }

    /** {@link #subject} without the template, which the left column does not read. */
    private Subject seen(ConsoleUser user, UUID id) {
        Actor actor = access.actor(user).orElseThrow(() -> new ResponseStatusException(HttpStatus.FORBIDDEN));
        Listing listing = access.listing(actor, id).filter(l -> l.deletedAt() == null).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        SellerAccount account = access.account(actor, listing.accountId()).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        return new Subject(actor, listing, account, null, access.canEdit(actor, listing.accountId(), listing.ownerAccountId()));
    }

    private static UUID uuid(String text) {
        try {
            return text == null || text.isBlank() ? null : UUID.fromString(text.strip());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /** The parameters of the list the person came from, as a query ({@code ?a=b&nav=1}) or the empty string. */
    public static String listQuery(Map<String, String> params) {
        StringBuilder query = new StringBuilder();
        for (String name : List.of("account", "marketplace", "status", "owner", "check", "q", "project", "page")) {
            String value = params.get(name);
            if (value != null && !value.isBlank()) {
                query.append(query.length() == 0 ? '?' : '&').append(name).append('=').append(java.net.URLEncoder.encode(value.strip(), java.nio.charset.StandardCharsets.UTF_8));
            }
        }
        if (query.length() > 0 || "1".equals(params.get("nav"))) {
            query.append(query.length() == 0 ? '?' : '&').append("nav=1");
        }
        return query.toString();
    }

    /** The filter of the list the person came from; a project they do not see is a 404, as on the page of ADR-068. */
    private ListingFilter filterOf(Actor actor, Map<String, String> params) {
        String owner = params.getOrDefault("owner", "");
        UUID ownerId = "me".equals(owner) ? actor.accountId() : uuid(owner);
        Set<UUID> within = null;
        var rules = access.projects();
        if (rules != null) {
            Set<UUID> visible = new LinkedHashSet<>();
            rules.visibleProjects(actor).forEach(project -> visible.add(project.id()));
            String asked = params.get("project");
            if (asked == null || asked.isBlank() || "all".equalsIgnoreCase(asked.strip())) {
                within = visible;
            } else {
                UUID id = uuid(asked);
                if (id == null || !visible.contains(id)) {
                    throw new ResponseStatusException(HttpStatus.NOT_FOUND);
                }
                within = Set.of(id);
            }
        }
        return new ListingFilter(uuid(params.get("account")), WorkspaceTypes.parse(Marketplace.class, params.get("marketplace")).orElse(null),
                WorkspaceTypes.parse(ListingStatus.class, params.get("status")).orElse(null), ownerId, "none".equals(owner), params.getOrDefault("q", "").strip())
                .within(within);
    }

    // ------------------------------------------------------------------ the three columns

    /** The page of one listing: the left column, the inputs and the findings. */
    public Opened open(ConsoleUser user, UUID id, Map<String, String> params) {
        Subject s = subject(user, id);
        Panes panes = panes(s, params, Map.of());
        return new Opened(panes.top(), panes.can(), sidebar(s, params), panes.editor(), panes.audit());
    }

    /** What a switch of SKU needs (ADR-081 §2.8): the inputs and the findings of another listing, not the left column. */
    public Panes panes(ConsoleUser user, UUID id, Map<String, String> params) {
        return panes(subject(user, id), params, Map.of());
    }

    /** The left column around one listing. */
    public SidebarView sidebar(ConsoleUser user, UUID id, Map<String, String> params) {
        return sidebar(seen(user, id), params);
    }

    /**
     * The listings around the open one: the rows of its set for a parent or child of an Amazon set, otherwise the listings of its account under what the
     * person filtered the list by. The account, marketplace and projects of that filter are not taken over: the column never leaves the open listing's
     * account, which the viewer sees.
     */
    private SidebarView sidebar(Subject s, Map<String, String> params) {
        Listing listing = s.listing();
        ListingFilter from = filterOf(s.actor(), params);
        String root = familyRoot(listing, s.account());
        ListingFilter filter = root != null ? new ListingFilter(listing.accountId(), null, null, null, false, "")
                : new ListingFilter(listing.accountId(), null, from.status(), from.owner(), from.noOwner(), from.query());
        String check = root != null || auditViews.getIfAvailable() == null ? null : checkOf(params);
        WorkspaceListings.Window window = listings.window(s.actor().clientId(), filter, check, listing, s.account(), root, properties.sidebarWindow());
        List<SidebarView.Row> rows = new ArrayList<>();
        window.before().forEach(row -> rows.add(row(row, false)));
        rows.add(row(window.current(), true));
        window.after().forEach(row -> rows.add(row(row, false)));
        String scope = root != null ? "family" : "list";
        return new SidebarView(new Coded(scope, messages.get("workbench.scope." + scope)), List.copyOf(rows), window.moreBefore(), window.moreAfter(),
                listQuery(params));
    }

    private static String checkOf(Map<String, String> params) {
        String check = params.get("check");
        return check == null || check.isBlank() ? null : check.strip().toUpperCase(Locale.ROOT);
    }

    /** The SKU of the parent of the listing's set; null for a listing that is in no set. */
    private static String familyRoot(Listing listing, SellerAccount account) {
        if (account.marketplace() != Marketplace.AMAZON) {
            return null;
        }
        if (listing.parentSku() != null) {
            return listing.parentSku();
        }
        return listing.role() == ListingRole.PARENT ? listing.sku() : null;
    }

    private SidebarView.Row row(WorkspaceListings.WindowRow row, boolean current) {
        return new SidebarView.Row(row.id(), row.sku(), shortened(row.title()), row.child(), risk(row.auditState()), current);
    }

    static String shortened(String title) {
        if (title == null || title.codePointCount(0, title.length()) <= TITLE_CHARS) {
            return title;
        }
        return title.substring(0, title.offsetByCodePoints(0, TITLE_CHARS)) + "…";
    }

    /** The state of the last audit as stored; never audited is said, never shown as clean. */
    private Coded risk(String stored) {
        if (stored == null) {
            return new Coded("none", messages.get("workspace.check.none"));
        }
        String code = stored.toLowerCase(Locale.ROOT);
        return new Coded(code, messages.get("workspace.audit.state." + code));
    }

    private Panes panes(Subject s, Map<String, String> params, Map<String, String> typed) {
        Listing listing = s.listing();
        WorkbenchEditorParts.Editor built = parts.editor(s.template(), listing, s.account(), typed, s.canEdit());
        AuditStore.AuditAndFindings read = read(s);
        AuditPanelView audit = stored(s, built.groups(), read);
        Map<String, String> marks = audit.panel() == null || audit.panel().stale() ? Map.of()
                : marksOf(read.findings(), FieldTexts.of(listing.fields()), built.groups(), s.template());
        Coded auditState = audit.state() == null ? null : new Coded(audit.state().code(), audit.state().label());
        Top top = new Top(listing.id(), listing.sku(), listing.title(), s.account().name(), parts.marketplace(s.account().marketplace()),
                new Coded(listing.status().name().toLowerCase(Locale.ROOT), parts.status(listing.status())), auditState, listing.version(),
                "/console/workspace" + listQuery(params).replace("&nav=1", "").replace("?nav=1", ""), listQuery(params));
        boolean checks = s.canEdit() && draftChecker.getIfAvailable() != null && auditViews.getIfAvailable() != null;
        Can can = new Can(s.canEdit(), checks, s.canEdit() && assets.getIfAvailable() != null, auditViews.getIfAvailable() != null);
        return new Panes(top, can, new Editor(listing, built.groups(), built.limitsKnown(), marks, marks.size()), audit);
    }

    // ------------------------------------------------------------------ the findings of the saved text

    private AuditStore.AuditAndFindings read(Subject s) {
        AuditStore store = auditStore.getIfAvailable();
        return store == null ? null : store.auditAndFindings(s.actor().clientId(), s.listing().id()).orElse(null);
    }

    private AuditPanelView stored(Subject s, List<GroupView> groups, AuditStore.AuditAndFindings read) {
        WorkspaceAuditViews audit = auditViews.getIfAvailable();
        Listing listing = s.listing();
        StoredAudit stored = read == null ? null : read.audit();
        List<StoredFinding> found = read == null ? List.of() : read.findings();
        RuleProfiles.View profile = audit == null ? null : audit.profileOf(s.actor().clientId(), s.account());
        ListingStatusService.Verdict verdict = statusService.verdictOf(s.actor().clientId(), listing, stored, read == null ? null : found,
                profile == null ? null : profile.version(), profile != null);
        FindingsPanel panel = null;
        if (audit != null && stored != null) {
            boolean current = stored.inputHash().equals(statusService.inputHash(s.actor().clientId(), listing));
            panel = audit.panel(listing, s.account(), stored.inputHash(), found, WorkbenchEditorParts.bindings(groups, s.template()), profile, false, !current,
                    ConsoleDates.dateTime(messages, stored.auditedAt()), audit.state(stored.state()), stored.trademarkRan());
        }
        GateView gate = new GateView(statusService.gateActive(), !statusService.auditActive(), verdict.mayGo(), verdict.opened() != null && !verdict.blocks().isEmpty(),
                verdict.blocks().stream().map(parts::block).toList(), verdict.opened() == null ? null : verdict.opened().reason(), verdict.state());
        ListingAuditor.Env env = environment(s, new DraftChecker.Envs());
        Map<Integer, Fix> fixes = panel == null || panel.stale() || !s.canEdit() ? Map.of() : fixes(listing, panel, groups, FieldTexts.of(listing.fields()), env);
        Map<String, FindingFeedbackService.Mine> mine = verdicts(s, panel, stored, found);
        return new AuditPanelView(panel, false, audit == null ? null : stored == null ? audit.none() : audit.state(stored.state()), gate, nice(s, env), ocr(s, env), duplicates(),
                WorkbenchEditorParts.fieldFindings(panel), fixes, mine, s.actor().accountId(),
                reports.of(s.actor(), listing.id(), panel, stored == null ? null : stored.inputHash(), found, mine));
    }

    /** The reader's own verdicts on the findings of a stored, current result (ADR-068 §4b); none for a stale result. */
    private Map<String, FindingFeedbackService.Mine> verdicts(Subject s, FindingsPanel panel, StoredAudit stored, List<StoredFinding> found) {
        WorkspaceFindingFeedback feedback = this.feedback.getIfAvailable();
        if (panel == null || panel.draft() || panel.stale() || feedback == null || stored == null) {
            return Map.of();
        }
        return feedback.mine(s.actor().clientId(), s.actor().accountId(), s.listing().id(), stored.inputHash(), found);
    }

    // ------------------------------------------------------------------ the live check

    /**
     * What the checks say of the text in the inputs, which nothing has saved (ADR-081 §2.6). The person must be able to edit the listing. Counts for the limit of the
     * person with the Workbench's ceiling and gap.
     *
     * @throws DraftCheckLimiter.Limited too many checks, or two within the gap
     */
    public Live live(ConsoleUser user, UUID id, Map<String, String> typed, String sig) {
        DraftChecker checker = draftChecker.getIfAvailable();
        WorkspaceAuditViews audit = auditViews.getIfAvailable();
        Subject s = subject(user, id);
        if (checker == null || audit == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        if (!s.canEdit()) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        limiter.take(s.actor().accountId(), properties.checkPerMinute(), properties.minGap().toMillis());
        DraftChecker.Envs envs = new DraftChecker.Envs();
        DraftChecker.Item item = checker.evaluate(s.actor().clientId(), List.of(new DraftChecker.Prepared(s.listing(), s.account(), s.template(), typed)), envs).get(0);
        ListingAuditor.Env env = environment(s, envs);
        WorkbenchEditorParts.Editor built = parts.editor(s.template(), s.listing(), s.account(), typed, true);
        RuleProfiles.View profile = audit.profileOf(s.actor().clientId(), s.account());
        FindingsPanel panel = null;
        Map<String, String> marks = Map.of();
        Map<Integer, Fix> fixes = Map.of();
        if (item.valid()) {
            List<StoredFinding> found = new ArrayList<>();
            for (int i = 0; i < item.findings().size(); i++) {
                found.add(WorkspaceAuditViews.stored(i, item.findings().get(i)));
            }
            panel = audit.panel(s.listing(), s.account(), null, found, WorkbenchEditorParts.bindings(built.groups(), s.template()), profile, true, false,
                    ConsoleDates.dateTime(messages, clock.instant()), audit.state(item.state()), item.trademarkRan());
            marks = marksOf(found, item.texts(), built.groups(), s.template());
            fixes = fixes(item.listing(), panel, built.groups(), item.texts(), env);
        }
        AuditPanelView view = new AuditPanelView(panel, true, panel == null ? null : audit.state(item.state()), null, nice(s, env), ocr(s, env), duplicates(),
                WorkbenchEditorParts.fieldFindings(panel), fixes, Map.of(), s.actor().accountId(), Map.of());
        return new Live(view, marks, sig == null ? "" : sig, s.listing().id());
    }

    // ------------------------------------------------------------------ save

    /**
     * Saves the typed text through {@link ListingEditor#save} (the lock of the account, the version, the history, the event), and answers with the listing as it is now.
     *
     * @throws ListingEditor.VersionConflict the listing was changed since the inputs were read; {@code current()} is what is stored now
     * @throws com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.WorkspaceException a refusal of the editor ({@code forbidden}, a cell too long, ...)
     */
    public ListingEditor.Saved save(ConsoleUser user, UUID id, long version, Map<String, String> typed) {
        Subject s = subject(user, id);
        if (!s.canEdit()) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        return editor.save(s.actor(), id, version, typed);
    }

    /** The two columns after a save, a conflict or a reading, with the typed text kept in the inputs when {@code typed} is not empty. */
    public Panes panesAfter(ConsoleUser user, UUID id, Map<String, String> params, Map<String, String> typed) {
        return panes(subject(user, id), params, typed);
    }

    // ------------------------------------------------------------------ the marks

    /** The places to mark, by input id, as {@code [[start,end,"high"|"warn"],…]}. */
    private Map<String, String> marksOf(List<StoredFinding> findings, Map<String, String> texts, List<GroupView> groups, Template template) {
        Function<String, FindingsPanel.Binding> bindings = WorkbenchEditorParts.bindings(groups, template);
        Map<String, String> values = new HashMap<>();
        WorkbenchEditorParts.fields(groups).forEach(f -> values.put(f.id(), WorkbenchMarks.lineBreaks(f.value())));
        Function<String, WorkbenchMarks.Input> inputOf = path -> {
            FindingsPanel.Binding binding = bindings.apply(path);
            return binding == null ? null : new WorkbenchMarks.Input(binding.inputId(), values.getOrDefault(binding.inputId(), ""), binding.whole());
        };
        Map<String, String> json = new LinkedHashMap<>();
        WorkbenchMarks.compute(findings, texts, inputOf).forEach((inputId, marks) -> {
            if (!marks.isEmpty()) {
                StringBuilder out = new StringBuilder("[");
                for (WorkbenchMarks.Mark mark : marks) {
                    out.append(out.length() > 1 ? "," : "").append('[').append(mark.start()).append(',').append(mark.end()).append(",\"").append(mark.tone()).append("\"]");
                }
                json.put(inputId, out.append(']').toString());
            }
        });
        return json;
    }

    // ------------------------------------------------------------------ "apply the suggestion"

    /** The environment the checks of this listing run in, or null with the checks off. */
    private ListingAuditor.Env environment(Subject s, DraftChecker.Envs envs) {
        DraftChecker checker = draftChecker.getIfAvailable();
        return auditor.getIfAvailable() == null || checker == null ? null : checker.env(s.actor().clientId(), s.account(), s.template(), envs);
    }

    /**
     * The suggestions the rule engine has verified (ADR-014: a title or a tag made shorter, a duplicate tag removed; a trademark finding never has one) that can be put
     * into an input, by the number of the finding in the panel. Only where the text of the input is the text the finding was found in, so that the new text is the text
     * the suggestion was made for. Nothing is saved: the person presses "Save".
     */
    private Map<Integer, Fix> fixes(Listing listing, FindingsPanel panel, List<GroupView> groups, Map<String, String> texts, ListingAuditor.Env env) {
        ListingAuditor auditor = this.auditor.getIfAvailable();
        if (auditor == null || env == null || !canFix(panel)) {
            return Map.of();
        }
        Map<String, Finding> byKey = new HashMap<>();
        for (Finding finding : auditor.verifiedFixes(env, listing)) {
            byKey.putIfAbsent(finding.ruleId() + "|" + finding.field(), finding);
        }
        if (byKey.isEmpty()) {
            return Map.of();
        }
        Map<String, FieldView> inputs = new HashMap<>();
        WorkbenchEditorParts.fields(groups).forEach(f -> inputs.put(f.id(), f));
        Map<Integer, Fix> fixes = new LinkedHashMap<>();
        for (FindingsPanel.Group group : panel.groups()) {
            FieldView input = group.bound() ? inputs.get(group.inputId()) : null;
            String text = texts.get(group.field());
            if (input == null || input.readOnly() || text == null) {
                continue;
            }
            String value = WorkbenchMarks.lineBreaks(input.value());
            for (FindingsPanel.Entry entry : group.entries()) {
                for (FindingsPanel.Item item : entry.items()) {
                    Finding finding = byKey.get(item.ruleId() + "|" + group.field());
                    if (finding == null) {
                        finding = byKey.get(item.ruleId() + "|" + baseOf(group.field()));
                    }
                    if (finding == null || finding.fix() == null) {
                        continue;
                    }
                    boolean remove = finding.fix().action() == FixAction.REMOVE;
                    String proposed = remove ? "" : finding.fix().proposedValue();
                    String next = group.whole() ? WorkbenchMarks.withEntry(value, entryIndex(group.field()), text, remove ? null : proposed)
                            : value.strip().equals(text) ? proposed : null;
                    if (next != null) {
                        fixes.put(item.number(), new Fix(input.id(), next, remove));
                    }
                }
            }
        }
        return fixes;
    }

    private static boolean canFix(FindingsPanel panel) {
        return panel != null && panel.groups().stream().anyMatch(FindingsPanel.Group::bound);
    }

    private static String baseOf(String path) {
        int bracket = path.indexOf('[');
        return bracket < 0 ? path : path.substring(0, bracket);
    }

    private static int entryIndex(String path) {
        try {
            return Integer.parseInt(path.substring(path.indexOf('[') + 1, path.length() - 1));
        } catch (RuntimeException e) {
            return -1;
        }
    }

    // ------------------------------------------------------------------ the Nice classes

    /** The Nice classes the trademark scan lowers by, and whether the product type or the project's default gave them (ADR-082 §1.2); null when none. */
    private Nice nice(Subject s, ListingAuditor.Env env) {
        TrademarkCheckService trademarks = this.trademarks.getIfAvailable();
        if (trademarks == null || env == null || !trademarks.reducesNoise()) {
            return null;
        }
        return trademarks.listingClassesOf(new CheckRequest(s.account().marketplace().name(), s.listing().fields()), env.defaultNiceClasses())
                .map(classes -> new Nice(classes.classes(), new Coded(classes.source().name().toLowerCase(Locale.ROOT),
                        messages.get("wb.nice.source." + classes.source().name().toLowerCase(Locale.ROOT)))))
                .orElse(null);
    }

    private Coded duplicates() {
        return new Coded("off", messages.get("wb.duplicates.off"));
    }

    // ------------------------------------------------------------------ the pictures and the text on them

    /**
     * The pictures of the listing with the text read from them, and the findings of that text (ADR-082 §2): the text is scanned again from what is stored, with no
     * noise reduction, so the answer is always of the text now. A hint: it is in no gate and no alert. The reader off is "not enabled"; a sidecar that cannot read is "not
     * ready" and never a clean result.
     */
    private Ocr ocr(Subject s, ListingAuditor.Env env) {
        ListingAssets store = assets.getIfAvailable();
        SidecarState state = ocrReader.state();
        Coded coded = store == null ? new Coded("unavailable", messages.get("wb.ocr.state.unavailable"))
                : new Coded(state.name().toLowerCase(Locale.ROOT), messages.get("wb.ocr.state." + state.name().toLowerCase(Locale.ROOT)));
        if (store == null) {
            return new Ocr(coded, false, List.of(), List.of());
        }
        List<Picture> pictures = new ArrayList<>();
        StringBuilder text = new StringBuilder();
        for (ListingAssets.Reading reading : store.readings(s.actor(), s.listing())) {
            List<String> lines = reading.text() == null || reading.text().isBlank() ? List.of() : List.of(reading.text().split("\\R"));
            Coded status = reading.status() == null ? new Coded("none", messages.get("wb.ocr.status.none"))
                    : new Coded(reading.status().toLowerCase(Locale.ROOT), messages.get("wb.ocr.status." + reading.status().toLowerCase(Locale.ROOT)));
            pictures.add(new Picture(reading.assetId(), new Coded(reading.kind().name().toLowerCase(Locale.ROOT), messages.get("wb.picture.kind." + reading.kind().name().toLowerCase(Locale.ROOT))),
                    reading.position(), status, lines, "/console/workbench/" + s.listing().id() + "/picture/" + reading.assetId()));
            if (!lines.isEmpty() && ("DONE".equals(reading.status()) || "INCOMPLETE".equals(reading.status()))) {
                text.append(text.length() > 0 ? "\n" : "").append(reading.text());
            }
        }
        List<Hit> hits = new ArrayList<>();
        ListingAuditor auditor = this.auditor.getIfAvailable();
        if (auditor != null && env != null && text.length() > 0) {
            for (NewFinding finding : auditor.evaluateOcr(env, text.toString())) {
                String level = finding.level().name().toLowerCase(Locale.ROOT);
                hits.add(new Hit(new Coded(level, messages.get("reaudit.level." + finding.level().code())), WorkspaceHighlights.severity(finding.level().code()),
                        finding.mark(), finding.message(), new Coded("image_ocr", messages.get("wb.source.picture"))));
            }
        }
        return new Ocr(coded, s.canEdit() && state == SidecarState.READY, List.copyOf(pictures), List.copyOf(hits));
    }

    /**
     * Keeps a new picture with the listing, through {@link ListingAssets#add} (its permissions and limits).
     *
     * @throws ListingAssets.AssetException the picture is refused, or the person may not add one
     * @throws ResponseStatusException      404 for a listing the person may not see, or with the pictures off
     */
    public UUID addPicture(ConsoleUser user, UUID id, ListingAssets.Kind kind, byte[] bytes) {
        Subject s = subject(user, id);
        ListingAssets store = assets.getIfAvailable();
        if (store == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        return store.add(s.actor(), id, kind, bytes).id();
    }

    /** The pictures of a listing and the findings of their text, without reading any picture. */
    public Pictures pictures(ConsoleUser user, UUID id) {
        return pictures(subject(user, id), null);
    }

    private Pictures pictures(Subject s, Reading reading) {
        return new Pictures(s.listing().id(), s.canEdit() && assets.getIfAvailable() != null, ocr(s, environment(s, new DraftChecker.Envs())), reading);
    }

    /**
     * Reads the text on one stored picture (ADR-082 §2) and keeps it, then answers with the pictures of the listing. A person may have {@code ocrPerMinute}
     * readings a minute and the process one at a time; the sidecar off is "not enabled" and writes nothing.
     *
     * @throws OcrBusy the person's count is used, or a reading is running
     * @throws ResponseStatusException 404 for a picture the person may not see, 403 for one they may not change
     */
    public Pictures read(ConsoleUser user, UUID id, UUID assetId) {
        Subject s = subject(user, id);
        ListingAssets store = assets.getIfAvailable();
        if (store == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        if (!s.canEdit()) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        Reading shown = null;
        if (ocrReader.state() == SidecarState.READY) {
            Optional<ListingAssets.Content> content = store.read(s.actor(), s.listing(), assetId);
            if (content.isEmpty()) {
                throw new ResponseStatusException(HttpStatus.NOT_FOUND);
            }
            take(s.actor().accountId());
            if (!reading.tryAcquire()) {
                throw new OcrBusy(5, false);
            }
            try {
                OcrReading result = ocrReader.read(content.get().bytes());
                List<OcrReading.Line> lines = result.lines().stream().sorted(Comparator.comparingInt(OcrReading.Line::top).thenComparingInt(OcrReading.Line::left)).toList();
                boolean read = result.status() == OcrReading.Status.DONE || result.status() == OcrReading.Status.EMPTY;
                StringBuilder text = new StringBuilder();
                List<String> shownLines = new ArrayList<>();
                List<Integer> uncertain = new ArrayList<>();
                for (OcrReading.Line line : lines) {
                    if (line.text() == null || line.text().isBlank()) {
                        continue;
                    }
                    if (line.confidence() < LOW_CONFIDENCE) {
                        uncertain.add(shownLines.size());
                    }
                    shownLines.add(line.text());
                    text.append(text.length() > 0 ? "\n" : "").append(line.text());
                }
                boolean cut = result.truncated() || text.length() > ListingAssets.OCR_TEXT_MAX;
                String status = !read ? "FAILED" : cut ? "INCOMPLETE" : result.status() == OcrReading.Status.EMPTY ? "EMPTY" : "DONE";
                store.keepReading(s.actor(), s.listing(), assetId, status, result.model() == null || result.model().isBlank() ? null : result.model(), read ? text.toString() : null);
                shown = new Reading(assetId, List.copyOf(shownLines), List.copyOf(uncertain));
            } finally {
                reading.release();
            }
        }
        return pictures(s, shown);
    }

    /** One more reading of this person in the minute, or {@link OcrBusy}. */
    private void take(UUID accountId) {
        long now = clock.millis();
        Deque<Long> times = readings.computeIfAbsent(accountId, key -> new ArrayDeque<>());
        synchronized (times) {
            while (!times.isEmpty() && now - times.peekFirst() >= 60_000) {
                times.pollFirst();
            }
            if (times.size() >= properties.ocrPerMinute()) {
                throw new OcrBusy(Math.max(1, (60_000 - (now - times.peekFirst()) + 999) / 1000), true);
            }
            times.addLast(now);
        }
    }

    /** The bytes of a picture of the listing, for the page's own image tags: a picture of another client or of a listing the person does not see is not found. */
    public Optional<ListingAssets.Content> picture(ConsoleUser user, UUID id, UUID assetId) {
        Subject s = subject(user, id);
        ListingAssets store = assets.getIfAvailable();
        return store == null ? Optional.empty() : store.read(s.actor(), id, assetId);
    }
}
