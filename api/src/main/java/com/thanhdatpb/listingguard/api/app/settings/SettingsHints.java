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
import com.thanhdatpb.listingguard.api.console.ConsoleAccountRoles;
import com.thanhdatpb.listingguard.api.console.ConsoleDates;
import com.thanhdatpb.listingguard.api.console.ConsoleMessages;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess.Actor;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.WorkspaceException;
import com.thanhdatpb.listingguard.api.workspace.feed.ErrorHints;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.Project;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

/** "Cài đặt · Gợi ý xử lý lỗi" (ADR-101): the hints for error codes of Amazon. Who writes which is {@link ErrorHints}'s rule. */
@Service
@AppNavEnabled
@ConditionalOnProperty(prefix = "listing-guard.workspace", name = "enabled", havingValue = "true")
public class SettingsHints {

    private static final String PAGE = "/app/projects/hints";

    private final ScreenAccess screens;
    private final ErrorHints hints;
    private final WorkspaceAccess access;
    private final ConsoleAccountRoles roles;
    private final ConsoleMessages messages;
    private final SettingsScreen settings;

    SettingsHints(ScreenAccess screens, ErrorHints hints, WorkspaceAccess access, ConsoleAccountRoles roles, ConsoleMessages messages, SettingsScreen settings) {
        this.screens = screens;
        this.hints = hints;
        this.access = access;
        this.roles = roles;
        this.messages = messages;
        this.settings = settings;
    }

    public static boolean handles(String page) {
        return "hints".equals(page);
    }

    /** {@code scope}, {@code code} and {@code project} fill the form of a new hint: a row of a report or of results leads here with them. */
    public Optional<Page> page(Viewer viewer, String scope, String code, String project) {
        if (!screens.open(viewer, ScreenId.ERROR_HINTS)) {
            return Optional.empty();
        }
        Actor actor = viewer.actor();
        var rules = access.projects();
        List<Project> visible = rules == null ? List.of() : rules.visibleProjects(actor);
        List<Choice> where = new ArrayList<>();
        if (hints.everywhere(actor)) {
            where.add(new Choice("", messages.get("hint.client")));
        }
        visible.stream().filter(p -> hints.mayManage(actor, p.id())).forEach(p -> where.add(new Choice(p.id().toString(), p.name())));
        List<Choice> scopes = List.of(ErrorHints.Scope.values()).stream().map(s -> new Choice(s.name(), scopeLabel(s))).toList();
        List<Block> blocks = new ArrayList<>();
        if (!where.isEmpty()) {
            String chosen = where.stream().anyMatch(c -> c.value().equals(project)) ? project : where.getFirst().value();
            String chosenScope = scopes.stream().anyMatch(c -> c.value().equals(scope)) ? scope : ErrorHints.Scope.FLAT_FILE_REPORT.name();
            List<Field> fields = new ArrayList<>();
            fields.add(Field.select("scope", messages.get("hint.scope"), chosenScope, null, scopes));
            fields.add(Field.select("project", messages.get("hint.project"), chosen, null, where));
            fields.addAll(fields(code == null ? "" : code, "", ""));
            blocks.add(Block.of("add", messages.get("hint.add"), null)
                    .forms(List.of(new Form("hint-add", "hints/add", messages.get("hint.add"), messages.get("hint.save"), null, fields))));
        }
        Map<UUID, String> emails = roles.emails(actor.clientId());
        List<Item> items = new ArrayList<>();
        for (ErrorHints.Scope kind : ErrorHints.Scope.values()) {
            for (ErrorHints.Hint hint : hints.load(actor.clientId(), kind)) {
                String owner = hint.projectId() == null ? messages.get("hint.client")
                        : visible.stream().filter(p -> p.id().equals(hint.projectId())).map(Project::name).findFirst().orElse(null);
                if (owner == null) {
                    continue;
                }
                List<Form> forms = new ArrayList<>();
                if (hints.mayManage(actor, hint.projectId())) {
                    List<Field> edit = new ArrayList<>();
                    edit.add(Field.hidden("id", String.valueOf(hint.id())));
                    edit.addAll(fields(hint.code(), hint.contains() == null ? "" : hint.contains(), hint.text()));
                    forms.add(new Form("hint-edit-" + hint.id(), "hints/update", messages.get("hint.edit"), messages.get("hint.save"), null, edit));
                    forms.add(new Form("hint-delete-" + hint.id(), "hints/delete", null, messages.get("hint.delete"), messages.get("hint.delete.confirm"),
                            List.of(Field.hidden("id", String.valueOf(hint.id())))));
                }
                String author = hint.author() == null ? "" : emails.getOrDefault(hint.author(), "");
                items.add(new Item(String.valueOf(hint.id()), hint.code() + " · " + scopeLabel(kind),
                        String.join(" · ", java.util.stream.Stream.of(owner,
                                hint.contains() == null ? "" : messages.get("hint.when", hint.contains()), hint.text(), author,
                                ConsoleDates.dateTime(messages, hint.updatedAt())).filter(part -> !part.isEmpty()).toList()), forms));
            }
        }
        blocks.add(Block.of("list", messages.get("hint.list"), items.isEmpty() ? messages.get("hint.none") : null).items(items));
        return Optional.of(new Page(messages.get("app.nav.hints"), messages.get("hint.intro"), settings.tabs(viewer, ScreenId.ERROR_HINTS), null, List.of(),
                List.of(), blocks));
    }

    public Done act(Viewer viewer, String action, Map<String, String> values) {
        if (!screens.open(viewer, ScreenId.ERROR_HINTS)) {
            return new Done("missing", null, null, null);
        }
        Actor actor = viewer.actor();
        try {
            switch (action) {
                case "add" -> hints.add(actor, project(actor, values.get("project")), ErrorHints.Scope.valueOf(values.getOrDefault("scope", "")),
                        values.get("code"), values.get("contains"), values.get("text"));
                case "update" -> hints.update(actor, Long.parseLong(values.getOrDefault("id", "")), values.get("code"), values.get("contains"), values.get("text"));
                case "delete" -> hints.delete(actor, Long.parseLong(values.getOrDefault("id", "")));
                default -> {
                    return new Done("missing", null, null, null);
                }
            }
        } catch (WorkspaceException e) {
            return switch (e.code()) {
                case "forbidden" -> new Done("forbidden", null, null, null);
                case "hint.unknown" -> new Done("missing", null, null, null);
                default -> Done.refused(messages.get("hint.error." + e.code().substring("hint.".length())));
            };
        } catch (IllegalArgumentException e) {
            return new Done("missing", null, null, null);
        }
        return Done.ok(messages.get("delete".equals(action) ? "hint.deleted" : "hint.saved"), PAGE);
    }

    /** The project a new hint is for; null: the whole client. A project the person does not see is not there. */
    private UUID project(Actor actor, String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        UUID id = UUID.fromString(value);
        var rules = access.projects();
        if (rules == null || rules.visibleProjects(actor).stream().noneMatch(p -> p.id().equals(id))) {
            throw new WorkspaceException("hint.unknown");
        }
        return id;
    }

    private List<Field> fields(String code, String contains, String text) {
        return List.of(Field.text("code", messages.get("hint.code"), code, null, ErrorHints.CODE_MAX, true),
                Field.text("contains", messages.get("hint.contains"), contains, messages.get("hint.contains.help"), ErrorHints.CONTAINS_MAX, false),
                Field.textarea("text", messages.get("hint.text"), text, messages.get("hint.text.help"), ErrorHints.TEXT_MAX, true));
    }

    private String scopeLabel(ErrorHints.Scope scope) {
        return messages.get(scope == ErrorHints.Scope.FLAT_FILE_REPORT ? "hint.scope.report" : "hint.scope.ads");
    }
}
