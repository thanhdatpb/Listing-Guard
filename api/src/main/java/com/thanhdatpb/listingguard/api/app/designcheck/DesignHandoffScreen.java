package com.thanhdatpb.listingguard.api.app.designcheck;

import com.thanhdatpb.listingguard.api.app.AppNavEnabled;
import com.thanhdatpb.listingguard.api.app.ScreenAccess;
import com.thanhdatpb.listingguard.api.app.ScreenId;
import com.thanhdatpb.listingguard.api.app.Viewer;
import com.thanhdatpb.listingguard.api.app.designcheck.DesignCheckView.Answer;
import com.thanhdatpb.listingguard.api.app.designcheck.DesignCheckView.Given;
import com.thanhdatpb.listingguard.api.app.designcheck.DesignCheckView.GivenList;
import com.thanhdatpb.listingguard.api.app.designcheck.DesignCheckView.Handoff;
import com.thanhdatpb.listingguard.api.app.designcheck.DesignCheckView.Keep;
import com.thanhdatpb.listingguard.api.app.designcheck.DesignCheckView.Seller;
import com.thanhdatpb.listingguard.api.app.designcheck.DesignCheckView.Version;
import com.thanhdatpb.listingguard.api.app.designcheck.DesignStandings.Kept;
import com.thanhdatpb.listingguard.api.app.designcheck.DesignTasks.Standing;
import com.thanhdatpb.listingguard.api.console.ConsoleAccountRoles;
import com.thanhdatpb.listingguard.api.console.ConsoleDates;
import com.thanhdatpb.listingguard.api.console.ConsoleMessages;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess.Actor;
import com.thanhdatpb.listingguard.api.workspace.designcheck.DesignCheckException;
import com.thanhdatpb.listingguard.api.workspace.designcheck.DesignChecks;
import com.thanhdatpb.listingguard.api.workspace.designcheck.DesignChecks.Check;
import com.thanhdatpb.listingguard.api.workspace.designcheck.DesignChecks.Handed;
import com.thanhdatpb.listingguard.api.workspace.designcheck.DesignHandoffs;
import com.thanhdatpb.listingguard.api.workspace.designcheck.DesignSteps;
import com.thanhdatpb.listingguard.api.workspace.designcheck.DesignSteps.Kind;
import com.thanhdatpb.listingguard.api.workspace.designcheck.DesignSteps.Step;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.stereotype.Service;

/**
 * What is between the people who work on a design and the seller it is given to (ADR-124), in the person's words: the versions of a design, the reasons why something
 * to look at stays, a person's word for the text of a picture no machine read, giving, using, giving back and taking back. Who may do what and what is kept is
 * {@link DesignHandoffs}'s. That nothing is left to fix or to answer is asked here, of what the page shows ({@link DesignTasks#left}), and again while the design is
 * held to be given.
 */
@Service
@ConditionalOnExpression(AppNavEnabled.EXPRESSION + " && ${listing-guard.workspace.design-check.enabled:false}")
public class DesignHandoffScreen {

    private static final Logger log = LoggerFactory.getLogger(DesignHandoffScreen.class);
    /** How many of the designs given to a seller the line on "Listing" shows. */
    private static final int GIVEN_SHOWN = 3;
    /** The longest piece of a note in the sentence of a row, so that two hundred rows stay within the bytes of an answer; the page has all of it. */
    private static final int NOTE_SHOWN = 32;

    private final DesignChecks checks;
    private final DesignHandoffs handoffs;
    private final DesignTasks tasks;
    private final DesignStandings standings;
    private final DesignAnswers answers;
    private final ScreenAccess screens;
    private final ConsoleMessages messages;
    private final ConsoleAccountRoles people;
    /** Whether listings are made in the app, which is where a design given to a seller goes. */
    private final boolean newListing;

    DesignHandoffScreen(DesignChecks checks, DesignHandoffs handoffs, DesignTasks tasks, DesignStandings standings, DesignAnswers answers, ScreenAccess screens,
                        ConsoleMessages messages, ConsoleAccountRoles people, @Value("#{${listing-guard.workspace.families.enabled:false} "
            + "&& ${listing-guard.workspace.listing-page.enabled:false}}") boolean newListing) {
        this.newListing = newListing;
        this.checks = checks;
        this.handoffs = handoffs;
        this.tasks = tasks;
        this.standings = standings;
        this.answers = answers;
        this.screens = screens;
        this.messages = messages;
        this.people = people;
    }

    private String when(Instant at) {
        return ConsoleDates.dateTime(messages, at);
    }

    private static String name(Map<UUID, String> names, UUID account) {
        return account == null ? "—" : names.getOrDefault(account, "—");
    }

    /** What a version is called. */
    String label(int number) {
        return messages.get("app.designcheck.version", Integer.toString(number));
    }

    // ------------------------------------------------------------------ in the list

    /** Where a design stands in the list of a person, why, and the one next step. */
    record Place(DesignTasks.Step step, String why, String next) {
    }

    Place place(Actor actor, Standing standing, Kept kept, Map<UUID, String> names) {
        Check check = standing.check();
        if (check.with(actor.accountId())) {
            boolean used = check.handed() == Handed.USED;
            boolean fix = standing.level() == DesignChecks.Level.FIX;
            return new Place(used ? DesignTasks.Step.USED : DesignTasks.Step.RECEIVED,
                    fix ? tasks.why(DesignTasks.Step.FIX, standing, kept.explained()) : line(actor, check, kept.given(), names),
                    messages.get(fix ? "app.designcheck.do.return" : used ? "app.designcheck.do.open" : "app.designcheck.do.use"));
        }
        DesignTasks.Step step = DesignTasks.row(standing);
        if (check.handed() == Handed.RETURNED) {
            return new Place(step, messages.get("app.designcheck.why.returned", name(names, check.handoff().sellerId()),
                    kept.returned() == null ? "—" : clip(kept.returned().note())), messages.get("app.designcheck.do.revise"));
        }
        if (step == DesignTasks.Step.GIVEN) {
            return new Place(step, line(actor, check, kept.given(), names), messages.get("app.designcheck.do.open"));
        }
        boolean mayConfirm = standings.mayConfirm(check, kept);
        boolean ready = handoffs.canGive(actor, check) && tasks.left(standing, kept.explained(), mayConfirm) == null;
        return new Place(step, tasks.why(step, standing, kept.explained()),
                ready ? messages.get("app.designcheck.do.give") : tasks.next(step, standing, kept.explained(), mayConfirm));
    }

    private static String clip(String note) {
        String line = note.replaceAll("\\s+", " ");
        return line.codePointCount(0, line.length()) <= NOTE_SHOWN ? line : line.substring(0, line.offsetByCodePoints(0, NOTE_SHOWN)).stripTrailing() + "…";
    }

    /** Where a version stands with a seller, with the person and the time; null for one that was never given. {@code given} is the step that gave it. */
    private String line(Actor actor, Check check, Step given, Map<UUID, String> names) {
        if (check.handoff() == null) {
            return null;
        }
        String when = when(check.handoff().at());
        String key = "app.designcheck.handoff." + check.handed().name().toLowerCase(Locale.ROOT);
        if (check.with(actor.accountId())) {
            return messages.get(key + ".you", name(names, given == null ? null : given.actorId()), when);
        }
        return messages.get(key, name(names, check.handoff().sellerId()), when);
    }

    // ------------------------------------------------------------------ on the page

    /** What happened to a design and what is kept about this version of it, read once for its page. */
    final class Story {

        private final List<Step> steps;
        private final Kept kept;
        /** The last reason of each subject in the versions before this one. */
        private final Kept before;
        private final Map<UUID, String> names;

        private Story(Check check, List<Step> steps, Set<UUID> earlier, Map<UUID, String> names) {
            this.steps = steps;
            this.kept = Kept.of(steps.stream().filter(step -> step.checkId().equals(check.id())).toList());
            this.before = Kept.of(steps.stream().filter(step -> earlier.contains(step.checkId())).toList());
            this.names = names;
        }

        Kept kept() {
            return kept;
        }

        Map<UUID, String> names() {
            return names;
        }

        /** The reason something to look at stays, by its subject. */
        Keep keep(String subject) {
            return keep(subject, null);
        }

        private Keep keep(String subject, String label) {
            Step reason = kept.reason(subject);
            Step earlier = reason != null ? null : DesignStandings.later(before.alike(subject), kept.alike(subject));
            return new Keep(subject, label, reason == null ? null : reason.note(), reason == null ? null : by(reason), earlier == null ? null : earlier.note());
        }

        private String by(Step step) {
            return messages.get("app.designcheck.by_at", name(names, step.actorId()), when(step.at()));
        }
    }

    Story story(Actor actor, Check check) {
        List<Step> steps = handoffs.steps(check);
        // the reasons of the other versions are offered to whoever may write one now: not on an older version, and not to a seller, who was not given them
        Set<UUID> earlier = checks.canChange(actor, check)
                ? steps.stream().map(Step::checkId).filter(id -> !id.equals(check.id())).collect(Collectors.toSet()) : Set.of();
        return new Story(check, steps, earlier, people.names(actor.clientId()));
    }

    /** Whether the person may attach this version to a listing: the newest one for whoever works on the design, the one they have for a seller, unless it needs fixing. */
    boolean canAttach(Actor actor, Standing standing) {
        Check check = standing.check();
        return checks.canAttach(actor, check) && (checks.works(actor, check) ? check.version().newest() : standing.level() != DesignChecks.Level.FIX);
    }

    Handoff view(Actor actor, Standing standing, Story story) {
        Check check = standing.check();
        boolean holds = handoffs.holds(actor, check);
        boolean change = checks.canChange(actor, check);
        boolean mayGive = handoffs.canGive(actor, check);
        boolean mayConfirm = change && standings.mayConfirm(check, story.kept);
        String left = mayGive ? tasks.left(standing, story.kept.explained(), mayConfirm)
                : holds && standing.level() == DesignChecks.Level.FIX ? messages.get("app.designcheck.error.needs_fixing") : null;
        List<DesignChecks.Sibling> versions = checks.versions(actor, check);
        return new Handoff(label(check.version().number()), versions.stream().map(version -> new Version(version.id().toString(), label(version.number()))).toList(),
                check.version().newest(), check.handoff() == null ? null : check.handed().name(), line(actor, check, story.kept.given(), story.names),
                check.handed() == Handed.RETURNED && story.kept.returned() != null ? story.kept.returned().note() : null,
                standing.confirmed() ? messages.get(check.readFull() ? "app.designcheck.confirmed.read" : "app.designcheck.confirmed",
                        name(story.names, story.kept.confirmed().actorId()), when(story.kept.confirmed().at())) : null,
                mayConfirm, change, tasks.parts(standing).stream().map(part -> story.keep(part.subject(), part.label())).toList(), mayGive, left,
                mayGive && left == null ? sellers(check, story.names) : List.of(), checks.canRevise(actor, check),
                handoffs.mayTakeBack(actor, check) && !handoffs.used(check), handoffs.canReturn(actor, check),
                holds && left == null && newListing, DesignSteps.NOTE_MAX, checks.works(actor, check) ? history(versions, story) : List.of());
    }

    /** What happened to a design, one line each, the oldest first. The reasons stand beside what they are about, not here. */
    private List<String> history(List<DesignChecks.Sibling> versions, Story story) {
        Map<UUID, String> labels = versions.stream().collect(Collectors.toMap(DesignChecks.Sibling::id, version -> label(version.number())));
        // the first version has no step of its own: its check says who sent it
        Stream<String> first = versions.stream().filter(version -> version.number() == 1).map(version -> messages.get("app.designcheck.step.version",
                label(1), name(story.names, version.uploadedBy()), when(version.createdAt())));
        return Stream.concat(first, story.steps.stream().filter(step -> step.kind() != Kind.REASON)
                .map(step -> messages.get("app.designcheck.step." + step.kind().name().toLowerCase(Locale.ROOT), labels.getOrDefault(step.checkId(), "—"),
                        name(story.names, step.actorId()), when(step.at()), name(story.names, step.sellerId()), step.note() == null ? "" : step.note()))).toList();
    }

    private List<Seller> sellers(Check check, Map<UUID, String> names) {
        return handoffs.sellers(check).stream().map(member -> {
            String name = name(names, member.accountId());
            return new Seller(member.accountId().toString(), name.equals(member.email()) ? name : messages.get("app.designcheck.person", name, member.email()));
        }).toList();
    }

    // ------------------------------------------------------------------ actions

    private Check found(Actor actor, UUID id) {
        return checks.find(actor, id).orElseThrow(() -> new DesignCheckException(DesignCheckException.Reason.NOT_FOUND));
    }

    private Kept kept(Actor actor, Check check) {
        return standings.kept(actor, List.of(check)).getOrDefault(check.id(), Kept.NONE);
    }

    private Standing standing(Actor actor, Check check, Kept kept) {
        return standings.of(actor, List.of(check), Map.of(check.id(), kept)).get(check.id());
    }

    /** Sends the next version of a design ("Gửi bản sửa"); empty for a check the person does not see. The file is asked as when a design is sent first. */
    public Optional<Answer> revise(Viewer viewer, UUID id, String typedText, long size, byte[] bytes) {
        Actor actor = answers.actor(viewer);
        return answers.of(() -> {
            Check before = found(actor, id);
            Answer file = answers.refusedFile(size, bytes);
            return file != null ? file : answers.done("app.designcheck.done.revise", checks.revise(actor, before, typedText, bytes).id());
        });
    }

    /** Keeps why something to look at stays on the design; what is not there to look at any more wants no reason. */
    public Optional<Answer> keepReason(Viewer viewer, UUID id, String subject, String reason) {
        Actor actor = answers.actor(viewer);
        return answers.of(() -> {
            Check check = found(actor, id);
            if (checks.canChange(actor, check)
                    && tasks.asks(standing(actor, check, kept(actor, check))).stream().noneMatch(ask -> ask.subject().equals(subject))) {
                return answers.refused("changed");
            }
            handoffs.reason(actor, check, subject, reason);
            return answers.done("app.designcheck.done.reason", id);
        });
    }

    /** Keeps the person's word that this is all the text on the picture; refused while the machine is still about to read it. */
    public Optional<Answer> confirm(Viewer viewer, UUID id, String text) {
        Actor actor = answers.actor(viewer);
        return answers.of(() -> {
            Check check = found(actor, id);
            // what is kept about the check is read only when it decides: whoever vouched before may correct their words
            if (checks.canChange(actor, check) && !check.readFull() && !standings.mayConfirm(check, Kept.NONE) && !standings.mayConfirm(check, kept(actor, check))) {
                return answers.refused("reading");
            }
            handoffs.confirm(actor, check, text, standings.readNeedsPerson());
            return answers.done("app.designcheck.done.confirm", id);
        });
    }

    /** "Giao cho seller": refused with what is still to do while anything is left to fix, to answer or to give a reason for. */
    public Optional<Answer> give(Viewer viewer, UUID id, UUID sellerId) {
        Actor actor = answers.actor(viewer);
        return answers.of(() -> {
            String left = handoffs.give(actor, found(actor, id), sellerId, check -> {
                Kept kept = kept(actor, check);
                return tasks.left(standing(actor, check, kept), kept.explained(), standings.mayConfirm(check, kept));
            });
            return left != null ? DesignAnswers.rejected(left) : answers.done("app.designcheck.done.give", id);
        });
    }

    /** Takes the design back from the seller, while no listing uses it. */
    public Optional<Answer> takeBack(Viewer viewer, UUID id) {
        Actor actor = answers.actor(viewer);
        return answers.of(() -> {
            handoffs.takeBack(actor, found(actor, id));
            return answers.done("app.designcheck.done.takeback", id);
        });
    }

    /** The seller gives the design back with a note; afterwards it is not theirs to see. */
    public Optional<Answer> giveBack(Viewer viewer, UUID id, String note) {
        Actor actor = answers.actor(viewer);
        return answers.of(() -> {
            handoffs.giveBack(actor, found(actor, id), note);
            return answers.done("app.designcheck.done.return", id);
        });
    }

    /** Attaches the design to a listing; empty for a check or a listing the person does not see. */
    public Optional<Answer> attach(Viewer viewer, UUID id, UUID listingId) {
        Actor actor = answers.actor(viewer);
        return answers.of(() -> new Answer("DONE", attached(actor, id, listingId), id.toString(), listingId.toString()));
    }

    private String attached(Actor actor, UUID id, UUID listingId) {
        Check check = found(actor, id);
        if (!checks.canAttach(actor, check)) {
            throw new DesignCheckException(DesignCheckException.Reason.FORBIDDEN);
        }
        if (checks.works(actor, check)) {
            if (!check.version().newest()) {
                throw new DesignCheckException(DesignCheckException.Reason.NOT_NEWEST);
            }
        } else if (!canAttach(actor, standing(actor, check, kept(actor, check)))) {
            throw new DesignCheckException(DesignCheckException.Reason.NEEDS_FIXING);
        }
        DesignHandoffs.Used used = handoffs.attach(actor, check, listingId);
        String done = messages.get(used.added() ? "app.designcheck.done.attach" : "app.designcheck.done.attached") + text(used);
        return used.otherVersion() == null ? done : done + " " + messages.get("app.designcheck.done.other_version", label(used.otherVersion()));
    }

    /** What became of the text a person typed and confirmed (ADR-128), as a sentence to add; empty when there was none to copy. */
    private String text(DesignHandoffs.Used used) {
        return switch (used.text()) {
            case NONE -> "";
            case COPIED -> " " + messages.get("app.designcheck.done.text");
            case COPIED_DRAFT -> " " + messages.get("app.designcheck.done.text") + " " + messages.get("app.designcheck.done.text_draft");
            case OTHER -> " " + messages.get("app.designcheck.done.text_other");
        };
    }

    // ------------------------------------------------------------------ for the seller, on "Listing"

    /** The designs given to the person as a seller and not used yet, the latest first; none of a project that is off, where nothing can be done with them. */
    public GivenList given(Viewer viewer) {
        Actor actor = answers.actor(viewer);
        int count = handoffs.waiting(actor).given();
        List<Check> found = count == 0 ? List.of() : checks.given(actor, GIVEN_SHOWN);
        if (found.isEmpty()) {
            return new GivenList(0, "", List.of());
        }
        Map<UUID, Kept> kept = standings.kept(actor, found);
        Map<UUID, Standing> standing = standings.of(actor, found, kept);
        Map<UUID, String> names = people.names(actor.clientId());
        return new GivenList(count, messages.get("app.designcheck.given", Integer.toString(count)), found.stream().map(check -> {
            DesignChecks.Level level = standing.get(check.id()).level();
            String name = check.version().number() == 1 ? check.name() : check.name() + " · " + label(check.version().number());
            return new Given(check.id().toString(), name, level.name(), tasks.label(level),
                    line(actor, check, kept.getOrDefault(check.id(), Kept.NONE).given(), names), level != DesignChecks.Level.FIX);
        }).toList());
    }

    /** How many designs wait for the person, for the menu: given to them, or their own that came back. Null when the screen is not theirs. */
    public Long waiting(Viewer viewer) {
        if (!screens.open(viewer, ScreenId.DESIGN_CHECK)) {
            return null;
        }
        DesignHandoffs.Waiting waiting = handoffs.waiting(viewer.actor());
        return (long) waiting.given() + waiting.returned();
    }

    /** Whether designs can be given to the person in some project. */
    public boolean receives(Viewer viewer) {
        return screens.open(viewer, ScreenId.DESIGN_CHECK) && !checks.receiving(viewer.actor()).isEmpty();
    }

    /** A design the person has as a seller and makes a listing of; {@code problem} says why it cannot be used, null when it can. */
    public record ForListing(Check check, String problem) {

        public String id() {
            return check.id().toString();
        }

        public String name() {
            return check.name();
        }

        public UUID projectId() {
            return check.projectId();
        }
    }

    /** Empty for a design that is not with the person. */
    public Optional<ForListing> forListing(Viewer viewer, UUID id) {
        if (!screens.open(viewer, ScreenId.DESIGN_CHECK)) {
            return Optional.empty();
        }
        Actor actor = viewer.actor();
        return checks.find(actor, id).filter(check -> handoffs.holds(actor, check)).map(check -> new ForListing(check,
                canAttach(actor, standing(actor, check, kept(actor, check))) ? null : messages.get("app.designcheck.error.needs_fixing")));
    }

    /**
     * Attaches the design to the listing just made of it, and says how both went. The listing is there by now, so nothing that goes wrong here may hide that: the
     * person can still attach the design to it.
     *
     * @param design one without a problem, as {@link #forListing} has just found it
     */
    public String attachNew(Viewer viewer, ForListing design, UUID listingId) {
        try {
            return messages.get("app.designcheck.done.create") + text(handoffs.attach(viewer.actor(), design.check(), listingId));
        } catch (RuntimeException e) {
            log.warn("Design check {} was not attached to the new listing {} ({})", design.id(), listingId, e.getClass().getSimpleName());
            return messages.get("app.designcheck.done.create_only");
        }
    }
}
