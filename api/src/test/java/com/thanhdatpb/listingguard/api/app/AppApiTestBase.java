package com.thanhdatpb.listingguard.api.app;

import static com.thanhdatpb.listingguard.api.console.ConsoleTestSupport.signedIn;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.thanhdatpb.listingguard.api.TestcontainersConfig;
import com.thanhdatpb.listingguard.api.console.ConsoleLocaleResolver;
import com.thanhdatpb.listingguard.api.console.ConsoleUser;
import jakarta.servlet.http.Cookie;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.web.context.request.RequestContextHolder;

/**
 * What the tests of {@code /app-api} share: the console with every part of the workspace on, in a zone that is not UTC, and one synthetic client whose ids are
 * fixed, so a sample answer can be kept in a file.
 */
@SpringBootTest(properties = {
        "listing-guard.app.nav.enabled=true",
        "listing-guard.console.enabled=true",
        "listing-guard.console.mode=workspace",
        "listing-guard.console.time-zone=Asia/Ho_Chi_Minh",
        "listing-guard.console.base-url=https://console.example.test",
        "listing-guard.console.mail-from=noreply@example.test",
        "spring.mail.host=mail.example.test",
        "listing-guard.workspace.enabled=true",
        "listing-guard.workspace.projects.enabled=true",
        "listing-guard.workspace.rule-profiles.enabled=true",
        "listing-guard.workspace.listing-page.enabled=true",
        "listing-guard.workspace.families.enabled=true",
        "listing-guard.workspace.families.variations.enabled=true",
        "listing-guard.workspace.queue.enabled=true",
        "listing-guard.workspace.dashboards.enabled=true",
        "listing-guard.workspace.dashboards.auto-refresh=false",
        "listing-guard.workspace.audit.enabled=true",
        "listing-guard.workspace.audit.auto-start=false",
        "spring.servlet.multipart.max-file-size=25MB",
        "spring.servlet.multipart.max-request-size=60MB"
})
@ActiveProfiles("test")
@AutoConfigureMockMvc
@Import(TestcontainersConfig.class)
abstract class AppApiTestBase {

    static final UUID CLIENT = id("c000");
    static final UUID ALPHA = id("a000");
    static final UUID BETA = id("b000");

    /** The people of the sample client: the name is the start of the e-mail address. */
    static final Map<String, String> PEOPLE = new LinkedHashMap<>();

    static {
        PEOPLE.put("owner", "OWNER");
        PEOPLE.put("lead", "MEMBER");
        PEOPLE.put("seller", "MEMBER");
        PEOPLE.put("reviewer", "MEMBER");
        PEOPLE.put("admin", "ADMIN");
        PEOPLE.put("adminlead", "ADMIN");
        PEOPLE.put("outsider", "MEMBER");
    }

    final ObjectMapper json = new ObjectMapper();

    @Autowired
    MockMvc mvc;
    @Autowired
    JdbcTemplate jdbc;
    @MockitoBean
    JavaMailSender mailSender;

    private static UUID id(String end) {
        return UUID.fromString("00000000-0000-4000-8000-00000000" + end);
    }

    static UUID account(String name) {
        return id("e00" + PEOPLE.keySet().stream().toList().indexOf(name));
    }

    static ConsoleUser user(String name) {
        return new ConsoleUser("contract-" + name + "@example.test", CLIENT);
    }

    @BeforeEach
    void sampleClient() {
        jdbc.update("INSERT INTO client (id, name) VALUES (?, 'appapicontract') ON CONFLICT DO NOTHING", CLIENT);
        PEOPLE.forEach((name, role) -> jdbc.update("INSERT INTO account (id, email, client_id, role) VALUES (?, ?, ?, ?) ON CONFLICT DO NOTHING",
                account(name), user(name).email(), CLIENT, role));
        // a test that set a password by link raised the epoch of the account (ADR-108); the next test signs in under epoch 0
        jdbc.update("UPDATE account SET session_epoch = 0 WHERE client_id = ?", CLIENT);
        project(ALPHA, "Alpha", "ALPHA");
        project(BETA, "Beta", "BETA");
        member(ALPHA, "lead", "LEAD");
        member(ALPHA, "seller", "SELLER");
        member(ALPHA, "reviewer", "REVIEWER");
        member(ALPHA, "adminlead", "LEAD");
        RequestContextHolder.resetRequestAttributes();
    }

    private void project(UUID project, String name, String code) {
        jdbc.update("INSERT INTO workspace_project (id, client_id, name, code, description, enabled, created_at, updated_at) "
                + "VALUES (?, ?, ?, ?, NULL, TRUE, now(), now()) ON CONFLICT DO NOTHING", project, CLIENT, name, code);
    }

    private void member(UUID project, String name, String role) {
        jdbc.update("INSERT INTO workspace_project_member (client_id, project_id, account_id, role, created_at, created_by) VALUES (?, ?, ?, ?, now(), NULL) "
                + "ON CONFLICT DO NOTHING", CLIENT, project, account(name), role);
    }

    MvcResult me(ConsoleUser who, String language) throws Exception {
        RequestContextHolder.resetRequestAttributes();
        return mvc.perform(get("/app-api/me").with(signedIn(who)).cookie(new Cookie(ConsoleLocaleResolver.COOKIE, language))).andReturn();
    }

    JsonNode body(MvcResult result) throws Exception {
        return json.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8));
    }
}
