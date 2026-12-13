package com.thanhdatpb.listingguard.api.app.overview;

import com.thanhdatpb.listingguard.api.app.web.AppWebRoutes;
import com.thanhdatpb.listingguard.api.console.ChartModel;
import com.thanhdatpb.listingguard.api.console.ConsoleMessages;
import com.thanhdatpb.listingguard.api.console.workspace.BoardReadings;
import com.thanhdatpb.listingguard.api.console.workspace.BoardViews;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess.Actor;
import com.thanhdatpb.listingguard.api.workspace.dashboard.DashboardsEnabled;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Service;

/**
 * The board of the projects a person leads, for {@code /app/overview}. The numbers and who may read them are the console's
 * ({@link BoardReadings}); here the addresses a number opens become those of {@code /app} where the screen exists there.
 */
@Service
@DashboardsEnabled
public class OverviewScreen {

    private final BoardReadings readings;
    private final ConsoleMessages messages;
    private final Environment environment;

    OverviewScreen(BoardReadings readings, ConsoleMessages messages, Environment environment) {
        this.readings = readings;
        this.messages = messages;
        this.environment = environment;
    }

    public boolean enabled() {
        return AppWebRoutes.OVERVIEW.enabled(environment);
    }

    /** Empty: this person leads no project, or not the one named. */
    public Optional<OverviewViews.View> read(Actor actor, String project, String days) {
        return readings.read(actor, project, days).map(reading -> new OverviewViews.View(reading.title(), reading.scopeName(), reading.scope(),
                reading.options().stream().map(o -> new OverviewViews.Choice(o.value(), o.label())).toList(), reading.days(),
                BoardReadings.PERIODS.stream().map(d -> new OverviewViews.Choice(String.valueOf(d), messages.get("dash.period.days", d))).toList(),
                reading.generated(), reading.updated(), reading.partial(), reading.empty(), board(reading.board())));
    }

    private OverviewViews.Board board(BoardViews.Board board) {
        if (board == null) {
            return null;
        }
        Map<String, String> moved = moved();
        return new OverviewViews.Board(board.portfolio(), board.cards().stream().map(card -> new BoardViews.ProjectCard(card.id(), card.name(),
                        address(card.href(), moved), card.noLead(), card.disabled(), card.blocks().stream()
                        .map(block -> new BoardViews.Block(block.code(), block.title(), figures(block.figures(), moved))).toList())).toList(),
                table(board.overview(), moved), board.breakdown().stream().map(t -> table(t, moved)).toList(), board.peopleHidden(),
                figures(board.trademarkFigures(), moved), table(board.triggers(), moved), figures(board.accuracyFigures(), moved),
                table(board.reviewRules(), moved), table(board.ruleChanges(), moved), board.templateText(), table(board.templates(), moved),
                board.charts().stream().map(OverviewScreen::chart).toList(), table(board.topRules(), moved), table(board.topMarks(), moved));
    }

    /** The pages of the console a board links to that have a screen of their own. The rest stays where it is until its screen is built. */
    private Map<String, String> moved() {
        Map<String, String> moved = new LinkedHashMap<>();
        moved.put("/console/workspace/dashboard?", AppWebRoutes.OVERVIEW.path() + "?");
        if (AppWebRoutes.REVIEW.enabled(environment)) {
            moved.put("/console/workspace/review?", AppWebRoutes.REVIEW.path() + "?");
        }
        if (AppWebRoutes.EXPORT.enabled(environment)) {
            moved.put("/console/workspace/changes?", AppWebRoutes.EXPORT.path() + "/changes?");
        }
        if (AppWebRoutes.LISTINGS.enabled(environment)) {
            moved.put(BoardAddress.LIST, AppWebRoutes.LISTINGS.path() + "?");
            moved.put(BoardAddress.QUEUE, AppWebRoutes.LISTINGS.path() + "?");
        }
        return moved;
    }

    private static String address(String href, Map<String, String> moved) {
        if (href == null) {
            return null;
        }
        if (href.startsWith(BoardAddress.QUEUE) && moved.containsKey(BoardAddress.QUEUE)) {
            return BoardAddress.queue(href, moved.get(BoardAddress.QUEUE).replace("?", ""));
        }
        if (href.startsWith(BoardAddress.LIST) && moved.containsKey(BoardAddress.LIST)) {
            return BoardAddress.list(href, moved.get(BoardAddress.LIST).replace("?", ""));
        }
        return moved.entrySet().stream().filter(entry -> href.startsWith(entry.getKey())).findFirst()
                .map(entry -> entry.getValue() + href.substring(entry.getKey().length())).orElse(href);
    }

    private static List<BoardViews.Figure> figures(List<BoardViews.Figure> figures, Map<String, String> moved) {
        return figures.stream().map(f -> new BoardViews.Figure(f.code(), f.label(), f.value(), address(f.href(), moved), f.severity(), f.note()))
                .toList();
    }

    private static BoardViews.Table table(BoardViews.Table table, Map<String, String> moved) {
        if (table == null) {
            return null;
        }
        return new BoardViews.Table(table.id(), table.caption(), table.columns(), table.rows().stream()
                .map(row -> row.stream().map(c -> new BoardViews.Cell(c.text(), address(c.href(), moved), c.number(), c.chip())).toList()).toList(),
                table.empty());
    }

    private static OverviewViews.Chart chart(BoardViews.Chart chart) {
        ChartModel model = chart.model();
        return new OverviewViews.Chart(chart.id(), chart.title(), chart.lines(), model.categories(),
                model.series().stream().map(s -> new OverviewViews.Series(s.name(), s.values())).toList());
    }
}
