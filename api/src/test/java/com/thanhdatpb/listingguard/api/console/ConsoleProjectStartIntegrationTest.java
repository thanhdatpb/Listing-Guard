package com.thanhdatpb.listingguard.api.console;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.verify;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.thanhdatpb.listingguard.api.TestcontainersConfig;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/** "You are in n projects" (UX-7): asked once, after signing in, of a member who never chose one. */
@SpringBootTest(properties = {
        "listing-guard.console.enabled=true",
        "listing-guard.console.mode=workspace",
        "listing-guard.console.base-url=https://console.example.test",
        "listing-guard.console.mail-from=noreply@example.test",
        "spring.mail.host=mail.example.test",
        "listing-guard.workspace.enabled=true",
        "listing-guard.workspace.projects.enabled=true",
        "spring.servlet.multipart.max-file-size=25MB",
        "spring.servlet.multipart.max-request-size=60MB"
})
@ActiveProfiles("test")
@AutoConfigureMockMvc
@Import(TestcontainersConfig.class)
class ConsoleProjectStartIntegrationTest {

    @Autowired
    MockMvc mvc;
    @Autowired
    JdbcTemplate jdbc;
    @MockitoBean
    JavaMailSender mailSender;

    private UUID client;
    private UUID first;

    @BeforeEach
    void aClientWithTwoProjects() {
        jdbc.update("DELETE FROM console_login_rate_limit");
        client = UUID.randomUUID();
        jdbc.update("INSERT INTO client (id, name) VALUES (?, ?)", client, "start-" + client.toString().substring(0, 8));
        first = project("Alpha", "ALPHA");
        project("Beta", "BETA");
    }

    @Test
    void aMemberOfTwoProjectsChoosesOnceAndIsNotAskedAgain() throws Exception {
        String email = person("MEMBER", 2);

        MockHttpSession session = signIn(email);
        mvc.perform(get("/console").session(session)).andExpect(status().is3xxRedirection())
                .andExpect(header().string("Location", "/console/start"));
        String page = mvc.perform(get("/console/start").session(session)).andExpect(status().isOk()).andReturn().getResponse()
                .getContentAsString(StandardCharsets.UTF_8);
        assertThat(page).contains("You are in 2 projects").contains("Alpha").contains("Beta").contains("name=\"_csrf\"");
        assertThat(Pattern.compile("<button type=\"submit\" class=\"lg-btn lg-btn--primary\"").matcher(page).results()).hasSize(1);

        mvc.perform(post("/console/start").session(session).param("project", first.toString())).andExpect(status().isForbidden());
        mvc.perform(post("/console/start").session(session).with(csrf()).param("project", UUID.randomUUID().toString()))
                .andExpect(status().isNotFound());
        mvc.perform(post("/console/start").session(session).with(csrf()).param("project", first.toString()))
                .andExpect(status().is3xxRedirection()).andExpect(header().string("Location", "/console"));

        assertThat(landing(signIn(email))).isNotEqualTo("/console/start");
        mvc.perform(get("/console/start").session(session)).andExpect(status().is3xxRedirection())
                .andExpect(header().string("Location", "/console"));
    }

    @Test
    void theQuestionIsAskedOnlyOnTheWayIn() throws Exception {
        MockHttpSession session = signIn(person("MEMBER", 2));
        assertThat(landing(session)).isEqualTo("/console/start");

        assertThat(landing(session)).isNotEqualTo("/console/start");
    }

    @Test
    void aMemberOfOneProjectAndAnOwnerAreNotAsked() throws Exception {
        assertThat(landing(signIn(person("MEMBER", 1)))).isNotEqualTo("/console/start");
        assertThat(landing(signIn(person("OWNER", 0)))).isNotEqualTo("/console/start");
    }

    private String landing(MockHttpSession session) throws Exception {
        return mvc.perform(get("/console").session(session)).andReturn().getResponse().getRedirectedUrl();
    }

    private MockHttpSession signIn(String email) throws Exception {
        MockHttpSession session = new MockHttpSession();
        jdbc.update("DELETE FROM console_login_rate_limit");
        mvc.perform(post("/login").session(session).with(csrf()).param("email", email)).andExpect(status().isOk());
        ArgumentCaptor<SimpleMailMessage> mail = ArgumentCaptor.forClass(SimpleMailMessage.class);
        verify(mailSender, atLeastOnce()).send(mail.capture());
        Matcher token = Pattern.compile("token=([A-Za-z0-9_-]{43})").matcher(mail.getValue().getText());
        assertThat(token.find()).isTrue();
        MvcResult signedIn = mvc.perform(post("/login/verify").session(session).with(csrf()).param("token", token.group(1)))
                .andExpect(status().is3xxRedirection()).andReturn();
        assertThat(signedIn.getResponse().getRedirectedUrl()).isEqualTo("/console");
        return session;
    }

    private UUID project(String name, String code) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO workspace_project (id, client_id, name, code, description, enabled, created_at, updated_at) "
                + "VALUES (?, ?, ?, ?, NULL, TRUE, now(), now())", id, client, name, code);
        return id;
    }

    /** A new account of the client, a seller in the first {@code projects} of its projects. */
    private String person(String role, int projects) {
        UUID account = UUID.randomUUID();
        String email = "start-" + account + "@example.test";
        jdbc.update("INSERT INTO account (id, email, client_id, role) VALUES (?, ?, ?, ?)", account, email, client, role);
        jdbc.queryForList("SELECT id FROM workspace_project WHERE client_id = ? ORDER BY name LIMIT ?", UUID.class, client, projects)
                .forEach(project -> jdbc.update("INSERT INTO workspace_project_member (client_id, project_id, account_id, role, created_at, "
                        + "created_by) VALUES (?, ?, ?, 'SELLER', now(), NULL)", client, project, account));
        return email;
    }
}
