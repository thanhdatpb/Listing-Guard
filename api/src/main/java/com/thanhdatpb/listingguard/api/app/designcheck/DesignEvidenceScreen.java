package com.thanhdatpb.listingguard.api.app.designcheck;

import com.thanhdatpb.listingguard.api.app.AppNavEnabled;
import com.thanhdatpb.listingguard.api.app.Viewer;
import com.thanhdatpb.listingguard.api.app.designcheck.DesignEvidenceView.Asset;
import com.thanhdatpb.listingguard.api.app.designcheck.DesignEvidenceView.Comparison;
import com.thanhdatpb.listingguard.api.app.designcheck.DesignEvidenceView.Evidence;
import com.thanhdatpb.listingguard.api.app.designcheck.DesignEvidenceView.Gap;
import com.thanhdatpb.listingguard.api.app.designcheck.DesignEvidenceView.Hypotheses;
import com.thanhdatpb.listingguard.api.app.designcheck.DesignEvidenceView.ReadLine;
import com.thanhdatpb.listingguard.api.app.designcheck.DesignEvidenceView.Reading;
import com.thanhdatpb.listingguard.api.app.designcheck.DesignEvidenceView.Region;
import com.thanhdatpb.listingguard.api.app.designcheck.DesignEvidenceView.Signal;
import com.thanhdatpb.listingguard.api.app.designcheck.DesignEvidenceView.TrademarkFinding;
import com.thanhdatpb.listingguard.api.app.designcheck.DesignEvidenceView.Visual;
import com.thanhdatpb.listingguard.api.console.ConsoleDates;
import com.thanhdatpb.listingguard.api.console.ConsoleMessages;
import com.thanhdatpb.listingguard.api.console.ConsoleUser;
import com.thanhdatpb.listingguard.api.listingreview.ContextAdvisory;
import com.thanhdatpb.listingguard.api.listingreview.DesignExplanation;
import com.thanhdatpb.listingguard.api.trademark.TrademarkCheckService;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess.Actor;
import com.thanhdatpb.listingguard.api.workspace.assets.PictureBoxes;
import com.thanhdatpb.listingguard.api.workspace.designcheck.DesignChecks;
import com.thanhdatpb.listingguard.api.workspace.designcheck.DesignChecks.Check;
import com.thanhdatpb.listingguard.api.workspace.look.PictureLooks;
import com.thanhdatpb.listingguard.image.look.DesignObjects;
import com.thanhdatpb.listingguard.image.ocr.ImageText;
import com.thanhdatpb.listingguard.trademark.FindingSource;
import com.thanhdatpb.listingguard.trademark.ListingClasses;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.stereotype.Service;

/**
 * The evidence of a checked design (AI-MM01): what the design check, the reading and the look at the picture kept, put together for the person who may see the
 * check, under {@link DesignChecks#find} and nothing else. It reads only: it checks nothing again, changes no level and starts no model, except for the
 * explanation a person asks for, which is {@link DesignExplanation}'s. Off unless {@code listing-guard.workspace.design-check.evidence.enabled}.
 */
@Service
@ConditionalOnExpression(AppNavEnabled.EXPRESSION + " && ${listing-guard.workspace.design-check.enabled:false} "
        + "&& ${listing-guard.workspace.design-check.evidence.enabled:false}")
public class DesignEvidenceScreen {

    /** The gaps that say a part was not analysed; any other only informs. */
    private static final Set<String> NOT_ANALYSED = Set.of("TEXT_NOT_READ", "TEXT_READ_FAILED", "TEXT_READ_CUT", "TRADEMARK_CHECK_INCOMPLETE",
            "VISUAL_NOT_CHECKED", "LOGOS_NOT_COMPARED", "NO_TEXT_FOUND", "TEXT_UNSURE", "TEXT_DIFFERS", "SUPERSEDED", "CHECK_OUTDATED",
            "CHANGED_DURING_ANALYSIS");
    private static final Pattern NOT_A_WORD = Pattern.compile("[^\\p{L}\\p{N}]+");

    private final DesignChecks checks;
    private final DesignAnswers answers;
    private final ConsoleMessages messages;
    private final DesignExplanation explanation;
    private final TrademarkCheckService trademarks;
    private final ObjectProvider<PictureLooks> looks;
    private final WorkspaceAccess access;
    private final DesignStandings standings;

    DesignEvidenceScreen(DesignChecks checks, DesignAnswers answers, ConsoleMessages messages, DesignExplanation explanation, TrademarkCheckService trademarks,
                         ObjectProvider<PictureLooks> looks, WorkspaceAccess access, DesignStandings standings) {
        this.checks = checks;
        this.answers = answers;
        this.messages = messages;
        this.explanation = explanation;
        this.trademarks = trademarks;
        this.looks = looks;
        this.access = access;
        this.standings = standings;
    }

    /** The evidence of a check the person sees; empty for one they do not. No model is called. */
    public Optional<Evidence> evidence(Viewer viewer, UUID id) {
        Actor actor = answers.actor(viewer);
        return checks.find(actor, id).map(check -> assemble(actor, check, current(check), null, false));
    }

    /**
     * The same with an explanation of the findings, only for a check that is current. A model takes seconds: the check is found again afterwards, as the person
     * sees it then, and the explanation is dropped when it was checked again or replaced meanwhile.
     */
    public Optional<Evidence> explain(Viewer viewer, ConsoleUser user, UUID id) {
        Actor actor = answers.actor(viewer);
        return checks.find(actor, id).flatMap(before -> {
            if (!current(before)) {
                return Optional.of(assemble(actor, before, false, null, false));
            }
            ContextAdvisory advisory = explanation.explain(request(before), viewer.locale());
            return access.refreshActor(user).filter(fresh -> fresh.accountId().equals(actor.accountId())).flatMap(fresh ->
                    checks.find(fresh, id).filter(after -> after.sha256().equals(before.sha256())).map(after -> {
                        boolean current = current(after);
                        boolean changed = !current || !after.equals(before);
                        return assemble(fresh, after, current, changed ? null : advisory, changed);
                    }));
        });
    }

    private boolean current(Check check) {
        return check.version().newest() && check.compared() != null && check.compared().equals(checks.served(check));
    }

    private Evidence assemble(Actor actor, Check check, boolean current, ContextAdvisory advisory, boolean changed) {
        PictureLooks looking = looks.getIfAvailable();
        PictureLooks.Look look = looking == null ? null : looking.looks(actor.clientId(), List.of(check.id())).get(check.id());
        Visual visual = visual(actor, check, looking, look);
        boolean logos = "DONE".equals(visual.status()) && looking.logoSearch() == PictureLooks.LogoSearch.ON && look.compared();
        List<String> gaps = gaps(check, current, visual.status(), logos);
        if (changed) {
            gaps.add("CHANGED_DURING_ANALYSIS");
        }
        return new Evidence(DesignEvidenceView.SCHEMA, check.id().toString(), check.version().designId().toString(), check.version().number(),
                check.version().newest(), current, state(check, gaps, visual.status()),
                gaps.stream().map(code -> new Gap(code, messages.get("app.designevidence.gap." + code.toLowerCase(Locale.ROOT)))).toList(),
                new Asset(check.sha256(), check.mime(), check.width(), check.height(), check.bytes()), check.typedText(),
                new Reading("OCR_OBSERVATION", check.ocrStatus() == null ? "NOT_READ" : check.ocrStatus(), check.ocrEngine(),
                        lines(check.ocrText(), check.ocrBoxes()), textReview(actor, check)),
                check.compared() == null ? null : new Comparison(check.compared().catalogVersion(), check.compared().rulesetVersion(),
                        ConsoleDates.dateTime(messages, check.checkedAt())),
                findings(check), visual, advisory == null ? null : new Hypotheses("MODEL_HYPOTHESIS", advisory), messages.get("app.designevidence.caveat"));
    }

    private String textReview(Actor actor, Check check) {
        var kept = standings.kept(actor, List.of(check)).getOrDefault(check.id(), DesignStandings.Kept.NONE);
        if (kept.confirmed() == null) {
            return "UNCONFIRMED";
        }
        return check.typedText() == null && ImageText.plain(check.ocrText()).isEmpty() ? "CONFIRMED_NO_TEXT" : "CONFIRMED";
    }

    private static List<TrademarkFinding> findings(Check check) {
        List<TrademarkFinding> findings = new ArrayList<>();
        for (int i = 0; i < check.findings().size(); i++) {
            DesignChecks.Finding finding = check.findings().get(i);
            // a note of a rule about the picture itself is no trademark finding
            if (!"RULE".equals(finding.source())) {
                findings.add(new TrademarkFinding("TRADEMARK_FINDING", i, finding.pack(), finding.ruleId(), finding.level(), finding.source(), finding.field(),
                        finding.mark(), finding.serial()));
            }
        }
        return findings;
    }

    /** What is to be explained: the findings that need a look, worst first as kept, one for each mark. */
    private DesignExplanation.Request request(Check check) {
        Map<String, DesignExplanation.Finding> once = new LinkedHashMap<>();
        for (TrademarkFinding finding : findings(check)) {
            if (!"info".equals(finding.level())) {
                once.putIfAbsent(finding.mark() == null ? finding.ruleId() : finding.mark().toLowerCase(Locale.ROOT), new DesignExplanation.Finding(
                        finding.reference(), finding.pack(), finding.ruleId(), FindingSource.valueOf(finding.source()), finding.mark(), finding.serialNumber()));
            }
        }
        ListingClasses classes = trademarks.chosenClasses(check.products());
        return new DesignExplanation.Request(check.clientId(), check.id(), check.marketplace().name(), check.compared().catalogVersion(),
                check.compared().rulesetVersion(), check.complete(), check.products().size() == 1 ? check.products().get(0) : null,
                classes == null ? Set.of() : Set.copyOf(classes.classes()), List.copyOf(once.values()));
    }

    private Visual visual(Actor actor, Check check, PictureLooks looking, PictureLooks.Look look) {
        if (looking == null) {
            return nothingSeen("NOT_ENABLED");
        }
        if (look == null) {
            return nothingSeen(looking.configured() ? "NOT_LOOKED" : "NOT_ENABLED");
        }
        if (!look.sha256().equals(check.sha256())) {
            return nothingSeen("STALE");
        }
        if (!look.done()) {
            return nothingSeen("FAILED");
        }
        Map<String, PictureLooks.Answered> answered = looking.answers(actor.clientId(), List.of(check.id())).getOrDefault(check.id(), Map.of());
        Locale locale = LocaleContextHolder.getLocale();
        List<Signal> signals = Stream.concat(
                looking.detected(look).stream().map(DesignObjects.Detected::object).map(object -> new Signal("VISUAL_SIMILARITY", "OBJECT", object.code(),
                        object.name().of(locale), null, answered.containsKey(object.code()))),
                looking.logos(look).stream().map(logo -> new Signal("VISUAL_SIMILARITY", "LOGO", logo.code(), logo.label(), logo.serial(),
                        answered.containsKey(logo.code())))).toList();
        return new Visual("DONE", look.model(), looking.objects().version(), signals);
    }

    private static Visual nothingSeen(String status) {
        return new Visual(status, null, null, List.of());
    }

    /** The codes of what was not analysed and of what is not to be taken as it stands. */
    static List<String> gaps(Check check, boolean current, String visual, boolean logosCompared) {
        List<String> gaps = new ArrayList<>();
        if (!check.version().newest()) {
            gaps.add("SUPERSEDED");
        } else if (!current) {
            gaps.add("CHECK_OUTDATED");
        }
        String status = check.ocrStatus();
        if (status == null) {
            gaps.add("TEXT_NOT_READ");
        } else if (status.equals(ImageText.Status.FAILED.name())) {
            gaps.add("TEXT_READ_FAILED");
        } else if (status.equals(ImageText.Status.INCOMPLETE.name())) {
            gaps.add("TEXT_READ_CUT");
        } else if (status.equals(ImageText.Status.EMPTY.name())) {
            gaps.add("NO_TEXT_FOUND");
        }
        if (ImageText.lines(check.ocrText()).stream().anyMatch(ImageText.Line::unsure)) {
            gaps.add("TEXT_UNSURE");
        }
        if (differ(check.typedText(), ImageText.plain(check.ocrText()))) {
            gaps.add("TEXT_DIFFERS");
        }
        if (!Boolean.TRUE.equals(check.trademarkRan())) {
            gaps.add("TRADEMARK_CHECK_INCOMPLETE");
        }
        if (!"DONE".equals(visual)) {
            gaps.add("VISUAL_NOT_CHECKED");
        } else if (!logosCompared) {
            gaps.add("LOGOS_NOT_COMPARED");
        }
        return gaps;
    }

    /** How much was analysed. It says nothing about the risk. */
    static String state(Check check, List<String> gaps, String visual) {
        String status = check.ocrStatus();
        boolean noWords = check.typedText() == null && (status == null || status.equals(ImageText.Status.FAILED.name()));
        if (noWords && !"DONE".equals(visual)) {
            return "UNAVAILABLE";
        }
        return gaps.stream().anyMatch(NOT_ANALYSED::contains) ? "PARTIAL" : "COMPLETE";
    }

    /** Whether there is both a typed and a read text and they are not the same words, however they are spaced or ordered. */
    static boolean differ(String typed, String read) {
        if (typed == null || typed.isBlank() || read.isBlank()) {
            return false;
        }
        return !ImageText.join(typed).equals(ImageText.join(read)) && !words(typed).equals(words(read));
    }

    private static Set<String> words(String text) {
        Set<String> words = new HashSet<>(List.of(NOT_A_WORD.split(text.toLowerCase(Locale.ROOT))));
        words.remove("");
        return words;
    }

    /** The lines read, each once: the same words in another place or size are one line with its places, and sure when any of them was. */
    static List<ReadLine> lines(String kept, String keptBoxes) {
        List<ImageText.Line> read = ImageText.lines(kept);
        List<ImageText.Box> boxes = PictureBoxes.of(keptBoxes);
        boolean placed = boxes != null && boxes.size() == read.size();
        Map<String, ReadLine> once = new LinkedHashMap<>();
        for (int i = 0; i < read.size(); i++) {
            ImageText.Line line = read.get(i);
            List<Region> at = placed ? List.of(new Region(boxes.get(i).left(), boxes.get(i).top(), boxes.get(i).right(), boxes.get(i).bottom())) : List.of();
            String words = ImageText.join(line.text());
            once.merge(words.isEmpty() ? line.text() : words, new ReadLine(line.text(), line.unsure(), 1, at), (first, again) -> new ReadLine(
                    first.unsure() && !again.unsure() ? again.text() : first.text(), first.unsure() && again.unsure(), first.times() + again.times(),
                    Stream.concat(first.regions().stream(), again.regions().stream()).toList()));
        }
        return List.copyOf(once.values());
    }
}
