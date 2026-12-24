package com.thanhdatpb.listingguard.api.app.designcheck;

import com.thanhdatpb.listingguard.api.app.AppNavEnabled;
import com.thanhdatpb.listingguard.api.app.designcheck.DesignCheckView.Clear;
import com.thanhdatpb.listingguard.api.app.designcheck.DesignCheckView.Keep;
import com.thanhdatpb.listingguard.api.app.designcheck.DesignCheckView.Reason;
import com.thanhdatpb.listingguard.api.app.designcheck.DesignCheckView.Task;
import com.thanhdatpb.listingguard.api.app.look.PictureMark;
import com.thanhdatpb.listingguard.api.app.look.PictureObjectsView.SeenObject;
import com.thanhdatpb.listingguard.api.app.takedown.TakedownScreen;
import com.thanhdatpb.listingguard.api.app.takedown.TakedownScreen.Likeness;
import com.thanhdatpb.listingguard.api.app.uspto.UsptoCheckView;
import com.thanhdatpb.listingguard.api.console.ConsoleDates;
import com.thanhdatpb.listingguard.api.console.ConsoleMessages;
import com.thanhdatpb.listingguard.api.console.workspace.TrademarkSentences;
import com.thanhdatpb.listingguard.api.trademark.CatalogDates;
import com.thanhdatpb.listingguard.api.workspace.assets.PictureBoxes;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditHasher;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditTypes;
import com.thanhdatpb.listingguard.api.workspace.audit.FindingFingerprints;
import com.thanhdatpb.listingguard.api.workspace.audit.InformationFindings;
import com.thanhdatpb.listingguard.api.workspace.audit.ListingAuditor;
import com.thanhdatpb.listingguard.api.workspace.designcheck.DesignChecks;
import com.thanhdatpb.listingguard.api.workspace.designcheck.DesignChecks.Check;
import com.thanhdatpb.listingguard.api.workspace.designcheck.DesignChecks.Finding;
import com.thanhdatpb.listingguard.api.workspace.designcheck.DesignSteps;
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
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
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

    /**
     * Where a design stands in the list: something to fix, or a seller gave it back; a person is asked, or has to look; the machine is still at work; nothing left; with
     * a seller (ADR-124). For the seller themselves: just given to them, or used in a listing.
     */
    enum Step {
        FIX, ANSWER, CHECKING, OK, GIVEN, RECEIVED, USED
    }

    /** The longest piece of a mark in the sentence of the list. */
    private static final int WORDS_MAX = 40;

    private final ConsoleMessages messages;
    private final CatalogDates dates;
    private final TrademarkSentences sentences;

    DesignTasks(ConsoleMessages messages, CatalogDates dates, TrademarkSentences sentences) {
        this.messages = messages;
        this.dates = dates;
        this.sentences = sentences;
    }

    /**
     * One mark, with every finding that names it, the worst first; {@code key} is what the findings of one mark have in common, and {@code said} the words they stand
     * on, each once, empty when a check of before did not keep where that is.
     */
    record Mark(String key, DesignChecks.Level level, List<Finding> findings, List<String> said) {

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

    /**
     * Everything there is about one design: its marks, the objects seen in the picture and what it came to against the designs that were taken down, null when there is
     * nothing to say.
     */
    record Todo(List<Mark> marks, List<SeenObject> objects, Likeness alike) {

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
            return alike != null && alike.state() == (level == DesignChecks.Level.FIX ? State.SAME : State.NEAR);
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
    Todo todo(Check check, List<SeenObject> objects, Likeness alike) {
        Map<String, List<Finding>> by = new LinkedHashMap<>();
        for (Finding f : check.findings()) {
            // that a picture was not read in full is said beside the list, not in it
            if (!ListingAuditor.PICTURE_PACK.equals(f.pack())) {
                by.computeIfAbsent(f.mark() == null ? f.source() + " " + f.ruleId() + " " + f.field() : f.mark().strip().toLowerCase(Locale.ROOT),
                        key -> new ArrayList<>()).add(f);
            }
        }
        // the findings of a check are kept the worst first, so the first of each group is its worst and the groups are in that order too
        return new Todo(by.entrySet().stream().map(mark -> new Mark(mark.getKey(), level(mark.getValue().get(0)), List.copyOf(mark.getValue()),
                mark.getValue().stream().map(f -> said(check, f)).filter(words -> !words.isEmpty()).distinct().sorted().toList())).toList(), objects, alike);
    }

    /** The words a finding stands on, in the text that was read or in the one that was typed; empty when that is not known. */
    private static String said(Check check, Finding f) {
        String text = ListingAuditor.IMAGE_OCR_FIELD.equals(f.field()) ? check.ocrText() : check.typedText();
        return text == null || f.start() == null || f.end() == null || f.start() < 0 || f.end() > text.length() || f.start() >= f.end() ? ""
                : FindingFingerprints.normalized(text.substring(f.start(), f.end()));
    }

    private static DesignChecks.Level level(Finding f) {
        int weight = AuditTypes.Level.of(f.level()).map(AuditTypes.Level::weight).orElse(2);
        return weight >= 3 ? DesignChecks.Level.FIX : weight == 2 ? DesignChecks.Level.WATCH : DesignChecks.Level.OK;
    }

    // ------------------------------------------------------------------ the list

    /** What did not run in full, in the order it is said: a part the machine is still at before one it cannot do. */
    enum Missing {
        READING, LOOKING, COMPARING, READ, CONFIRM, LOOKED, COMPARED, TRADEMARK;

        boolean working() {
            return this == READING || this == LOOKING || this == COMPARING;
        }
    }

    /**
     * What is known of a design at this moment (ADR-124): the level a person sees, which is never OK while a part of the check did not run in full, what is to do and
     * which parts are missing. {@code confirmed} is true when a person vouched for the text of a picture the machine did not read in full, or read where a person
     * confirms what it read (ADR-133): the reading is then not missing any more, and the level stays what it was.
     */
    record Standing(Check check, DesignChecks.Level level, Todo todo, List<Missing> missing, boolean confirmed, boolean awaited) {

        boolean working() {
            return missing.stream().anyMatch(Missing::working);
        }

        /** Whether the machine did every part of the check in full: a person who vouched for what it did not read does not make it so. */
        boolean full() {
            return missing.isEmpty() && (!confirmed || check.readFull());
        }

        Missing first() {
            return missing.isEmpty() ? null : missing.get(0);
        }
    }

    /**
     * @param reading   whether pictures are read at all
     * @param late      whether the picture has waited so long that nothing seems to read or to look at it (ADR-128): what did not run is then missing, and no
     *                  design stays at "Đang kiểm" because a server that should do it is gone
     * @param vouched   whether a person confirmed the text on the picture
     * @param person    whether a person confirms even text the machine read in full, where only the text is read (ADR-133)
     * @param picture   the level of what is drawn in the picture (ADR-112), null when objects are not looked for; the design has the worse of the levels
     * @param looked    whether the picture was looked at in full, and {@code looking} whether the machine still will
     * @param alike     what it came to against the designs that were taken down (ADR-119), null when there is nothing to say
     */
    Standing standing(Check check, boolean reading, boolean late, boolean vouched, boolean person, DesignObjects.Level picture, boolean looked, boolean looking,
                      List<SeenObject> objects, Likeness alike) {
        State state = alike == null ? null : alike.state();
        DesignObjects.Level likeness = state == null ? null : DesignObjects.Level.valueOf(TakedownScreen.level(state).name());
        DesignChecks.Level level = DesignChecks.Level.valueOf(DesignObjects.Level.valueOf(check.level().name()).worse(picture).worse(likeness).name());
        boolean confirmed = vouched && (!check.readFull() || person);
        boolean unread = check.ocrStatus() == null && reading;
        boolean waits = unread && !late;
        boolean looks = looking && !late;
        List<Missing> missing = new ArrayList<>();
        add(missing, waits && !confirmed, Missing.READING);
        add(missing, looks, Missing.LOOKING);
        add(missing, state == State.WAITING, Missing.COMPARING);
        add(missing, !check.readFull() && !waits && !confirmed, Missing.READ);
        add(missing, check.readFull() && person && !confirmed, Missing.CONFIRM);
        add(missing, !looked && !looks, Missing.LOOKED);
        add(missing, state == State.FAILED, Missing.COMPARED);
        // of a check made before it was kept whether the trademark part ran, only the reading is known to be missing
        add(missing, check.readFull() ? !check.complete() : Boolean.FALSE.equals(check.trademarkRan()), Missing.TRADEMARK);
        // what only a machine read is not "Ổn" until a person has vouched for it (ADR-133)
        if (level == DesignChecks.Level.OK && missing.contains(Missing.CONFIRM)) {
            level = DesignChecks.Level.WATCH;
        }
        return new Standing(check, level, todo(check, objects, alike), List.copyOf(missing), confirmed, unread && !confirmed || looking || state == State.WAITING);
    }

    private static void add(List<Missing> missing, boolean is, Missing part) {
        if (is) {
            missing.add(part);
        }
    }

    static Step step(Standing standing) {
        return standing.level() == DesignChecks.Level.FIX ? Step.FIX : standing.working() ? Step.CHECKING
                : standing.level() == DesignChecks.Level.OK ? Step.OK : Step.ANSWER;
    }

    /** Where a design stands for the people who work on it: one a seller gave back is to fix again, and one a seller has is out of their hands unless it needs fixing. */
    static Step row(Standing standing) {
        DesignChecks.Handed handed = standing.check().handed();
        Step step = handed == DesignChecks.Handed.RETURNED ? Step.FIX : step(standing);
        return handed == DesignChecks.Handed.USED || handed == DesignChecks.Handed.GIVEN && step != Step.FIX ? Step.GIVEN : step;
    }

    /**
     * The one sentence of a row that says why it stands where it does.
     *
     * @param explained the subjects that have a reason already
     */
    String why(Step step, Standing standing, Set<String> explained) {
        Todo todo = standing.todo();
        if (step == Step.OK) {
            return messages.get("app.designcheck.why.ok");
        }
        if (step == Step.CHECKING) {
            return missing(standing.first());
        }
        if (step == Step.ANSWER && todo.asked() == 0) {
            boolean explainedAll = unexplained(standing, explained) == 0;
            if (explainedAll && !standing.missing().contains(Missing.READ) && !standing.missing().contains(Missing.CONFIRM)) {
                return messages.get(!standing.confirmed() || !asks(standing).isEmpty() ? "app.designcheck.why.reasons"
                        : standing.check().readFull() ? "app.designcheck.why.confirmed.read" : "app.designcheck.why.confirmed");
            }
            if (explainedAll || todo.count(DesignChecks.Level.WATCH) == 0) {
                return missing(standing.first());
            }
        }
        List<SeenObject> questions = todo.questions();
        int things = step == Step.FIX ? todo.count(DesignChecks.Level.FIX) : questions.size() + todo.count(DesignChecks.Level.WATCH);
        String first = step == Step.ANSWER && !questions.isEmpty() ? questions.get(0).headline()
                : first(todo, step == Step.FIX ? DesignChecks.Level.FIX : DesignChecks.Level.WATCH);
        String said = things > 1 ? messages.get("app.designcheck.why.more", first, Integer.toString(things - 1)) : first;
        return step == Step.FIX && !standing.missing().isEmpty() ? messages.get("app.designcheck.why.unfinished", said) : said;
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

    /**
     * The one next step of a row, for a design that is not with a seller and was not given back by one.
     *
     * @param explained  the subjects that have a reason already
     * @param mayConfirm whether a person may vouch for the text on the picture now
     */
    String next(Step step, Standing standing, Set<String> explained, boolean mayConfirm) {
        return switch (step) {
            case FIX -> messages.get("app.designcheck.do.fix");
            case GIVEN, RECEIVED, USED -> messages.get("app.designcheck.do.open");
            case CHECKING -> messages.get(mayConfirm && standing.first() == Missing.READING ? "app.designcheck.do.confirm" : "app.designcheck.do.open");
            case OK -> messages.get("app.designcheck.do.self");
            case ANSWER -> {
                int asked = standing.todo().asked();
                int look = unexplained(standing, explained) - (int) parts(standing).stream().filter(part -> !has(explained, part.subject())).count();
                yield asked > 0 ? messages.get("app.designcheck.do.answer", Integer.toString(asked))
                        : look > 0 ? messages.get("app.designcheck.do.look", Integer.toString(look))
                        : messages.get(mayConfirm && (standing.missing().contains(Missing.READ) || standing.missing().contains(Missing.CONFIRM))
                                ? "app.designcheck.do.confirm" : "app.designcheck.do.self");
            }
        };
    }

    // ------------------------------------------------------------------ before it is given to a seller (ADR-124)

    /** Something to look at that may stay on a design only with a reason: a mark, an object, a likeness, or a part of the check that did not run. */
    record Ask(String subject, String label) {
    }

    /** What wants a reason before the design is given: every "Nên xem" that is no question, and every part that did not run but the reading, which a person confirms. */
    List<Ask> asks(Standing standing) {
        List<Ask> asks = new ArrayList<>();
        standing.todo().marks(DesignChecks.Level.WATCH).forEach(mark -> asks.add(new Ask(subject(mark), words(mark.worst()))));
        standing.todo().answered(DesignChecks.Level.WATCH).forEach(object -> asks.add(new Ask(subject(object), object.name())));
        if (standing.todo().like(DesignChecks.Level.WATCH)) {
            asks.add(new Ask(subject(standing.todo().alike()), messages.get("app.designcheck.why.near")));
        }
        asks.addAll(parts(standing));
        return asks;
    }

    /** The parts of the check that did not run and wait for a reason, which are no numbered thing to do. */
    List<Ask> parts(Standing standing) {
        return standing.missing().stream().filter(part -> !part.working() && part != Missing.READ && part != Missing.CONFIRM)
                .map(part -> new Ask("part:" + part.name().toLowerCase(Locale.ROOT), missing(part))).toList();
    }

    /** What tells the words of a mark apart at the end of its subject (ADR-127): a number made from them, never the words. */
    private static final Pattern SAID = Pattern.compile("^(words:.+) ~[0-9a-f]{16}$", Pattern.DOTALL);

    /**
     * The subject of a mark: the mark and the words on the design, so that a reason is asked for again when either is another one, and not when only the version of the
     * check is. Reasons written before the words were a part of it have {@link #plain} subjects, and so has a mark whose words are not known.
     */
    static String subject(Mark mark) {
        String plain = plain(mark);
        String subject = mark.said().isEmpty() ? plain : plain + " ~" + AuditHasher.analysis(mark.said()).substring(0, 16);
        return subject.length() <= DesignSteps.SUBJECT_MAX ? subject : plain;
    }

    /** A subject without what tells its words apart: that of the same mark, whatever the words. */
    static String plain(String subject) {
        Matcher said = SAID.matcher(subject);
        return said.matches() ? said.group(1) : subject;
    }

    /** Whether there is a reason for this subject; one written before the words were a part of it counts for the mark, as it did. */
    private static boolean has(Set<String> explained, String subject) {
        return explained.contains(subject) || explained.contains(plain(subject));
    }

    private static String plain(Mark mark) {
        String subject = "words:" + mark.key();
        if (subject.length() <= DesignSteps.SUBJECT_MAX) {
            return subject;
        }
        // a longer one is told apart by a number made from all of it
        int cut = DesignSteps.SUBJECT_MAX - 12;
        return subject.substring(0, Character.isHighSurrogate(subject.charAt(cut - 1)) ? cut - 1 : cut) + "#" + Integer.toHexString(subject.hashCode());
    }

    static String subject(SeenObject object) {
        return "object:" + object.code();
    }

    /** A likeness with one design that was taken down: a likeness with another one wants a reason of its own. */
    static String subject(Likeness alike) {
        return "like:" + alike.entry();
    }

    /**
     * What is still to do before the design may be given to a seller, as one sentence; null when nothing is.
     *
     * @param explained  the subjects that have a reason
     * @param mayConfirm whether a person may vouch for the text on the picture now
     */
    String left(Standing standing, Set<String> explained, boolean mayConfirm) {
        List<String> left = new ArrayList<>();
        int fix = standing.todo().count(DesignChecks.Level.FIX);
        // the level says it even when nothing can be named
        part(left, "app.designcheck.todo.fix", fix == 0 && standing.level() == DesignChecks.Level.FIX ? 1 : fix);
        part(left, "app.designcheck.todo.answer", standing.todo().asked());
        part(left, "app.designcheck.left.reason", unexplained(standing, explained));
        boolean unread = standing.missing().contains(Missing.READING) || standing.missing().contains(Missing.READ) || standing.missing().contains(Missing.CONFIRM);
        if (unread && mayConfirm) {
            left.add(messages.get("app.designcheck.left.confirm"));
        }
        if (standing.missing().stream().anyMatch(part -> part.working() && !(part == Missing.READING && mayConfirm))) {
            left.add(messages.get("app.designcheck.left.wait"));
        }
        return left.isEmpty() ? null : messages.get("app.designcheck.left", String.join(", ", left));
    }

    int unexplained(Standing standing, Set<String> explained) {
        return (int) asks(standing).stream().filter(ask -> !has(explained, ask.subject())).count();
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
     * @param keeps   the reason something to look at stays, by its subject
     */
    Numbered numbered(Check check, Todo todo, Map<String, List<ImageText.Box>> places, String alike, Map<String, UsptoCheckView.Check> filings,
                      Function<String, Keep> keeps) {
        List<ImageText.Box> lines = PictureBoxes.of(check.ocrBoxes());
        List<Task> tasks = new ArrayList<>();
        List<PictureMark> marks = new ArrayList<>();
        for (DesignChecks.Level level : List.of(DesignChecks.Level.FIX, DesignChecks.Level.WATCH)) {
            if (level == DesignChecks.Level.WATCH) {
                todo.questions().forEach(object -> object(tasks, marks, object, true, places, keeps));
            }
            for (Mark mark : todo.marks(level)) {
                String words = words(mark.worst());
                int number = tasks.size() + 1;
                tasks.add(new Task(number, "WORDS", level.name(), label(level), words, false, where(mark), reasons(check, mark, filings), null,
                        level == DesignChecks.Level.WATCH ? keeps.apply(subject(mark)) : null));
                marks.addAll(PictureMark.of(number, level.name(), marked(number, words, level),
                        touched(check, mark, lines).stream().limit(ImageText.MAX_PLACES).toList()));
            }
            todo.answered(level).forEach(object -> object(tasks, marks, object, false, places, keeps));
            if (todo.like(level)) {
                tasks.add(new Task(tasks.size() + 1, "LIKE", level.name(), label(level), alike, false, null, List.of(new Reason(
                        messages.get(level == DesignChecks.Level.FIX ? "app.designcheck.like.same" : "app.designcheck.like.near"),
                        messages.get("workspace.audit.source.taken_down"), null, null, null, null)), null,
                        level == DesignChecks.Level.WATCH ? keeps.apply(subject(todo.alike())) : null));
            }
        }
        return new Numbered(tasks, marks, check.readWithoutPlaces()
                && todo.marks().stream().anyMatch(mark -> mark.level() != DesignChecks.Level.OK && mark.printed()));
    }

    private void object(List<Task> tasks, List<PictureMark> marks, SeenObject object, boolean question, Map<String, List<ImageText.Box>> places,
                        Function<String, Keep> keeps) {
        DesignChecks.Level level = DesignChecks.Level.valueOf(object.level());
        int number = tasks.size() + 1;
        String source = object.link() != null ? messages.get("app.designcheck.source.logos")
                : messages.get("app.designcheck.source.objects", DesignObjects.VERSION.substring("design-objects-".length()));
        tasks.add(new Task(number, "OBJECT", level.name(), label(level), object.name(), question, null,
                List.of(new Reason(object.headline(), source, null, question ? null : object.fix(), object.link(), null)), object.code(),
                question || level != DesignChecks.Level.WATCH ? null : keeps.apply(subject(object))));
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
            reasons.computeIfAbsent(source(f), source -> new Reason(sentences.stored(f.ruleId(), f.message(), f.mark(), f.about()).orElse(f.message()), source,
                    date(check, f), f.suggestion(), f.tsdrUrl(), f.serial() == null ? null : filings.get(f.serial())));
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
        // the row that says how many there are is a note of its own, not one of the marks noted (ADR-130)
        part(parts, "app.designcheck.clear.notes",
                (int) noted.stream().filter(mark -> !InformationFindings.TOTAL_RULE.equals(mark.worst().ruleId())).count());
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
