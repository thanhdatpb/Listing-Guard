package com.thanhdatpb.listingguard.api.app.listings;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.thanhdatpb.listingguard.api.app.AppNavEnabled;
import com.thanhdatpb.listingguard.api.app.Viewer;
import com.thanhdatpb.listingguard.api.app.listings.CopilotView.Action;
import com.thanhdatpb.listingguard.api.app.listings.CopilotView.Ai;
import com.thanhdatpb.listingguard.api.app.listings.CopilotView.Answer;
import com.thanhdatpb.listingguard.api.app.listings.CopilotView.Panel;
import com.thanhdatpb.listingguard.api.app.listings.CopilotView.Question;
import com.thanhdatpb.listingguard.api.app.listings.CopilotView.Reference;
import com.thanhdatpb.listingguard.api.app.listings.CopilotView.Rewrite;
import com.thanhdatpb.listingguard.api.app.listings.CopilotView.Section;
import com.thanhdatpb.listingguard.api.app.listings.CopilotView.State;
import com.thanhdatpb.listingguard.api.app.listings.CopilotView.Suggestion;
import com.thanhdatpb.listingguard.api.app.listings.CopilotView.TagChange;
import com.thanhdatpb.listingguard.api.check.CheckRequest;
import com.thanhdatpb.listingguard.api.console.ConsoleDates;
import com.thanhdatpb.listingguard.api.console.ConsoleMessages;
import com.thanhdatpb.listingguard.api.console.ConsoleUser;
import com.thanhdatpb.listingguard.api.console.workspace.WorkspaceAuditViews;
import com.thanhdatpb.listingguard.api.listingreview.ContextAdvisory;
import com.thanhdatpb.listingguard.api.listingreview.ListingExplanation;
import com.thanhdatpb.listingguard.api.policy.PolicyKnowledge.Topic;
import com.thanhdatpb.listingguard.api.policy.PolicyKnowledgeStore;
import com.thanhdatpb.listingguard.api.rewrite.ListingRewriter;
import com.thanhdatpb.listingguard.api.rewrite.RewriteCandidate;
import com.thanhdatpb.listingguard.api.rewrite.RewriteFacts;
import com.thanhdatpb.listingguard.api.rewrite.RewriteOutcome;
import com.thanhdatpb.listingguard.api.trademark.TrademarkCheckService;
import com.thanhdatpb.listingguard.api.workspace.ListingStatusService;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess.Actor;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.SellerAccount;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditContexts;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditModels.StoredAudit;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditModels.StoredFinding;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditStore;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditTypes.Level;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditTypes.Source;
import com.thanhdatpb.listingguard.api.workspace.profile.RuleCatalog;
import com.thanhdatpb.listingguard.trademark.FindingSource;
import com.thanhdatpb.listingguard.trademark.ListingClasses;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

/**
 * The Copilot of one row of the page of a listing (AI-CP01, ADR-149): fixed questions answered from the stored check of the row, reviewed knowledge and the
 * verified rewrite preview of ADR-037. It reads under the rules of the page, again on every request and again after a model took its seconds. It changes no
 * level, status or text of a listing; the only thing written is the counted run of a rewrite preview. Off unless {@value #FLAG}.
 */
@Service
@ConditionalOnExpression(AppNavEnabled.EXPRESSION + " && ${listing-guard.workspace.families.enabled:false} && ${listing-guard.workspace.listing-page.enabled:false}"
        + " && ${" + CopilotScreen.FLAG + ":false}")
public class CopilotScreen {

    public static final String FLAG = "listing-guard.workspace.copilot.enabled";

    private static final Comparator<StoredFinding> WORST_FIRST =
            Comparator.<StoredFinding>comparingInt(finding -> finding.level().weight()).reversed().thenComparingInt(StoredFinding::position);
    /** The most findings an answer lists one by one; the table of the row holds them all. */
    private static final int MAX_LINES = 20;

    private final ListingPageScreen pages;
    private final ListingStatusService statusService;
    private final ObjectProvider<AuditStore> audits;
    private final ObjectProvider<WorkspaceAuditViews> auditViews;
    private final ListingExplanation explanation;
    private final TrademarkCheckService trademarks;
    private final ObjectProvider<AuditContexts> auditContexts;
    private final ObjectProvider<ListingRewriter> rewriters;
    private final WorkspaceAccess access;
    private final ConsoleMessages messages;

    CopilotScreen(ListingPageScreen pages, ListingStatusService statusService, ObjectProvider<AuditStore> audits, ObjectProvider<WorkspaceAuditViews> auditViews,
                  ListingExplanation explanation, TrademarkCheckService trademarks, ObjectProvider<AuditContexts> auditContexts,
                  ObjectProvider<ListingRewriter> rewriters, WorkspaceAccess access, ConsoleMessages messages) {
        this.pages = pages;
        this.statusService = statusService;
        this.audits = audits;
        this.auditViews = auditViews;
        this.explanation = explanation;
        this.trademarks = trademarks;
        this.auditContexts = auditContexts;
        this.rewriters = rewriters;
        this.access = access;
        this.messages = messages;
    }

    /** One row of the page and its stored check; {@code current} when the check is of the text and the pictures the row has now. */
    private record Row(Actor actor, SellerAccount account, Listing listing, AuditStore.AuditAndFindings check, boolean current, Locale locale) {

        UUID client() {
            return actor.clientId();
        }

        String marketplace() {
            return account.marketplace().name();
        }

        /** The findings an answer may speak of: none of a check that is not of what the row holds now. Worst first. */
        List<StoredFinding> findings() {
            return current ? check.findings().stream().sorted(WORST_FIRST).toList() : List.of();
        }

        Row outdated() {
            return new Row(actor, account, listing, check, false, locale);
        }
    }

    /** The parts of an answer as they are put together; a sentence said of several findings is kept once. */
    private static final class Draft {
        final List<Section> sections = new ArrayList<>();
        final Map<String, Reference> evidence = new LinkedHashMap<>();
        final Set<String> missing = new LinkedHashSet<>();
        final Set<String> uncertain = new LinkedHashSet<>();
        final Set<String> next = new LinkedHashSet<>();
        final List<Rewrite> rewrites = new ArrayList<>();
    }

    /** The questions that can be asked of a row; empty for a row the person does not see. */
    public Optional<Panel> panel(Viewer viewer, UUID id, UUID rowId) {
        return row(viewer, id, rowId).map(row -> {
            List<Suggestion> questions = new ArrayList<>();
            for (Action action : List.of(Action.WHY_REVIEW, Action.TRADEMARK_SUMMARY, Action.NEXT_ACTIONS)) {
                questions.add(suggestion(action));
            }
            if (mayEdit(row.actor(), row.listing()) && rewriter(row.client()) != null) {
                questions.add(suggestion(Action.REWRITE_PREVIEW));
            }
            for (Topic topic : Topic.values()) {
                questions.add(new Suggestion(Action.POLICY_QUESTION, topic, topicLabel(topic)));
            }
            String checked = row.check() == null ? null : ConsoleDates.dateTime(messages, row.check().audit().auditedAt());
            return new Panel(risk(row), checked, List.copyOf(questions), messages.get("app.copilot.disclaimer"));
        });
    }

    /** One answer. Empty for a row the person does not see, also when they lost sight of it while a model answered; a preview without the right is a 403. */
    public Optional<Answer> ask(Viewer viewer, ConsoleUser user, UUID id, UUID rowId, Question question) {
        return row(viewer, id, rowId).flatMap(row -> switch (question.action()) {
            case WHY_REVIEW -> why(user, row);
            case TRADEMARK_SUMMARY -> Optional.of(trademarkSummary(row));
            case NEXT_ACTIONS -> Optional.of(nextActions(row));
            case POLICY_QUESTION -> Optional.of(policy(row, question.topic()));
            case REWRITE_PREVIEW -> rewrite(user, row);
        });
    }

    private Optional<Row> row(Viewer viewer, UUID id, UUID rowId) {
        AuditStore store = audits.getIfAvailable();
        if (store == null) {
            return Optional.empty();
        }
        return pages.findRow(viewer, id, rowId).map(found -> {
            UUID client = found.actor().clientId();
            AuditStore.AuditAndFindings check = store.auditAndFindings(client, rowId).orElse(null);
            boolean current = check != null && !check.audit().picturesChanged()
                    && check.audit().inputHash().equals(statusService.inputHash(client, found.listing()));
            return new Row(found.actor(), found.account(), found.listing(), check, current, viewer.locale());
        });
    }

    // ------------------------------------------------------------------ why the row carries its label

    private Optional<Answer> why(ConsoleUser user, Row row) {
        if (!row.current()) {
            return Optional.of(outdated(row, Action.WHY_REVIEW));
        }
        Draft draft = new Draft();
        List<StoredFinding> findings = row.findings();
        partialTrademark(row, draft);
        if (findings.isEmpty()) {
            return Optional.of(server(row, Action.WHY_REVIEW, State.NOTHING_FOUND, messages.get("app.copilot.note.nofindings"), draft));
        }
        List<String> lines = new ArrayList<>();
        lines.add(messages.get("app.copilot.why.counts", findings.stream().filter(f -> f.level().weight() == 3).count(),
                findings.stream().filter(f -> f.level().weight() == 2).count()));
        List<String> cited = new ArrayList<>();
        lines.addAll(listed(row, findings, draft, cited));
        draft.sections.add(new Section(messages.get("app.copilot.why.title"), lines, cited));
        List<ListingExplanation.Finding> marks = marks(findings);
        if (marks.isEmpty()) {
            return Optional.of(server(row, Action.WHY_REVIEW, State.ANSWERED, null, draft));
        }
        ContextAdvisory advisory = explanation.explain(request(row, marks), row.locale());
        // the model took its seconds: the person and the row are looked at again before anything is said
        return again(user, row).map(now -> same(row, now) ? explained(row, findings, advisory, draft) : changed(row, Action.WHY_REVIEW));
    }

    private Answer explained(Row row, List<StoredFinding> findings, ContextAdvisory advisory, Draft draft) {
        for (ContextAdvisory.Explanation item : advisory.explanations()) {
            int index = item.finding().findingIndex();
            ContextAdvisory.ActionPlan plan = item.actionPlan();
            List<String> said = new ArrayList<>(List.of(plan.identified(), plan.why(), item.contextExplanation(), item.productExplanation()));
            said.addAll(plan.evidence());
            draft.sections.add(new Section(subject(findings.get(index)), said, List.of(cite(row, findings.get(index), index, draft))));
            draft.missing.addAll(plan.evidenceNeeded());
            draft.uncertain.addAll(plan.uncertainty());
            draft.next.add(item.recommendation());
            draft.next.add(plan.review());
        }
        official(advisory.policyReading(), draft);
        limited(findings, draft);
        Ai ai = switch (advisory.status()) {
            case AVAILABLE -> Ai.ASSISTED;
            case NOT_NEEDED, NO_FINDINGS -> Ai.SERVER;
            default -> Ai.FALLBACK;
        };
        String note = switch (ai) {
            case ASSISTED -> messages.get("app.copilot.ai.assisted");
            case SERVER -> messages.get("app.copilot.ai.server");
            case FALLBACK -> messages.get("app.copilot.fallback." + advisory.status().name().toLowerCase(Locale.ROOT));
        };
        return answer(row, Action.WHY_REVIEW, State.ANSWERED, null, ai, note, draft);
    }

    // ------------------------------------------------------------------ the trademark findings, as stored

    private Answer trademarkSummary(Row row) {
        if (!row.current()) {
            return outdated(row, Action.TRADEMARK_SUMMARY);
        }
        Draft draft = new Draft();
        partialTrademark(row, draft);
        List<StoredFinding> findings = row.findings();
        String catalog = row.check().audit().catalogVersion();
        if (catalog != null) {
            draft.evidence.put("C1", new Reference("C1", messages.get("app.copilot.ref.catalog", catalog), null));
        }
        List<String> cited = new ArrayList<>();
        List<String> lines = new ArrayList<>();
        int marks = 0;
        for (int i = 0; i < findings.size(); i++) {
            StoredFinding finding = findings.get(i);
            if (trademark(finding) && ++marks <= MAX_LINES) {
                lines.add(messages.get("app.copilot.line.finding", level(finding), fieldLabel(finding), text(finding)));
                cited.add(cite(row, finding, i, draft));
            }
        }
        if (marks == 0) {
            return server(row, Action.TRADEMARK_SUMMARY, State.NOTHING_FOUND, messages.get("app.copilot.note.notrademark"), draft);
        }
        if (marks > MAX_LINES) {
            lines.add(messages.get("app.copilot.line.more", marks - MAX_LINES));
        }
        String classes = pages.classesLine(row.actor(), row.account(), row.listing());
        if (classes != null) {
            lines.add(classes);
        }
        draft.sections.add(new Section(messages.get("app.copilot.section.trademark", marks), lines, cited));
        return server(row, Action.TRADEMARK_SUMMARY, State.ANSWERED, null, draft);
    }

    // ------------------------------------------------------------------ what a person can do

    private Answer nextActions(Row row) {
        if (!row.current()) {
            return outdated(row, Action.NEXT_ACTIONS);
        }
        Draft draft = new Draft();
        partialTrademark(row, draft);
        List<StoredFinding> findings = row.findings();
        if (findings.stream().allMatch(finding -> finding.level() == Level.INFO)) {
            return server(row, Action.NEXT_ACTIONS, State.NOTHING_FOUND, messages.get("app.copilot.note.nofindings"), draft);
        }
        List<String> fixes = new ArrayList<>();
        List<String> cited = new ArrayList<>();
        for (int i = 0; i < findings.size() && fixes.size() < MAX_LINES; i++) {
            StoredFinding finding = findings.get(i);
            if (!trademark(finding) && finding.level() != Level.INFO) {
                fixes.add(messages.get("app.copilot.line.fix", fieldLabel(finding),
                        finding.suggestion() == null || finding.suggestion().isBlank() ? text(finding) : finding.suggestion()));
                cited.add(cite(row, finding, i, draft));
            }
        }
        if (!fixes.isEmpty()) {
            draft.sections.add(new Section(messages.get("app.copilot.section.rules"), fixes, cited));
        }
        List<ListingExplanation.Finding> marks = marks(findings);
        if (!marks.isEmpty()) {
            for (ContextAdvisory.Explanation item : explanation.describe(request(row, marks), row.locale()).explanations()) {
                int index = item.finding().findingIndex();
                ContextAdvisory.ActionPlan plan = item.actionPlan();
                draft.sections.add(new Section(subject(findings.get(index)), List.of(plan.review(), plan.sellerOption()),
                        List.of(cite(row, findings.get(index), index, draft))));
                draft.missing.addAll(plan.evidenceNeeded());
                draft.uncertain.addAll(plan.uncertainty());
                draft.next.add(item.recommendation());
            }
            limited(findings, draft);
            draft.next.add(messages.get("app.copilot.next.policy"));
        }
        draft.next.add(messages.get("app.copilot.next.recheck"));
        if (pages.reviewed(row.actor(), row.listing().accountId())) {
            draft.next.add(messages.get("app.copilot.next.review"));
        }
        return server(row, Action.NEXT_ACTIONS, State.ANSWERED, null, draft);
    }

    // ------------------------------------------------------------------ a question about policy

    private Answer policy(Row row, Topic topic) {
        Draft draft = new Draft();
        Optional<ContextAdvisory.KnowledgeAdvice> known = explanation.knowledge(row.client(), row.account().projectId(), row.marketplace(), topic,
                row.locale());
        List<ContextAdvisory.PolicySource> sources = explanation.policies(row.marketplace(), row.locale());
        boolean answered = !sources.isEmpty();
        if (known.isEmpty()) {
            draft.missing.add(messages.get("app.copilot.missing.knowledgeoff"));
        } else {
            ContextAdvisory.KnowledgeAdvice advice = known.get();
            boolean found = advice.status() == PolicyKnowledgeStore.Status.READY || advice.status() == PolicyKnowledgeStore.Status.CONFLICT;
            answered |= found;
            if (!found) {
                draft.missing.add(messages.get("app.copilot.missing.knowledge"));
            }
            List<String> cited = new ArrayList<>();
            for (ContextAdvisory.KnowledgeCitation citation : advice.citations()) {
                String ref = "K" + (cited.size() + 1);
                cited.add(ref);
                draft.evidence.put(ref, new Reference(ref, messages.get("app.copilot.ref.knowledge", citation.documentId(), citation.version()), null));
            }
            draft.sections.add(new Section(topicLabel(topic), List.of(advice.guidance()), cited));
            if (advice.status() == PolicyKnowledgeStore.Status.CONFLICT) {
                draft.next.add(messages.get("app.copilot.next.reviewer"));
            }
        }
        if (sources.isEmpty()) {
            draft.missing.add(messages.get("app.copilot.missing.policy"));
        }
        official(sources, draft);
        draft.uncertain.add(messages.get("app.copilot.uncertain.policy"));
        draft.next.add(messages.get("app.copilot.next.policy"));
        return server(row, Action.POLICY_QUESTION, answered ? State.ANSWERED : State.UNAVAILABLE,
                answered ? null : messages.get("app.copilot.note.policynone"), draft);
    }

    // ------------------------------------------------------------------ the rewrite preview of ADR-037

    private Optional<Answer> rewrite(ConsoleUser user, Row row) {
        if (!mayEdit(row.actor(), row.listing())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        ListingRewriter rewriter = rewriter(row.client());
        if (rewriter == null || !(row.listing().fields() instanceof ObjectNode fields)) {
            return Optional.of(server(row, Action.REWRITE_PREVIEW, State.UNAVAILABLE, messages.get("app.copilot.note.rewriteoff"), new Draft()));
        }
        ObjectNode listing = fields.deepCopy();
        if (!rewriter.fits(listing.toString())) {
            return Optional.of(server(row, Action.REWRITE_PREVIEW, State.UNAVAILABLE, messages.get("app.copilot.note.rewritelong"), new Draft()));
        }
        RewriteOutcome outcome = rewriter.suggest(row.client(), row.actor().accountId(), row.marketplace(), listing, null);
        return again(user, row).map(now -> {
            if (!mayEdit(now.actor(), now.listing())) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN);
            }
            return now.listing().version() == row.listing().version() ? proposed(row, listing, outcome) : changed(row, Action.REWRITE_PREVIEW);
        });
    }

    private Answer proposed(Row row, ObjectNode listing, RewriteOutcome outcome) {
        Draft draft = new Draft();
        return switch (outcome.status()) {
            case SUGGESTIONS -> {
                for (RewriteCandidate candidate : outcome.candidates()) {
                    ObjectNode after = listing.deepCopy();
                    if (candidate.title() != null) {
                        after.put("title", candidate.title());
                    }
                    candidate.tags().forEach(tag -> after.withArray("tags").add(tag.to()));
                    draft.rewrites.add(new Rewrite(candidate.title(), candidate.tags().stream().map(tag -> new TagChange(tag.from(), tag.to())).toList(),
                            RewriteFacts.newWords(listing, after)));
                }
                draft.uncertain.add(messages.get("app.copilot.uncertain.rewrite"));
                draft.next.add(messages.get("app.copilot.next.words"));
                draft.next.add(messages.get("app.copilot.next.save"));
                yield answer(row, Action.REWRITE_PREVIEW, State.ANSWERED, null, Ai.ASSISTED, messages.get("app.copilot.ai.rewrite"), draft);
            }
            case NONE_SAFE -> answer(row, Action.REWRITE_PREVIEW, State.NOTHING_FOUND, messages.get("app.copilot.note.rewritenone"), Ai.ASSISTED,
                    messages.get("app.copilot.ai.rewrite"), draft);
            case NOT_NEEDED -> server(row, Action.REWRITE_PREVIEW, State.NOTHING_FOUND, messages.get("app.copilot.note.rewritenotneeded"), draft);
            case RATE_LIMITED -> answer(row, Action.REWRITE_PREVIEW, State.UNAVAILABLE, messages.get("app.copilot.note.rewritelimit"), Ai.FALLBACK,
                    messages.get("app.copilot.ai.none"), draft);
            case UNAVAILABLE -> answer(row, Action.REWRITE_PREVIEW, State.UNAVAILABLE, messages.get("app.copilot.note.rewritedown"), Ai.FALLBACK,
                    messages.get("app.copilot.ai.none"), draft);
        };
    }

    private boolean mayEdit(Actor actor, Listing listing) {
        return access.canEdit(actor, listing.accountId(), listing.ownerAccountId());
    }

    /** The rewrite preview of this tenant, or null: off, no provider for listing text, or the tenant not listed for a model. */
    private ListingRewriter rewriter(UUID client) {
        ListingRewriter rewriter = rewriters.getIfAvailable();
        return rewriter != null && rewriter.available() && explanation.modelAllowed(client) ? rewriter : null;
    }

    // ------------------------------------------------------------------ looking again after a model

    /** The row as the person may see it now, with what they hold now. */
    private record Now(Actor actor, Listing listing) {
    }

    private Optional<Now> again(ConsoleUser user, Row row) {
        return access.refreshActor(user).filter(fresh -> fresh.accountId().equals(row.actor().accountId()))
                .flatMap(fresh -> access.listing(fresh, row.listing().id()).map(listing -> new Now(fresh, listing)));
    }

    /** Neither the text of the row nor its check changed. */
    private boolean same(Row row, Now now) {
        return now.listing().version() == row.listing().version() && audits.getObject().audit(row.client(), now.listing().id()).map(StoredAudit::auditedAt)
                .equals(Optional.of(row.check().audit().auditedAt()));
    }

    // ------------------------------------------------------------------ the parts of an answer

    /** One line for each finding, each with its reference; what is left over is counted. */
    private List<String> listed(Row row, List<StoredFinding> findings, Draft draft, List<String> cited) {
        List<String> lines = new ArrayList<>();
        for (int i = 0; i < findings.size() && i < MAX_LINES; i++) {
            StoredFinding finding = findings.get(i);
            lines.add(messages.get("app.copilot.line.finding", level(finding), fieldLabel(finding), text(finding)));
            cited.add(cite(row, finding, i, draft));
        }
        if (findings.size() > MAX_LINES) {
            lines.add(messages.get("app.copilot.line.more", findings.size() - MAX_LINES));
        }
        return lines;
    }

    /**
     * The reference of one finding of the answer. Its serial number and its address are those the check stored from the served catalog; nothing else names a
     * registration, and no owner is ever named.
     */
    private String cite(Row row, StoredFinding finding, int index, Draft draft) {
        WorkspaceAuditViews views = auditViews.getIfAvailable();
        String source = views == null ? "" : views.source(finding, row.marketplace());
        String label = finding.mark() == null ? messages.get("app.copilot.ref.finding", level(finding), fieldLabel(finding), source)
                : messages.get("app.copilot.ref.mark", level(finding), fieldLabel(finding), finding.mark(), source);
        if (finding.serial() != null) {
            label = messages.get("app.copilot.ref.serial", label, finding.serial());
        }
        String ref = "F" + (index + 1);
        draft.evidence.put(ref, new Reference(ref, label, https(finding.tsdrUrl())));
        return ref;
    }

    private void official(List<ContextAdvisory.PolicySource> sources, Draft draft) {
        for (int i = 0; i < sources.size(); i++) {
            String ref = "P" + (i + 1);
            draft.evidence.put(ref, new Reference(ref, messages.get("app.copilot.ref.policy", sources.get(i).version()), https(sources.get(i).url())));
        }
    }

    private static String https(String url) {
        return url != null && url.startsWith("https://") ? url : null;
    }

    /** What the stored check says of the marks to explain: the findings that need a look, worst first, one for each mark. */
    private static List<ListingExplanation.Finding> distinctMarks(List<StoredFinding> findings) {
        Map<String, ListingExplanation.Finding> once = new LinkedHashMap<>();
        for (int i = 0; i < findings.size(); i++) {
            StoredFinding finding = findings.get(i);
            if (trademark(finding) && finding.level() != Level.INFO) {
                once.putIfAbsent(finding.mark() == null ? finding.ruleId() : finding.mark().toLowerCase(Locale.ROOT), new ListingExplanation.Finding(i,
                        finding.pack(), finding.ruleId(), FindingSource.valueOf(finding.source().name()), finding.field(), finding.mark(), finding.serial()));
            }
        }
        return List.copyOf(once.values());
    }

    /** As many of them as an advisory explains. */
    private static List<ListingExplanation.Finding> marks(List<StoredFinding> findings) {
        return distinctMarks(findings).stream().limit(ListingExplanation.MAX_FINDINGS).toList();
    }

    private static boolean trademark(StoredFinding finding) {
        return RuleCatalog.TRADEMARK_PACK.equals(finding.pack()) && finding.source() != Source.RULE;
    }

    /** Says that only the worst marks are explained, when there are more. */
    private void limited(List<StoredFinding> findings, Draft draft) {
        if (distinctMarks(findings).size() > ListingExplanation.MAX_FINDINGS) {
            draft.uncertain.add(messages.get("app.copilot.line.limit", ListingExplanation.MAX_FINDINGS));
        }
    }

    private ListingExplanation.Request request(Row row, List<ListingExplanation.Finding> marks) {
        AuditContexts contexts = auditContexts.getIfAvailable();
        Set<Integer> classes = trademarks.listingClassesOf(new CheckRequest(row.marketplace(), row.listing().fields()),
                        contexts == null ? null : contexts.defaultNiceClassesOf(row.client(), row.account().projectId()))
                .map(ListingClasses::classes).<Set<Integer>>map(Set::copyOf).orElse(Set.of());
        StoredAudit audit = row.check().audit();
        return new ListingExplanation.Request(row.client(), row.listing().id(), row.marketplace(), audit.catalogVersion(), audit.trademarkRan(), classes, marks);
    }

    /** A check whose trademark part did not run says so in every answer about it. */
    private void partialTrademark(Row row, Draft draft) {
        if (!row.check().audit().trademarkRan()) {
            draft.uncertain.add(messages.get("app.copilot.partial"));
            draft.missing.add(messages.get("app.copilot.missing.trademark"));
            draft.next.add(messages.get("app.copilot.next.recheck"));
        }
    }

    private ListingPageView.Risk risk(Row row) {
        return pages.risk(row.current() ? row.check().audit().state().name().toLowerCase(Locale.ROOT) : "none");
    }

    private Suggestion suggestion(Action action) {
        return new Suggestion(action, null, messages.get("app.copilot.question." + action.name().toLowerCase(Locale.ROOT)));
    }

    private String topicLabel(Topic topic) {
        return messages.get("app.copilot.topic." + topic.name().toLowerCase(Locale.ROOT));
    }

    private String level(StoredFinding finding) {
        return messages.get("reaudit.level." + finding.level().code());
    }

    private String fieldLabel(StoredFinding finding) {
        String field = finding.field() == null ? "listing" : finding.field().replaceFirst("\\[.*", "");
        return messages.getOrDefault("workspace.audit.field." + field, field);
    }

    private String text(StoredFinding finding) {
        WorkspaceAuditViews views = auditViews.getIfAvailable();
        return Objects.requireNonNullElse(views == null ? finding.message() : views.text(finding), "");
    }

    private String subject(StoredFinding finding) {
        return finding.mark() == null ? fieldLabel(finding) : messages.get("app.copilot.section.mark", finding.mark(), fieldLabel(finding));
    }

    /** Why the stored check says nothing about the row as it is now. */
    private Answer outdated(Row row, Action action) {
        if (row.check() != null) {
            return changed(row, action);
        }
        Draft draft = new Draft();
        draft.next.add(messages.get("app.copilot.next.check"));
        draft.missing.add(messages.get("app.copilot.missing.check"));
        return server(row, action, State.NOT_CHECKED, messages.get("app.copilot.note.notchecked"), draft);
    }

    private Answer changed(Row row, Action action) {
        Draft draft = new Draft();
        draft.next.add(messages.get("app.copilot.next.check"));
        draft.missing.add(messages.get("app.copilot.missing.check"));
        return server(row.outdated(), action, State.CHANGED, messages.get("app.copilot.note.changed"), draft);
    }

    /** An answer no model had a part in. */
    private Answer server(Row row, Action action, State state, String note, Draft draft) {
        return answer(row, action, state, note, Ai.SERVER, messages.get("app.copilot.ai.server"), draft);
    }

    private Answer answer(Row row, Action action, State state, String note, Ai ai, String aiNote, Draft draft) {
        return new Answer(action, state, note, risk(row), ai, aiNote, List.copyOf(draft.sections), List.copyOf(draft.evidence.values()),
                List.copyOf(draft.missing), List.copyOf(draft.uncertain), List.copyOf(draft.next), List.copyOf(draft.rewrites),
                messages.get("app.copilot.disclaimer"));
    }
}
