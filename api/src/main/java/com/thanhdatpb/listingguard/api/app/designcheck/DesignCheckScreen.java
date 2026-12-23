package com.thanhdatpb.listingguard.api.app.designcheck;

import com.thanhdatpb.listingguard.api.app.AppNavEnabled;
import com.thanhdatpb.listingguard.api.app.ScreenAccess;
import com.thanhdatpb.listingguard.api.app.ScreenId;
import com.thanhdatpb.listingguard.api.app.Viewer;
import com.thanhdatpb.listingguard.api.app.designcheck.DesignCheckView.Answer;
import com.thanhdatpb.listingguard.api.app.designcheck.DesignCheckView.Candidate;
import com.thanhdatpb.listingguard.api.app.designcheck.DesignCheckView.Candidates;
import com.thanhdatpb.listingguard.api.app.designcheck.DesignCheckView.Checks;
import com.thanhdatpb.listingguard.api.app.designcheck.DesignCheckView.Filter;
import com.thanhdatpb.listingguard.api.app.designcheck.DesignCheckView.Line;
import com.thanhdatpb.listingguard.api.app.designcheck.DesignCheckView.Page;
import com.thanhdatpb.listingguard.api.app.designcheck.DesignCheckView.Project;
import com.thanhdatpb.listingguard.api.app.designcheck.DesignCheckView.Row;
import com.thanhdatpb.listingguard.api.app.designcheck.DesignTasks.Missing;
import com.thanhdatpb.listingguard.api.app.designcheck.DesignTasks.Step;
import com.thanhdatpb.listingguard.api.app.designcheck.DesignTasks.Todo;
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
import com.thanhdatpb.listingguard.api.workspace.assets.ImageTextReader;
import com.thanhdatpb.listingguard.api.workspace.assets.ListingAssets;
import com.thanhdatpb.listingguard.api.workspace.designcheck.DesignCheckException;
import com.thanhdatpb.listingguard.api.workspace.designcheck.DesignChecks;
import com.thanhdatpb.listingguard.api.workspace.designcheck.DesignChecks.Check;
import com.thanhdatpb.listingguard.api.workspace.look.PictureLooks;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectAccess.DesignScope;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectPermissions.Grant;
import com.thanhdatpb.listingguard.api.workspace.takedown.TakenDownDesigns.State;
import com.thanhdatpb.listingguard.api.workspace.takedown.TakenDownDesigns.Subject;
import com.thanhdatpb.listingguard.image.look.DesignObjects;
import com.thanhdatpb.listingguard.image.ocr.ImageText;
import com.thanhdatpb.listingguard.image.upload.UploadedImage;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BiFunction;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

/**
 * "Kiểm thiết kế" (ADR-111): the list of the checks a person sees, sending a design, the page of one check, checking it again, having its picture read again
 * and attaching it to a listing. Every rule is {@link DesignChecks}'s; this class only says it in the person's words. A check the person may not see is a 404, an
 * action they may not take on one they see a 403, and a refusal they can act on (the file, the name, the text, a full listing) an answer. With the objects of
 * ADR-112 on, the level shown is the worse of the text (kept with the check) and of the picture (read with it), and the picture's answers are given here.
 */
@Service
@ConditionalOnExpression(AppNavEnabled.EXPRESSION + " && ${listing-guard.workspace.design-check.enabled:false}")
public class DesignCheckScreen {

    /** How many designs the form takes in one go. Each is a request of its own, so this is no limit of the server. */
    static final int BATCH_MAX = 20;

    private final DesignChecks checks;
    private final DesignTasks tasks;
    private final ScreenAccess screens;
    private final ConsoleMessages messages;
    private final ConsoleAccountRoles people;
    private final ObjectProvider<ImageTextReader> reader;
    private final ObjectProvider<PictureObjectsScreen> pictureObjects;
    private final ObjectProvider<PictureLooks> looks;
    private final ObjectProvider<UsptoChecks> uspto;
    private final ObjectProvider<TakedownScreen> takedowns;

    DesignCheckScreen(DesignChecks checks, DesignTasks tasks, ScreenAccess screens, ConsoleMessages messages, ConsoleAccountRoles people,
                      ObjectProvider<ImageTextReader> reader, ObjectProvider<PictureObjectsScreen> pictureObjects, ObjectProvider<PictureLooks> looks,
                      ObjectProvider<UsptoChecks> uspto, ObjectProvider<TakedownScreen> takedowns) {
        this.takedowns = takedowns;
        this.uspto = uspto;
        this.pictureObjects = pictureObjects;
        this.looks = looks;
        this.checks = checks;
        this.tasks = tasks;
        this.screens = screens;
        this.messages = messages;
        this.people = people;
        this.reader = reader;
    }

    private Actor actor(Viewer viewer) {
        if (!screens.open(viewer, ScreenId.DESIGN_CHECK)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        return viewer.actor();
    }

    private boolean readingOn() {
        return reader.getIfAvailable() != null;
    }

    private static long megabytes() {
        return UploadedImage.MAX_BYTES / (1024 * 1024);
    }

    private static long megapixels() {
        return UploadedImage.MAX_PIXELS / 1_000_000;
    }

    // ------------------------------------------------------------------ the list

    /** The checks the person sees, newest first, and the projects they may send a design to. */
    public Checks list(Viewer viewer) {
        Actor actor = actor(viewer);
        List<DesignScope> scopes = checks.scopes(actor);
        Map<UUID, DesignScope> byId = new HashMap<>();
        scopes.forEach(scope -> byId.put(scope.project().id(), scope));
        List<Check> found = checks.list(actor, null);
        Map<UUID, String> emails = found.stream().anyMatch(check -> everyone(byId.get(check.projectId()))) ? people.emails(actor.clientId()) : Map.of();
        boolean on = readingOn();
        PictureObjectsScreen objects = pictureObjects.getIfAvailable();
        Map<UUID, PictureObjectsScreen.Summary> pictures = objects == null ? Map.of() : objects.summaries(actor.clientId(), found.stream().map(Check::id).toList());
        TakedownScreen down = takedowns.getIfAvailable();
        Map<UUID, State> takenDown = down == null ? Map.of() : down.states(actor, found.stream().map(Check::id).toList());
        List<Row> rows = found.stream().map(check -> {
            PictureObjectsScreen.Summary picture = pictures.get(check.id());
            State alike = takenDown.get(check.id());
            DesignChecks.Level level = shown(check, picture == null ? null : picture.level(), alike);
            Missing missing = missing(check, on, picture == null || picture.finished(), picture != null && picture.pending(), alike);
            Step step = DesignTasks.step(level, working(missing));
            Todo todo = tasks.todo(check, picture == null ? List.of() : picture.objects(), alike);
            return new Row(check.id().toString(), check.name(), scopes.size() == 1 ? null : projectName(byId.get(check.projectId())), step.name(), level.name(),
                    tasks.label(level), tasks.why(step, todo, missing), tasks.next(step, todo), ConsoleDates.dateTime(messages, check.createdAt()),
                    uploader(byId.get(check.projectId()), check, emails));
        }).toList();
        boolean pending = on && found.stream().anyMatch(check -> check.ocrStatus() == null) || takenDown.containsValue(State.WAITING)
                || pictures.values().stream().anyMatch(PictureObjectsScreen.Summary::pending);
        return new Checks(scopes.stream().map(scope -> new Project(scope.project().id().toString(), scope.project().name(), scope.project().enabled(),
                scope.grant() == Grant.YES)).toList(), scopes.stream().anyMatch(scope -> scope.project().enabled()), megabytes(), megapixels(),
                DesignChecks.NAME_MAX, ListingContent.DESIGN_TEXT_MAX, BATCH_MAX, on, pending, objects != null, DesignChecks.LIST_LIMIT,
                rows.size() >= DesignChecks.LIST_LIMIT, filters(rows), rows);
    }

    /** The choices of the list with their counts, each there even when it holds nothing. */
    private List<Filter> filters(List<Row> rows) {
        List<Filter> filters = new ArrayList<>();
        for (Step step : Step.values()) {
            filters.add(new Filter(step.name(), messages.get("app.designcheck.filter." + step.name().toLowerCase(Locale.ROOT)),
                    (int) rows.stream().filter(row -> row.step().equals(step.name())).count()));
        }
        filters.add(new Filter("ALL", messages.get("app.designcheck.filter.all"), rows.size()));
        return filters;
    }

    /** The part of the check that did not run in full: one the machine is still at before one it cannot do. Null for a check that ran in full. */
    private static Missing missing(Check check, boolean reading, boolean looked, boolean looking, State alike) {
        if (check.ocrStatus() == null && reading) {
            return Missing.READING;
        }
        if (looking) {
            return Missing.LOOKING;
        }
        if (alike == State.WAITING) {
            return Missing.COMPARING;
        }
        return !readFull(check) ? Missing.READ : !looked ? Missing.LOOKED : alike == State.FAILED ? Missing.COMPARED : !check.complete() ? Missing.TRADEMARK : null;
    }

    private static boolean working(Missing missing) {
        return missing == Missing.READING || missing == Missing.LOOKING || missing == Missing.COMPARING;
    }

    /**
     * The level a person sees: that of the text, or a worse one of what is drawn in the picture (ADR-112; null when objects are not looked for) or of its being like
     * a design that was taken down (ADR-119; null when there is nothing to say).
     */
    private static DesignChecks.Level shown(Check check, DesignObjects.Level picture, State takenDown) {
        DesignObjects.Level alike = takenDown == null ? null : DesignObjects.Level.valueOf(TakedownScreen.level(takenDown).name());
        return DesignChecks.Level.valueOf(DesignObjects.Level.valueOf(check.level().name()).worse(picture).worse(alike).name());
    }

    private static boolean everyone(DesignScope scope) {
        return scope != null && scope.grant() == Grant.YES;
    }

    private static String projectName(DesignScope scope) {
        return scope == null ? "—" : scope.project().name();
    }

    private static String uploader(DesignScope scope, Check check, Map<UUID, String> emails) {
        return everyone(scope) && check.uploadedBy() != null ? emails.getOrDefault(check.uploadedBy(), "—") : null;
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
        boolean on = readingOn();
        boolean change = checks.canChange(actor, check);
        String status = check.ocrStatus();
        PictureObjectsScreen seen = pictureObjects.getIfAvailable();
        PictureObjectsScreen.Shown picture = seen == null ? null : seen.pictures(actor.clientId(), List.of(check.id()), change).get(check.id());
        PictureObjects objects = picture == null ? null : picture.picture();
        TakedownScreen down = takedowns.getIfAvailable();
        TakedownScreen.Alike alike = down == null ? null : down.ofDesignCheck(actor, check.id());
        State state = alike == null ? null : alike.state();
        DesignChecks.Level level = shown(check, objects == null ? null : DesignObjects.Level.valueOf(objects.level()), state);
        Missing missing = missing(check, on, picture == null || picture.finished(), objects != null && objects.pending(), state);
        boolean pending = working(missing);
        // what the USPTO says of a filing moves no level
        UsptoChecks known = uspto.getIfAvailable();
        Map<String, UsptoCheckView.Check> filings = known == null ? Map.of() : known.of(check.findings().stream().map(DesignChecks.Finding::serial).toList());
        Todo todo = tasks.todo(check, objects == null ? List.of() : objects.objects(), state);
        DesignTasks.Numbered numbered = tasks.numbered(check, todo, picture == null ? Map.of() : picture.places(),
                alike == null ? null : alike.match().message(), filings);
        Map<UUID, String> emails = everyone(scope) ? people.emails(actor.clientId()) : Map.of();
        return Optional.of(new Page(check.id().toString(), check.name(), check.projectId().toString(), projectName(scope), check.marketplace().name(),
                level.name(), tasks.label(level), check.complete(), tasks.heading(todo, DesignTasks.step(level, pending)), numbered.tasks(), numbered.marks(),
                notes(check, on, picture, alike, numbered), tasks.clear(check, todo, missing == null), status != null ? status : on ? "UNREAD" : "OFF",
                readLabel(check, on), readFull(check), ImageText.lines(check.ocrText()).stream().map(line -> new Line(line.text(), line.unsure())).toList(),
                check.typedText(), check.width(), check.height(), Math.max(1, check.bytes() / 1024), ConsoleDates.dateTime(messages, check.createdAt()),
                ConsoleDates.dateTime(messages, check.checkedAt()), uploader(scope, check, emails), pending, change,
                change && on && status != null && (!status.equals(ImageText.Status.DONE.name()) || check.readWithoutPlaces()), checks.canAttach(actor, check), objects,
                down == null ? null : down.takedowns(Subject.design(check.clientId(), check.id()), check.marketplace(), down.canRecord(actor, check)),
                alike == null ? null : alike.match()));
    }

    /** What did not run in full, each in a sentence of its own, and why marks are missing on a picture that was read before they were kept. */
    private List<String> notes(Check check, boolean on, PictureObjectsScreen.Shown picture, TakedownScreen.Alike alike, DesignTasks.Numbered numbered) {
        List<String> notes = new ArrayList<>();
        if (check.ocrStatus() == null) {
            notes.add(on ? tasks.missing(Missing.READING) : messages.get("app.designcheck.note.off"));
        } else if (!readFull(check)) {
            notes.add(messages.get("app.designcheck.note.unread"));
        } else if (!check.complete()) {
            notes.add(messages.get("app.designcheck.note.trademark"));
        }
        if (picture != null && picture.picture().pending()) {
            notes.add(tasks.missing(Missing.LOOKING));
        } else if (picture != null && !picture.finished()) {
            // not looked at, or looked at and not compared with the logos
            notes.add(picture.picture().status().equals("DONE") ? picture.picture().logoNote() : picture.picture().note());
        }
        if (alike != null && (alike.state() == State.WAITING || alike.state() == State.FAILED)) {
            notes.add(alike.match().message());
        }
        if (numbered.unplaced()) {
            notes.add(messages.get("app.picture.unplaced"));
        }
        return notes;
    }

    /** Whether the text on the picture was read in full: read, and neither failed nor cut. */
    private static boolean readFull(Check check) {
        String status = check.ocrStatus();
        return status != null && !status.equals(ImageText.Status.FAILED.name()) && !status.equals(ImageText.Status.INCOMPLETE.name());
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
    public Answer upload(Viewer viewer, String project, String name, String marketplace, String typedText, long size, byte[] bytes) {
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
                return refused("project_missing");
            }
            projectId = open.get(0).project().id();
        } else {
            try {
                projectId = UUID.fromString(project.strip());
            } catch (IllegalArgumentException e) {
                throw new ResponseStatusException(HttpStatus.NOT_FOUND);
            }
        }
        if (bytes == null || size <= 0) {
            return refused("empty");
        }
        if (size > UploadedImage.MAX_BYTES) {
            return refused("too_large");
        }
        try {
            Check made = checks.create(actor, projectId, name, chosen, typedText, bytes);
            return new Answer("DONE", messages.get("app.designcheck.done.upload"), made.id().toString(), null);
        } catch (DesignCheckException e) {
            return refusal(e);
        }
    }

    /** Checks a design again with what is served now; empty for a check the person does not see. */
    public Optional<Answer> recheck(Viewer viewer, UUID id) {
        Actor actor = actor(viewer);
        try {
            Check check = checks.recheck(actor, id);
            return Optional.of(new Answer("DONE", messages.get("app.designcheck.done.check"), check.id().toString(), null));
        } catch (DesignCheckException e) {
            return answer(e);
        }
    }

    /** Puts the picture of a check back to be read; empty for a check the person does not see. */
    public Optional<Answer> readAgain(Viewer viewer, UUID id) {
        Actor actor = actor(viewer);
        if (!readingOn()) {
            return checks.find(actor, id).map(check -> new Answer("REJECTED", messages.get("app.designcheck.note.off"), check.id().toString(), null));
        }
        try {
            Check check = checks.readAgain(actor, id);
            return Optional.of(new Answer("DONE", messages.get("app.designcheck.done.read"), check.id().toString(), null));
        } catch (DesignCheckException e) {
            return answer(e);
        }
    }

    /** Keeps the person's answers about an object of the design's picture (ADR-112); empty for a check the person does not see. */
    public Optional<Answer> answerObject(Viewer viewer, UUID id, String code, Map<String, Boolean> answers) {
        Actor actor = actor(viewer);
        PictureLooks kept = objectsKept();
        return changeable(actor, id).map(check -> switch (kept.answer(actor.clientId(), check.id(), code, answers, actor.accountId())) {
            case KEPT -> new Answer("DONE", messages.get("app.objects.done.answer"), check.id().toString(), null);
            case NOT_SEEN -> new Answer("REJECTED", messages.get("app.objects.error.not_seen"), check.id().toString(), null);
            case INCOMPLETE -> new Answer("REJECTED", messages.get("app.objects.error.incomplete"), check.id().toString(), null);
        });
    }

    /** Puts a picture that could not be looked at back in front of the job; empty for a check the person does not see. */
    public Optional<Answer> lookAgain(Viewer viewer, UUID id) {
        Actor actor = actor(viewer);
        PictureLooks kept = objectsKept();
        return changeable(actor, id).map(check -> kept.lookAgain(actor.clientId(), check.id())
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

    /** A check the person sees and may change; 403 when they see it but its project is off. */
    private Optional<Check> changeable(Actor actor, UUID id) {
        Optional<Check> found = checks.find(actor, id);
        if (found.isPresent() && !checks.canChange(actor, found.get())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        return found;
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

    /** Attaches the design to a listing; empty for a check or a listing the person does not see. */
    public Optional<Answer> attach(Viewer viewer, UUID id, UUID listingId) {
        Actor actor = actor(viewer);
        try {
            ListingAssets.Attached attached = checks.attach(actor, id, listingId);
            return Optional.of(new Answer("DONE", messages.get(attached.added() ? "app.designcheck.done.attach" : "app.designcheck.done.attached"),
                    id.toString(), listingId.toString()));
        } catch (DesignCheckException e) {
            return answer(e);
        }
    }

    private Optional<Answer> answer(DesignCheckException e) {
        if (e.reason() == DesignCheckException.Reason.NOT_FOUND) {
            return Optional.empty();
        }
        return Optional.of(refusal(e));
    }

    private Answer refusal(DesignCheckException e) {
        return switch (e.reason()) {
            case NOT_FOUND -> throw new ResponseStatusException(HttpStatus.NOT_FOUND);
            case FORBIDDEN -> throw new ResponseStatusException(HttpStatus.FORBIDDEN);
            default -> refused(e.reason().name().toLowerCase(Locale.ROOT));
        };
    }

    private Answer refused(String reason) {
        return new Answer("REJECTED", messages.get("app.designcheck.error." + reason, Long.toString(megabytes()), Long.toString(megapixels()),
                Integer.toString(DesignChecks.NAME_MAX), Integer.toString(ListingContent.DESIGN_TEXT_MAX)), null, null);
    }
}
