package com.thanhdatpb.listingguard.api.console.workspace;

import com.thanhdatpb.listingguard.api.console.ConsoleMessages;
import com.thanhdatpb.listingguard.api.console.editor.EditorLimits;
import com.thanhdatpb.listingguard.api.console.workspace.ConsoleWorkspaceEditorController.FieldView;
import com.thanhdatpb.listingguard.api.console.workspace.ConsoleWorkspaceEditorController.GroupView;
import com.thanhdatpb.listingguard.api.workspace.ListingEditor;
import com.thanhdatpb.listingguard.api.workspace.ListingStatusService;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.SellerAccount;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Template;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ListingStatus;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.Marketplace;
import com.thanhdatpb.listingguard.api.workspace.requirements.TemplateRequirementService;
import com.thanhdatpb.listingguard.api.workspace.workbench.WorkbenchEnabled;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/**
 * What the Workbench (ADR-081) takes from the pages of the workspace that already print a listing's inputs and its findings: the groups of inputs with their counters and
 * what the template requires of each column (the very {@link EditorViews} the editor and the page of ADR-068 use, so the three cannot disagree on a limit), the place of the
 * input of a finding, and the words of the workspace. It exists because those parts are package-private; it decides nothing of its own.
 */
@Component
@WorkbenchEnabled
public class WorkbenchEditorParts {

    /** The inputs of a listing, and whether the ruleset knows the counters' limits. */
    public record Editor(List<GroupView> groups, boolean limitsKnown) {
    }

    private final EditorViews views;
    private final ListingEditor editor;
    private final ConsoleMessages messages;
    private final ObjectProvider<TemplateRequirementService> requirements;

    public WorkbenchEditorParts(EditorViews views, ListingEditor editor, ConsoleMessages messages, ObjectProvider<TemplateRequirementService> requirements) {
        this.views = views;
        this.editor = editor;
        this.messages = messages;
        this.requirements = requirements;
    }

    /** The inputs of the standard fields of a listing. {@code typed} are values the person typed that the inputs show instead of the stored ones. */
    public Editor editor(Template template, Listing listing, SellerAccount account, Map<String, String> typed, boolean canEdit) {
        ListingEditor.Layout layout = editor.layout(template, account, listing.data(), false);
        EditorLimits limits = views.limits(account, listing);
        TemplateHints hints = TemplateHints.of(requirements.getIfAvailable(), listing.clientId(), template, messages);
        return new Editor(views.groups(layout, typed, null, limits, new WorkspaceLabels(messages), account, canEdit, hints), limits != null);
    }

    public String status(ListingStatus status) {
        return new WorkspaceLabels(messages).status(status);
    }

    public String marketplace(Marketplace marketplace) {
        return new WorkspaceLabels(messages).marketplace(marketplace);
    }

    /** A refusal of the workspace: {@code WorkspaceException#code}. */
    public String error(String code) {
        return new WorkspaceLabels(messages).error(code);
    }

    /** Why a listing is held back from "ready to export". */
    public String block(ListingStatusService.Block block) {
        return new WorkspaceLabels(messages).block(block);
    }

    /** The input every field of a finding's path is typed in, by the path ({@code bullet_points[1]}), for the panel of findings. */
    public static Function<String, FindingsPanel.Binding> bindings(List<GroupView> groups, Template template) {
        Map<String, GroupView> byTarget = new LinkedHashMap<>();
        groups.forEach(g -> byTarget.putIfAbsent(g.target(), g));
        return path -> {
            if (path.startsWith("col:")) {
                try {
                    int index = Integer.parseInt(path.substring(4));
                    String key = template.columns().stream().filter(c -> c.index() == index).map(c -> c.key()).findFirst().orElse(null);
                    return groups.stream().flatMap(g -> g.fields().stream()).filter(f -> f.key().equals(key)).findFirst()
                            .map(f -> new FindingsPanel.Binding(f.id(), false)).orElse(null);
                } catch (NumberFormatException e) {
                    return null;
                }
            }
            int bracket = path.indexOf('[');
            String base = bracket < 0 ? path : path.substring(0, bracket);
            GroupView group = byTarget.get(base);
            if (group == null || group.fields().isEmpty()) {
                return null;
            }
            if (bracket < 0) {
                return new FindingsPanel.Binding(group.fields().get(0).id(), false);
            }
            int index;
            try {
                index = Integer.parseInt(path.substring(bracket + 1, path.length() - 1));
            } catch (NumberFormatException e) {
                return null;
            }
            // a list inside one input (Etsy's tags, comma-separated): a place in the list is not a place in the input
            if (group.fields().size() == 1) {
                return new FindingsPanel.Binding(group.fields().get(0).id(), true);
            }
            List<FieldView> filled = group.fields().stream().filter(f -> f.value() != null && !f.value().isBlank()).toList();
            return index < filled.size() ? new FindingsPanel.Binding(filled.get(index).id(), false) : null;
        };
    }

    /** The findings under each input: input id to the entries that point at it, for the line under the field. */
    public static Map<String, List<FindingsPanel.Entry>> fieldFindings(FindingsPanel panel) {
        Map<String, List<FindingsPanel.Entry>> map = new LinkedHashMap<>();
        if (panel != null) {
            panel.groups().stream().filter(FindingsPanel.Group::bound)
                    .forEach(g -> map.computeIfAbsent(g.inputId(), id -> new ArrayList<>()).addAll(g.entries()));
        }
        return map;
    }

    /** Every input of the groups, in order. */
    public static List<FieldView> fields(List<GroupView> groups) {
        return groups.stream().flatMap(g -> g.fields().stream()).toList();
    }

}
