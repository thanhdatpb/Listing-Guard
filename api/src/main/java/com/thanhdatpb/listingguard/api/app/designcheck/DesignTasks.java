package com.thanhdatpb.listingguard.api.app.designcheck;

import com.thanhdatpb.listingguard.api.app.AppNavEnabled;
import com.thanhdatpb.listingguard.api.app.designcheck.DesignCheckView.Clear;
import com.thanhdatpb.listingguard.api.app.designcheck.DesignCheckView.Reason;
import com.thanhdatpb.listingguard.api.app.designcheck.DesignCheckView.Task;
import com.thanhdatpb.listingguard.api.app.look.PictureMark;
import com.thanhdatpb.listingguard.api.app.look.PictureObjectsView.SeenObject;
import com.thanhdatpb.listingguard.api.app.uspto.UsptoCheckView;
import com.thanhdatpb.listingguard.api.console.ConsoleDates;
import com.thanhdatpb.listingguard.api.console.ConsoleMessages;
import com.thanhdatpb.listingguard.api.trademark.CatalogDates;
import com.thanhdatpb.listingguard.api.workspace.assets.PictureBoxes;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditTypes;
import com.thanhdatpb.listingguard.api.workspace.audit.ListingAuditor;
import com.thanhdatpb.listingguard.api.workspace.designcheck.DesignChecks;
import com.thanhdatpb.listingguard.api.workspace.designcheck.DesignChecks.Check;
import com.thanhdatpb.listingguard.api.workspace.designcheck.DesignChecks.Finding;
import com.thanhdatpb.listingguard.api.workspace.takedown.TakenDownDesigns.State;
import com.thanhdatpb.listingguard.image.look.DesignObjects;
import com.thanhdatpb.listingguard.image.ocr.ImageText;
import com.thanhdatpb.listingguard.trademark.config.RuleIds;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.stereotype.Component;

/**
 * What is left to do about a design (ADR-123), said the same way in the list and on its page: what to fix first, then the questions to answer, then what to look
 * at. A mark is one thing to do, wherever it was found and however many sources name it. Nothing here decides a level: a level is that of the finding, of the
 * object and its answers, or of the comparison with the designs that were taken down.
 */
@Component
@ConditionalOnExpression(AppNavEnabled.EXPRESSION + " && ${listing-guard.workspace.design-check.enabled:false}")
class DesignTasks {

    /** Where a design stands in the list: something to fix; a person is asked, or has to look; the machine is still at work; nothing left. */
    enum Step {
        FIX, ANSWER, CHECKING, OK
    }

    /** The longest piece of a mark in the sentence of the list. */
    private static final int WORDS_MAX = 40;

    private final ConsoleMessages messages;
    private final CatalogDates dates;

    DesignTasks(ConsoleMessages messages, CatalogDates dates) {
        this.messages = messages;
        this.dates = dates;
    }

    /** One mark, with every finding that names it, the worst first. */
    record Mark(DesignChecks.Level level, List<Finding> findings) {

        Finding worst() {
            return findings.get(0);
        }

        boolean printed() {
            return findings.stream().anyMatch(f -> ListingAuditor.IMAGE_OCR_FIELD.equals(f.field()));
        }

        boolean typed() {
            return findings.stream().anyMatch(f -> !ListingAuditor.IMAGE_OCR_FIELD.equals(f.field()));
        }
    }

    /** Everything there is about one design: its marks, the objects seen in the picture and what it came to against the designs that were taken down. */
    record Todo(List<Mark> marks, List<SeenObject> objects, State alike) {

        List<Mark> marks(DesignChecks.Level level) {
            return marks.stream().filter(mark -> mark.level() == level).toList();
        }

        /** The objects with a question nobody answered yet. */
        List<SeenObject> questions() {
            return objects.stream().filter(object -> !object.answered()).toList();
        }

        List<SeenObject> answered(DesignChecks.Level level) {
            return objects.stream().filter(object -> object.answered() && object.level().equals(level.name())).toList();
        }

        boolean like(DesignChecks.Level level) {
            return alike == (level == DesignChecks.Level.FIX ? State.SAME : State.NEAR);
        }

        int count(DesignChecks.Level level) {
            return marks(level).size() + answered(level).size() + (like(level) ? 1 : 0);
        }

        /** How many questions wait for an answer: an object may have several. */
        int asked() {
            return questions().stream().mapToInt(object -> object.questions().size()).sum();
        }
    }

    /** @param alike what the picture came to against the designs that were taken down; null when there is nothing to say */
    Todo todo(Check check, List<SeenObject> objects, State alike) {
        Map<String, List<Finding>> by = new LinkedHashMap<>();
        for (Finding f : check.findings()) {
            // that a picture was not read in full is said beside the list, not in it
            if (!ListingAuditor.PICTURE_PACK.equals(f.pack())) {
                by.computeIfAbsent(f.mark() == null ? f.source() + " " + f.ruleId() + " " + f.field() : f.mark().strip().toLowerCase(Locale.ROOT),
                        key -> new ArrayList<>()).add(f);
            }
        }
        // the findings of a check are kept the worst first, so the first of each group is its worst and the groups are in that order too
        return new Todo(by.values().stream().map(findings -> new Mark(level(findings.get(0)), List.copyOf(findings))).toList(), objects, alike);
    }

    private static DesignChecks.Level level(Finding f) {
        int weight = AuditTypes.Level.of(f.level()).map(AuditTypes.Level::weight).orElse(2);
        return weight >= 3 ? DesignChecks.Level.FIX : weight == 2 ? DesignChecks.Level.WATCH : DesignChecks.Level.OK;
    }

    // ------------------------------------------------------------------ the list

    /** @param shown the level the person sees, which is never OK while a part of the check did not run in full */
    static Step step(DesignChecks.Level shown, boolean working) {
        return shown == DesignChecks.Level.FIX ? Step.FIX : working ? Step.CHECKING : shown == DesignChecks.Level.OK ? Step.OK : Step.ANSWER;
    }

    /** What did not run in full, or is still running, in the order it is said. */
    enum Missing {
        READING, READ, LOOKING, LOOKED, COMPARING, COMPARED, TRADEMARK
    }

    /** The one sentence of a row that says why it stands where it does. */
    String why(Step step, Todo todo, Missing missing) {
        if (step == Step.OK) {
            return messages.get("app.designcheck.why.ok");
        }
        if (step == Step.CHECKING || step == Step.ANSWER && todo.asked() == 0 && todo.count(DesignChecks.Level.WATCH) == 0) {
            return missing(missing);
        }
        List<SeenObject> questions = todo.questions();
        int things = step == Step.FIX ? todo.count(DesignChecks.Level.FIX) : questions.size() + todo.count(DesignChecks.Level.WATCH);
        String first = step == Step.ANSWER && !questions.isEmpty() ? questions.get(0).headline()
                : first(todo, step == Step.FIX ? DesignChecks.Level.FIX : DesignChecks.Level.WATCH);
        String said = things > 1 ? messages.get("app.designcheck.why.more", first, Integer.toString(things - 1)) : first;
        return step == Step.FIX && missing != null ? messages.get("app.designcheck.why.unfinished", said) : said;
    }

    private String first(Todo todo, DesignChecks.Level level) {
        List<Mark> marks = todo.marks(level);
        if (!marks.isEmpty()) {
            return messages.get("app.designcheck.why.mark", clip(words(marks.get(0).worst())), source(marks.get(0).worst()));
        }
        return todo.answered(level).stream().findFirst().map(SeenObject::headline)
                .orElseGet(() -> messages.get(level == DesignChecks.Level.FIX ? "app.designcheck.why.same" : "app.designcheck.why.near"));
    }

    /** What did not run in full, in words: what a person can do about it is on the page. */
    String missing(Missing missing) {
        return messages.get("app.designcheck.missing." + (missing == null ? Missing.TRADEMARK : missing).name().toLowerCase(Locale.ROOT));
    }

    /** The one next step of a row. */
    String next(Step step, Todo todo) {
        int look = todo.count(DesignChecks.Level.WATCH);
        return switch (step) {
            case FIX -> messages.get("app.designcheck.do.fix");
            case CHECKING -> messages.get("app.designcheck.do.open");
            case OK -> messages.get("app.designcheck.do.self");
            case ANSWER -> todo.asked() > 0 ? messages.get("app.designcheck.do.answer", Integer.toString(todo.asked()))
                    : look > 0 ? messages.get("app.designcheck.do.look", Integer.toString(look)) : messages.get("app.designcheck.do.self");
        };
    }

    // ------------------------------------------------------------------ the page

    /** "Sửa n chỗ, trả lời m câu hỏi, xem k chỗ": only what there is; without any, what the machine came to so far. */
    String heading(Todo todo, Step step) {
        List<String> parts = new ArrayList<>();
        part(parts, "app.designcheck.todo.fix", todo.count(DesignChecks.Level.FIX));
        part(parts, "app.designcheck.todo.answer", todo.asked());
        part(parts, "app.designcheck.todo.look", todo.count(DesignChecks.Level.WATCH));
        if (parts.isEmpty()) {
            return messages.get("app.designcheck.todo." + (step == Step.OK ? "none" : step == Step.CHECKING ? "checking" : "self"));
        }
        String said = String.join(", ", parts);
        return said.substring(0, 1).toUpperCase(Locale.ROOT) + said.substring(1);
    }

    private void part(List<String> parts, String key, int count) {
        if (count > 0) {
            parts.add(messages.get(key, Integer.toString(count)));
        }
    }

    /**
     * The things to do with their numbers, and the marks on the picture that have the same numbers. {@code unplaced} is true when a mark of the printed text has
     * none, because the picture was read before places were kept.
     */
    record Numbered(List<Task> tasks, List<PictureMark> marks, boolean unplaced) {
    }

    /**
     * @param places  where the objects stand, by code
     * @param alike   what the comparison with the designs that were taken down says, null when it says nothing
     * @param filings what is known at the USPTO, by serial number
     */
    Numbered numbered(Check check, Todo todo, Map<String, List<ImageText.Box>> places, String alike, Map<String, UsptoCheckView.Check> filings) {
        List<ImageText.Box> lines = PictureBoxes.of(check.ocrBoxes());
        List<Task> tasks = new ArrayList<>();
        List<PictureMark> marks = new ArrayList<>();
        for (DesignChecks.Level level : List.of(DesignChecks.Level.FIX, DesignChecks.Level.WATCH)) {
            if (level == DesignChecks.Level.WATCH) {
                todo.questions().forEach(object -> object(tasks, marks, object, true, places));
            }
            for (Mark mark : todo.marks(level)) {
                String words = words(mark.worst());
                int number = tasks.size() + 1;
                tasks.add(new Task(number, "WORDS", level.name(), label(level), words, false, where(mark), reasons(check, mark, filings), null));
                marks.addAll(PictureMark.of(number, level.name(), marked(number, words, level),
                        touched(check, mark, lines).stream().limit(ImageText.MAX_PLACES).toList()));
            }
            todo.answered(level).forEach(object -> object(tasks, marks, object, false, places));
            if (todo.like(level)) {
                tasks.add(new Task(tasks.size() + 1, "LIKE", level.name(), label(level), alike, false, null, List.of(new Reason(
                        messages.get(level == DesignChecks.Level.FIX ? "app.designcheck.like.same" : "app.designcheck.like.near"),
                        messages.get("workspace.audit.source.taken_down"), null, null, null, null)), null));
            }
        }
        return new Numbered(tasks, marks, check.readWithoutPlaces()
                && todo.marks().stream().anyMatch(mark -> mark.level() != DesignChecks.Level.OK && mark.printed()));
    }

    private void object(List<Task> tasks, List<PictureMark> marks, SeenObject object, boolean question, Map<String, List<ImageText.Box>> places) {
        DesignChecks.Level level = DesignChecks.Level.valueOf(object.level());
        int number = tasks.size() + 1;
        String source = object.link() != null ? messages.get("app.designcheck.source.logos")
                : messages.get("app.designcheck.source.objects", DesignObjects.VERSION.substring("design-objects-".length()));
        tasks.add(new Task(number, "OBJECT", level.name(), label(level), object.name(), question, null,
                List.of(new Reason(object.headline(), source, null, question ? null : object.fix(), object.link(), null)), object.code()));
        marks.addAll(PictureMark.of(number, level.name(), marked(number, object.name(), level), places.getOrDefault(object.code(), List.of())));
    }

    private String marked(int number, String what, DesignChecks.Level level) {
        return messages.get("app.picture.mark", Integer.toString(number), what, label(level));
    }

    /** Where a mark stands on the picture: the lines each finding of the printed text touches, and any other line with the same words. */
    private static List<ImageText.Box> touched(Check check, Mark mark, List<ImageText.Box> lines) {
        return mark.findings().stream().filter(f -> ListingAuditor.IMAGE_OCR_FIELD.equals(f.field()))
                .flatMap(f -> ImageText.touched(check.ocrText(), lines, f.start() == null || f.end() == null ? null : new ImageText.Part(f.start(), f.end()),
                        f.mark()).stream()).distinct().toList();
    }

    /** One line for each source that names the mark: what it says, how old its data is, and its page of the USPTO. */
    private List<Reason> reasons(Check check, Mark mark, Map<String, UsptoCheckView.Check> filings) {
        Map<String, Reason> reasons = new LinkedHashMap<>();
        for (Finding f : mark.findings()) {
            reasons.computeIfAbsent(source(f), source -> new Reason(f.message(), source, date(check, f), f.suggestion(), f.tsdrUrl(),
                    f.serial() == null ? null : filings.get(f.serial())));
        }
        return List.copyOf(reasons.values());
    }

    /** The day of the register data for a mark of the catalog; for anything else, which is not a dated file, the day it was checked. */
    private String date(Check check, Finding f) {
        return dates.of(f.catalogVersion()).map(day -> messages.get("app.finding.data_of", messages.date(day.atStartOfDay(messages.zone()).toInstant())))
                .orElseGet(() -> messages.get("app.finding.checked_on", ConsoleDates.date(messages, check.checkedAt())));
    }

    private String where(Mark mark) {
        return Stream.of(mark.printed() ? messages.get("app.designcheck.where.picture") : null, mark.typed() ? messages.get("app.designcheck.where.typed") : null)
                .filter(place -> place != null).collect(Collectors.joining(", "));
    }

    /**
     * What no problem was found in, for the line that folds it away.
     *
     * @param full whether every part of the check ran in full: until then nothing is said of the lines and of the typed text
     */
    Clear clear(Check check, Todo todo, boolean full) {
        List<Mark> noted = todo.marks(DesignChecks.Level.OK);
        List<SeenObject> fine = todo.answered(DesignChecks.Level.OK);
        List<String> parts = new ArrayList<>();
        if (full) {
            part(parts, "app.designcheck.clear.lines", clean(check, todo));
            if (check.typedText() != null && todo.marks().stream().noneMatch(mark -> mark.level() != DesignChecks.Level.OK && mark.typed())) {
                parts.add(messages.get("app.designcheck.clear.typed"));
            }
        }
        part(parts, "app.designcheck.clear.objects", fine.size());
        part(parts, "app.designcheck.clear.notes", noted.size());
        return new Clear(parts.isEmpty() ? messages.get("app.designcheck.clear.texts") : messages.get("app.designcheck.clear", String.join(", ", parts)),
                noted.stream().flatMap(mark -> reasons(check, mark, Map.of()).stream()).toList(), fine.stream().map(SeenObject::code).toList());
    }

    /**
     * How many lines of the picture hold nothing that is to do. All the lines a mark touches are taken off, also those that have no frame because it already has
     * twelve; none is counted when a mark of the picture has no place, since nobody can say which line is its.
     */
    private static int clean(Check check, Todo todo) {
        List<Mark> printed = todo.marks().stream().filter(mark -> mark.level() != DesignChecks.Level.OK && mark.printed()).toList();
        if (printed.isEmpty()) {
            return ImageText.lines(check.ocrText()).size();
        }
        List<ImageText.Box> lines = PictureBoxes.of(check.ocrBoxes());
        Set<ImageText.Box> marked = new HashSet<>();
        for (Mark mark : printed) {
            List<ImageText.Box> touched = touched(check, mark, lines);
            if (touched.isEmpty()) {
                return 0;
            }
            marked.addAll(touched);
        }
        return (int) lines.stream().filter(line -> !marked.contains(line)).count();
    }

    // ------------------------------------------------------------------ words

    /** The mark as its source writes it; a finding of a rule about no mark is called by its source. */
    private String words(Finding f) {
        return f.mark() != null ? f.mark() : source(f);
    }

    private String source(Finding f) {
        return messages.get("workspace.audit.source." + (RuleIds.FAMOUS_NAME.equals(f.ruleId()) ? f.ruleId() : f.source().toLowerCase(Locale.ROOT)));
    }

    String label(DesignChecks.Level level) {
        return messages.get("app.level." + level.name().toLowerCase(Locale.ROOT));
    }

    private static String clip(String words) {
        return words.codePointCount(0, words.length()) <= WORDS_MAX ? words : words.substring(0, words.offsetByCodePoints(0, WORDS_MAX)) + "…";
    }
}
