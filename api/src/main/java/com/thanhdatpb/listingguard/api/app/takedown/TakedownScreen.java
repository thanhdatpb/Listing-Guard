package com.thanhdatpb.listingguard.api.app.takedown;

import com.thanhdatpb.listingguard.api.app.takedown.TakedownView.Choice;
import com.thanhdatpb.listingguard.api.app.takedown.TakedownView.Entry;
import com.thanhdatpb.listingguard.api.app.takedown.TakedownView.Match;
import com.thanhdatpb.listingguard.api.app.takedown.TakedownView.Takedowns;
import com.thanhdatpb.listingguard.api.console.ConsoleDates;
import com.thanhdatpb.listingguard.api.console.ConsoleMessages;
import com.thanhdatpb.listingguard.api.console.workspace.WorkspaceAuditViews;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess.Actor;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.Marketplace;
import com.thanhdatpb.listingguard.api.workspace.designcheck.DesignChecks;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectPermissions.Operation;
import com.thanhdatpb.listingguard.api.workspace.takedown.TakenDownDesigns;
import com.thanhdatpb.listingguard.api.workspace.takedown.TakenDownDesigns.Compared;
import com.thanhdatpb.listingguard.api.workspace.takedown.TakenDownDesigns.Reason;
import com.thanhdatpb.listingguard.api.workspace.takedown.TakenDownDesigns.Recording;
import com.thanhdatpb.listingguard.api.workspace.takedown.TakenDownDesigns.State;
import com.thanhdatpb.listingguard.api.workspace.takedown.TakenDownDesigns.Subject;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/**
 * "Đã bị gỡ" on the pictures of a listing and on a design check (ADR-119). Who may say it is {@link Operation#RECORD_TAKEDOWN}: a lead of the project, or an
 * owner. Whoever sees a picture sees that it is like one taken down and on what day; the way to that one is shown only to a person who may see it. The caller
 * has already found the listing or the check for the person.
 */
@Component
@ConditionalOnBooleanProperty("listing-guard.workspace.takedowns.enabled")
public class TakedownScreen {

    /** What saying it, or taking it back, came to, in words. */
    public record Said(boolean done, String notice) {
    }

    private final TakenDownDesigns designs;
    private final WorkspaceAccess access;
    private final ObjectProvider<DesignChecks> checks;
    private final ConsoleMessages messages;
    private final Clock clock;

    TakedownScreen(TakenDownDesigns designs, WorkspaceAccess access, ObjectProvider<DesignChecks> checks, ConsoleMessages messages, Clock clock) {
        this.designs = designs;
        this.access = access;
        this.checks = checks;
        this.messages = messages;
        this.clock = clock;
    }

    // ------------------------------------------------------------------ who

    public boolean canRecord(Actor actor, Listing listing) {
        return access.can(actor, Operation.RECORD_TAKEDOWN, listing.accountId(), listing.ownerAccountId());
    }

    public boolean canRecord(Actor actor, DesignChecks.Check check) {
        return access.projects() != null && access.projects().can(actor, Operation.RECORD_TAKEDOWN, check.projectId(), null);
    }

    // ------------------------------------------------------------------ what was said

    public Takedowns takedowns(Subject subject, Marketplace marketplace, boolean canRecord) {
        List<TakenDownDesigns.Entry> entries = designs.history(subject);
        // the name of a colleague only for a person who may record too: a designer sees no other person of the project
        return new Takedowns(canRecord, marketplace.name(), today().toString(), TakenDownDesigns.NOTE_MAX,
                Stream.of(Reason.values()).map(reason -> new Choice(reason.name(), label(reason))).toList(),
                entries.stream().map(entry -> new Entry(entry.id().toString(),
                        messages.get("app.takedown.facts", market(entry.marketplace()), day(entry.takenDownOn()), label(entry.reason())), entry.note(),
                        entry.pictures() == 0 ? messages.get("app.takedown.compared.none") : messages.get("app.takedown.compared", Integer.toString(entry.pictures())),
                        by("app.takedown.recorded", "app.takedown.recorded.by", entry.recordedAt(), canRecord ? entry.recordedBy() : null),
                        entry.undoneAt() == null ? null
                                : by("app.takedown.undone", "app.takedown.undone.by", entry.undoneAt(), canRecord ? entry.undoneBy() : null))).toList());
    }

    /** Beside each picture of the form for a listing: in how many other listings of the client the same file is used, a count and nothing of them. */
    public Map<UUID, String> elsewhere(Listing listing) {
        Map<UUID, String> said = new HashMap<>();
        designs.elsewhere(listing.clientId(), listing.id()).forEach((picture, listings) -> said.put(picture, messages.get("app.takedown.elsewhere", Integer.toString(listings))));
        return said;
    }

    private String by(String key, String withPerson, Instant at, String email) {
        String when = ConsoleDates.dateTime(messages, at);
        return email == null ? messages.get(key, when) : messages.get(withPerson, when, email);
    }

    private String label(Reason reason) {
        return messages.get("app.takedown.reason." + reason.name().toLowerCase(Locale.ROOT));
    }

    private static String market(Marketplace marketplace) {
        return marketplace == Marketplace.ETSY ? "Etsy" : "Amazon";
    }

    private String day(LocalDate day) {
        return DateTimeFormatter.ofPattern(messages.get("format.date"), LocaleContextHolder.getLocale()).format(day);
    }

    private LocalDate today() {
        return LocalDate.ofInstant(clock.instant(), messages.zone());
    }

    /** Keeps what a person said; the caller has asked {@link #canRecord}. */
    public Said record(Subject subject, Marketplace own, TakedownView.Report report, UUID accountId) {
        Reason reason;
        Marketplace marketplace;
        try {
            reason = Reason.valueOf(Objects.toString(report.reason(), "").strip().toUpperCase(Locale.ROOT));
            marketplace = report.marketplace() == null || report.marketplace().isBlank() ? own
                    : Marketplace.valueOf(report.marketplace().strip().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        LocalDate date;
        try {
            date = LocalDate.parse(Objects.toString(report.date(), "").strip());
        } catch (DateTimeParseException e) {
            date = null;
        }
        Recording came = designs.record(subject, new TakenDownDesigns.Report(reason, date, marketplace, report.note()), report.pictures(), accountId, today());
        return came == Recording.DONE ? new Said(true, messages.get("app.takedown.done.record"))
                : new Said(false, messages.get("app.takedown.error." + came.name().toLowerCase(Locale.ROOT), Integer.toString(TakenDownDesigns.NOTE_MAX)));
    }

    /** Takes one line back; the caller has asked {@link #canRecord}. */
    public Said undo(Subject subject, UUID takedownId, UUID accountId) {
        return designs.undo(subject, takedownId, accountId) ? new Said(true, messages.get("app.takedown.done.undo"))
                : new Said(false, messages.get("app.takedown.error.undone"));
    }

    // ------------------------------------------------------------------ pictures like one taken down

    /** The pictures of a listing that are, or look like, one taken down, or that could not be compared yet; the others are not in the map. */
    public Map<UUID, Match> ofListing(Actor actor, UUID listingId) {
        return matches(actor, designs.ofListing(actor.clientId(), listingId), listingId);
    }

    /**
     * What the picture of a design check came to against the designs that were taken down, never {@link State#CLEAR}. {@code entry} tells the one it is like from any
     * other, so that what a person wrote about one counts for no other; null while it is like none.
     */
    public record Likeness(State state, String entry) {

        private static Likeness of(Compared compared) {
            return new Likeness(compared.state(), !compared.alike() ? null
                    : (compared.listingId() != null ? compared.listingId() : compared.designCheckId()) + " " + compared.takenDownOn());
        }
    }

    /** What the picture of a design check came to, and how it is said. */
    public record Alike(Likeness likeness, Match match) {
    }

    /** The same for one design check; null when there is nothing to say. */
    public Alike ofDesignCheck(Actor actor, UUID checkId) {
        Compared compared = designs.ofDesignChecks(actor.clientId(), List.of(checkId)).get(checkId);
        return compared == null || compared.state() == State.CLEAR ? null
                : new Alike(Likeness.of(compared), matches(actor, List.of(compared), checkId).get(checkId));
    }

    /** What the pictures of design checks came to, for a list: one statement. A check that is not in the map has nothing to say. */
    public Map<UUID, Likeness> likenesses(Actor actor, Collection<UUID> checkIds) {
        Map<UUID, Likeness> likenesses = new HashMap<>();
        designs.ofDesignChecks(actor.clientId(), checkIds).forEach((id, compared) -> {
            if (compared.state() != State.CLEAR) {
                likenesses.put(id, Likeness.of(compared));
            }
        });
        return likenesses;
    }

    /** The level a state brings with it: the same picture is to be fixed first, any other to look at. */
    public static DesignChecks.Level level(State state) {
        return state == State.SAME ? DesignChecks.Level.FIX : DesignChecks.Level.WATCH;
    }

    private Map<UUID, Match> matches(Actor actor, Collection<Compared> compared, UUID here) {
        Set<UUID> listings = subjects(compared, Compared::listingId, here);
        Set<UUID> designChecks = subjects(compared, Compared::designCheckId, here);
        Set<UUID> open = listings.isEmpty() ? Set.of() : access.listings(actor, listings).values().stream().filter(listing -> listing.deletedAt() == null)
                .map(Listing::id).collect(Collectors.toSet());
        DesignChecks service = designChecks.isEmpty() ? null : checks.getIfAvailable();
        Set<UUID> seen = service == null ? Set.of() : service.seen(actor, designChecks);
        Map<UUID, Match> matches = new HashMap<>();
        for (Compared one : compared) {
            if (one.state() == State.CLEAR) {
                continue;
            }
            String message = one.alike() ? WorkspaceAuditViews.takenDown(messages, one.state() == State.SAME, one.takenDownOn())
                    : messages.get(one.state() == State.WAITING ? "app.takedown.waiting" : "app.takedown.failed");
            String href = one.listingId() != null && open.contains(one.listingId()) ? "/listings/" + one.listingId()
                    : one.designCheckId() != null && seen.contains(one.designCheckId()) ? "/design-check/" + one.designCheckId() : null;
            DesignChecks.Level level = level(one.state());
            matches.put(one.pictureId(), new Match(level.name(), messages.get("app.level." + level.name().toLowerCase(Locale.ROOT)), message, href));
        }
        return matches;
    }

    private static Set<UUID> subjects(Collection<Compared> compared, java.util.function.Function<Compared, UUID> subject, UUID here) {
        return compared.stream().map(subject).filter(id -> id != null && !id.equals(here)).collect(Collectors.toSet());
    }
}
