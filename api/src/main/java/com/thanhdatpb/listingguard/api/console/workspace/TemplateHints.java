package com.thanhdatpb.listingguard.api.console.workspace;

import com.thanhdatpb.listingguard.api.console.ConsoleMessages;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Template;
import com.thanhdatpb.listingguard.api.workspace.requirements.RequirementModels.Row;
import com.thanhdatpb.listingguard.api.workspace.requirements.RequirementModels.Snapshot;
import com.thanhdatpb.listingguard.api.workspace.requirements.TemplateRequirementService;
import com.thanhdatpb.listingguard.workspace.sheets.TemplateRequirements.Level;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * What the requirements of a template say about its columns, for the inputs of a page (ADR-071 §7): which column carries the mark "required" and from where that comes,
 * and the list of valid values a column offers as a choice. It is made only while the requirements are on and the template has some; a page without one is what it was.
 * Nothing here is a verdict about a listing: the red cell comes from the audit's findings, which the page already binds to the cells.
 */
final class TemplateHints {

    /** A list longer than this is not offered as a choice (a browser shows a long datalist badly); the audit still checks the value against the whole list. */
    static final int MAX_OPTIONS = 300;

    private final Template template;
    private final Snapshot snapshot;
    private final ConsoleMessages messages;

    private TemplateHints(Template template, Snapshot snapshot, ConsoleMessages messages) {
        this.template = template;
        this.snapshot = snapshot;
        this.messages = messages;
    }

    /** The hints of a template, or null when the requirements are off or the template has nothing to say. */
    static TemplateHints of(TemplateRequirementService service, UUID clientId, Template template, ConsoleMessages messages) {
        if (service == null || !TemplateRequirementService.applies(template)) {
            return null;
        }
        Optional<Snapshot> snapshot = service.snapshot(clientId, template.id());
        return snapshot.filter(s -> !s.rows().isEmpty()).map(s -> new TemplateHints(template, s, messages)).orElse(null);
    }

    Template template() {
        return template;
    }

    private Row row(String key) {
        return snapshot.row(key);
    }

    /** Whether the column is required, for a listing of its own or a child. */
    boolean required(String key) {
        Row row = row(key);
        return row != null && row.level() == Level.REQUIRED;
    }

    /** The source of the requirement in a sentence: "Template X v3, sheet S, original word 'Required'", or the person's mark and its reason. */
    String requiredTip(String key) {
        Row row = row(key);
        if (row == null) {
            return null;
        }
        String name = template.sourceFileName() == null || template.sourceFileName().isBlank() ? "—" : template.sourceFileName();
        if (row.manual()) {
            return messages.get("workspace.tpl.source.manual", row.updatedBy() == null ? "—" : snapshot.people().getOrDefault(row.updatedBy(), "—"),
                    row.reason() == null ? "" : row.reason());
        }
        return messages.get("workspace.tpl.source.read", name, String.valueOf(template.version()), row.definitionSheet() == null ? "—" : row.definitionSheet(),
                row.rawText() == null ? "—" : row.rawText());
    }

    /** The values the column offers as a choice, or null when it has no list or the list is too long. */
    List<String> options(String key) {
        Row row = row(key);
        return row == null || row.validValues() == null || row.validValues().isEmpty() || row.validValues().size() > MAX_OPTIONS ? null : row.validValues();
    }

    boolean any() {
        return !snapshot.rows().isEmpty();
    }
}
