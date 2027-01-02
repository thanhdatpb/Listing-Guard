package com.thanhdatpb.listingguard.api.app.listings;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.thanhdatpb.listingguard.api.app.AppNavEnabled;
import com.thanhdatpb.listingguard.api.app.Viewer;
import com.thanhdatpb.listingguard.api.app.listings.CopilotView.Action;
import com.thanhdatpb.listingguard.api.app.listings.CopilotView.Ai;
import com.thanhdatpb.listingguard.api.app.listings.CopilotView.Answer;
import com.thanhdatpb.listingguard.api.app.listings.CopilotView.Kind;
import com.thanhdatpb.listingguard.api.app.listings.CopilotView.Match;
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
import com.thanhdatpb.listingguard.api.policy.PolicyKnowledge.Disposition;
import com.thanhdatpb.listingguard.api.policy.PolicyKnowledge.Topic;
import com.thanhdatpb.listingguard.api.policy.PolicyKnowledgeStore;
import com.thanhdatpb.listingguard.api.rewrite.ListingEvaluator.Evaluation;
import com.thanhdatpb.listingguard.api.rewrite.ListingRewriter;
import com.thanhdatpb.listingguard.api.rewrite.RewriteCandidate;
import com.thanhdatpb.listingguard.api.rewrite.RewriteFacts;
import com.thanhdatpb.listingguard.api.rewrite.RewriteOutcome;
import com.thanhdatpb.listingguard.api.trademark.CatalogDates;
import com.thanhdatpb.listingguard.api.trademark.TrademarkCatalogRuntime;
import com.thanhdatpb.listingguard.api.trademark.TrademarkCheckService;
import com.thanhdatpb.listingguard.api.trademark.TrademarkUnavailableException;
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
import com.thanhdatpb.listingguard.api.workspace.audit.FindingFingerprints;
import com.thanhdatpb.listingguard.api.workspace.profile.RuleCatalog;
import com.thanhdatpb.listingguard.trademark.FindingSource;
import com.thanhdatpb.listingguard.trademark.ListingClasses;
import com.thanhdatpb.listingguard.trademark.config.RuleIds;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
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
    /** The reviewed knowledge of this many topics of the explained findings is read, worst first; each is two statements of the request. */
    private static final int MAX_TOPICS = 2;
    /** The most characters of the listing's words shown for one finding. */
    private static final int MAX_TERM = 80;
    private static final Pattern PLACE = Pattern.compile("\\[(\\d+)]");

    private final ListingPageScreen pages;
    private final ListingStatusService statusService;
    private final ObjectProvider<AuditStore> audits;
    private final ObjectProvider<WorkspaceAuditViews> auditViews;
    private final ListingExplanation explanation;
    private final TrademarkCheckService trademarks;
    private final TrademarkCatalogRuntime catalogs;
    private final CatalogDates catalogDates;
    private final ObjectProvider<AuditContexts> auditContexts;
    private final ObjectProvider<ListingRewriter> rewriters;
    private final WorkspaceAccess access;
    private final ConsoleMessages messages;
    private final Clock clock;
    private final int maxCatalogAgeDays;

    CopilotScreen(ListingPageScreen pages, ListingStatusService statusService, ObjectProvider<AuditStore> audits, ObjectProvider<WorkspaceAuditViews> auditViews,
                  ListingExplanation explanation, TrademarkCheckService trademarks, TrademarkCatalogRuntime catalogs, CatalogDates catalogDates,
                  ObjectProvider<AuditContexts> auditContexts, ObjectProvider<ListingRewriter> rewriters, WorkspaceAccess access, ConsoleMessages messages,
                  Clock clock, @Value("${listing-guard.llm.context.max-catalog-age-days:45}") int maxCatalogAgeDays) {
        this.pages = pages;
        this.statusService = statusService;
        this.audits = audits;
        this.auditViews = auditViews;
        this.explanation = explanation;
        this.trademarks = trademarks;
        this.catalogs = catalogs;
        this.catalogDates = catalogDates;
        this.auditContexts = auditContexts;
        this.rewriters = rewriters;
        this.access = access;
        this.messages = messages;
        this.clock = clock;
        this.maxCatalogAgeDays = maxCatalogAgeDays;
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
        if (findings.size() > MAX_LINES) {
            lines.add(messages.get("app.copilot.line.more", findings.size() - MAX_LINES));
        }
        draft.sections.add(new Section(messages.get("app.copilot.why.title"), listed(row, findings, draft), lines, List.of(), List.of()));
        List<ListingExplanation.Finding> marks = marks(findings);
        if (marks.isEmpty()) {
            return Optional.of(server(row, Action.WHY_REVIEW, State.ANSWERED, null, draft));
        }
        ListingExplanation.Explained explained = explanation.explain(request(row, marks), row.locale());
        // the model took its seconds: the person and the row are looked at again before anything is said
        return again(user, row).map(now -> same(row, now) ? explained(row, findings, explained, draft) : changed(row, Action.WHY_REVIEW));
    }

    private Answer explained(Row row, List<StoredFinding> findings, ListingExplanation.Explained explained, Draft draft) {
        ContextAdvisory advisory = explained.advisory();
        Ai ai = switch (advisory.status()) {
            case AVAILABLE -> Ai.ASSISTED;
            case NOT_NEEDED, NO_FINDINGS -> Ai.SERVER;
            default -> Ai.FALLBACK;
        };
        for (ContextAdvisory.Explanation item : advisory.explanations()) {
            int index = item.finding().findingIndex();
            ContextAdvisory.ActionPlan plan = item.actionPlan();
            List<String> said = new ArrayList<>(List.of(plan.identified(), plan.why(), item.productExplanation()));
            // what a model chose is set apart from what the server derived
            List<String> chosen = List.of();
            if (ai == Ai.ASSISTED) {
                chosen = List.of(item.contextExplanation(), item.recommendation());
            } else {
                said.add(2, item.contextExplanation());
                draft.next.add(item.recommendation());
            }
            said.addAll(plan.evidence());
            draft.sections.add(new Section(subject(findings.get(index)), List.of(), said, chosen, List.of(cite(row, findings.get(index), index, draft))));
            draft.missing.addAll(plan.evidenceNeeded());
            draft.uncertain.addAll(plan.uncertainty());
            draft.next.add(plan.review());
        }
        knowledge(row, explained.topics(), draft);
        official(advisory.policyReading(), draft);
        limited(findings, draft);
        String note = switch (ai) {
            case ASSISTED -> messages.get("app.copilot.ai.assisted");
            case SERVER -> messages.get("app.copilot.ai.server");
            case FALLBACK -> messages.get("app.copilot.fallback." + advisory.status().name().toLowerCase(Locale.ROOT));
        };
        return answer(row, Action.WHY_REVIEW, State.ANSWERED, null, ai, note, draft);
    }

    /** What the company's reviewed knowledge says about the topics of the explained findings, with the documents it stands on. */
    private void knowledge(Row row, List<Topic> topics, Draft draft) {
        List<String> lines = new ArrayList<>();
        List<String> cited = new ArrayList<>();
        for (Topic topic : topics.stream().limit(MAX_TOPICS).toList()) {
            Optional<ListingExplanation.Knowledge> known = explanation.knowledge(row.client(), row.account().projectId(), row.marketplace(), topic,
                    row.locale());
            if (known.isEmpty()) {
                return;   // reading is off, which a question about policy says
            }
            if (found(known.get())) {
                lines.add(messages.get("app.copilot.knowledge.about", topicLabel(topic), known.get().guidance()));
                cited.addAll(cited(known.get(), draft));
            } else {
                draft.missing.add(messages.get("app.copilot.missing.knowledgefor", topicLabel(topic)));
            }
        }
        if (!lines.isEmpty()) {
            draft.sections.add(new Section(messages.get("app.copilot.section.knowledge"), List.of(), lines, List.of(), cited));
            draft.uncertain.add(messages.get("app.copilot.uncertain.internal"));
        }
    }

    private static boolean found(ListingExplanation.Knowledge known) {
        PolicyKnowledgeStore.Status status = known.reading().status();
        return status == PolicyKnowledgeStore.Status.READY || status == PolicyKnowledgeStore.Status.CONFLICT;
    }

    /** A reference for each document a reading cites, by its key and version and never by its title or text; a conflict asks for a reviewer. */
    private List<String> cited(ListingExplanation.Knowledge known, Draft draft) {
        PolicyKnowledgeStore.Reading reading = known.reading();
        List<String> ids = new ArrayList<>();
        for (PolicyKnowledgeStore.Citation citation : reading.citations()) {
            String ref = "K" + (draft.evidence.values().stream().filter(item -> item.kind() == Kind.KNOWLEDGE).count() + 1);
            String label = messages.get("app.copilot.ref.knowledge", citation.documentKey(), citation.version(),
                    messages.get("app.copilot.domain." + citation.domain().name().toLowerCase(Locale.ROOT)));
            if (citation.disposition() != Disposition.CHECK) {
                label = messages.get("app.copilot.ref.joined", label,
                        messages.get("app.copilot.disposition." + citation.disposition().name().toLowerCase(Locale.ROOT)));
            }
            List<PolicyKnowledgeStore.Citation> copies = reading.sameText().getOrDefault(citation.chunkId(), List.of());
            if (!copies.isEmpty()) {
                label = messages.get("app.copilot.ref.also", label, copies.stream()
                        .map(copy -> messages.get("app.copilot.ref.version", copy.documentKey(), copy.version())).collect(Collectors.joining(", ")));
            }
            draft.evidence.put(ref, new Reference(ref, Kind.KNOWLEDGE, label, null));
            ids.add(ref);
        }
        if (reading.status() == PolicyKnowledgeStore.Status.CONFLICT) {
            draft.next.add(messages.get("app.copilot.next.reviewer"));
        }
        return ids;
    }

    // ------------------------------------------------------------------ the trademark findings, as stored

    private Answer trademarkSummary(Row row) {
        if (!row.current()) {
            return outdated(row, Action.TRADEMARK_SUMMARY);
        }
        Draft draft = new Draft();
        partialTrademark(row, draft);
        List<StoredFinding> findings = row.findings();
        List<String> compared = compared(row, draft);
        Map<String, List<Integer>> names = names(findings);
        if (names.isEmpty()) {
            return server(row, Action.TRADEMARK_SUMMARY, State.NOTHING_FOUND, messages.get("app.copilot.note.notrademark"), draft);
        }
        FindingFingerprints words = FindingFingerprints.of(row.listing());
        List<CopilotView.Finding> shown = names.values().stream().limit(MAX_LINES).map(places -> group(row, words, findings, places, draft)).toList();
        List<String> lines = new ArrayList<>();
        if (names.size() > MAX_LINES) {
            lines.add(messages.get("app.copilot.line.more", names.size() - MAX_LINES));
        }
        String classes = pages.classesLine(row.actor(), row.account(), row.listing());
        if (classes != null) {
            lines.add(classes);
        }
        draft.sections.add(new Section(messages.get("app.copilot.section.trademark", names.size()), shown, lines, List.of(), compared));
        draft.missing.add(messages.get("app.copilot.missing.registry"));
        return server(row, Action.TRADEMARK_SUMMARY, State.ANSWERED, null, draft);
    }

    /** The catalog the stored check was compared with: its date, whether it is old, and whether another one is served now. */
    private List<String> compared(Row row, Draft draft) {
        String version = row.check().audit().catalogVersion();
        if (version == null) {
            return List.of();
        }
        LocalDate date = catalogDates.of(version).orElse(null);
        String label = date == null ? messages.get("app.copilot.ref.catalog", version)
                : messages.get("app.copilot.ref.catalogdated", version, ConsoleDates.date(messages, date.atStartOfDay(messages.zone()).toInstant()));
        draft.evidence.put("C1", new Reference("C1", Kind.CATALOG, label, null));
        if (date != null && ChronoUnit.DAYS.between(date, LocalDate.now(clock.withZone(ZoneOffset.UTC))) > maxCatalogAgeDays) {
            draft.uncertain.add(messages.get("app.copilot.uncertain.oldcatalog", maxCatalogAgeDays));
        }
        String served = served(row);
        if (served != null && !served.equals(version)) {
            draft.uncertain.add(messages.get("app.copilot.uncertain.othercatalog", served));
            draft.next.add(messages.get("app.copilot.next.recheck"));
        }
        return List.of("C1");
    }

    private String served(Row row) {
        try {
            return catalogs.demoServing(row.client(), row.marketplace(), Map.of()).orElseGet(() -> catalogs.serving(row.marketplace())).catalogVersion();
        } catch (TrademarkUnavailableException e) {
            return null;
        }
    }

    /** The trademark findings by what they name, worst first: their places in the findings. */
    private static Map<String, List<Integer>> names(List<StoredFinding> findings) {
        Map<String, List<Integer>> names = new LinkedHashMap<>();
        for (int i = 0; i < findings.size(); i++) {
            if (trademark(findings.get(i))) {
                names.computeIfAbsent(name(findings.get(i)), key -> new ArrayList<>()).add(i);
            }
        }
        return names;
    }

    private static String name(StoredFinding finding) {
        return finding.mark() == null ? finding.ruleId() : finding.mark().toLowerCase(Locale.ROOT);
    }

    /** The findings of one name as one: every place, the words found there, and a reference for each registration. */
    private CopilotView.Finding group(Row row, FindingFingerprints words, List<StoredFinding> findings, List<Integer> places, Draft draft) {
        StoredFinding worst = findings.get(places.getFirst());
        Match match = places.stream().anyMatch(place -> match(findings.get(place)) == Match.EXACT) ? Match.EXACT : match(worst);
        List<String> ids = new ArrayList<>();
        Set<String> registrations = new HashSet<>();
        Map<String, String> terms = new LinkedHashMap<>();
        for (int place : places) {
            StoredFinding finding = findings.get(place);
            if (registrations.add(Objects.toString(finding.serial(), ""))) {
                ids.add(cite(row, finding, place, draft));
            }
            words.words(finding).map(CopilotScreen::cut).ifPresent(term -> terms.putIfAbsent(term.toLowerCase(Locale.ROOT), term));
        }
        String where = places.stream().map(place -> where(findings.get(place))).distinct().collect(Collectors.joining("; "));
        return view(worst, match, where, terms.isEmpty() ? null : String.join(", ", terms.values()), ids);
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
        List<ListingExplanation.Finding> marks = marks(findings);
        Map<Integer, ContextAdvisory.Explanation> explained = marks.isEmpty() ? Map.of()
                : explanation.describe(request(row, marks), row.locale()).explanations().stream()
                        .collect(Collectors.toMap(item -> item.finding().findingIndex(), item -> item));
        Map<String, List<Integer>> names = names(findings);
        List<String> change = new ArrayList<>();
        List<String> changed = new ArrayList<>();
        List<String> review = new ArrayList<>();
        List<String> reviewed = new ArrayList<>();
        // worst first, so the first line is the first thing to do
        for (int i = 0; i < findings.size() && change.size() < MAX_LINES; i++) {
            StoredFinding finding = findings.get(i);
            ContextAdvisory.Explanation item = explained.get(i);
            if (item != null) {
                ContextAdvisory.ActionPlan plan = item.actionPlan();
                String places = names.get(name(finding)).stream().map(place -> where(findings.get(place))).distinct().collect(Collectors.joining("; "));
                String subject = finding.mark() == null ? places : messages.get("app.copilot.section.mark", finding.mark(), places);
                String ref = cite(row, finding, i, draft);
                change.add(messages.get("app.copilot.line.finding", level(finding), subject, plan.sellerOption()));
                changed.add(ref);
                review.add(messages.get("app.copilot.line.fix", subject, plan.review()));
                reviewed.add(ref);
                draft.missing.addAll(plan.evidenceNeeded());
                draft.uncertain.addAll(plan.uncertainty());
                draft.next.add(item.recommendation());
            } else if (!trademark(finding) && finding.level() != Level.INFO) {
                change.add(messages.get("app.copilot.line.finding", level(finding), where(finding),
                        finding.suggestion() == null || finding.suggestion().isBlank() ? text(finding) : finding.suggestion()));
                changed.add(cite(row, finding, i, draft));
            }
        }
        if (!change.isEmpty()) {
            String title = mayEdit(row.actor(), row.listing()) ? "app.copilot.section.change" : "app.copilot.section.changeother";
            draft.sections.add(new Section(messages.get(title), List.of(), change, List.of(), changed));
        }
        if (!review.isEmpty()) {
            draft.sections.add(new Section(messages.get("app.copilot.section.review"), List.of(), review, List.of(), reviewed));
        }
        if (!marks.isEmpty()) {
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
        Optional<ListingExplanation.Knowledge> known = explanation.knowledge(row.client(), row.account().projectId(), row.marketplace(), topic, row.locale());
        List<ContextAdvisory.PolicySource> sources = explanation.policies(row.marketplace(), row.locale());
        boolean answered = !sources.isEmpty();
        if (known.isEmpty()) {
            draft.missing.add(messages.get("app.copilot.missing.knowledgeoff"));
        } else {
            boolean found = found(known.get());
            answered |= found;
            if (!found) {
                draft.missing.add(messages.get("app.copilot.missing.knowledge"));
            }
            List<String> cited = cited(known.get(), draft);
            draft.sections.add(new Section(topicLabel(topic), List.of(), List.of(known.get().guidance()), List.of(), cited));
            if (!cited.isEmpty()) {
                draft.uncertain.add(messages.get("app.copilot.uncertain.internal"));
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
                List<StoredFinding> findings = row.findings();
                for (int i = 0; i < outcome.candidates().size(); i++) {
                    draft.rewrites.add(rewritten(listing, outcome, i, findings));
                }
                draft.uncertain.add(messages.get("app.copilot.uncertain.rewrite"));
                if (!row.current()) {
                    // no stored finding is compared then, so no reason and nothing left open would not mean there is nothing
                    draft.uncertain.add(messages.get(row.check() == null ? "app.copilot.note.notchecked" : "app.copilot.note.changed"));
                }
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

    /** One accepted candidate: what of the stored findings it no longer holds, the words it adds and what stays open. */
    private Rewrite rewritten(ObjectNode listing, RewriteOutcome outcome, int number, List<StoredFinding> findings) {
        RewriteCandidate candidate = outcome.candidates().get(number);
        ObjectNode copy = listing.deepCopy();
        Set<String> places = new HashSet<>();
        if (candidate.title() != null) {
            copy.put("title", candidate.title());
            places.add("title");
        }
        candidate.tags().forEach(tag -> {
            copy.withArray("tags").add(tag.to());
            places.add("tags[" + tag.index() + "]");
        });
        RewriteOutcome.Checks checks = outcome.checked();
        // fixed only when the check of the preview saw it before the change and no longer sees it after
        List<StoredFinding> fixed = findings.stream().filter(finding -> finding.level() != Level.INFO && places.contains(finding.field())
                && reports(checks.before(), finding) && !reports(checks.after().get(number), finding)).toList();
        List<String> open = findings.stream().filter(finding -> finding.level() != Level.INFO && !fixed.contains(finding)).limit(MAX_LINES)
                .map(finding -> messages.get("app.copilot.line.finding", level(finding), where(finding), text(finding))).toList();
        return new Rewrite(candidate.title() == null ? null : outcome.originalTitle(), candidate.title(), reasons(fixed, "title"),
                candidate.tags().stream().map(tag -> new TagChange(tag.from(), tag.to(), reasons(fixed, "tags[" + tag.index() + "]"))).toList(),
                RewriteFacts.newWords(listing, copy), open);
    }

    private List<String> reasons(List<StoredFinding> fixed, String field) {
        return fixed.stream().filter(finding -> field.equals(finding.field()))
                .map(finding -> trademark(finding) && finding.mark() != null ? messages.get("app.copilot.reason.mark", finding.mark())
                        : messages.get("app.copilot.reason.rule", text(finding)))
                .distinct().toList();
    }

    /** Whether a check reports what a stored finding names, at its place. */
    private static boolean reports(Evaluation checked, StoredFinding finding) {
        if (trademark(finding)) {
            return checked.trademark().findings().stream().anyMatch(found -> Objects.equals(found.evidence().field(), finding.field())
                    && (finding.mark() == null ? finding.ruleId().equals(found.ruleId()) : finding.mark().equalsIgnoreCase(found.evidence().matchedMark())));
        }
        return checked.rules().findings().stream().anyMatch(found -> finding.ruleId().equals(found.ruleId()) && Objects.equals(found.field(), finding.field()));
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

    /** Each finding with the words the listing has there; what is left over is counted by the caller. */
    private List<CopilotView.Finding> listed(Row row, List<StoredFinding> findings, Draft draft) {
        FindingFingerprints words = FindingFingerprints.of(row.listing());
        List<CopilotView.Finding> shown = new ArrayList<>();
        for (int i = 0; i < findings.size() && i < MAX_LINES; i++) {
            StoredFinding finding = findings.get(i);
            shown.add(view(finding, match(finding), where(finding), words.words(finding).map(CopilotScreen::cut).orElse(null),
                    List.of(cite(row, finding, i, draft))));
        }
        return shown;
    }

    private CopilotView.Finding view(StoredFinding finding, Match match, String where, String term, List<String> references) {
        String severity = finding.level().weight() == 3 ? "severe" : finding.level().weight() == 2 ? "caution" : "note";
        return new CopilotView.Finding(severity, level(finding), where, term, finding.mark(), match,
                messages.get("app.copilot.match." + match.name().toLowerCase(Locale.ROOT)), text(finding), references);
    }

    private static Match match(StoredFinding finding) {
        if (!trademark(finding)) {
            return Match.RULE;
        }
        return switch (finding.ruleId()) {
            case RuleIds.CATALOG_EXACT, RuleIds.CATALOG_PHRASE -> Match.EXACT;
            case RuleIds.CATALOG_FUZZY -> Match.SIMILAR;
            case RuleIds.FAMOUS_NAME -> Match.NAME;
            case RuleIds.WATCHLIST_MATCH -> Match.WATCHLIST;
            default -> Match.CONTEXT;
        };
    }

    private static String cut(String words) {
        return words.codePointCount(0, words.length()) <= MAX_TERM ? words : words.substring(0, words.offsetByCodePoints(0, MAX_TERM)) + "…";
    }

    /** The field, and the place in a list as a person counts it: "Bullet point 3". */
    private String where(StoredFinding finding) {
        Matcher place = PLACE.matcher(Objects.toString(finding.field(), ""));
        return place.find() ? messages.get("app.copilot.where.item", fieldLabel(finding), Integer.parseInt(place.group(1)) + 1) : fieldLabel(finding);
    }

    /**
     * The reference of one finding of the answer. Its serial number and its address are those the check stored from the served catalog; nothing else names a
     * registration, and no owner is ever named.
     */
    private String cite(Row row, StoredFinding finding, int index, Draft draft) {
        WorkspaceAuditViews views = auditViews.getIfAvailable();
        String source = views == null ? "" : views.source(finding, row.marketplace());
        String label = finding.mark() == null ? messages.get("app.copilot.ref.finding", level(finding), where(finding), source)
                : messages.get("app.copilot.ref.mark", level(finding), where(finding), finding.mark(), source);
        if (finding.serial() != null) {
            label = messages.get("app.copilot.ref.serial", label, finding.serial());
        }
        String ref = "F" + (index + 1);
        draft.evidence.put(ref, new Reference(ref, Kind.FINDING, label, https(finding.tsdrUrl())));
        return ref;
    }

    private void official(List<ContextAdvisory.PolicySource> sources, Draft draft) {
        for (int i = 0; i < sources.size(); i++) {
            String ref = "P" + (i + 1);
            draft.evidence.put(ref, new Reference(ref, Kind.POLICY_PAGE, messages.get("app.copilot.ref.policy", sources.get(i).version()),
                    https(sources.get(i).url())));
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
                once.putIfAbsent(name(finding), new ListingExplanation.Finding(i, finding.pack(), finding.ruleId(),
                        FindingSource.valueOf(finding.source().name()), finding.field(), finding.mark(), finding.serial()));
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
        return finding.mark() == null ? where(finding) : messages.get("app.copilot.section.mark", finding.mark(), where(finding));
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
