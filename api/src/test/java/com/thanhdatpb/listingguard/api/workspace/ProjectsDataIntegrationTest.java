package com.thanhdatpb.listingguard.api.workspace;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.thanhdatpb.listingguard.api.TestcontainersConfig;
import com.thanhdatpb.listingguard.api.client.Client;
import com.thanhdatpb.listingguard.api.client.ClientProvisioning;
import com.thanhdatpb.listingguard.api.client.ClientRepository;
import com.thanhdatpb.listingguard.api.console.ConsoleAccount;
import com.thanhdatpb.listingguard.api.console.ConsoleAccountImporter;
import com.thanhdatpb.listingguard.api.console.ConsoleAccountRepository;
import com.thanhdatpb.listingguard.api.console.ConsoleAccountRoles;
import com.thanhdatpb.listingguard.api.console.ConsoleRole;
import com.thanhdatpb.listingguard.api.trademark.watchlist.WatchlistModels.EntryInput;
import com.thanhdatpb.listingguard.api.trademark.watchlist.WatchlistService;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.SellerAccount;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ExportFormat;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.Marketplace;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectDataCommands;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectMigration;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.Brand;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.Project;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.ProjectRole;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectStore;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The data side of the projects (ADR-066): the first set-up of the projects of a client from one file (the admin job), the export and the purge of the new
 * tables, and the role OWNER that exists only while the projects are on. Everything is synthetic.
 */
@SpringBootTest(properties = {
        "listing-guard.workspace.enabled=true",
        "listing-guard.workspace.projects.enabled=true",
        "listing-guard.workspace.import-max-bytes=64KB",
        "listing-guard.workspace.max-template-bytes=64KB",
        "spring.servlet.multipart.max-file-size=25MB",
        "spring.servlet.multipart.max-request-size=60MB",
        "listing-guard.console.enabled=true",
        "listing-guard.console.base-url=https://console.example.test",
        "listing-guard.console.mail-from=noreply@example.test",
        "spring.mail.host=mail.example.test"
})
@ActiveProfiles("test")
@Import(TestcontainersConfig.class)
class ProjectsDataIntegrationTest {

    @Autowired
    ClientProvisioning provisioning;
    @Autowired
    ClientRepository clients;
    @Autowired
    ConsoleAccountRepository console;
    @Autowired
    ConsoleAccountRoles roles;
    @Autowired
    ConsoleAccountImporter importer;
    @Autowired
    ProjectStore store;
    @Autowired
    ProjectMigration migration;
    @Autowired
    WorkspaceAccounts accounts;
    @Autowired
    WatchlistService watchlists;
    @Autowired
    ObjectMapper mapper;
    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    TransactionTemplate transaction;

    @MockitoBean
    JavaMailSender mailSender;

    private Client client() {
        return provisioning.createClient("pc" + UUID.randomUUID().toString().replace("-", "").substring(0, 20));
    }

    private ConsoleAccount person(Client client, String name, ConsoleRole role) {
        return console.saveAndFlush(new ConsoleAccount(name + "-" + UUID.randomUUID().toString().substring(0, 8) + "@example.test", client.getId(), role));
    }

    private ProjectDataCommands commands() {
        return new ProjectDataCommands(clients, store, console, transaction, migration, new PrintStream(new ByteArrayOutputStream()));
    }

    // ------------------------------------------------------------------ the first set-up from a file

    @Test
    void aFileMakesTheProjectsTheirBrandsAndTheirPeopleAndASecondRunChangesNothing() {
        Client client = client();
        ConsoleAccount lead = person(client, "lead", ConsoleRole.MEMBER);
        ConsoleAccount seller = person(client, "seller", ConsoleRole.MEMBER);
        String file = """
                project,project_code,brand,brand_code,email,role
                Happy,HAPPY,Happy Tees,HT,%s,LEAD
                Happy,,Happy Mugs,,%s,seller
                Creative,,,,%s,REVIEWER
                Global,GLB,Globe,,,
                """.formatted(lead.getEmail(), seller.getEmail(), seller.getEmail());

        var dry = commands().importTable(client.getId(), file, true);
        assertThat(dry.ok()).isTrue();
        assertThat(dry.projectsCreated()).isEqualTo(3);
        assertThat(dry.brandsCreated()).isEqualTo(3);
        assertThat(dry.membersAdded()).isEqualTo(3);
        assertThat(store.projects(client.getId()).stream().map(Project::name)).as("a dry run writes nothing").doesNotContain("Happy", "Creative", "Global");

        var done = commands().importTable(client.getId(), file, false);
        assertThat(done.ok()).isTrue();
        assertThat(done.projectsCreated()).isEqualTo(3);
        assertThat(done.brandsCreated()).isEqualTo(3);
        assertThat(done.membersAdded()).isEqualTo(3);
        Project happy = store.projects(client.getId()).stream().filter(p -> p.name().equals("Happy")).findFirst().orElseThrow();
        assertThat(happy.code()).isEqualTo("HAPPY");
        assertThat(store.projects(client.getId()).stream().filter(p -> p.name().equals("Creative")).findFirst().orElseThrow().code()).isEqualTo("CREATIVE");
        assertThat(store.brands(client.getId(), happy.id())).extracting(Brand::name, Brand::code).containsExactlyInAnyOrder(
                org.assertj.core.groups.Tuple.tuple("Happy Tees", "HT"), org.assertj.core.groups.Tuple.tuple("Happy Mugs", "HAPPYMUG"));
        assertThat(store.memberships(client.getId(), lead.getId())).containsEntry(happy.id(), ProjectRole.LEAD);
        assertThat(store.memberships(client.getId(), seller.getId())).containsEntry(happy.id(), ProjectRole.SELLER).hasSize(2);

        var again = commands().importTable(client.getId(), file, false);
        assertThat(again.ok()).isTrue();
        assertThat(again.projectsCreated()).isZero();
        assertThat(again.brandsCreated()).isZero();
        assertThat(again.membersAdded()).isZero();
        assertThat(again.membersChanged()).isZero();
        assertThat(again.unchanged()).isEqualTo(4);
        // a file that changes a role changes that role
        var changed = commands().importTable(client.getId(), "project,email,role\nHappy," + seller.getEmail() + ",LEAD\n", false);
        assertThat(changed.membersChanged()).isEqualTo(1);
        assertThat(store.memberships(client.getId(), seller.getId())).containsEntry(happy.id(), ProjectRole.LEAD);
    }

    @Test
    void aFileWithAProblemIsListedLineByLineAndNothingIsWritten() {
        Client client = client();
        ConsoleAccount lead = person(client, "lead", ConsoleRole.MEMBER);
        String file = """
                project,brand,email,role
                Happy,Tees,%s,LEAD
                Happy,Tees,%s,LEAD
                ,Mugs,,
                Creative,,nobody@example.test,SELLER
                Global,,%s,BOSS
                """.formatted(lead.getEmail(), lead.getEmail(), lead.getEmail());
        var result = commands().importTable(client.getId(), file, false);
        assertThat(result.ok()).isFalse();
        assertThat(result.problems()).anySatisfy(p -> assertThat(p).startsWith("line 3: the same project, brand and e-mail are already on line 2"))
                .anySatisfy(p -> assertThat(p).startsWith("line 4: the project name is empty"))
                .anySatisfy(p -> assertThat(p).startsWith("line 6: the role 'BOSS' is not SELLER, REVIEWER or LEAD"));
        // the e-mail that is no account is found once the file itself is sound
        var unknown = commands().importTable(client.getId(), "project,email,role\nCreative,nobody@example.test,SELLER\n", false);
        assertThat(unknown.problems()).containsExactly("line 2: no console account of this client has this e-mail; create it with 'account import' first");
        assertThat(store.projects(client.getId()).stream().map(Project::name)).doesNotContain("Happy", "Creative", "Global");
        assertThat(commands().importTable(client.getId(), "project,email,role\n", false).problems()).containsExactly("the file has a header and no rows");
        assertThat(commands().importTable(client.getId(), "brand,email\nA,b@example.test\n", false).problems())
                .containsExactly("line 1: the header has no 'project' column");
    }

    @Test
    void theRoleOwnerIsGivenByTheJobsWhileTheProjectsAreOn() {
        Client client = client();
        ConsoleAccount person = person(client, "cco", ConsoleRole.MEMBER);
        assertThat(roles.ownersAllowed()).isTrue();
        assertThat(roles.setRole(person.getEmail(), ConsoleRole.OWNER)).isEqualTo(ConsoleRole.MEMBER);
        assertThat(console.findByEmail(person.getEmail()).orElseThrow().getRole()).isEqualTo(ConsoleRole.OWNER);
        var result = importer.importTable("email,role,client\nnew-" + UUID.randomUUID() + "@example.test,OWNER," + client.getName() + "\n", false, false);
        assertThat(result.ok()).isTrue();
        assertThat(result.rows().get(0).role()).isEqualTo(ConsoleRole.OWNER);
        assertThat(importer.importTable("email,role,client\nx@example.test,BOSS," + client.getName() + "\n", true, false).problems())
                .containsExactly("line 2: the role 'BOSS' is not OWNER, ADMIN or MEMBER");
    }

    // ------------------------------------------------------------------ export and purge

    @Test
    void theExportWritesTheProjectsAndThePurgeDeletesEveryNewTableInOrder() throws IOException {
        Client client = client();
        ConsoleAccount lead = person(client, "lead", ConsoleRole.MEMBER);
        Project project = store.createProject(client.getId(), "Happy", "HAPPY", "The first");
        Brand brand = store.createBrand(client.getId(), project.id(), "Happy Tees", "HT");
        store.putMember(client.getId(), project.id(), lead.getId(), ProjectRole.LEAD, null);
        store.putSetting(client.getId(), project.id(), com.thanhdatpb.listingguard.api.workspace.project.ProjectSettings.find("export.permission").orElseThrow(),
                "LEAD_ONLY", lead.getId());
        SellerAccount account = accounts.create(client.getId(), Marketplace.AMAZON, "Amazon Happy", brand.name(), ExportFormat.XLSM, project.id(), brand.id());
        watchlists.replaceProject(client.getId(), project.id(), List.of(new EntryInput("Zork", List.of("Zork Club"), List.of(25), null, "synthetic", true)), "test", null);
        store.choose(client.getId(), lead.getId(), project.id());
        store.recordTransfer(client.getId(), project.id(), lead.getId(), lead.getId(), lead.getId(), 3);
        WorkspaceDataCommands data = new WorkspaceDataCommands(jdbc, clients, mapper, transaction, new PrintStream(new ByteArrayOutputStream()));

        var counts = data.counts(client.getId());
        assertThat(counts).containsEntry("workspace_project", 1L).containsEntry("workspace_brand", 1L).containsEntry("workspace_project_member", 1L)
                .containsEntry("workspace_project_setting", 1L).containsEntry("workspace_project_watchlist", 1L).containsEntry("workspace_project_watchlist_entry", 1L)
                .containsEntry("workspace_project_pref", 1L).containsEntry("workspace_listing_transfer", 1L).containsEntry("workspace_account", 1L);

        Client row = clients.findById(client.getId()).orElseThrow();
        Path dir = Files.createTempDirectory("lg-projects-export");
        try {
            data.export(row, dir.resolve("out").toString(), false);
            JsonNode projects = mapper.readTree(Files.readString(dir.resolve("out").resolve("projects.json"), StandardCharsets.UTF_8)).path("projects");
            assertThat(projects).hasSize(1);
            JsonNode exported = projects.get(0);
            assertThat(exported.path("name").asText()).isEqualTo("Happy");
            assertThat(exported.path("settings").path("export.permission").asText()).isEqualTo("LEAD_ONLY");
            assertThat(exported.path("brands").get(0).path("code").asText()).isEqualTo("HT");
            assertThat(exported.path("members").get(0).path("email").asText()).isEqualTo(lead.getEmail());
            assertThat(exported.path("members").get(0).path("role").asText()).isEqualTo("LEAD");
            assertThat(exported.path("accounts").get(0).path("name").asText()).isEqualTo(account.name());
            assertThat(exported.path("accounts").get(0).path("brand").asText()).isEqualTo("Happy Tees");
            assertThat(exported.path("watchlist").get(0).path("mark").asText()).isEqualTo("Zork");
            assertThat(exported.path("transfers").get(0).path("listings").asInt()).isEqualTo(3);
            assertThat(Files.readString(dir.resolve("out").resolve("manifest.json"))).contains("\"projects\" : \"projects.json\"");
        } finally {
            try (var walk = Files.walk(dir)) {
                walk.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
            }
        }
        // a client that never used the projects has no file
        Client plain = client();
        Path other = Files.createTempDirectory("lg-projects-none");
        try {
            data.export(clients.findById(plain.getId()).orElseThrow(), other.resolve("out").toString(), false);
            assertThat(other.resolve("out").resolve("projects.json")).doesNotExist();
            assertThat(Files.readString(other.resolve("out").resolve("manifest.json"))).doesNotContain("projects");
        } finally {
            try (var walk = Files.walk(other)) {
                walk.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
            }
        }

        // the purge deletes the accounts before the brands and the brands before the projects, and leaves the console accounts
        data.purge(row, WorkspaceDataCommands.confirmationCode(client.getId(), data.counts(client.getId())));
        for (String table : WorkspaceDataCommandsAccess.tables()) {
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM " + table + " WHERE client_id = ?", Long.class, client.getId())).as(table).isZero();
        }
        assertThat(console.findByEmail(lead.getEmail())).isPresent();
        var tables = WorkspaceDataCommandsAccess.tables();
        assertThat(tables.indexOf("workspace_account")).isLessThan(tables.indexOf("workspace_brand"));
        assertThat(tables.indexOf("workspace_brand")).isLessThan(tables.indexOf("workspace_project"));
        assertThat(tables.indexOf("workspace_project_watchlist_entry")).isLessThan(tables.indexOf("workspace_project_watchlist"));
    }
}
