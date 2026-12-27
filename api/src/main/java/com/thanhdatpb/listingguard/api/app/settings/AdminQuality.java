package com.thanhdatpb.listingguard.api.app.settings;

import com.thanhdatpb.listingguard.api.app.AppNavEnabled;
import com.thanhdatpb.listingguard.api.app.ScreenAccess;
import com.thanhdatpb.listingguard.api.app.ScreenId;
import com.thanhdatpb.listingguard.api.app.Viewer;
import com.thanhdatpb.listingguard.api.app.Viewer.Membership;
import com.thanhdatpb.listingguard.api.app.settings.SettingsViews.Block;
import com.thanhdatpb.listingguard.api.app.settings.SettingsViews.Choice;
import com.thanhdatpb.listingguard.api.app.settings.SettingsViews.Done;
import com.thanhdatpb.listingguard.api.app.settings.SettingsViews.Field;
import com.thanhdatpb.listingguard.api.app.settings.SettingsViews.Form;
import com.thanhdatpb.listingguard.api.app.settings.SettingsViews.Item;
import com.thanhdatpb.listingguard.api.app.settings.SettingsViews.Page;
import com.thanhdatpb.listingguard.api.app.settings.SettingsViews.Tab;
import com.thanhdatpb.listingguard.api.console.ConsoleMessages;
import com.thanhdatpb.listingguard.api.console.workspace.BoardViews.Cell;
import com.thanhdatpb.listingguard.api.console.workspace.BoardViews.Column;
import com.thanhdatpb.listingguard.api.console.workspace.BoardViews.Figure;
import com.thanhdatpb.listingguard.api.console.workspace.BoardViews.Table;
import com.thanhdatpb.listingguard.api.feedback.FeedbackVerdict;
import com.thanhdatpb.listingguard.api.feedback.FindingFeedbackService;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.SellerAccount;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditModels.StoredAudit;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditStore;
import com.thanhdatpb.listingguard.api.workspace.audit.FindingFingerprints;
import com.thanhdatpb.listingguard.api.workspace.audit.QualityStore;
import com.thanhdatpb.listingguard.api.workspace.page.WorkspaceFindingFeedback;
import com.thanhdatpb.listingguard.api.workspace.profile.RuleProfileService;
import com.thanhdatpb.listingguard.api.workspace.profile.RuleProfiles;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.ProjectException;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.ProjectRole;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.ToLongFunction;
import java.util.stream.Collectors;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.stereotype.Service;

/**
 * "Chất lượng kiểm" (ADR-132): how the audited listings stand, what holds them back and what people said about it. An OWNER and an ADMIN see every project, a lead
 * sees the projects they lead. It also gives "Quản trị · Tổng quan" its block. Nothing here changes a level: one action adds a mark to the list of ignored
 * marks of a project through {@link RuleProfileService}, which asks who may, and one answers "Báo nhầm" on a listing with the verdict that exists (ADR-137).
 */
@Service
@AppNavEnabled
public class AdminQuality {

    static final String PAGE = "/app/projects/quality";
    private static final int CAUSES = 10;
    private static final int HELD = 50;
    private static final int REASONS = 100;
    private static final int LONGEST_KEY = 300;
    /** ADR-144: a mark that holds this share of at least this many checked listings is often a sentence they share. */
    private static final int SHARED_PERCENT = 20;
    private static final int SHARED_FROM = 20;

    private final ObjectProvider<QualityStore> stores;
    private final ObjectProvider<RuleProfileService> profiles;
    private final ObjectProvider<RuleProfiles> marks;
    private final ScreenAccess screens;
    private final ObjectProvider<SettingsScreen> settings;
    private final ConsoleMessages messages;
    /** Absent while the page of a listing is off: then no answer is offered here. */
    private final ObjectProvider<WorkspaceFindingFeedback> answers;
    private final ObjectProvider<WorkspaceAccess> workspace;
    private final ObjectProvider<AuditStore> audits;

    AdminQuality(ObjectProvider<QualityStore> stores, ObjectProvider<RuleProfileService> profiles, ObjectProvider<RuleProfiles> marks, ScreenAccess screens,
                 ObjectProvider<SettingsScreen> settings, ConsoleMessages messages, ObjectProvider<WorkspaceFindingFeedback> answers,
                 ObjectProvider<WorkspaceAccess> workspace, ObjectProvider<AuditStore> audits) {
        this.stores = stores;
        this.profiles = profiles;
        this.marks = marks;
        this.screens = screens;
        this.settings = settings;
        this.messages = messages;
        this.answers = answers;
        this.workspace = workspace;
        this.audits = audits;
    }

    public static boolean handles(String page) {
        return "quality".equals(page);
    }

    /** The block of "Quản trị · Tổng quan": every project of the client. Empty while the background audit is off. */
    Optional<Block> block(Viewer viewer) {
        QualityStore store = stores.getIfAvailable();
        if (store == null || !screens.open(viewer, ScreenId.QUALITY)) {
            return Optional.empty();
        }
        List<Membership> mine = mine(viewer);
        QualityStore.Scope scope = scope(viewer, mine, null);
        return Optional.of(figures(store, scope, null, mine, new ArrayList<>()).links(List.of(new Tab(messages.get("admin.quality.open"), PAGE, false),
                new Tab(messages.get("admin.quality.reasons"), PAGE + "?view=reasons", false))));
    }

    /** Empty: this person may not open the page, or asks for a project or a cause that is not theirs. {@code listing}: the one of a cause to answer "Báo nhầm" on. */
    public Optional<Page> page(Viewer viewer, String project, String cause, String view, String listing) {
        QualityStore store = stores.getIfAvailable();
        SettingsScreen tabs = settings.getIfAvailable();
        if (store == null || tabs == null || !screens.open(viewer, ScreenId.QUALITY)) {
            return Optional.empty();
        }
        List<Membership> mine = mine(viewer);
        Membership chosen = null;
        if (project != null && !project.isBlank()) {
            chosen = mine.stream().filter(one -> one.id().toString().equals(project)).findFirst().orElse(null);
            if (chosen == null) {
                return Optional.empty();
            }
        }
        QualityStore.Scope scope = scope(viewer, mine, chosen);
        List<Block> blocks;
        List<Tab> links = new ArrayList<>();
        if (cause != null && !cause.isBlank()) {
            Optional<Key> key = Key.of(cause);
            if (key.isEmpty()) {
                return Optional.empty();
            }
            if (listing != null && !listing.isBlank()) {
                UUID id = uuid(listing);
                if (id == null || answers.getIfAvailable() == null) {
                    return Optional.empty();
                }
                blocks = List.of(answer(store, scope, key.get(), cause, chosen, id));
                links.add(new Tab(messages.get("admin.quality.back"), address(chosen, causeQuery(cause)), false));
            } else {
                blocks = cause(store, viewer, mine, scope, key.get(), cause, chosen);
                links.add(new Tab(messages.get("admin.quality.back"), address(chosen, null), false));
            }
        } else if ("reasons".equals(view)) {
            blocks = List.of(reasons(store, scope));
            links.add(new Tab(messages.get("admin.quality.back"), address(chosen, null), false));
        } else {
            List<Block> shared = new ArrayList<>();
            blocks = new ArrayList<>(List.of(figures(store, scope, chosen, mine, shared)));
            blocks.addAll(shared);
            links.add(new Tab(messages.get("admin.quality.reasons"), address(chosen, "view=reasons"), false));
        }
        List<Choice> choices = new ArrayList<>();
        if (mine.size() > 1) {
            choices.add(new Choice("", messages.get("admin.quality.all")));
            mine.forEach(one -> choices.add(new Choice(one.id().toString(), name(one))));
        }
        return Optional.of(new Page(messages.get("admin.nav.quality"), messages.get("admin.quality.intro"), tabs.tabs(viewer, ScreenId.QUALITY),
                chosen == null ? null : chosen.id().toString(), choices, links, blocks));
    }

    /**
     * "Cho phép trong dự án": the mark joins the list of ignored marks of the project, with why, as the page of the rules does it. "Báo nhầm": see
     * {@link #wrong}.
     */
    public Done act(Viewer viewer, String action, Map<String, String> values) {
        if ("wrong".equals(action)) {
            return wrong(viewer, values);
        }
        RuleProfileService service = profiles.getIfAvailable();
        UUID project = uuid(values.get("project"));
        if (!"allow".equals(action) || service == null || project == null || !screens.open(viewer, ScreenId.QUALITY)) {
            return new Done("missing", null, null, null);
        }
        try {
            service.addAllowed(viewer.actor(), project, values.get("mark"), values.get("reason"));
            return Done.ok(messages.get("rules.allow.added"), null);
        } catch (ProjectException e) {
            return switch (e.code()) {
                case "not-found" -> new Done("missing", null, null, null);
                case "forbidden" -> new Done("forbidden", null, null, null);
                default -> Done.refused(messages.get("project.error." + e.code()));
            };
        }
    }

    // ------------------------------------------------------------------ "Báo nhầm"

    /**
     * A lead's answer on one listing that a cause holds: the verdict "Báo nhầm" that exists (ADR-034), with the reason, on every finding of the cause in the
     * listing that holds it. It changes no level; it counts in the share of "Báo nhầm" and is shown with the reasons.
     */
    private Done wrong(Viewer viewer, Map<String, String> values) {
        QualityStore store = stores.getIfAvailable();
        WorkspaceFindingFeedback feedback = answers.getIfAvailable();
        WorkspaceAccess access = workspace.getIfAvailable();
        AuditStore audit = audits.getIfAvailable();
        UUID id = uuid(values.get("listing"));
        String cause = values.getOrDefault("cause", "");
        Optional<Key> key = Key.of(cause);
        if (store == null || feedback == null || access == null || audit == null || id == null || key.isEmpty() || !screens.open(viewer, ScreenId.QUALITY)) {
            return new Done("missing", null, null, null);
        }
        List<Membership> mine = mine(viewer);
        Membership chosen = mine.stream().filter(one -> one.id().toString().equals(values.get("project"))).findFirst().orElse(null);
        // the positions are read within what this page shows the person, so a listing of another project answers nothing
        List<Integer> positions = store.positions(scope(viewer, mine, null), key.get().mark(), key.get().pack(), key.get().rule(), id);
        Optional<Listing> listing = positions.isEmpty() ? Optional.empty() : access.listing(viewer.actor(), id);
        Optional<SellerAccount> account = listing.flatMap(found -> access.account(viewer.actor(), found.accountId()));
        Optional<StoredAudit> checked = account.flatMap(found -> audit.audit(viewer.clientId(), id));
        if (checked.isEmpty()) {
            return Done.refused(messages.get("admin.quality.cause.gone"));
        }
        if (!access.canEdit(viewer.actor(), account.get().id(), listing.get().ownerAccountId())) {
            return new Done("forbidden", null, null, null);
        }
        String note = values.getOrDefault("reason", "").strip();
        if (note.isEmpty() || note.codePointCount(0, note.length()) > FindingFeedbackService.MAX_NOTE_CHARS) {
            return Done.refused(messages.get("admin.quality.wrong.required", FindingFeedbackService.MAX_NOTE_CHARS));
        }
        FindingFingerprints fingerprints = FindingFingerprints.of(listing.get());
        List<WorkspaceFindingFeedback.Subject> subjects = audit.findings(viewer.clientId(), id).stream().filter(one -> positions.contains(one.position()))
                .map(one -> WorkspaceFindingFeedback.Subject.of(checked.get(), one, fingerprints)).toList();
        feedback.recordAll(viewer.actor(), account.get(), subjects, FeedbackVerdict.FALSE_POSITIVE, note);
        return Done.ok(messages.get("admin.quality.wrong.saved"), address(chosen, causeQuery(cause)));
    }

    /** The form of one listing of a cause; the listing is one of those the cause page lists. */
    private Block answer(QualityStore store, QualityStore.Scope scope, Key key, String cause, Membership chosen, UUID id) {
        String word = messages.get("admin.quality.wrong");
        QualityStore.Held held = store.held(scope, key.mark(), key.pack(), key.rule(), HELD).stream().filter(one -> one.listingId().equals(id)).findFirst()
                .orElse(null);
        if (held == null) {
            return Block.of("wrong", word, messages.get("admin.quality.cause.gone"));
        }
        String title = held.title() == null || held.title().isBlank() ? held.sku() : held.sku() + " — " + held.title();
        Form form = new Form("quality-wrong", "quality/wrong", null, word, null, List.of(Field.hidden("listing", id.toString()), Field.hidden("cause", cause),
                Field.hidden("project", chosen == null ? "" : chosen.id().toString()),
                Field.text("reason", messages.get("rules.reason"), "", messages.get("admin.quality.wrong.hint"), FindingFeedbackService.MAX_NOTE_CHARS, true)));
        String mark = key.mark() == null ? messages.getOrDefault("rules.name." + key.rule(), key.rule()) : messages.get("admin.quality.cause.mark", key.mark());
        return Block.of("wrong", title, messages.get("admin.quality.wrong.intro", mark)).forms(List.of(form));
    }

    private static String causeQuery(String cause) {
        return "cause=" + URLEncoder.encode(cause, StandardCharsets.UTF_8);
    }

    // ------------------------------------------------------------------ whose listings

    /** The projects the viewer sees here: every one for an OWNER and an ADMIN, the ones they lead for a lead. */
    private static List<Membership> mine(Viewer viewer) {
        return ScreenAccess.administers(viewer) ? viewer.projects() : viewer.projects().stream().filter(one -> one.role() == ProjectRole.LEAD).toList();
    }

    private static QualityStore.Scope scope(Viewer viewer, List<Membership> mine, Membership chosen) {
        if (chosen != null) {
            return new QualityStore.Scope(viewer.clientId(), false, java.util.Set.of(chosen.id()));
        }
        return new QualityStore.Scope(viewer.clientId(), ScreenAccess.administers(viewer), mine.stream().map(Membership::id).collect(Collectors.toSet()));
    }

    private String name(Membership project) {
        return project.enabled() ? project.name() : project.name() + " (" + messages.get("project.off") + ")";
    }

    private static String address(Membership project, String query) {
        List<String> asked = new ArrayList<>();
        if (project != null) {
            asked.add("project=" + project.id());
        }
        if (query != null) {
            asked.add(query);
        }
        return asked.isEmpty() ? PAGE : PAGE + "?" + String.join("&", asked);
    }

    // ------------------------------------------------------------------ the figures and the causes

    /** @param shared filled with a block for each mark that holds so many listings that they likely share the sentence (ADR-144) */
    private Block figures(QualityStore store, QualityStore.Scope scope, Membership chosen, List<Membership> mine, List<Block> shared) {
        QualityStore.Totals totals = store.totals(scope);
        long judged = totals.judged();
        boolean overHalf = totals.fix() * 2 > judged;
        List<QualityStore.Parts> parts = judged == 0 ? List.of() : store.parts(scope);
        List<String> notes = new ArrayList<>();
        if (judged == 0) {
            notes.add(messages.get("admin.quality.empty"));
        }
        if (overHalf) {
            notes.add(messages.get(warning(parts)));
        }
        if (totals.unchecked() > 0) {
            notes.add(messages.get("admin.quality.unchecked", totals.unchecked()));
        }
        Block block = Block.of("quality", messages.get("admin.quality.title"), notes.isEmpty() ? null : String.join(" ", notes));
        if (judged == 0) {
            return block;
        }
        List<Figure> figures = new ArrayList<>();
        figures.add(share("fix", "workspace.audit.state.error", totals.fix(), judged, overHalf ? "severe" : null));
        figures.add(share("watch", "workspace.audit.state.warning", totals.watch(), judged, null));
        figures.add(share("ok", "workspace.audit.state.clean", totals.ok(), judged, null));
        figures.add(time("p50", messages.get("admin.quality.p50"), totals.p50()));
        figures.add(time("p95", messages.get("admin.quality.p95"), totals.p95()));
        figures.add(new Figure("wrong", messages.get("admin.quality.wrong"), totals.answered() == 0 ? "—" : percent(totals.wrong(), totals.answered()), null, null,
                messages.get("admin.quality.wrong.note", totals.wrong(), totals.answered())));
        List<QualityStore.Cause> causes = store.causes(scope, CAUSES);
        if (judged >= SHARED_FROM) {
            causes.stream().filter(cause -> cause.allowable() && !cause.watched() && cause.mark() != null && !cause.mark().isBlank()
                    && cause.checked() * 100 >= judged * SHARED_PERCENT).forEach(cause -> shared.add(shared(cause, judged, chosen, shared.size())));
        }
        return block.figures(figures).tables(List.of(parts(parts, chosen, mine), causes(causes, judged, chosen)));
    }

    /** ADR-144: the listings of the cause and, on the same page, the form that adds the mark to the ignored marks of a project. */
    private Block shared(QualityStore.Cause cause, long judged, Membership chosen, int at) {
        return Block.of("shared-" + at, messages.get("admin.quality.shared", cause.mark()),
                        messages.get("admin.quality.shared.note", percent(cause.checked(), judged)))
                .links(List.of(new Tab(messages.get("admin.quality.shared.open"), address(chosen, causeQuery(cause.key())), false)));
    }

    /** Which part puts more than half at "Cần sửa ngay" (ADR-137): each alone, both, or only the two together. */
    static String warning(List<QualityStore.Parts> parts) {
        long judged = sum(parts, QualityStore.Parts::judged);
        boolean trademark = sum(parts, QualityStore.Parts::trademarkFix) * 2 > judged;
        boolean rules = sum(parts, QualityStore.Parts::rulesFix) * 2 > judged;
        if (trademark && rules) {
            return "admin.quality.warning.both";
        }
        return trademark ? "admin.quality.warning.trademark" : rules ? "admin.quality.warning.rules" : "admin.quality.warning";
    }

    private static long sum(List<QualityStore.Parts> parts, ToLongFunction<QualityStore.Parts> value) {
        return parts.stream().mapToLong(value).sum();
    }

    /** The trademark check apart from the missing fields and the rules: for the whole and, when more than one project is shown, for each. */
    private Table parts(List<QualityStore.Parts> parts, Membership chosen, List<Membership> mine) {
        boolean byProject = chosen == null && mine.size() > 1;
        List<Column> columns = new ArrayList<>();
        if (byProject) {
            columns.add(new Column(messages.get("admin.quality.parts.project"), false));
        }
        columns.add(new Column(messages.get("admin.quality.parts.part"), false));
        columns.add(new Column(messages.get("workspace.audit.state.error"), true));
        columns.add(new Column(messages.get("workspace.audit.state.warning"), true));
        columns.add(new Column(messages.get("workspace.audit.state.clean"), true));
        List<List<Cell>> rows = new ArrayList<>();
        addParts(rows, byProject ? messages.get("admin.quality.all") : null, parts);
        if (byProject) {
            for (Membership project : mine) {
                List<QualityStore.Parts> one = parts.stream().filter(p -> project.id().equals(p.projectId())).toList();
                if (!one.isEmpty()) {
                    addParts(rows, name(project), one);
                }
            }
        }
        return new Table("quality-parts", messages.get("admin.quality.parts"), columns, rows, messages.get("admin.quality.empty"));
    }

    private void addParts(List<List<Cell>> rows, String project, List<QualityStore.Parts> parts) {
        long judged = sum(parts, QualityStore.Parts::judged);
        rows.add(part(project, "admin.quality.part.trademark", sum(parts, QualityStore.Parts::trademarkFix), sum(parts, QualityStore.Parts::trademarkWatch), judged));
        rows.add(part(project, "admin.quality.part.rules", sum(parts, QualityStore.Parts::rulesFix), sum(parts, QualityStore.Parts::rulesWatch), judged));
    }

    private List<Cell> part(String project, String name, long fix, long watch, long judged) {
        List<Cell> cells = new ArrayList<>();
        if (project != null) {
            cells.add(Cell.text(project));
        }
        cells.add(Cell.text(messages.get(name)));
        for (long count : new long[] {fix, watch, judged - fix - watch}) {
            cells.add(Cell.number(count + " (" + percent(count, judged) + ")"));
        }
        return cells;
    }

    private Figure share(String code, String label, long part, long whole, String severity) {
        return new Figure(code, messages.get(label), percent(part, whole), null, severity, messages.get("admin.quality.listings", part));
    }

    private static String percent(long part, long whole) {
        return Math.round(100.0 * part / whole) + "%";
    }

    private Figure time(String code, String label, Long millis) {
        String value = millis == null ? "—"
                : messages.get("admin.quality.seconds", String.format(LocaleContextHolder.getLocale(), millis < 1000 ? "%.2f" : "%.1f", millis / 1000.0));
        return new Figure(code, label, value, null, null, messages.get(millis == null ? "admin.quality.time.none" : "admin.quality.time.note"));
    }

    private Table causes(List<QualityStore.Cause> causes, long judged, Membership chosen) {
        List<List<Cell>> rows = causes.stream().map(cause -> List.of(
                Cell.link(label(cause.mark(), cause.ruleId(), cause.watched(), cause.brandName()), address(chosen, causeQuery(cause.key()))),
                Cell.number(String.valueOf(cause.listings())), Cell.number(percent(cause.checked(), judged)), Cell.text(place(cause.place())))).toList();
        return new Table("quality-causes", messages.get("admin.quality.causes"),
                List.of(new Column(messages.get("admin.quality.causes.cause"), false), new Column(messages.get("admin.quality.causes.listings"), true),
                        new Column(messages.get("admin.quality.causes.share"), true), new Column(messages.get("admin.quality.causes.place"), false)), rows,
                messages.get("admin.quality.causes.none"));
    }

    private String place(QualityStore.Place place) {
        return messages.get(switch (place) {
            case TITLE_TAGS -> "admin.quality.place.title";
            case BODY -> "admin.quality.place.body";
            case PRINTED -> "admin.quality.place.printed";
            case BRAND -> "admin.quality.place.brand";
            case OTHER -> "admin.quality.place.other";
        });
    }

    private String label(String mark, String ruleId, boolean watched, boolean brandName) {
        if (mark == null || mark.isBlank()) {
            return messages.getOrDefault("rules.name." + ruleId, ruleId);
        }
        return messages.get(watched ? "admin.quality.cause.watched" : brandName ? "admin.quality.cause.brand" : "admin.quality.cause.mark", mark);
    }

    // ------------------------------------------------------------------ one cause

    /** What a cause is: a mark in lower case, or the pack and rule of a finding without one. */
    private record Key(String mark, String pack, String rule) {

        static Optional<Key> of(String text) {
            if (text.length() > LONGEST_KEY || text.length() < 3) {
                return Optional.empty();
            }
            if (text.startsWith("m:")) {
                return Optional.of(new Key(text.substring(2), null, null));
            }
            int at = text.indexOf(':', 2);
            return text.startsWith("r:") && at > 2 && at < text.length() - 1 ? Optional.of(new Key(null, text.substring(2, at), text.substring(at + 1)))
                    : Optional.empty();
        }
    }

    private List<Block> cause(QualityStore store, Viewer viewer, List<Membership> mine, QualityStore.Scope scope, Key key, String cause, Membership chosen) {
        List<QualityStore.InProject> standing = store.byProject(scope, key.mark(), key.pack(), key.rule());
        List<QualityStore.Held> held = standing.isEmpty() ? List.of() : store.held(scope, key.mark(), key.pack(), key.rule(), HELD);
        String mark = standing.stream().map(QualityStore.InProject::mark).filter(one -> one != null && !one.isBlank()).findFirst().orElse(key.mark());
        boolean watched = !standing.isEmpty() && standing.stream().allMatch(QualityStore.InProject::watched);
        boolean allowable = standing.stream().anyMatch(QualityStore.InProject::allowable);
        boolean brandName = standing.stream().anyMatch(QualityStore.InProject::brandName);
        String title = label(mark, key.rule(), watched, brandName);
        if (held.isEmpty()) {
            return List.of(Block.of("cause", title, messages.get("admin.quality.cause.gone")));
        }
        long total = held.get(0).total();
        String note = messages.get("admin.quality.cause.holds", total) + (total > held.size() ? " " + messages.get("admin.quality.cause.more", total - held.size()) : "");
        // ADR-137: a lead answers "Báo nhầm" from here, one listing at a time
        boolean answering = answers.getIfAvailable() != null;
        List<Column> columns = new ArrayList<>(List.of(new Column(messages.get("admin.quality.held.sku"), false),
                new Column(messages.get("admin.quality.held.title"), false), new Column(messages.get("admin.quality.held.account"), false)));
        if (answering) {
            columns.add(new Column(messages.get("admin.quality.wrong"), false));
        }
        List<List<Cell>> rows = new ArrayList<>();
        for (QualityStore.Held listing : held) {
            List<Cell> cells = new ArrayList<>(List.of(Cell.link(listing.sku(), "/app/listings/" + listing.listingId()),
                    Cell.text(listing.title() == null ? "" : listing.title()), Cell.text(listing.account())));
            if (answering) {
                cells.add(listing.wrong() ? Cell.text(messages.get("admin.quality.wrong.done"))
                        : Cell.link(messages.get("admin.quality.wrong"), address(chosen, causeQuery(cause) + "&listing=" + listing.listingId())));
            }
            rows.add(cells);
        }
        Block listings = Block.of("cause", title, note).tables(List.of(new Table("quality-held", title, columns, rows, messages.get("admin.quality.cause.gone"))));
        return List.of(listings, ignoring(store, viewer, mine, standing, mark, watched, allowable, brandName));
    }

    /** Per project: who ignores the mark already and why, or the form to ignore it, or why there is none. */
    private Block ignoring(QualityStore store, Viewer viewer, List<Membership> mine, List<QualityStore.InProject> standing, String mark, boolean watched,
                           boolean allowable, boolean brandName) {
        String title = messages.get("admin.quality.allow");
        RuleProfileService service = profiles.getIfAvailable();
        RuleProfiles profile = marks.getIfAvailable();
        if (watched) {
            return Block.of("allow", title, messages.get("admin.quality.allow.watched"))
                    .links(List.of(new Tab(messages.get("nav.watchlist"), "/app/projects/watchlist", false)));
        }
        if (mark == null || !allowable) {
            return Block.of("allow", title, messages.get("admin.quality.allow.rule")).links(List.of(new Tab(messages.get("admin.nav.rules"), "/app/projects/rules", false)));
        }
        if (service == null || profile == null) {
            return Block.of("allow", title, messages.get("admin.quality.allow.off"));
        }
        Map<UUID, QualityStore.Allowed> allowed = store.allowed(viewer.clientId(), standing.stream().map(QualityStore.InProject::projectId).collect(Collectors.toSet()),
                profile.normalizeMark(mark)).stream().collect(Collectors.toMap(QualityStore.Allowed::projectId, one -> one, (one, other) -> one));
        List<Item> items = new ArrayList<>();
        for (QualityStore.InProject in : standing) {
            Membership project = mine.stream().filter(one -> one.id().equals(in.projectId())).findFirst().orElse(null);
            if (project == null) {
                continue;
            }
            String id = project.id().toString();
            String heading = messages.get("admin.quality.allow.project", name(project), in.listings());
            QualityStore.Allowed row = allowed.get(project.id());
            if (row != null) {
                items.add(new Item("allow-" + id, heading, messages.get("admin.quality.allow.since", row.person() == null ? "—" : row.person(),
                        messages.dateTime(row.at()), row.reason()), List.of()));
            } else if (!in.allowable()) {
                items.add(new Item("allow-" + id, heading, messages.get(in.watched() ? "admin.quality.allow.watched" : "admin.quality.allow.rule"), List.of()));
            } else if (service.mayManage(viewer.actor(), project.id())) {
                items.add(new Item("allow-" + id, heading, null, List.of(new Form("quality-allow-" + id, "quality/allow", null, title, null,
                        List.of(Field.hidden("project", id), Field.hidden("mark", mark),
                                Field.text("reason", messages.get("rules.reason"), "", messages.get("rules.reason.hint"), RuleProfileService.REASON_MAX, true))))));
            } else {
                items.add(new Item("allow-" + id, heading, messages.get("admin.quality.allow.lead"), List.of()));
            }
        }
        String intro = messages.get("admin.quality.allow.intro");
        return Block.of("allow", title, brandName ? messages.get("admin.quality.allow.brand") + " " + intro : intro).items(items);
    }

    // ------------------------------------------------------------------ the reasons

    private Block reasons(QualityStore store, QualityStore.Scope scope) {
        List<QualityStore.Reason> reasons = store.reasons(scope, REASONS + 1);
        boolean more = reasons.size() > REASONS;
        List<List<Cell>> rows = reasons.stream().limit(REASONS).map(reason -> List.of(Cell.text(messages.dateTime(reason.at())), Cell.text(reason.person()),
                Cell.link(reason.sku(), "/app/listings/" + reason.listingId()),
                Cell.text(reason.mark() == null || reason.mark().isBlank() ? messages.getOrDefault("rules.name." + reason.ruleId(), reason.ruleId()) : reason.mark()),
                Cell.text(messages.get("feedback.verdict." + reason.verdict().toLowerCase(Locale.ROOT).replace('_', '-'))), Cell.text(reason.note()))).toList();
        String title = messages.get("admin.quality.reasons");
        String note = messages.get("admin.quality.reasons.intro") + (more ? " " + messages.get("admin.quality.reasons.limit", REASONS) : "");
        return Block.of("reasons", title, note).tables(List.of(new Table("quality-reasons", title, List.of(
                new Column(messages.get("admin.quality.reasons.time"), false), new Column(messages.get("admin.quality.reasons.who"), false),
                new Column(messages.get("admin.quality.held.sku"), false), new Column(messages.get("admin.quality.causes.cause"), false),
                new Column(messages.get("admin.quality.reasons.answer"), false), new Column(messages.get("rules.reason"), false)), rows,
                messages.get("admin.quality.reasons.none"))));
    }

    private static UUID uuid(String text) {
        try {
            return text == null ? null : UUID.fromString(text.strip());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
