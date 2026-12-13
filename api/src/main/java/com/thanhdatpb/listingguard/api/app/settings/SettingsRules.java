package com.thanhdatpb.listingguard.api.app.settings;

import com.thanhdatpb.listingguard.api.app.AppNavEnabled;
import com.thanhdatpb.listingguard.api.app.ScreenAccess;
import com.thanhdatpb.listingguard.api.app.ScreenId;
import com.thanhdatpb.listingguard.api.app.Viewer;
import com.thanhdatpb.listingguard.api.app.settings.SettingsViews.Block;
import com.thanhdatpb.listingguard.api.app.settings.SettingsViews.Choice;
import com.thanhdatpb.listingguard.api.app.settings.SettingsViews.Done;
import com.thanhdatpb.listingguard.api.app.settings.SettingsViews.Field;
import com.thanhdatpb.listingguard.api.app.settings.SettingsViews.Form;
import com.thanhdatpb.listingguard.api.app.settings.SettingsViews.Item;
import com.thanhdatpb.listingguard.api.app.settings.SettingsViews.Page;
import com.thanhdatpb.listingguard.api.app.settings.SettingsViews.Tab;
import com.thanhdatpb.listingguard.api.console.ConsoleAccountRoles;
import com.thanhdatpb.listingguard.api.console.ConsoleMessages;
import com.thanhdatpb.listingguard.api.console.FindingSources;
import com.thanhdatpb.listingguard.api.console.project.ManagedScope;
import com.thanhdatpb.listingguard.api.console.project.ProjectViews;
import com.thanhdatpb.listingguard.api.console.workspace.BoardViews;
import com.thanhdatpb.listingguard.api.console.workspace.BoardViews.Cell;
import com.thanhdatpb.listingguard.api.console.workspace.BoardViews.Column;
import com.thanhdatpb.listingguard.api.console.workspace.BoardViews.Figure;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess.Actor;
import com.thanhdatpb.listingguard.api.workspace.profile.RuleCatalog;
import com.thanhdatpb.listingguard.api.workspace.profile.RuleEntry;
import com.thanhdatpb.listingguard.api.workspace.profile.RuleLevel;
import com.thanhdatpb.listingguard.api.workspace.profile.RuleProfileService;
import com.thanhdatpb.listingguard.api.workspace.profile.RuleProfileStore;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectAccess;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectAccess.Scope;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.Brand;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.Project;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.ProjectException;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectPermissions.Operation;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectService;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectSettings;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectsEnabled;
import com.thanhdatpb.listingguard.api.workspace.sku.SkuPattern;
import com.thanhdatpb.listingguard.api.workspace.sku.SkuPatterns;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Service;

/**
 * The rest of "Cài đặt · Dự án": the default Nice classes of a project (ADR-082 §1.2), its SKU patterns (ADR-070 §1) and its rule profile (ADR-067 §8). Each page is
 * on only where its feature is (noise reduction, the variations, the rule profiles); who reads and who changes is the rule of the Console's page, taken from
 * {@link ProjectService}, {@link ProjectAccess} and {@link RuleProfileService}. A page the person may not open is empty (404), a thing they may not do is 403.
 */
@Service
@AppNavEnabled
@ProjectsEnabled
public class SettingsRules {

    private static final String PROJECTS = "/app/projects";
    private static final String NICE = "listing-guard.trademark.noise-reduction.enabled";
    /** The example patterns and the tokens, in the order of the explanation. */
    private static final String EXAMPLE_PARENT = "{BRAND}{MM}{YY}{SEQ:2}";
    private static final String EXAMPLE_CHILD = "{PARENT}N{CHILD}";
    private static final List<String> TOKENS = List.of("{BRAND}", "{YYYY}", "{YY}", "{MM}", "{SEQ:2}", "{PARENT}", "{CHILD}");

    private final ScreenAccess screens;
    private final ProjectAccess rules;
    private final ProjectService projects;
    private final SettingsScreen settings;
    private final ConsoleAccountRoles roles;
    private final ConsoleMessages messages;
    private final Environment environment;
    private final FindingSources sources;
    private final ObjectProvider<SkuPatterns> skuPatterns;
    private final ObjectProvider<RuleProfileService> profiles;
    private final SettingsImpact impact;

    SettingsRules(ScreenAccess screens, ProjectAccess rules, ProjectService projects, SettingsScreen settings, ConsoleAccountRoles roles, ConsoleMessages messages,
                  Environment environment, FindingSources sources, ObjectProvider<SkuPatterns> skuPatterns, ObjectProvider<RuleProfileService> profiles,
                  SettingsImpact impact) {
        this.screens = screens;
        this.rules = rules;
        this.projects = projects;
        this.settings = settings;
        this.roles = roles;
        this.messages = messages;
        this.environment = environment;
        this.sources = sources;
        this.skuPatterns = skuPatterns;
        this.profiles = profiles;
        this.impact = impact;
    }

    /** Whether the page of the default Nice classes exists. */
    public boolean niceOn() {
        return environment.getProperty(NICE, Boolean.class, false);
    }

    // ------------------------------------------------------------------ Nice classes

    /** The default Nice classes of one project. Empty: noise reduction is off, or the project is not one this person sees. */
    public Optional<Page> niceClasses(Viewer viewer, String project) {
        if (!niceOn()) {
            return Optional.empty();
        }
        Actor actor = viewer.actor();
        Optional<Project> found = visible(actor, project);
        if (found.isEmpty()) {
            return Optional.empty();
        }
        Project chosen = found.get();
        String classes = projects.defaultNiceClasses(actor, chosen.id());
        boolean canSave = projects.maySetNiceClasses(actor, chosen.id());
        Block block = Block.of("nice", messages.get("niceclass.title"), messages.get("niceclass.intro"));
        if (canSave) {
            block = block.forms(List.of(new Form("nice-save", "nice-classes/save", null, messages.get("niceclass.save"), null,
                    List.of(Field.hidden("project", chosen.id().toString()),
                            Field.text("classes", messages.get("niceclass.field"), classes == null ? "" : classes, messages.get("niceclass.hint"), 140, false)))));
        } else {
            block = block.figures(List.of(Figure.of("classes", messages.get("niceclass.field"), classes == null || classes.isBlank() ? "—" : classes)));
        }
        return Optional.of(new Page(messages.get("niceclass.title"), canSave ? null : messages.get("niceclass.readonly"), settings.tabs(viewer, null),
                chosen.id().toString(), List.of(), List.of(new Tab(chosen.name(), PROJECTS + "?id=" + chosen.id(), false)), List.of(block)));
    }

    // ------------------------------------------------------------------ SKU patterns

    /** The SKU patterns of one project with the next SKUs they would give. {@code parent}, {@code child} and {@code brand} are what is typed, or null for what is stored. */
    public Optional<Page> skuPatterns(Viewer viewer, String project, String parent, String child, String brand) {
        SkuPatterns patterns = skuPatterns.getIfAvailable();
        if (patterns == null) {
            return Optional.empty();
        }
        Actor actor = viewer.actor();
        Optional<Project> found = visible(actor, project);
        if (found.isEmpty()) {
            return Optional.empty();
        }
        Project chosen = found.get();
        UUID id = chosen.id();
        Map<String, String> stored = projects.skuPatterns(actor, id);
        String parentText = parent == null ? stored.getOrDefault(ProjectSettings.SKU_PARENT_PATTERN, "") : parent;
        String childText = child == null ? stored.getOrDefault(ProjectSettings.SKU_CHILD_PATTERN, "") : child;
        List<Brand> brands = projects.brands(actor, id).stream().filter(Brand::enabled).toList();
        UUID wanted = uuid(brand);
        UUID brandId = wanted != null && brands.stream().anyMatch(b -> b.id().equals(wanted)) ? wanted : brands.isEmpty() ? null : brands.get(0).id();
        SkuPatterns.Preview preview = patterns.preview(actor.clientId(), id, parentText, childText, brandId);
        boolean canSave = rules.canManageProject(actor, id);

        List<Block> blocks = new ArrayList<>();
        if (canSave) {
            List<Field> fields = new ArrayList<>();
            fields.add(Field.hidden("project", id.toString()));
            fields.add(Field.text("parent", messages.get("sku.pattern.parent"), parentText, messages.get("sku.pattern.parent.hint") + " " + messages.get("sku.pattern.example")
                    + ": " + EXAMPLE_PARENT, SkuPattern.MAX_LENGTH, false));
            fields.add(Field.text("child", messages.get("sku.pattern.child"), childText, messages.get("sku.pattern.child.hint") + " " + messages.get("sku.pattern.example")
                    + ": " + EXAMPLE_CHILD, SkuPattern.MAX_LENGTH, false));
            if (!brands.isEmpty()) {
                fields.add(Field.select("brand", messages.get("sku.pattern.brand"), brandId == null ? "" : brandId.toString(), null,
                        brands.stream().map(b -> new Choice(b.id().toString(), b.name() + " (" + b.code() + ")")).toList()));
            }
            blocks.add(Block.of("patterns", messages.get("sku.pattern.title"), messages.get("sku.pattern.intro"))
                    .forms(List.of(new Form("sku-save", "sku-patterns/save", null, messages.get("sku.pattern.save"), null, fields, "sku-patterns/preview",
                            messages.get("sku.pattern.preview.button")))));
        } else {
            blocks.add(Block.of("patterns", messages.get("sku.pattern.title"), messages.get("sku.pattern.intro") + " " + messages.get("sku.pattern.readonly"))
                    .figures(List.of(Figure.of("parent", messages.get("sku.pattern.parent"), parentText.isBlank() ? "—" : parentText),
                            Figure.of("child", messages.get("sku.pattern.child"), childText.isBlank() ? "—" : childText))));
        }
        List<Item> problems = new ArrayList<>();
        preview.parentProblems().forEach(p -> problems.add(new Item("parent-" + p.code(), messages.get("sku.pattern.parent") + ": " + problem(p), null, List.of())));
        preview.childProblems().forEach(p -> problems.add(new Item("child-" + p.code(), messages.get("sku.pattern.child") + ": " + problem(p), null, List.of())));
        if (!problems.isEmpty()) {
            blocks.add(Block.of("problems", messages.get("sku.pattern.preview.button"), null).items(problems));
        }
        String month = String.format("%02d/%04d", preview.month().getMonthValue(), preview.month().getYear());
        Block next = Block.of("next", messages.get("sku.pattern.next.title"),
                preview.brandMissing() ? messages.get("sku.pattern.next.brand")
                        : preview.parentSkus().isEmpty() && preview.childSkus().isEmpty() ? messages.get("sku.pattern.next.none") : null);
        if (!preview.brandMissing()) {
            List<Item> skus = new ArrayList<>();
            preview.parentSkus().forEach(sku -> skus.add(new Item("p-" + sku, sku, messages.get("sku.pattern.next.parent", month), List.of())));
            preview.childSkus().forEach(sku -> skus.add(new Item("c-" + sku, sku, messages.get("sku.pattern.next.child"), List.of())));
            next = next.items(skus);
        }
        blocks.add(next);
        List<List<Cell>> rows = new ArrayList<>();
        for (String token : TOKENS) {
            String key = token.substring(1, token.length() - 1).split(":")[0].toLowerCase(Locale.ROOT);
            String used = messages.get(token.equals("{BRAND}") ? "sku.pattern.tokens.both" : token.equals("{PARENT}") || token.equals("{CHILD}")
                    ? "sku.pattern.tokens.child" : "sku.pattern.tokens.parent");
            rows.add(List.of(Cell.text(token), Cell.text(messages.get("sku.pattern.token." + key)), Cell.text(used)));
        }
        blocks.add(Block.of("tokens", messages.get("sku.pattern.tokens.title"), messages.get("sku.pattern.tokens.intro") + " " + messages.get("sku.pattern.tokens.fixed")
                + " " + messages.get("sku.pattern.tokens.rule")).tables(List.of(new BoardViews.Table("sku-tokens", messages.get("sku.pattern.tokens.title"),
                List.of(new Column(messages.get("sku.pattern.tokens.token"), false), new Column(messages.get("sku.pattern.tokens.meaning"), false),
                        new Column(messages.get("sku.pattern.tokens.used"), false)), rows, ""))));
        return Optional.of(new Page(messages.get("sku.pattern.title"), null, settings.tabs(viewer, null), id.toString(), List.of(),
                List.of(new Tab(chosen.name(), PROJECTS + "?id=" + id, false)), blocks));
    }

    private String problem(SkuPattern.Problem problem) {
        return messages.get("sku.pattern.problem." + problem.code(), problem.detail());
    }

    // ------------------------------------------------------------------ the rule profile

    /**
     * The level of every rule of one project, the allowlist of marks and the history. {@code rule} is the key of the one rule whose level is being changed.
     * Empty: the profiles are off or the page is closed to this person.
     */
    public Optional<Page> ruleProfile(Viewer viewer, String project, String market, String review, String rule) {
        RuleProfileService service = profiles.getIfAvailable();
        if (service == null || !screens.open(viewer, ScreenId.RULE_PROFILE)) {
            return Optional.empty();
        }
        Actor actor = viewer.actor();
        Optional<Scope> scope = scopeOf(actor, project);
        if (scope.isEmpty()) {
            return Optional.empty();
        }
        UUID id = scope.get().selected();
        RuleProfileService.Page data;
        try {
            data = service.page(actor, id);
        } catch (ProjectException e) {
            return Optional.empty();
        }
        boolean onlyReview = "on".equals(review) || "true".equals(review);
        String wanted = market == null ? "" : market.strip().toUpperCase(Locale.ROOT);
        String projectText = id.toString();
        List<List<Cell>> table = new ArrayList<>();
        List<List<Cell>> trademark = new ArrayList<>();
        Block edit = null;
        for (RuleProfileService.Row row : data.rows()) {
            RuleEntry entry = row.entry();
            if (!wanted.isEmpty() && !wanted.equals(entry.marketplace()) && !RuleCatalog.ANY.equals(entry.marketplace())) {
                continue;
            }
            if (onlyReview && !row.review()) {
                continue;
            }
            String name = messages.getOrDefault("rules.name." + entry.ruleId(), entry.ruleId());
            String rate = row.rate() == null ? messages.get("rules.rate.none")
                    : messages.get("rules.rate", String.valueOf(Math.round(row.rate() * 100)), String.valueOf(row.verdicts()))
                    + (row.fromWorkspace() > 0 ? messages.get("rules.rate.workspace", String.valueOf(row.fromWorkspace())) : "");
            if (entry.locked()) {
                trademark.add(List.of(Cell.text(name), Cell.text(entry.ruleId()), Cell.chip("neutral", messages.get("rules.level.scanner"))));
                continue;
            }
            var effective = row.effective();
            String note = effective.reason() != null ? effective.reason() : effective.defaultWhy() == null ? "" : messages.get("rules.why." + effective.defaultWhy());
            String key = entry.key();
            table.add(List.of(Cell.link(name + " · " + entry.ruleId(), PROJECTS + "/rules?project=" + projectText + "&rule=" + encode(key)),
                    Cell.text(market(entry.marketplace())),
                    Cell.text(messages.get(entry.kind() == RuleEntry.Kind.INTERNAL ? "rules.kind.internal"
                            : entry.kind() == RuleEntry.Kind.TEMPLATE ? "rules.kind.template" : "rules.kind.platform") + " · " + source(entry)),
                    Cell.text(level(entry.base())), Cell.chip(tone(effective.level()), level(effective.level())), Cell.text(note),
                    Cell.number(String.valueOf(row.occurrences())), Cell.text(rate + (row.review() ? " · " + messages.get("rules.review.chip") : ""))));
            if (key.equals(rule)) {
                List<Choice> choices = new ArrayList<>();
                for (RuleLevel candidate : RuleLevel.values()) {
                    if (entry.allows(candidate)) {
                        choices.add(new Choice(candidate.name(), level(candidate)));
                    }
                }
                edit = Block.of("change", messages.get("rules.change") + ": " + name, null).forms(List.of(new Form("rule-level", "rules/level", null,
                        messages.get("rules.change.submit"), null,
                        List.of(Field.hidden("project", projectText), Field.hidden("rule", key),
                                Field.select("level", messages.get("rules.change.level"), effective.level().name(), null, choices),
                                Field.text("reason", messages.get("rules.reason"), "", messages.get("rules.reason.hint"), RuleProfileService.REASON_MAX, true)),
                        impact.available() ? "rules/impact" : null, impact.available() ? messages.get("impact.rule.button") : null)));
            }
        }
        List<Block> blocks = new ArrayList<>();
        List<Choice> markets = List.of(new Choice("", messages.get("rules.filter.all")), new Choice("AMAZON", messages.get("rules.market.amazon")),
                new Choice("ETSY", messages.get("rules.market.etsy")), new Choice("ANY", messages.get("rules.market.any")));
        blocks.add(Block.of("filter", messages.get("rules.filter.heading"), null).forms(List.of(new Form("rules-filter", "rules/filter", null,
                messages.get("rules.filter.apply"), null,
                List.of(Field.hidden("project", projectText), Field.select("market", messages.get("rules.filter.market"), wanted, null, markets),
                        Field.checkbox("review", messages.get("rules.filter.review", Math.round(data.threshold() * 100), data.minVerdicts()), onlyReview, null))))));
        if (edit != null) {
            blocks.add(edit);
        }
        blocks.add(Block.of("rules", messages.get("rules.caption"), table.isEmpty() ? messages.get("rules.empty.text") : null).tables(List.of(new BoardViews.Table("rules",
                messages.get("rules.caption"),
                List.of(new Column(messages.get("rules.col.rule"), false), new Column(messages.get("rules.col.market"), false), new Column(messages.get("rules.col.source"), false),
                        new Column(messages.get("rules.col.base"), false), new Column(messages.get("rules.col.level"), false), new Column(messages.get("rules.reason"), false),
                        new Column(messages.get("rules.col.count", data.occurrenceDays()), true), new Column(messages.get("rules.col.fp", data.feedbackDays()), false)),
                table, messages.get("rules.empty.text")))));
        if (!trademark.isEmpty()) {
            blocks.add(Block.of("trademark", messages.get("rules.trademark.heading"), messages.get("rules.trademark.intro")).tables(List.of(new BoardViews.Table("rules-trademark",
                    messages.get("rules.trademark.heading"), List.of(new Column(messages.get("rules.col.rule"), false), new Column("ID", false),
                    new Column(messages.get("rules.col.level"), false)), trademark, ""))));
        }
        Map<UUID, String> emails = roles.emails(actor.clientId());
        List<Item> allowed = new ArrayList<>();
        for (RuleProfileStore.AllowRow row : data.allowed()) {
            String who = emails.getOrDefault(row.createdBy(), "—");
            String note = row.reason() + " · " + who + " · " + messages.dateTime(row.createdAt())
                    + (row.active() ? "" : " · " + messages.get("rules.allow.ended") + (row.removedAt() == null ? "" : " " + messages.dateTime(row.removedAt())));
            List<Form> forms = row.active() ? List.of(new Form("allow-remove-" + row.id(), "rules/allow-remove", null, messages.get("rules.allow.remove.submit"), null,
                    List.of(Field.hidden("project", projectText), Field.hidden("entry", row.id().toString()),
                            Field.text("reason", messages.get("rules.reason"), "", null, RuleProfileService.REASON_MAX, true)))) : List.of();
            allowed.add(new Item("allow-" + row.id(), row.markLabel(), note, forms));
        }
        blocks.add(Block.of("allow", messages.get("rules.allow.heading"), messages.get("rules.allow.intro") + (allowed.isEmpty() ? " " + messages.get("rules.allow.empty.text") : ""))
                .items(allowed).forms(List.of(new Form("allow-add", "rules/allow", messages.get("rules.allow.submit"), messages.get("rules.allow.submit"), null,
                        List.of(Field.hidden("project", projectText),
                                Field.text("mark", messages.get("rules.allow.mark"), "", null, RuleProfileService.MARK_MAX, true),
                                Field.text("reason", messages.get("rules.reason"), "", messages.get("rules.reason.hint"), RuleProfileService.REASON_MAX, true))))));
        List<Choice> others = scope.get().projects().stream().filter(p -> !p.id().equals(id)).map(p -> new Choice(p.id().toString(), ProjectViews.label(messages, p))).toList();
        Block copy = Block.of("copy", messages.get("rules.copy.heading"), messages.get("rules.copy.intro") + (others.isEmpty() ? " " + messages.get("rules.copy.none") : ""));
        if (!others.isEmpty()) {
            copy = copy.forms(List.of(new Form("rules-copy", "rules/copy", null, messages.get("rules.copy.submit"), null,
                    List.of(Field.hidden("project", projectText), Field.select("source", messages.get("rules.copy.source"), "", null, others),
                            Field.text("reason", messages.get("rules.reason"), "", null, RuleProfileService.REASON_MAX, true)))));
        }
        blocks.add(copy);
        List<List<Cell>> history = new ArrayList<>();
        for (RuleProfileStore.EventRow row : data.events()) {
            String what = row.ruleKey() != null ? messages.getOrDefault("rules.name." + row.ruleKey().substring(row.ruleKey().lastIndexOf(':') + 1), row.ruleKey())
                    : row.markLabel() == null ? "" : row.markLabel();
            String change = row.from() != null && row.to() != null ? messages.get("rules.history.change", level(row.from()), level(row.to())) : "";
            history.add(List.of(Cell.text(messages.dateTime(row.at())), Cell.text(emails.getOrDefault(row.by(), "—")),
                    Cell.text(messages.get("rules.event." + row.kind().name().toLowerCase(Locale.ROOT)) + (what.isEmpty() ? "" : " · " + what)), Cell.text(change),
                    Cell.text(row.reason() == null ? "" : row.reason()), Cell.number(String.valueOf(row.version()))));
        }
        blocks.add(Block.of("history", messages.get("rules.history.heading"), history.isEmpty() ? messages.get("rules.history.empty.text") : null)
                .tables(List.of(new BoardViews.Table("rules-history", messages.get("rules.history.caption"),
                        List.of(new Column(messages.get("rules.history.col.time"), false), new Column(messages.get("rules.history.col.who"), false),
                                new Column(messages.get("rules.history.col.what"), false), new Column(messages.get("rules.history.col.change"), false),
                                new Column(messages.get("rules.reason"), false), new Column(messages.get("rules.history.col.version"), true)),
                        history, messages.get("rules.history.empty.text")))));
        List<Tab> links = new ArrayList<>();
        if (niceOn()) {
            links.add(new Tab(messages.get("niceclass.title"), PROJECTS + "/nice-classes?project=" + projectText, false));
        }
        String projectName = scope.get().selectedProject().map(Project::name).orElse("");
        List<Choice> picker = scope.get().projects().size() < 2 ? List.of() : scope.get().projects().stream()
                .map(p -> new Choice(p.id().toString(), ProjectViews.label(messages, p))).toList();
        return Optional.of(new Page(messages.get("rules.heading"), messages.get("rules.intro", projectName, String.valueOf(data.version())),
                settings.tabs(viewer, ScreenId.RULE_PROFILE), projectText, picker, links, blocks));
    }

    private String source(RuleEntry entry) {
        return switch (entry.kind()) {
            case INTERNAL -> messages.get("rules.source.internal");
            case TRADEMARK -> messages.get("rules.kind.trademark");
            case TEMPLATE -> messages.get("rules.source.template");
            case PLATFORM -> {
                String line = sources.listingRule(entry.marketplace(), entry.ruleId());
                yield line == null ? "—" : line;
            }
        };
    }

    private String level(RuleLevel level) {
        return messages.get("rules.level." + level.code());
    }

    private String market(String market) {
        return RuleCatalog.ANY.equals(market) ? messages.get("rules.market.any") : market.charAt(0) + market.substring(1).toLowerCase(Locale.ROOT);
    }

    private static String tone(RuleLevel level) {
        return switch (level.name()) {
            case "ERROR" -> "error";
            case "WARNING" -> "warning";
            case "INFO" -> "info";
            default -> "neutral";
        };
    }

    // ------------------------------------------------------------------ the actions

    /** Whether a page of this class is the one a form is for. */
    public static boolean handles(String page) {
        return "nice-classes".equals(page) || "sku-patterns".equals(page) || "rules".equals(page);
    }

    /** Does what a form of one of these pages asks, with the same answer as {@link SettingsScreen#act}. */
    public Done act(Viewer viewer, String page, String action, Map<String, String> values) {
        Actor actor = viewer.actor();
        try {
            return switch (page + "/" + action) {
                case "nice-classes/save" -> {
                    if (!niceOn()) {
                        throw new ProjectException("not-found");
                    }
                    UUID id = visibleId(actor, values.get("project"));
                    projects.putDefaultNiceClasses(actor, id, text(values, "classes"));
                    yield Done.ok(messages.get("niceclass.saved"), null);
                }
                case "sku-patterns/preview" -> {
                    UUID id = visibleId(actor, values.get("project"));
                    yield Done.ok(null, PROJECTS + "/sku-patterns?project=" + id + "&parent=" + encode(text(values, "parent")) + "&child=" + encode(text(values, "child"))
                            + "&brand=" + encode(text(values, "brand")));
                }
                case "sku-patterns/save" -> {
                    SkuPatterns patterns = skuPatterns.getIfAvailable();
                    if (patterns == null) {
                        throw new ProjectException("not-found");
                    }
                    UUID id = visibleId(actor, values.get("project"));
                    if (!rules.canManageProject(actor, id)) {
                        throw new ProjectException("forbidden");
                    }
                    SkuPatterns.Preview check = patterns.preview(actor.clientId(), id, text(values, "parent"), text(values, "child"), null);
                    List<String> problems = new ArrayList<>();
                    check.parentProblems().forEach(p -> problems.add(messages.get("sku.pattern.parent") + ": " + problem(p)));
                    check.childProblems().forEach(p -> problems.add(messages.get("sku.pattern.child") + ": " + problem(p)));
                    if (!problems.isEmpty()) {
                        // nothing is saved while a pattern has a problem
                        yield Done.refused(String.join(" ", problems));
                    }
                    projects.putSetting(actor, id, ProjectSettings.SKU_PARENT_PATTERN, text(values, "parent").strip());
                    projects.putSetting(actor, id, ProjectSettings.SKU_CHILD_PATTERN, text(values, "child").strip());
                    yield Done.ok(messages.get("sku.pattern.saved"), null);
                }
                case "rules/filter" -> {
                    UUID id = target(actor, values);
                    yield Done.ok(null, PROJECTS + "/rules?project=" + id + "&market=" + encode(text(values, "market")) + ("true".equals(values.get("review")) ? "&review=on" : ""));
                }
                case "rules/level" -> {
                    UUID id = target(actor, values);
                    service().setLevel(actor, id, text(values, "rule"), text(values, "level"), text(values, "reason"));
                    yield Done.ok(messages.get("rules.saved"), PROJECTS + "/rules?project=" + id);
                }
                case "rules/impact" -> {
                    UUID id = target(actor, values);
                    yield impact.rule(viewer, id.toString(), text(values, "rule"), text(values, "level"));
                }
                case "rules/allow" -> {
                    UUID id = target(actor, values);
                    service().addAllowed(actor, id, text(values, "mark"), text(values, "reason"));
                    yield Done.ok(messages.get("rules.allow.added"), null);
                }
                case "rules/allow-remove" -> {
                    UUID id = target(actor, values);
                    UUID entry = uuid(values.get("entry"));
                    if (entry == null) {
                        throw new ProjectException("not-found");
                    }
                    service().removeAllowed(actor, id, entry, text(values, "reason"));
                    yield Done.ok(messages.get("rules.allow.removed.notice"), null);
                }
                case "rules/copy" -> {
                    UUID id = target(actor, values);
                    UUID source = uuid(values.get("source"));
                    if (source == null) {
                        throw new ProjectException("not-found");
                    }
                    service().copyFrom(actor, id, source, text(values, "reason"));
                    yield Done.ok(messages.get("rules.copied"), null);
                }
                default -> new Done("missing", null, null, null);
            };
        } catch (ProjectException e) {
            return switch (e.code()) {
                case "not-found" -> new Done("missing", null, null, null);
                case "forbidden" -> new Done("forbidden", null, null, null);
                default -> Done.refused(messages.get("project.error." + e.code()));
            };
        }
    }

    private RuleProfileService service() {
        RuleProfileService service = profiles.getIfAvailable();
        if (service == null) {
            throw new ProjectException("not-found");
        }
        return service;
    }

    // ------------------------------------------------------------------ small parts

    /** The project a page is for: the one asked for, or the first the person sees; empty when they see none or not that one. */
    private Optional<Project> visible(Actor actor, String project) {
        UUID wanted = uuid(project);
        if (wanted != null) {
            return projects.project(actor, wanted);
        }
        if (project != null && !project.isBlank()) {
            return Optional.empty();
        }
        return rules.visibleProjects(actor).stream().findFirst();
    }

    private UUID visibleId(Actor actor, String project) {
        UUID id = uuid(project);
        if (id == null || projects.project(actor, id).isEmpty()) {
            throw new ProjectException("not-found");
        }
        return id;
    }

    private Optional<Scope> scopeOf(Actor actor, String project) {
        try {
            return ManagedScope.of(rules, actor, project, Operation.MANAGE_RULE_PROFILE);
        } catch (ProjectException e) {
            return Optional.empty();
        }
    }

    /** The project a change is for: exactly the one named, never another that the picker would fall back to. */
    private UUID target(Actor actor, Map<String, String> values) {
        String project = values.get("project");
        UUID id = ManagedScope.of(rules, actor, project, Operation.MANAGE_RULE_PROFILE).orElseThrow(() -> new ProjectException("forbidden")).selected();
        if (!id.toString().equalsIgnoreCase(project == null ? "" : project.strip())) {
            throw new ProjectException("forbidden");
        }
        return id;
    }

    private static String text(Map<String, String> values, String key) {
        String value = values.get(key);
        return value == null ? "" : value;
    }

    private static String encode(String text) {
        return URLEncoder.encode(text, StandardCharsets.UTF_8);
    }

    private static UUID uuid(String text) {
        try {
            return text == null || text.isBlank() ? null : UUID.fromString(text.strip());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
