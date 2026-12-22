package com.thanhdatpb.listingguard.api.app;

import static com.thanhdatpb.listingguard.api.console.ConsoleTestSupport.signedIn;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledIfSystemProperty;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.web.util.HtmlUtils;

/** The pages on the way in as {@code /app} draws them (ADR-094): the same addresses and rules, the view model in the page. */
@TestPropertySource(properties = "listing-guard.app.web.enabled=true")
@DisabledIfSystemProperty(named = "skip.web", matches = "true")
class AppWebSignInIntegrationTest extends AppApiTestBase {

    private static final Pattern VIEW = Pattern.compile("<meta name=\"lg-sign-in\" content=\"([^\"]*)\">");

    private static final String PASSWORD = "synthetic-password-1";

    @BeforeEach
    void freshLimits() {
        jdbc.update("DELETE FROM console_login_rate_limit");
    }

    @ParameterizedTest
    @ValueSource(strings = {"/", "/login"})
    void theCardIsTheAppsPageWithItsPolicyAndNoServerMarkup(String path) throws Exception {
        MvcResult result = mvc.perform(get(path).param("lang", "vi"))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Security-Policy", org.hamcrest.Matchers.containsString("script-src 'self'")))
                .andExpect(header().string("Content-Security-Policy", org.hamcrest.Matchers.containsString("img-src 'self'")))
                .andExpect(header().string("Cache-Control", org.hamcrest.Matchers.containsString("no-store")))
                .andExpect(header().stringValues("Set-Cookie", org.hamcrest.Matchers.hasItem(org.hamcrest.Matchers.containsString("lg_lang=vi"))))
                .andReturn();

        assertThat(page(result)).contains("<html lang=\"vi\">").contains("/app/assets/").doesNotContain("lg-auth");
        JsonNode view = view(result);
        assertThat(view.path("kind").asText()).isEqualTo("CARD");
        assertThat(view.path("heading").asText()).isEqualTo("Đăng nhập");
        assertThat(view.path("lead").isNull()).as("no subtitle under the heading").isTrue();
        assertThat(view.has("autoCreate")).as("no first-time line").isFalse();
        assertThat(view.has("intro")).isFalse();
        assertThat(view.path("form").path("action").asText()).isEqualTo("/login");
        assertThat(view.path("form").path("password").path("label").asText()).isEqualTo("Mật khẩu");
        assertThat(view.path("form").path("forgot").path("href").asText()).isEqualTo("/login/forgot");
        assertThat(view.path("csrf").path("name").asText()).isEqualTo("_csrf");
        assertThat(view.path("csrf").path("token").asText()).isNotBlank();
        assertThat(view.path("access").isNull()).isTrue();
    }

    @Test
    void aSignedInVisitToRootOpensTheAppAndAnAnonymousVisitCannotReadAppData() throws Exception {
        mvc.perform(get("/").with(signedIn(user("owner"))))
                .andExpect(status().isFound()).andExpect(header().string("Location", "/app/"));
        mvc.perform(get("/app-api/nav")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/capabilities")).andExpect(status().isUnauthorized());
    }

    @Test
    void aWrongAddressStaysInItsFieldAndSendsNothing() throws Exception {
        JsonNode view = view(mvc.perform(post("/login/forgot").with(csrf()).param("email", "\"><script>x</script>"))
                .andExpect(status().isOk()).andReturn());

        assertThat(view.path("form").path("value").asText()).isEqualTo("\"><script>x</script>");
        assertThat(view.path("form").path("error").asText()).isNotBlank();
        verify(mailSender, never()).send(any(SimpleMailMessage.class));
    }

    @Test
    void checkYourInboxReadsTheSameForAnAddressWithAndWithoutAnAccount() throws Exception {
        JsonNode known = sent(user("owner").email());
        JsonNode unknown = sent("nobody-" + System.nanoTime() + "@example.test");

        assertThat(known).isEqualTo(unknown);
    }

    @Test
    void theLinkSignsInOnlyByItsButtonAndOnlyOnce() throws Exception {
        MockHttpSession session = new MockHttpSession();
        mvc.perform(post("/login/forgot").session(session).with(csrf()).param("email", user("owner").email())).andExpect(status().isOk());
        String token = mailedToken();

        JsonNode valid = view(mvc.perform(get("/login/verify").session(session).param("token", token)).andReturn());
        assertThat(valid.path("kind").asText()).isEqualTo("VERIFY");
        assertThat(valid.path("verify").path("token").asText()).isEqualTo(token);

        mvc.perform(post("/login/verify").session(session).with(csrf()).param("token", token).param("password", PASSWORD).param("confirm", PASSWORD)).andExpect(status().is3xxRedirection());

        JsonNode used = view(mvc.perform(get("/login/verify").param("token", token)).andReturn());
        assertThat(used.path("kind").asText()).isEqualTo("EXPIRED");
        // another browser is not told whose link it was
        assertThat(used.path("form").path("value").asText()).isEmpty();
    }

    @Test
    void aPostWithoutTheTokenIsRefused() throws Exception {
        mvc.perform(post("/login/forgot").param("email", user("owner").email())).andExpect(status().isForbidden());
        verify(mailSender, never()).send(any(SimpleMailMessage.class));
    }

    /** The "check your inbox" view without what is particular to one request: the address and the CSRF token. */
    private JsonNode sent(String email) throws Exception {
        ObjectNode view = (ObjectNode) view(
                mvc.perform(post("/login/forgot").with(csrf()).param("email", email)).andExpect(status().isOk()).andReturn());
        assertThat(view.path("kind").asText()).isEqualTo("SENT");
        assertThat(view.path("sent").path("email").asText()).isEqualTo(email);
        ((ObjectNode) view.path("sent")).remove("email");
        view.remove("csrf");
        return view;
    }

    private String mailedToken() {
        var mail = ArgumentCaptor.forClass(SimpleMailMessage.class);
        verify(mailSender).send(mail.capture());
        return Pattern.compile("[?&]token=([A-Za-z0-9_-]{43})").matcher(mail.getValue().getText())
                .results().findFirst().orElseThrow().group(1);
    }

    private static String page(MvcResult result) throws Exception {
        return result.getResponse().getContentAsString(StandardCharsets.UTF_8);
    }

    private JsonNode view(MvcResult result) throws Exception {
        Matcher meta = VIEW.matcher(page(result));
        assertThat(meta.find()).isTrue();
        return json.readTree(HtmlUtils.htmlUnescape(meta.group(1)));
    }
}
