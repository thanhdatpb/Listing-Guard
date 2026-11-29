package com.thanhdatpb.listingguard.api.workspace;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.thanhdatpb.listingguard.api.TestcontainersConfig;
import com.thanhdatpb.listingguard.api.client.Client;
import com.thanhdatpb.listingguard.api.client.ClientProvisioning;
import com.thanhdatpb.listingguard.api.client.ClientRepository;
import com.thanhdatpb.listingguard.api.console.ConsoleAccount;
import com.thanhdatpb.listingguard.api.console.ConsoleAccountRepository;
import com.thanhdatpb.listingguard.api.console.ConsoleRole;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess.Actor;
import com.thanhdatpb.listingguard.api.workspace.profile.RuleCatalog;
import com.thanhdatpb.listingguard.api.workspace.profile.RuleProfileService;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.Project;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectStore;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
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

/** The data side of the rule profiles (ADR-067 §9): the export writes the profile of a project and the purge deletes the four new tables in order. Synthetic data only. */
@SpringBootTest(properties = {
        "listing-guard.workspace.enabled=true",
        "listing-guard.workspace.projects.enabled=true",
        "listing-guard.workspace.rule-profiles.enabled=true",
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
class RuleProfilesDataIntegrationTest {

    private static final String TITLE_LENGTH = RuleCatalog.key("listing-rules", "ETSY", "title_length");

    @Autowired
    ClientProvisioning provisioning;
    @Autowired
    ClientRepository clients;
    @Autowired
    ConsoleAccountRepository console;
    @Autowired
    ProjectStore store;
    @Autowired
    RuleProfileService service;
    @Autowired
    ObjectMapper mapper;
    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    TransactionTemplate transaction;

    @MockitoBean
    JavaMailSender mailSender;

    @Test
    void theExportWritesTheProfileAndThePurgeDeletesTheFourTablesBeforeTheProject() throws IOException {
        Client client = provisioning.createClient("rp" + UUID.randomUUID().toString().replace("-", "").substring(0, 20));
        ConsoleAccount owner = console.saveAndFlush(new ConsoleAccount("owner-" + UUID.randomUUID() + "@example.test", client.getId(), ConsoleRole.OWNER));
        Actor actor = new Actor(owner.getId(), client.getId(), owner.getEmail(), false, ConsoleRole.OWNER);
        Project project = store.createProject(client.getId(), "Happy", "HAPPY", null);
        service.setLevel(actor, project.id(), TITLE_LENGTH, "WARNING", "Happy writes long titles");
        service.addAllowed(actor, project.id(), "Qualmark", "Our own brand");
        WorkspaceDataCommands data = new WorkspaceDataCommands(jdbc, clients, mapper, transaction, new PrintStream(new ByteArrayOutputStream()));

        var counts = data.counts(client.getId());
        assertThat(counts).containsEntry("workspace_rule_profile", 1L).containsEntry("workspace_rule_allow", 1L).containsEntry("workspace_rule_event", 3L);
        assertThat(counts.get("workspace_rule_level")).isPositive();

        Client row = clients.findById(client.getId()).orElseThrow();
        Path dir = Files.createTempDirectory("lg-profile-export");
        try {
            data.export(row, dir.resolve("out").toString(), false);
            JsonNode profile = mapper.readTree(Files.readString(dir.resolve("out").resolve("projects.json"), StandardCharsets.UTF_8)).path("projects").get(0)
                    .path("ruleProfile");
            assertThat(profile.path("version").asInt()).isEqualTo(3);
            assertThat(profile.path("levels").path(TITLE_LENGTH).path("level").asText()).isEqualTo("WARNING");
            assertThat(profile.path("levels").path(TITLE_LENGTH).path("reason").asText()).isEqualTo("Happy writes long titles");
            assertThat(profile.path("allowlist").get(0).path("mark").asText()).isEqualTo("Qualmark");
            assertThat(profile.path("allowlist").get(0).path("by").asText()).isEqualTo(owner.getEmail());
            assertThat(profile.path("events")).hasSize(3);
            assertThat(profile.path("events").get(2).path("kind").asText()).isEqualTo("ALLOW_ADD");
        } finally {
            try (var walk = Files.walk(dir)) {
                walk.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
            }
        }

        data.purge(row, WorkspaceDataCommands.confirmationCode(client.getId(), data.counts(client.getId())));
        for (String table : WorkspaceDataCommandsAccess.tables()) {
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM " + table + " WHERE client_id = ?", Long.class, client.getId())).as(table).isZero();
        }
        var tables = WorkspaceDataCommandsAccess.tables();
        for (String table : java.util.List.of("workspace_rule_event", "workspace_rule_allow", "workspace_rule_level", "workspace_rule_profile")) {
            assertThat(tables.indexOf(table)).as(table).isLessThan(tables.indexOf("workspace_project"));
        }
        assertThat(tables.indexOf("workspace_rule_profile")).isGreaterThan(tables.indexOf("workspace_rule_level"));
        assertThat(console.findByEmail(owner.getEmail())).isPresent();
    }
}
