package com.thanhdatpb.listingguard.api.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.thanhdatpb.listingguard.api.app.nav.NavGroup;
import com.thanhdatpb.listingguard.api.app.nav.NavPlaces;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * What the sources of the app frame must keep (ADR-080 §1.1.4, §1.3, §3), read from the files: every page has one place in the new menu and names the product in
 * its tab title, the controllers of {@code /app-api} ask for no rule themselves, and no script of the console decides who may do what.
 */
class AppFrameSourceTest {

    private static final Path TEMPLATES = Path.of("src/main/resources/templates/console");
    private static final Path SCRIPTS = Path.of("src/main/resources/static/console");
    private static final Path APP_API = Path.of("src/main/java/com/thanhdatpb/listingguard/api/app/api");

    private static List<Path> files(Path root, String suffix) throws IOException {
        try (Stream<Path> paths = Files.walk(root)) {
            return paths.filter(path -> path.toString().endsWith(suffix)).sorted().toList();
        }
    }

    private static String read(Path path) throws IOException {
        return Files.readString(path, StandardCharsets.UTF_8);
    }

    /** The names the templates give the menu: {@code nav('x')}, or the two of a choice such as {@code nav(${...} ? 'x' : 'y')}. */
    private static Set<String> namesOfThePages() throws IOException {
        Set<String> names = new TreeSet<>();
        Pattern call = Pattern.compile("console/layout :: nav\\(([^)]*)\\)");
        for (Path template : files(TEMPLATES, ".html")) {
            Matcher matcher = call.matcher(read(template));
            while (matcher.find()) {
                String argument = matcher.group(1);
                int choice = argument.indexOf("} ?");
                Matcher quoted = Pattern.compile("'([^']*)'").matcher(choice < 0 ? argument : argument.substring(choice));
                while (quoted.find()) {
                    names.add(quoted.group(1));
                }
            }
        }
        return names;
    }

    @Test
    void everyPageBelongsToExactlyOneEntryOfTheNewMenu() throws IOException {
        Set<String> names = namesOfThePages();
        assertThat(names).contains("workspace", "workspace-queue", "watchlist", "workspace-accounts", "workspace-import", "dashboard", "");
        // one map from the name to one group: a name that is missing or left over fails here
        assertThat(new TreeSet<>(NavPlaces.pages())).isEqualTo(names);
        for (String name : names) {
            assertThat(NavPlaces.groupOf(name, "listings")).as(name).isPresent();
        }
    }

    @Test
    void thePagesNamedWorkspaceAreToldApartByTheirAddress() {
        assertThat(NavPlaces.section("/console/workspace")).isEqualTo("listings");
        assertThat(NavPlaces.section("/console/workspace/listings/x/edit")).isEqualTo("listings");
        assertThat(NavPlaces.section("/console/workspace/new")).isEqualTo("new");
        assertThat(NavPlaces.section("/console/workspace/clone")).isEqualTo("new");
        assertThat(NavPlaces.section("/console/workspace/export")).isEqualTo("export");
        assertThat(NavPlaces.section("/console/workspace/families/export/done/x")).isEqualTo("export");
        assertThat(NavPlaces.section("/console/workspace/changes/diff")).isEqualTo("changes");
        assertThat(NavPlaces.groupOf("workspace", "changes")).contains(NavGroup.EXPORT);
        assertThat(NavPlaces.groupOf("workspace", "new")).contains(NavGroup.LISTINGS);
        assertThat(NavPlaces.groupOf("review-queue", "listings")).contains(NavGroup.REVIEW);
        assertThat(NavPlaces.groupOf("review", "listings")).contains(NavGroup.ADMIN);
    }

    private static Properties messages(String name) throws IOException {
        Properties properties = new Properties();
        try (var reader = new InputStreamReader(Files.newInputStream(Path.of("src/main/resources", name)), StandardCharsets.UTF_8)) {
            properties.load(reader);
        }
        return properties;
    }

    @Test
    void everyTabTitleNamesTheProductWhileTheFrameIsOn() throws IOException {
        Properties english = messages("messages.properties");
        Properties vietnamese = messages("messages_vi.properties");
        Pattern title = Pattern.compile("<head>.*?(<title[^>]*>)", Pattern.DOTALL);
        List<String> without = new ArrayList<>();
        int pages = 0;
        for (Path template : files(TEMPLATES, ".html")) {
            Matcher head = title.matcher(read(template));
            if (!head.find()) {
                continue;
            }
            pages++;
            String element = head.group(1);
            if (element.contains("pageTitle(")) {
                continue;
            }
            Matcher key = Pattern.compile("#\\{([A-Za-z0-9._-]+)").matcher(element);
            boolean named = key.find() && english.getProperty(key.group(1), "").contains("Listing Guard")
                    && vietnamese.getProperty(key.group(1), "").contains("Listing Guard");
            if (!named) {
                without.add(template.getFileName() + " " + element);
            }
        }
        assertThat(pages).isGreaterThan(60);
        assertThat(without).as("pages whose title neither names the product nor uses layout :: pageTitle").isEmpty();
    }

    @Test
    void theJsonControllersOfTheFrameAskForNoRuleThemselves() throws IOException {
        List<Path> controllers = files(APP_API, "Controller.java");
        assertThat(controllers).isNotEmpty();
        for (Path controller : controllers) {
            assertThat(read(controller)).as(controller.getFileName().toString())
                    .doesNotContain("WorkspaceAccess", "ProjectAccess", "Environment", "SecurityContextHolder");
        }
    }

    @Test
    void theNewMenuPrintsTheViewAndAsksNothing() throws IOException {
        String nav = read(TEMPLATES.resolve("components/nav.html"));
        int from = nav.indexOf("th:fragment=\"appMenu(active)\"");
        String fragment = nav.substring(from, nav.indexOf("<!--", from));
        assertThat(fragment).doesNotContain("roleNav", "projectNav", "consoleNavigation", "#authorization", "workspaceMode");
    }

    @Test
    void noScriptOfTheConsoleDecidesByRole() throws IOException {
        for (Path script : files(SCRIPTS, ".js")) {
            if (script.toString().contains("vendor")) {
                continue;
            }
            String code = read(script);
            for (String word : List.of("OWNER", "LEAD", "SELLER", "canEdit", "isAdmin")) {
                assertThat(Pattern.compile("\\b" + word + "\\b").matcher(code).find()).as(script.getFileName() + " names " + word).isFalse();
            }
        }
    }

    @Test
    void aPageOfANumberedListCountsItsPages() {
        assertThat(Page.of(1, 50, 0).totalPages()).isEqualTo(1);
        assertThat(Page.of(2, 50, 101).totalPages()).isEqualTo(3);
        assertThatThrownBy(() -> Page.of(0, 50, 1)).isInstanceOf(IllegalArgumentException.class);
    }
}
