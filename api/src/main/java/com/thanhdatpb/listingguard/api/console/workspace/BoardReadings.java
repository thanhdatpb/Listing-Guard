package com.thanhdatpb.listingguard.api.console.workspace;

import com.thanhdatpb.listingguard.api.console.ConsoleDates;
import com.thanhdatpb.listingguard.api.console.ConsoleMessages;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess.Actor;
import com.thanhdatpb.listingguard.api.workspace.dashboard.DashboardReader;
import com.thanhdatpb.listingguard.api.workspace.dashboard.DashboardRefresher;
import com.thanhdatpb.listingguard.api.workspace.dashboard.DashboardsEnabled;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectAccess;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.Project;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.ProjectRole;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Component;

/**
 * Which board a person may read, and its content (ADR-074). A board is of the projects the person leads (an OWNER leads every one): without
 * such a project, or for a project they do not lead, there is none, so nobody learns that a project exists. The page of the console and the
 * screen of {@code /app} read the same one.
 */
@Component
@DashboardsEnabled
public class BoardReadings {

    private static final Logger log = LoggerFactory.getLogger(BoardReadings.class);
    /** The periods a board offers, in days; any other value is the middle one. */
    public static final List<Integer> PERIODS = List.of(7, 30, 90);
    private static final String ALL = "all";

    private final WorkspaceAccess access;
    private final BoardAssembler assembler;
    private final DashboardReader reader;
    private final DashboardRefresher refresher;
    private final ConsoleMessages messages;
    private final Clock clock;

    BoardReadings(WorkspaceAccess access, BoardAssembler assembler, DashboardReader reader, DashboardRefresher refresher, ConsoleMessages messages,
                  Clock clock) {
        this.access = access;
        this.assembler = assembler;
        this.reader = reader;
        this.refresher = refresher;
        this.messages = messages;
        this.clock = clock;
    }

    /** One entry of the project picker. */
    public record Choice(String value, String label) {
    }

    /**
     * @param scope   {@code all} or the id of the one project shown
     * @param first   the name of the first project shown
     * @param options every project the person leads, with "all" first; empty when there is one
     * @param board   null when it could not be read
     */
    public record Reading(String scope, boolean portfolio, String title, String scopeName, String first, List<Choice> options, int days,
                          String generated, String updated, String partial, boolean empty, BoardViews.Board board) {

        public boolean failed() {
            return board == null;
        }
    }

    public Optional<Reading> read(Actor actor, String requested, String daysText) {
        ProjectAccess rules = access.projects();
        if (rules == null) {
            return Optional.empty();
        }
        List<Project> led = rules.visibleProjects(actor).stream()
                .filter(p -> rules.roleIn(actor, p.id()).filter(role -> role == ProjectRole.LEAD).isPresent()).toList();
        if (led.isEmpty()) {
            return Optional.empty();
        }
        String asked = requested == null ? "" : requested.strip();
        boolean named = !asked.isEmpty() && !ALL.equalsIgnoreCase(asked);
        if (named && led.stream().noneMatch(p -> p.id().toString().equalsIgnoreCase(asked))) {
            return Optional.empty();
        }
        // a board opens on everything the person leads unless the address names one project: nothing is remembered, so the menu always opens the whole picture
        UUID selected = named ? UUID.fromString(asked) : led.size() == 1 ? led.get(0).id() : null;
        // all of them: the ones that work; a project switched off is read on its own board
        List<Project> shown = selected != null ? led.stream().filter(p -> p.id().equals(selected)).toList()
                : led.stream().filter(Project::enabled).toList();
        if (shown.isEmpty()) {
            shown = led;
        }
        boolean portfolio = selected == null;
        int days = period(daysText);
        List<Choice> options = new ArrayList<>();
        if (led.size() > 1) {
            options.add(new Choice(ALL, messages.get("project.scope.all")));
            led.forEach(p -> options.add(new Choice(p.id().toString(), p.name())));
        }
        String first = shown.get(0).name();
        String title = portfolio ? messages.get("dash.title.portfolio") : messages.get("dash.title.project", first);
        String updated = null;
        String partial = null;
        boolean empty = false;
        BoardViews.Board board = null;
        try {
            List<UUID> ids = shown.stream().map(Project::id).toList();
            DashboardReader.Freshness freshness = reader.freshness(actor.clientId(), ids);
            if (!freshness.complete()) {
                refresher.askAgain(actor.clientId());
                partial = messages.get("dash.partial", freshness.counted(), freshness.accounts());
            }
            updated = freshness.oldest() == null ? messages.get("dash.updated.never")
                    : messages.get("dash.updated", ConsoleDates.dateTime(messages, freshness.oldest()));
            empty = freshness.accounts() == 0;
            board = assembler.board(actor, shown, days, portfolio, freshness.led());
        } catch (DataAccessException e) {
            // the page says so in a sentence and offers to try again; nothing of the failure reaches the reader, and no value of a statement the log
            log.warn("A board of client {} could not be read ({})", actor.clientId(), e.getClass().getSimpleName());
        }
        return Optional.of(new Reading(selected == null ? ALL : selected.toString(), portfolio, title,
                portfolio ? messages.get("project.scope.all") : first, first, options, days,
                messages.get("dash.report.generated", ConsoleDates.dateTime(messages, clock.instant())), updated, partial, empty, board));
    }

    private static int period(String text) {
        for (int days : PERIODS) {
            if (String.valueOf(days).equals(text)) {
                return days;
            }
        }
        return 30;
    }
}
