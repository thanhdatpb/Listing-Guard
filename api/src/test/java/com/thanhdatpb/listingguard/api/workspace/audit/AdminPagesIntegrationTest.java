package com.thanhdatpb.listingguard.api.workspace.audit;

import static com.thanhdatpb.listingguard.api.console.ConsoleTestSupport.signedIn;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.thanhdatpb.listingguard.api.console.ConsoleAccount;
import com.thanhdatpb.listingguard.api.console.ConsoleRole;
import com.thanhdatpb.listingguard.api.perf.CountingDataSourceConfig;
import com.thanhdatpb.listingguard.api.perf.QueryCounter;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.ProjectRole;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.TestPropertySource;

/**
 * The pages of "Quản trị" that work on the whole company (ADR-126): what waits and what is checked, everybody with their projects, the trademark data. Every client,
 * person, listing and address is synthetic.
 */
@Import(CountingDataSourceConfig.class)
@TestPropertySource(properties = {"listing-guard.app.nav.enabled=true", "listing-guard.app.web.enabled=true", "listing-guard.console.mode=workspace"})
class AdminPagesIntegrationTest extends DashboardBase {

    private static final String HOME = "/app-api/settings/admin";
    private static final String PEOPLE = "/app-api/settings/people";
    private static final String DATA = "/app-api/settings/trademark-data";
    private static final String ADD = "/app-api/settings/people/add";

    @Autowired
    private ObjectMapper json;

    private MockHttpServletResponse read(ConsoleAccount who, String path) throws Exception {
        nextRequest();
        return mvc.perform(get(path).with(signedIn(userOf(who)))).andReturn().getResponse();
    }

    private JsonNode data(ConsoleAccount who, String path) throws Exception {
        nextRequest();
        var counted = QueryCounter.count(() -> mvc.perform(get(path).with(signedIn(userOf(who)))).andReturn().getResponse());
        MockHttpServletResponse response = counted.result();
        assertThat(response.getStatus()).as(path).isEqualTo(200);
        assertThat(counted.count()).as(path + "\n" + counted.describe()).isLessThanOrEqualTo(15);
        assertThat(response.getContentAsByteArray().length).as("bytes of " + path).isLessThan(150_000);
        System.out.printf("query budget %s: %d statements, %d bytes%n", path.replaceAll("[0-9a-f-]{36}", "*"), counted.count(), response.getContentAsByteArray().length);
        return json.readTree(response.getContentAsString(StandardCharsets.UTF_8)).path("data");
    }

    private MockHttpServletResponse act(ConsoleAccount who, Map<String, String> values) throws Exception {
        nextRequest();
        MockHttpSession session = new MockHttpSession();
        String token = json.readTree(mvc.perform(get("/app-api/nav").session(session).with(signedIn(userOf(who)))).andReturn().getResponse()
                .getContentAsString(StandardCharsets.UTF_8)).path("csrfToken").asText();
        nextRequest();
        return mvc.perform(post(ADD).session(session).with(signedIn(userOf(who))).header("X-XSRF-TOKEN", token).contentType("application/json")
                .content(json.writeValueAsString(Map.of("values", values)))).andReturn().getResponse();
    }

    private JsonNode done(ConsoleAccount who, Map<String, String> values) throws Exception {
        MockHttpServletResponse response = act(who, values);
        assertThat(response.getStatus()).as(response.getContentAsString(StandardCharsets.UTF_8)).isEqualTo(200);
        return json.readTree(response.getContentAsString(StandardCharsets.UTF_8)).path("data");
    }

    private static JsonNode block(JsonNode page, String id) {
        for (JsonNode block : page.path("blocks")) {
            if (block.path("id").asText().equals(id)) {
                return block;
            }
        }
        throw new AssertionError("no block " + id + ": " + page);
    }

    /** The lines of the table of a block as text, cell by cell. */
    private static List<List<String>> lines(JsonNode page, String id) {
        List<List<String>> lines = new ArrayList<>();
        block(page, id).path("tables").get(0).path("rows").forEach(row -> {
            List<String> cells = new ArrayList<>();
            row.forEach(cell -> cells.add(cell.path("text").asText()));
            lines.add(cells);
        });
        return lines;
    }

    private static List<List<String>> linesOf(JsonNode page, ConsoleAccount person) {
        return lines(page, "people").stream().filter(line -> line.get(0).contains(person.getEmail())).map(line -> line.subList(1, line.size())).toList();
    }

    private static List<String> texts(JsonNode nodes, String field) {
        List<String> texts = new ArrayList<>();
        nodes.forEach(node -> texts.add(node.path(field).asText()));
        return texts;
    }

    private static JsonNode field(JsonNode page, String name) {
        for (JsonNode field : block(page, "add").path("forms").get(0).path("fields")) {
            if (field.path("name").asText().equals(name)) {
                return field;
            }
        }
        throw new AssertionError("no field " + name);
    }

    private static Map<String, String> put(ConsoleAccount person, UUID project, String role) {
        return Map.of("email", person.getEmail(), "project", project.toString(), "role", role);
    }

    @Test
    void onlyAnOwnerAndAnAdminOpenThePagesAndTheMenuBesideThemHasTheGroups() throws Exception {
        var w = world();
        ConsoleAccount admin = w.team().adminAccount();
        for (String path : List.of(HOME, PEOPLE, DATA)) {
            for (ConsoleAccount other : List.of(w.lead(), w.seller(), w.reviewer(), w.outsider())) {
                assertThat(read(other, path).getStatus()).as(path + " " + other.getEmail()).isEqualTo(404);
            }
            for (ConsoleAccount who : List.of(w.owner(), admin)) {
                JsonNode tabs = data(who, path).path("tabs");
                assertThat(texts(tabs, "href")).startsWith("/app/admin").contains("/app/admin/people", "/app/projects", "/app/projects/members", "/app/projects/accounts",
                        "/app/projects/watchlist", "/app/admin/trademark-data", "/app/projects/audit");
                assertThat(texts(tabs, "group").stream().distinct()).containsExactly("null", "People and access", "Projects", "Rules", "System");
            }
        }
        // the pages that were there before have the same menu, and a lead keeps the plain one
        assertThat(texts(data(w.owner(), "/app-api/settings/projects").path("tabs"), "href")).contains("/app/admin");
        assertThat(texts(data(w.lead(), "/app-api/settings/members").path("tabs"), "href")).doesNotContain("/app/admin", "/app/projects");
        assertThat(texts(data(w.lead(), "/app-api/settings/members").path("tabs"), "group")).containsOnly("null");
        assertThat(act(w.lead(), put(w.outsider(), w.alpha().id(), "SELLER")).getStatus()).isEqualTo(403);
        assertThat(act(w.outsider(), put(w.outsider(), w.alpha().id(), "LEAD")).getStatus()).isEqualTo(403);
        assertThat(projectStore.memberships(w.client(), w.outsider().getId())).isEmpty();
        assertThat(block(data(w.owner(), DATA), "catalog-operations").toString()).contains("Currently served", "Unavailable", "Project alerts configured");
    }

    @Test
    void whatWaitsIsShownUntilItIsDone() throws Exception {
        var w = world();
        assertThat(texts(block(data(w.owner(), HOME), "waiting").path("figures"), "code")).containsExactly("people", "data");
        JsonNode people = block(data(w.owner(), HOME), "waiting").path("figures").get(0);
        // the member of the team and the outsider; the admin sees every project without being in one
        assertThat(people.path("value").asText()).isEqualTo("2");
        assertThat(people.path("href").asText()).isEqualTo("/app/admin/people?show=none");

        // the shop comes with two people of the project who may import into it
        var shop = amazonShop(w, "Amazon without a file");
        serve("admin", "Unrelatedmark");
        JsonNode waiting = block(data(w.team().adminAccount(), HOME), "waiting").path("figures");
        assertThat(waiting.get(0).path("value").asText()).as("the outsider is left").isEqualTo("1");
        assertThat(waiting.toString()).as("there is data now, new or old").doesNotContain("Not in use");
        JsonNode bare = waiting.get(waiting.size() - 1);
        assertThat(bare.path("code").asText()).isEqualTo("accounts");
        assertThat(bare.path("note").asText()).isEqualTo("Amazon without a file");
        // an account that is off waits for nobody, and neither does one of a project that is off
        accounts.update(w.client(), shop.id(), shop.name(), null, shop.exportFormat(), false);
        assertThat(accounts.withoutTemplate(w.client())).isEmpty();
        accounts.update(w.client(), shop.id(), shop.name(), null, shop.exportFormat(), true);
        assertThat(accounts.withoutTemplate(w.client())).hasSize(1);
        importRows(w, shop, List.of(parent("ADM-P"), child("ADM-P-01", "ADM-P", "Red", "S1")));
        assertThat(accounts.withoutTemplate(w.client())).as("the import brought its template").isEmpty();

        projectStore.putMember(w.client(), w.alpha().id(), w.outsider().getId(), ProjectRole.REVIEWER, null);
        assertThat(texts(block(data(w.owner(), HOME), "waiting").path("figures"), "code")).doesNotContain("people", "accounts");
    }

    @Test
    void theTableOfTheChecksSaysWhatRunsHereAndNothingOfTheSettings() throws Exception {
        var w = world();
        Map<String, String> states = states(w);
        // the worker of the tests is not started: what was imported waits, and so does all that runs inside the check of a listing
        assertThat(states).containsEntry("Amazon and Etsy rules", "Not working").containsEntry("US trademarks (USPTO)", "Not working")
                .containsEntry("Watchlist", "Off").containsEntry("Text on pictures", "Off").containsEntry("Logos on pictures", "Off").containsEntry("Design check", "Off");
        assertThat(states).hasSize(15);
        serve("checks", "Unrelatedmark");
        watch(w.team(), MARK);
        assertThat(states(w)).containsEntry("US trademarks (USPTO)", "Running").containsEntry("Watchlist", "Running");

        for (String language : List.of("en", "vi")) {
            JsonNode page = data(w.owner(), HOME + "?lang=" + language);
            String text = page.path("blocks").toString();
            assertThat(text).doesNotContain("listing-guard", "http", "classpath", "2026-1", "example.test", "jdbc", "sidecar", "S-checks");
            assertThat(text.toLowerCase(java.util.Locale.ROOT)).doesNotContain("an toàn", "được phép", "safe", "allowed");
            for (JsonNode row : block(page, "checks").path("tables").get(0).path("rows")) {
                assertThat(row).hasSize(3);
                assertThat(row.get(1).path("chip").asText()).isIn("danger", "success", "neutral");
            }
        }
    }

    private Map<String, String> states(World w) throws Exception {
        Map<String, String> states = new java.util.LinkedHashMap<>();
        lines(data(w.owner(), HOME), "checks").forEach(line -> states.put(line.get(0), line.get(1)));
        return states;
    }

    @Test
    void everybodyIsInOneTableWithTheirProjectsAndTheListingsTheyAreInChargeOf() throws Exception {
        var w = world();
        var shop = amazonShop(w, "Amazon Alpha");
        family(w, shop, "ADM-A", 2);
        family(w, shop, "ADM-B", 1);
        jdbc.update("UPDATE account SET display_name = 'Minh Anh' WHERE id = ?", w.seller().getId());
        projectStore.putMember(w.client(), w.beta().id(), w.seller().getId(), ProjectRole.REVIEWER, null);
        projectStore.setMemberEnabled(w.client(), w.beta().id(), w.seller().getId(), false);
        // an owner runs every project: a membership of their own, even a paused one, is not what they may do
        projectStore.putMember(w.client(), w.beta().id(), w.owner().getId(), ProjectRole.REVIEWER, null);
        projectStore.setMemberEnabled(w.client(), w.beta().id(), w.owner().getId(), false);

        JsonNode page = data(w.owner(), PEOPLE);
        assertThat(linesOf(page, w.owner())).containsExactly(List.of("Owner", "Every project", "Lead", "Open", "0"));
        assertThat(linesOf(page, w.team().adminAccount())).containsExactly(List.of("Administrator", "Alpha", "Lead", "Open", "0"));
        assertThat(linesOf(page, w.reviewer())).containsExactly(List.of("Member", "Alpha", "Reviewer", "Open", "0"));
        assertThat(linesOf(page, w.outsider())).containsExactly(List.of("Member", "Add to a project", "—", "No project", "0"));
        assertThat(linesOf(page, w.seller())).containsExactly(List.of("Member", "Alpha", "Seller", "Open", "2"), List.of("Member", "Beta", "Reviewer", "Locked", "0"));
        assertThat(lines(page, "people").stream().map(line -> line.get(0))).contains("Minh Anh · " + w.seller().getEmail());

        // the number is the number of the list it opens
        String list = null;
        for (JsonNode row : block(page, "people").path("tables").get(0).path("rows")) {
            if (row.get(5).path("text").asText().equals("2")) {
                list = row.get(5).path("href").asText();
            }
        }
        assertThat(list).startsWith("/app/listings?tab=ALL&project=" + w.alpha().id() + "&owner=" + w.seller().getId());
        JsonNode listed = json.readTree(read(w.owner(), list.replace("/app/", "/app-api/")).getContentAsString(StandardCharsets.UTF_8)).path("data");
        assertThat(listed.path("rows")).hasSize(2);

        assertThat(console.findByClientIdOrderByEmail(w.client())).hasSize(8);
        assertThat(texts(page.path("links"), "label")).containsExactly("Everybody (8)", "No project (1)", "Locked (1)");
        assertThat(texts(page.path("links"), "current")).containsExactly("true", "false", "false");
        JsonNode without = data(w.owner(), PEOPLE + "?show=none");
        assertThat(lines(without, "people")).hasSize(1);
        assertThat(linesOf(without, w.outsider())).hasSize(1);
        assertThat(lines(data(w.owner(), PEOPLE + "?show=locked"), "people")).hasSize(2).allMatch(line -> line.get(0).contains(w.seller().getEmail()));

        // taken out of the project, a person keeps the listings until somebody moves them: the table says where they are
        projectStore.removeMember(w.client(), w.alpha().id(), w.seller().getId());
        projectStore.removeMember(w.client(), w.beta().id(), w.seller().getId());
        assertThat(linesOf(data(w.owner(), PEOPLE + "?show=none"), w.seller())).containsExactly(List.of("Member", "Add to a project", "—", "No project", "0"),
                List.of("Member", "Alpha", "—", "No longer in the project", "2"));
        assertThat(block(data(w.owner(), PEOPLE + "?show=locked"), "people").path("tables").get(0).path("empty").asText()).isEqualTo("Nobody is locked.");
        projectStore.updateProject(w.client(), w.beta().id(), "Beta", "BETA", null, false);
        projectStore.putMember(w.client(), w.beta().id(), w.outsider().getId(), ProjectRole.SELLER, null);
        assertThat(linesOf(data(w.owner(), PEOPLE), w.outsider())).containsExactly(List.of("Member", "Beta (Off)", "Seller", "Open", "0"));
        // the listings of a project that is off are still somebody's, and the list still shows them
        projectStore.updateProject(w.client(), w.alpha().id(), "Alpha", "ALPHA", null, false);
        assertThat(linesOf(data(w.owner(), PEOPLE), w.seller()).get(1)).containsExactly("Member", "Alpha (Off)", "—", "No longer in the project", "2");
        assertThat(json.readTree(read(w.owner(), list.replace("/app/", "/app-api/")).getContentAsString(StandardCharsets.UTF_8)).path("data").path("rows")).hasSize(2);

        // nobody of another client is in it
        var other = world();
        assertThat(data(other.owner(), PEOPLE).toString()).doesNotContain(w.seller().getEmail(), w.alpha().id().toString());
    }

    @Test
    void aPersonIsPutInAProjectWithTheRulesOfThePageOfTheMembers() throws Exception {
        var w = world();
        ConsoleAccount admin = w.team().adminAccount();
        JsonNode page = data(admin, PEOPLE + "?show=none&person=" + w.outsider().getId());
        assertThat(field(page, "email").path("value").asText()).as("the link beside a person starts the form with them").isEqualTo(w.outsider().getEmail());
        assertThat(texts(field(page, "email").path("options"), "value")).doesNotContain(w.owner().getEmail()).contains(admin.getEmail(), w.seller().getEmail());
        assertThat(field(page, "email").path("options").get(1).path("label").asText()).as("whoever has none comes first").endsWith("(no project)");
        assertThat(texts(field(page, "project").path("options"), "label")).containsExactly("Choose a project", "Alpha", "Beta");
        assertThat(field(page, "project").path("required").asBoolean()).isTrue();
        assertThat(texts(field(page, "role").path("options"), "value")).as("a designer has nothing to do while the design check is off")
                .containsExactly("SELLER", "REVIEWER", "LEAD");
        assertThat(texts(field(page, "role").path("options"), "hint")).allMatch(hint -> hint.endsWith("."));
        assertThat(field(data(admin, PEOPLE + "?person=" + UUID.randomUUID()), "email").path("value").asText()).isEmpty();

        Map<String, String> add = new java.util.HashMap<>(put(w.outsider(), w.beta().id(), "SELLER"));
        add.put("show", "none");
        JsonNode done = done(admin, add);
        assertThat(done.path("notice").asText()).isEqualTo(w.outsider().getEmail() + " now has the role Seller in project Beta.");
        assertThat(done.path("next").asText()).isEqualTo("/app/admin/people?show=none");
        assertThat(projectStore.memberships(w.client(), w.outsider().getId())).containsOnly(Map.entry(w.beta().id(), ProjectRole.SELLER));
        assertThat(jdbc.queryForObject("SELECT created_by FROM workspace_project_member WHERE account_id = ?", UUID.class, w.outsider().getId())).isEqualTo(admin.getId());

        // somebody who is in it changes roles, and a locked membership stays locked and says so
        projectStore.setMemberEnabled(w.client(), w.beta().id(), w.outsider().getId(), false);
        assertThat(done(w.owner(), put(w.outsider(), w.beta().id(), "REVIEWER")).path("notice").asText()).contains("Reviewer", "is locked there");
        assertThat(jdbc.queryForObject("SELECT enabled FROM workspace_project_member WHERE account_id = ?", Boolean.class, w.outsider().getId())).isFalse();

        assertThat(done(w.owner(), Map.of("email", " ", "project", w.alpha().id().toString(), "role", "SELLER")).path("error").asText()).isEqualTo("Choose a person.");
        assertThat(done(w.owner(), Map.of("email", w.outsider().getEmail(), "project", "", "role", "SELLER")).path("error").asText()).isEqualTo("Choose a project.");
        ConsoleAccount investigator = console.saveAndFlush(new ConsoleAccount("tm-" + UUID.randomUUID() + "@example.test", w.client(), ConsoleRole.TRADEMARK_REVIEWER));
        assertThat(done(w.owner(), put(investigator, w.alpha().id(), "SELLER")).path("status").asText()).isEqualTo("error");
        assertThat(done(w.owner(), put(investigator, w.alpha().id(), "REVIEWER")).path("status").asText()).isEqualTo("ok");
        assertThat(linesOf(data(w.owner(), PEOPLE), investigator)).containsExactly(List.of("Trademark reviewer", "Alpha", "Trademark reviewer", "Open", "0"));

        // another client: neither its people nor its projects can be reached; a project that is off is not offered
        var other = world();
        assertThat(done(w.owner(), put(other.outsider(), w.alpha().id(), "SELLER")).path("status").asText()).isEqualTo("error");
        assertThat(act(w.owner(), put(w.seller(), other.alpha().id(), "SELLER")).getStatus()).isEqualTo(404);
        assertThat(act(w.owner(), Map.of("email", w.seller().getEmail(), "project", "x", "role", "SELLER")).getStatus()).isEqualTo(404);
        assertThat(act(w.owner(), put(w.seller(), w.alpha().id(), "KING")).getStatus()).isEqualTo(404);
        projectStore.updateProject(w.client(), w.beta().id(), "Beta", "BETA", null, false);
        assertThat(texts(field(data(w.owner(), PEOPLE), "project").path("options"), "label")).as("one project needs no choice").containsExactly("Alpha");
        projectStore.updateProject(w.client(), w.alpha().id(), "Alpha", "ALPHA", null, false);
        JsonNode closed = block(data(w.owner(), PEOPLE), "add");
        assertThat(closed.path("forms")).isEmpty();
        assertThat(closed.path("links").get(0).path("href").asText()).isEqualTo("/app/projects");
    }

    private List<ConsoleAccount> crowd(World w, int size) {
        List<ConsoleAccount> crowd = new ArrayList<>();
        for (int i = 0; i < size; i++) {
            crowd.add(new ConsoleAccount(String.format("p%03d-%s@a-rather-long-name-of-a-company.example.test", i, UUID.randomUUID()), w.client(), ConsoleRole.MEMBER));
        }
        console.saveAllAndFlush(crowd);
        jdbc.update("UPDATE account SET display_name = 'Nguyễn Thị Minh Anh ' || substr(email, 1, 4) WHERE client_id = ? AND email LIKE 'p%'", w.client());
        return crowd;
    }

    @Test
    void aLargeCompanyIsReadInPagesWithinTheBudget() throws Exception {
        var w = world();
        // as many as the list of the form offers, everybody but the owner: the heaviest answer there is
        List<ConsoleAccount> crowd = crowd(w, 193);
        for (int i = 0; i < 130; i++) {
            projectStore.putMember(w.client(), w.alpha().id(), crowd.get(i).getId(), ProjectRole.SELLER, null);
            projectStore.putMember(w.client(), w.beta().id(), crowd.get(i).getId(), ProjectRole.SELLER, null);
        }
        assertThat(field(data(w.owner(), PEOPLE), "email").path("options")).hasSize(201);
        crowd(w, 67);
        JsonNode first = data(w.owner(), PEOPLE);
        assertThat(field(first, "email").path("type").asText()).as("a list of that many people is typed, not chosen").isEqualTo("text");
        List<String> seen = new ArrayList<>();
        String next = "/app/admin/people";
        int pages = 0;
        while (next != null) {
            JsonNode page = data(w.owner(), next.replace("/app/admin/people", PEOPLE));
            List<List<String>> lines = lines(page, "people");
            assertThat(lines.size()).isBetween(1, 100);
            seen.addAll(lines.stream().map(line -> line.get(0)).distinct().toList());
            next = null;
            for (JsonNode link : block(page, "people").path("links")) {
                if (link.path("label").asText().equals("Next")) {
                    next = link.path("href").asText();
                }
            }
            pages++;
        }
        assertThat(pages).isBetween(4, 6);
        // nobody is missing, and nobody is on two pages
        assertThat(seen).doesNotHaveDuplicates().hasSize(console.findByClientIdOrderByEmail(w.client()).size());
        assertThat(lines(data(w.owner(), PEOPLE + "?show=none&page=99"), "people")).as("a page past the last one is the last one").isNotEmpty();
        assertThat(texts(data(w.owner(), PEOPLE + "?show=none").path("links"), "label")).contains("No project (132)");
        data(w.owner(), HOME);
        // the row with the entry "Administration" is asked for on every page
        for (ConsoleAccount who : List.of(w.owner(), w.team().adminAccount())) {
            nextRequest();
            var nav = QueryCounter.count(() -> mvc.perform(get("/app-api/nav").with(signedIn(userOf(who)))).andReturn().getResponse());
            assertThat(nav.result().getStatus()).isEqualTo(200);
            assertThat(nav.count()).as(nav.describe()).isLessThanOrEqualTo(15);
        }
    }
}
