package com.thanhdatpb.listingguard.api.console.workspace;

import com.thanhdatpb.listingguard.api.console.ConsoleMessages;
import com.thanhdatpb.listingguard.api.console.editor.EditorLimits;
import com.thanhdatpb.listingguard.api.console.workspace.ConsoleWorkspaceEditorController.FieldView;
import com.thanhdatpb.listingguard.api.console.workspace.ConsoleWorkspaceEditorController.GroupView;
import com.thanhdatpb.listingguard.api.ruleset.RulesetLimitsService;
import com.thanhdatpb.listingguard.api.ruleset.RulesetNotFoundException;
import com.thanhdatpb.listingguard.api.workspace.ListingComparison;
import com.thanhdatpb.listingguard.api.workspace.ListingEditor;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.SellerAccount;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.stereotype.Component;

/**
 * The inputs of the editor of a listing (ADR-062): the columns of the template grouped by the standard field they were given, each with the name of the column
 * as the file wrote it and the counter its field has in the ruleset of the marketplace. The editor page and the unified listing page of ADR-068 both print
 * what this makes, so the two cannot disagree on a limit or on a group.
 */
@Component
@ConditionalOnExpression("${listing-guard.console.enabled:false} && ${listing-guard.workspace.enabled:false}")
public class EditorViews {

    private final ConsoleMessages messages;
    private final RulesetLimitsService rulesetLimits;

    public EditorViews(ConsoleMessages messages, RulesetLimitsService rulesetLimits) {
        this.messages = messages;
        this.rulesetLimits = rulesetLimits;
    }

    public EditorLimits limits(SellerAccount account, Listing listing) {
        try {
            String productType = listing.fields().path("product_type").asText("");
            return EditorLimits.of(rulesetLimits.limits(account.marketplace().name(), productType).limits());
        } catch (RulesetNotFoundException e) {
            return null;
        }
    }

    public List<GroupView> groups(ListingEditor.Layout layout, Map<String, String> typed, ListingComparison.Comparison compared, EditorLimits limits,
                                   WorkspaceLabels labels, SellerAccount account, boolean canEdit) {
        return groups(layout, typed, compared, limits, labels, account, canEdit, null);
    }

    /** The same with what the template's requirements say about its columns (ADR-071), or null. */
    List<GroupView> groups(ListingEditor.Layout layout, Map<String, String> typed, ListingComparison.Comparison compared, EditorLimits limits,
                           WorkspaceLabels labels, SellerAccount account, boolean canEdit, TemplateHints hints) {
        List<GroupView> views = new ArrayList<>();
        int offset = 0;
        for (ListingEditor.Group group : layout.groups()) {
            String hint = hint(group.target(), limits);
            views.add(new GroupView(group.target(), labels.target(group.target()), hint,
                    fieldViews("g" + views.size(), group.fields(), typed, compared, new Counter(group.target(), limits), canEdit, offset, hints)));
            offset += group.fields().size();
        }
        return views;
    }

    record Counter(String target, EditorLimits limits) {
    }

    /** What the ruleset says about a field as a whole (how many bullets, how long a tag), or null. */
    String hint(String target, EditorLimits limits) {
        if (limits == null) {
            return null;
        }
        return switch (target) {
            case "bullet_points" -> limits.bulletCountMax() == null ? null : messages.get("editor.bullets.counter.count", limits.bulletCountMax());
            case "tags" -> limits.tagCountMax() == null && limits.tagLengthMax() == null ? null
                    : messages.get("workspace.edit.tags.hint", limits.tagCountMax() == null ? "-" : limits.tagCountMax(),
                    limits.tagLengthMax() == null ? "-" : limits.tagLengthMax());
            default -> null;
        };
    }

    public List<FieldView> fieldViews(String prefix, List<ListingEditor.Field> fields, Map<String, String> typed, ListingComparison.Comparison compared,
                                       Counter counter, boolean canEdit, int offset) {
        return fieldViews(prefix, fields, typed, compared, counter, canEdit, offset, null);
    }

    List<FieldView> fieldViews(String prefix, List<ListingEditor.Field> fields, Map<String, String> typed, ListingComparison.Comparison compared,
                               Counter counter, boolean canEdit, int offset, TemplateHints hints) {
        List<FieldView> views = new ArrayList<>();
        for (int i = 0; i < fields.size(); i++) {
            ListingEditor.Field f = fields.get(i);
            String value = typed.containsKey(f.key()) && !f.readOnly() ? typed.get(f.key()) : f.value();
            String mode = "";
            Integer limit = null;
            String text = null;
            if (counter != null) {
                switch (counter.target()) {
                    case "title" -> {
                        mode = "chars";
                        limit = counter.limits() == null ? null : counter.limits().titleMax();
                    }
                    case "bullet_points" -> {
                        mode = "chars";
                        limit = counter.limits() == null ? null : counter.limits().bulletLengthMax();
                    }
                    case "search_terms" -> {
                        mode = "bytes";
                        limit = counter.limits() == null ? null : counter.limits().searchTermsMaxBytes();
                    }
                    case "description" -> mode = "chars";
                    default -> mode = "";
                }
                if (!mode.isEmpty() && limit != null) {
                    text = messages.get("bytes".equals(mode) ? "editor.counter.limit.bytes" : "editor.counter.limit.chars", limit);
                }
            }
            boolean untouched = compared != null && compared.untouched().contains(f.key());
            String id = prefix + "-" + (offset + i);
            List<String> options = hints == null || f.multiline() || value.indexOf('\n') >= 0 ? null : hints.options(f.key());
            views.add(new FieldView(f.key(), "v." + f.key(), id, f.header().isBlank() ? f.key() : f.header(), value,
                    "\n" + value, f.readOnly() || !canEdit, f.multiline() || value.indexOf('\n') >= 0, untouched, mode, limit, text,
                    hints != null && hints.required(f.key()), hints == null ? null : hints.requiredTip(f.key()), options == null ? null : "dl-" + id, options));
        }
        return views;
    }
}
