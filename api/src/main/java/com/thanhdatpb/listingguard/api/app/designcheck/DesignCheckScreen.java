package com.thanhdatpb.listingguard.api.app.designcheck;

import com.thanhdatpb.listingguard.api.app.AppNavEnabled;
import com.thanhdatpb.listingguard.api.app.Viewer;
import com.thanhdatpb.listingguard.api.app.designcheck.DesignCheckView.Answer;
import com.thanhdatpb.listingguard.api.app.designcheck.DesignCheckView.Candidate;
import com.thanhdatpb.listingguard.api.app.designcheck.DesignCheckView.Candidates;
import com.thanhdatpb.listingguard.api.app.designcheck.DesignCheckView.Checks;
import com.thanhdatpb.listingguard.api.app.designcheck.DesignCheckView.Filter;
import com.thanhdatpb.listingguard.api.app.designcheck.DesignCheckView.Line;
import com.thanhdatpb.listingguard.api.app.designcheck.DesignCheckView.Page;
import com.thanhdatpb.listingguard.api.app.designcheck.DesignCheckView.Product;
import com.thanhdatpb.listingguard.api.app.designcheck.DesignCheckView.Project;
import com.thanhdatpb.listingguard.api.app.designcheck.DesignCheckView.Row;
import com.thanhdatpb.listingguard.api.app.designcheck.DesignStandings.Kept;
import com.thanhdatpb.listingguard.api.app.designcheck.DesignTasks.Missing;
import com.thanhdatpb.listingguard.api.app.designcheck.DesignTasks.Standing;
import com.thanhdatpb.listingguard.api.app.designcheck.DesignTasks.Step;
import com.thanhdatpb.listingguard.api.app.look.PictureObjectsScreen;
import com.thanhdatpb.listingguard.api.app.look.PictureObjectsView.PictureObjects;
import com.thanhdatpb.listingguard.api.app.takedown.TakedownScreen;
import com.thanhdatpb.listingguard.api.app.takedown.TakedownView;
import com.thanhdatpb.listingguard.api.app.uspto.UsptoCheckView;
import com.thanhdatpb.listingguard.api.app.uspto.UsptoChecks;
import com.thanhdatpb.listingguard.api.console.ConsoleAccountRoles;
import com.thanhdatpb.listingguard.api.console.ConsoleDates;
import com.thanhdatpb.listingguard.api.console.ConsoleMessages;
import com.thanhdatpb.listingguard.api.trademark.tsdr.TsdrRecheck;
import com.thanhdatpb.listingguard.api.workspace.ListingContent;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess.Actor;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.Marketplace;
import com.thanhdatpb.listingguard.api.workspace.designcheck.DesignCheckException;
import com.thanhdatpb.listingguard.api.workspace.designcheck.DesignChecks;
import com.thanhdatpb.listingguard.api.workspace.designcheck.DesignChecks.Check;
import com.thanhdatpb.listingguard.api.workspace.look.PictureLooks;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectAccess.DesignScope;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectPermissions.Grant;
import com.thanhdatpb.listingguard.api.workspace.takedown.TakenDownDesigns.Subject;
import com.thanhdatpb.listingguard.image.look.DesignObjects;
import com.thanhdatpb.listingguard.image.ocr.ImageText;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

/**
 * "Kiểm thiết kế" (ADR-111): the list of the checks a person sees, sending a design, the page of one check, checking it again and having its picture read again.
 * Every rule is {@link DesignChecks}'s; this class only says it in the person's words, and {@link DesignAnswers} how it went. With the objects of ADR-112 on, the
 * level shown is the worse of the text (kept with the check) and of the picture (read with it), and the picture's answers are given here. What is between a
 * designer and a seller is {@link DesignHandoffScreen}'s (ADR-124).
 */
@Service
@ConditionalOnExpression(AppNavEnabled.EXPRESSION + " && ${listing-guard.workspace.design-check.enabled:false}")
public class DesignCheckScreen {

    /** How many designs the form takes in one go. Each is a request of its own, so this is no limit of the server. */
    static final int BATCH_MAX = 20;

    private final DesignChecks checks;
    private final DesignTasks tasks;
    private final DesignStandings standings;
    private final DesignHandoffScreen handoffs;
    private final DesignAnswers answers;
    private final ConsoleMessages messages;
    private final ConsoleAccountRoles people;
    private final ObjectProvider<PictureObjectsScreen> pictureObjects;
    private final ObjectProvider<PictureLooks> looks;
    private final ObjectProvider<UsptoChecks> uspto;
    private final ObjectProvider<TakedownScreen> takedowns;

    DesignCheckScreen(DesignChecks checks, DesignTasks tasks, DesignStandings standings, DesignHandoffScreen handoffs, DesignAnswers answers,
                      ConsoleMessages messages, ConsoleAccountRoles people, ObjectProvider<PictureObjectsScreen> pictureObjects, ObjectProvider<PictureLooks> looks,
                      ObjectProvider<UsptoChecks> uspto, ObjectProvider<TakedownScreen> takedowns) {
        this.checks = checks;
        this.tasks = tasks;
        this.standings = standings;
        this.handoffs = handoffs;
        this.answers = answers;
        this.messages = messages;
        this.people = people;
        this.pictureObjects = pictureObjects;
        this.looks = looks;
        this.uspto = uspto;
        this.takedowns = takedowns;
    }

    private Actor actor(Viewer viewer) {
        return answers.actor(viewer);
    }

    // ------------------------------------------------------------------ the list

    /** The checks the person sees, newest first, and the projects they may send a design to; for a seller, the designs that are with them. */
    public Checks list(Viewer viewer) {
        Actor actor = actor(viewer);
        List<DesignScope> scopes = checks.scopes(actor);
        Map<UUID, String> projects = new HashMap<>();
        checks.receiving(actor).forEach(project -> projects.put(project.id(), project.name()));
        Map<UUID, DesignScope> byId = new HashMap<>();
        scopes.forEach(scope -> {
            byId.put(scope.project().id(), scope);
            projects.put(scope.project().id(), scope.project().name());
        });
        List<Check> found = checks.list(actor, null);
        Map<UUID, Kept> kept = standings.kept(actor, found);
        Map<UUID, Standing> standing = standings.of(actor, found, kept);
        // the name of a colleague: of who sent a design, for whoever sees every design of the project, and of who has it or gave it
        Map<UUID, String> names = found.stream().anyMatch(check -> check.handoff() != null || everyone(byId.get(check.projectId())))
                ? people.names(actor.clientId()) : Map.of();
        List<Row> rows = found.stream().map(check -> {
            DesignHandoffScreen.Place place = handoffs.place(actor, standing.get(check.id()), kept.getOrDefault(check.id(), Kept.NONE), names);
            DesignChecks.Level level = standing.get(check.id()).level();
            return new Row(check.id().toString(), check.name(), check.version().number() == 1 ? null : handoffs.label(check.version().number()),
                    projects.size() == 1 ? null : projects.getOrDefault(check.projectId(), "—"), place.step().name(), level.name(), tasks.label(level), place.why(),
                    place.next(), ConsoleDates.dateTime(messages, check.createdAt()), uploader(byId.get(check.projectId()), check, names));
        }).toList();
        return new Checks(scopes.stream().map(scope -> new Project(scope.project().id().toString(), scope.project().name(), scope.project().enabled(),
                scope.grant() == Grant.YES)).toList(), scopes.stream().anyMatch(scope -> scope.project().enabled()), DesignAnswers.megabytes(),
                DesignAnswers.megapixels(), DesignChecks.NAME_MAX, ListingContent.DESIGN_TEXT_MAX, BATCH_MAX, standings.readingOn(),
                standing.values().stream().anyMatch(Standing::awaited), pictureObjects.getIfAvailable() != null && !standings.objectsOff(), DesignChecks.LIST_LIMIT,
                rows.size() >= DesignChecks.LIST_LIMIT, checks.productChoices().keySet().stream().map(code -> new Product(code, productLabel(code))).toList(),
                filters(rows, !scopes.isEmpty(), scopes.isEmpty() || !checks.receiving(actor).isEmpty()), rows);
    }

    private String productLabel(String code) {
        return messages.getOrDefault("app.check.type." + code, code);
    }

    /** The choices of the list with their counts, each there even when it holds nothing: those of a person who works on designs, and those of a seller. */
    private List<Filter> filters(List<Row> rows, boolean works, boolean receives) {
        List<Step> steps = new ArrayList<>();
        if (receives) {
            steps.add(Step.RECEIVED);
        }
        if (works) {
            steps.addAll(List.of(Step.FIX, Step.ANSWER, Step.CHECKING, Step.OK, Step.GIVEN));
        }
        if (receives) {
            steps.add(Step.USED);
        }
        List<Filter> filters = new ArrayList<>();
        for (Step step : steps) {
            filters.add(new Filter(step.name(), messages.get("app.designcheck.filter." + step.name().toLowerCase(Locale.ROOT)),
                    (int) rows.stream().filter(row -> row.step().equals(step.name())).count()));
        }
        filters.add(new Filter("ALL", messages.get("app.designcheck.filter.all"), rows.size()));
        return filters;
    }

    private static boolean everyone(DesignScope scope) {
        return scope != null && scope.grant() == Grant.YES;
    }

    /** Who sent a design, for whoever sees every design of the project. */
    private static String uploader(DesignScope scope, Check check, Map<UUID, String> names) {
        return everyone(scope) && check.uploadedBy() != null ? names.getOrDefault(check.uploadedBy(), "—") : null;
    }

    // ------------------------------------------------------------------ one check

    /** The page of one check; empty for a check the person does not see. */
    public Optional<Page> page(Viewer viewer, UUID id) {
        Actor actor = actor(viewer);
        Optional<Check> found = checks.find(actor, id);
        if (found.isEmpty()) {
            return Optional.empty();
        }
        Check check = found.get();
        DesignScope scope = checks.scopes(actor).stream().filter(s -> s.project().id().equals(check.projectId())).findFirst().orElse(null);
        boolean on = standings.readingOn();
        boolean change = checks.canChange(actor, check);
        String status = check.ocrStatus();
        PictureObjectsScreen seen = pictureObjects.getIfAvailable();
        PictureObjectsScreen.Shown picture = seen == null ? null : seen.pictures(actor.clientId(), List.of(check.id()), change).get(check.id());
        // where nothing looks at pictures, one never looked at is not shown as waiting: a note says it was not checked (ADR-133)
        if (picture != null && standings.objectsOff() && !"DONE".equals(picture.picture().status())) {
            picture = null;
        }
        PictureObjects objects = picture == null ? null : picture.picture();
        TakedownScreen down = takedowns.getIfAvailable();
        TakedownScreen.Alike alike = down == null ? null : down.ofDesignCheck(actor, check.id());
        DesignHandoffScreen.Story story = handoffs.story(actor, check);
        boolean late = standings.late(check);
        Standing standing = tasks.standing(check, on, late, story.kept().confirmed() != null, standings.readNeedsPerson(),
                objects == null ? null : DesignObjects.Level.valueOf(objects.level()), picture == null || picture.finished(), objects != null && objects.pending(),
                objects == null ? List.of() : objects.objects(), alike == null ? null : alike.likeness());
        // what the USPTO says of a filing moves no level
        UsptoChecks known = uspto.getIfAvailable();
        Map<String, UsptoCheckView.Check> filings = known == null ? Map.of() : known.of(check.findings().stream().map(DesignChecks.Finding::serial).toList());
        DesignTasks.Numbered numbered = tasks.numbered(check, standing.todo(), picture == null ? Map.of() : picture.places(),
                alike == null ? null : alike.match().message(), filings, story::keep);
        String project = scope != null ? scope.project().name() : checks.receiving(actor).stream().filter(p -> p.id().equals(check.projectId()))
                .map(ProjectModels.Project::name).findFirst().orElse("—");
        return Optional.of(new Page(check.id().toString(), check.name(), check.projectId().toString(), project, check.marketplace().name(),
                standing.level().name(), tasks.label(standing.level()), check.complete(), tasks.heading(standing.todo(), DesignTasks.step(standing)),
                numbered.tasks(), numbered.marks(), notes(check, standing, on, late, change && !standing.confirmed(), picture, alike, numbered),
                tasks.clear(check, standing.todo(), standing.full()),
                status != null ? status : on ? "UNREAD" : "OFF", readLabel(check, on), check.readFull(),
                ImageText.lines(check.ocrText()).stream().map(line -> new Line(line.text(), line.unsure())).toList(),
                check.typedText(), check.products().isEmpty() ? null : messages.get("app.designcheck.products.line",
                check.products().stream().map(this::productLabel).collect(Collectors.joining(", "))),
                check.width(), check.height(), Math.max(1, check.bytes() / 1024), ConsoleDates.dateTime(messages, check.createdAt()),
                ConsoleDates.dateTime(messages, check.checkedAt()), uploader(scope, check, story.names()), standing.awaited(), change,
                change && on && status != null && (!status.equals(ImageText.Status.DONE.name()) || check.readWithoutPlaces()),
                handoffs.canAttach(actor, standing), objects,
                down == null ? null : down.takedowns(Subject.design(check.clientId(), check.id()), check.marketplace(), down.canRecord(actor, check)),
                alike == null ? null : alike.match(), handoffs.view(actor, standing, story)));
    }

    /**
     * What did not run in full, each in a sentence of its own, and why marks are missing on a picture that was read before they were kept.
     *
     * @param late  whether the picture has waited too long for the machine
     * @param types whether it is this person who types the text no machine reads, and did not yet
     */
    private List<String> notes(Check check, Standing standing, boolean on, boolean late, boolean types, PictureObjectsScreen.Shown picture,
                               TakedownScreen.Alike alike, DesignTasks.Numbered numbered) {
        List<String> notes = new ArrayList<>();
        if (check.ocrStatus() == null) {
            notes.add(on && !late ? tasks.missing(Missing.READING) : on ? waited(types) : messages.get(types ? "app.designcheck.note.off" : "app.designcheck.note.nobody"));
        } else if (!check.readFull()) {
            notes.add(messages.get("app.designcheck.note.unread"));
        } else if (!check.complete()) {
            notes.add(messages.get("app.designcheck.note.trademark"));
        }
        if (standing.missing().contains(Missing.CONFIRM)) {
            notes.add(messages.get("app.designcheck.note.confirm"));
        }
        // where only the text is read, nothing looked at what is drawn (ADR-133)
        if (picture == null && standings.readNeedsPerson()) {
            notes.add(messages.get("app.designcheck.note.objects_off"));
        }
        if (picture != null && picture.picture().pending() && !late) {
            notes.add(tasks.missing(Missing.LOOKING));
        } else if (picture != null && !picture.finished()) {
            // not looked at, or looked at and not compared with the logos
            notes.add(picture.picture().status().equals("DONE") ? picture.picture().logoNote() : picture.picture().note());
        }
        if (alike != null && alike.likeness().entry() == null) {
            notes.add(alike.match().message());
        }
        if (numbered.unplaced()) {
            notes.add(messages.get("app.picture.unplaced"));
        }
        return notes;
    }

    /** What is said of a picture nothing has read in all that time: to whoever types its text, what to do. */
    private String waited(boolean types) {
        return types ? messages.get("app.designcheck.note.late", Long.toString(DesignStandings.READING_LATE.toMinutes())) : messages.get("app.designcheck.note.unread");
    }

    private String readLabel(Check check, boolean on) {
        String status = check.ocrStatus();
        if (status == null) {
            return messages.get(on ? "workspace.image.status.unread" : "workspace.image.status.off");
        }
        return messages.get("workspace.image.status." + status.toLowerCase(Locale.ROOT));
    }

    /** The bytes of the picture of a check the person sees. */
    public Optional<DesignChecks.Picture> picture(Viewer viewer, UUID id) {
        return checks.picture(actor(viewer), id);
    }

    /** The small copy of the picture of a check the person sees, for the list (ADR-123); 503 while too many others are being made. */
    public Optional<DesignChecks.Picture> small(Viewer viewer, UUID id) {
        try {
            return checks.small(actor(viewer), id);
        } catch (DesignCheckException e) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE);
        }
    }

    // ------------------------------------------------------------------ actions

    /**
     * Sends a design. {@code size} is the size the request says, asked before the bytes are read into memory; {@code bytes} is null when the file could not be
     * read. A project left out is the only one the person may send to, when there is one.
     */
    public Answer upload(Viewer viewer, String project, String name, String marketplace, String typedText, List<String> products, long size, byte[] bytes) {
        Actor actor = actor(viewer);
        Marketplace chosen;
        try {
            chosen = marketplace == null || marketplace.isBlank() ? Marketplace.AMAZON : Marketplace.valueOf(marketplace.strip().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        UUID projectId;
        if (project == null || project.isBlank()) {
            List<DesignScope> open = checks.scopes(actor).stream().filter(scope -> scope.project().enabled()).toList();
            if (open.size() != 1) {
                return answers.refused("project_missing");
            }
            projectId = open.get(0).project().id();
        } else {
            try {
                projectId = UUID.fromString(project.strip());
            } catch (IllegalArgumentException e) {
                throw new ResponseStatusException(HttpStatus.NOT_FOUND);
            }
        }
        Answer file = answers.refusedFile(size, bytes);
        if (file != null) {
            return file;
        }
        try {
            return answers.done(standings.readingOn() ? "app.designcheck.done.upload" : "app.designcheck.done.upload.unread", checks.create(actor, projectId, name, chosen, typedText, products, bytes).id());
        } catch (DesignCheckException e) {
            return answers.refusal(e);
        }
    }

    /** Checks a design again with what is served now; empty for a check the person does not see. */
    public Optional<Answer> recheck(Viewer viewer, UUID id) {
        Actor actor = actor(viewer);
        return answers.of(() -> answers.done("app.designcheck.done.check", checks.recheck(actor, id).id()));
    }

    /** Puts the picture of a check back to be read; empty for a check the person does not see. */
    public Optional<Answer> readAgain(Viewer viewer, UUID id) {
        Actor actor = actor(viewer);
        if (!standings.readingOn()) {
            return checks.find(actor, id).map(check -> new Answer("REJECTED", messages.get("app.designcheck.note.off"), check.id().toString(), null));
        }
        return answers.of(() -> answers.done("app.designcheck.done.read", checks.readAgain(actor, id).id()));
    }

    /** Keeps the person's answers about an object of the design's picture (ADR-112); empty for a check the person does not see. */
    public Optional<Answer> answerObject(Viewer viewer, UUID id, String code, Map<String, Boolean> answers) {
        Actor actor = actor(viewer);
        PictureLooks kept = objectsKept();
        return changed(actor, id, check -> switch (kept.answer(actor.clientId(), check.id(), code, answers, actor.accountId())) {
            case KEPT -> new Answer("DONE", messages.get("app.objects.done.answer"), check.id().toString(), null);
            case NOT_SEEN -> new Answer("REJECTED", messages.get("app.objects.error.not_seen"), check.id().toString(), null);
            case INCOMPLETE -> new Answer("REJECTED", messages.get("app.objects.error.incomplete"), check.id().toString(), null);
        });
    }

    /** Puts a picture that could not be looked at back in front of the job; empty for a check the person does not see. */
    public Optional<Answer> lookAgain(Viewer viewer, UUID id) {
        Actor actor = actor(viewer);
        PictureLooks kept = objectsKept();
        return changed(actor, id, check -> kept.lookAgain(actor.clientId(), check.id())
                ? new Answer("DONE", messages.get("app.objects.done.look"), check.id().toString(), null)
                : new Answer("REJECTED", messages.get("app.objects.error.not_failed"), check.id().toString(), null));
    }

    /** Asks the USPTO again about the filing a finding of a check names (ADR-113). Empty when that is off, and for a check or a finding the person does not see. */
    public Optional<UsptoCheckView.Answer> askUspto(Viewer viewer, UUID id, String serial) {
        Actor actor = actor(viewer);
        UsptoChecks filings = uspto.getIfAvailable();
        if (filings == null || !TsdrRecheck.isSerial(serial)) {
            return Optional.empty();
        }
        return checks.find(actor, id).filter(check -> check.findings().stream().anyMatch(finding -> serial.equals(finding.serial())))
                .map(check -> filings.ask(viewer, serial));
    }

    /** Keeps that the design was taken down (ADR-119); empty for a check the person does not see. */
    public Optional<Answer> recordTakedown(Viewer viewer, UUID id, TakedownView.Report report) {
        return onTakedowns(viewer, id, (check, down) -> down.record(Subject.design(check.clientId(), check.id()), check.marketplace(), report, viewer.actor().accountId()));
    }

    /** Takes back that the design was taken down; empty for a check the person does not see. */
    public Optional<Answer> undoTakedown(Viewer viewer, UUID id, UUID takedownId) {
        return onTakedowns(viewer, id, (check, down) -> down.undo(Subject.design(check.clientId(), check.id()), takedownId, viewer.actor().accountId()));
    }

    private Optional<Answer> onTakedowns(Viewer viewer, UUID id, BiFunction<Check, TakedownScreen, TakedownScreen.Said> act) {
        Actor actor = actor(viewer);
        TakedownScreen down = takedowns.getIfAvailable();
        if (down == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        Optional<Check> found = checks.find(actor, id);
        if (found.isPresent() && !down.canRecord(actor, found.get())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        return found.map(check -> {
            TakedownScreen.Said said = act.apply(check, down);
            return new Answer(said.done() ? "DONE" : "REJECTED", said.notice(), check.id().toString(), null);
        });
    }

    private PictureLooks objectsKept() {
        PictureLooks kept = looks.getIfAvailable();
        if (kept == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        return kept;
    }

    /**
     * Changes what is known of the picture of a check, while nobody can give the design to a seller; empty for a check the person does not see, 403 for one they may not
     * change.
     */
    private Optional<Answer> changed(Actor actor, UUID id, Function<Check, Answer> act) {
        return checks.find(actor, id).flatMap(seen -> answers.of(() -> checks.change(actor, seen, act)));
    }

    /** The listings of the check's project with this SKU that the person may edit; empty for a check the person does not see. */
    public Optional<Candidates> candidates(Viewer viewer, UUID id, String sku) {
        Actor actor = actor(viewer);
        try {
            return Optional.of(new Candidates(checks.candidates(actor, id, sku).stream().map(candidate -> new Candidate(candidate.listingId().toString(),
                    candidate.sku(), candidate.accountName(), candidate.marketplace().name())).toList()));
        } catch (DesignCheckException e) {
            if (e.reason() == DesignCheckException.Reason.NOT_FOUND) {
                return Optional.empty();
            }
            throw e;
        }
    }
}
