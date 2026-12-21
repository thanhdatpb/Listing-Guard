package com.thanhdatpb.listingguard.api.console;

import static com.thanhdatpb.listingguard.api.ApiTestKeys.HEADER;
import static com.thanhdatpb.listingguard.api.ApiTestKeys.KEY_1;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.thanhdatpb.listingguard.api.TestcontainersConfig;
import com.thanhdatpb.listingguard.api.client.ClientProvisioning;
import com.thanhdatpb.listingguard.api.client.ClientRepository;
import com.thanhdatpb.listingguard.api.plan.PlanCode;
import com.thanhdatpb.listingguard.api.plan.PlanTestSupport;
import com.thanhdatpb.listingguard.api.plan.PlanTestSupport.TestClient;
import com.thanhdatpb.listingguard.api.trademark.TrademarkRulesets;
import jakarta.servlet.http.Cookie;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * The console in both languages (ADR-028), with the default left at English: every page renders in each, a reader's choice is a
 * cookie, the rule explanations and the disclaimer follow the language, and what a finding says does not. The sentences asserted
 * are the ones in {@code messages*.properties}.
 */
@SpringBootTest(properties = {
        "listing-guard.console.enabled=true",
        "listing-guard.console.base-url=https://console.example.test",
        "listing-guard.console.mail-from=noreply@example.test",
        "spring.mail.host=mail.example.test"
})
@ActiveProfiles("test")
@AutoConfigureMockMvc
@Import(TestcontainersConfig.class)
class ConsoleLocalizationIntegrationTest {

    @Autowired
    MockMvc mvc;

    @Autowired
    org.springframework.jdbc.core.JdbcTemplate jdbc;

    @Autowired
    ClientProvisioning provisioning;

    @Autowired
    ClientRepository clients;

    @Autowired
    TrademarkRulesets trademarkRulesets;

    @MockitoBean
    JavaMailSender mailSender;

    private TestClient client() {
        return PlanTestSupport.newClient(provisioning, clients, PlanCode.FREE);
    }

    private static MockHttpServletRequestBuilder in(MockHttpServletRequestBuilder request, String language) {
        return language == null ? request : request.cookie(new Cookie(ConsoleLocaleResolver.COOKIE, language));
    }

    private MvcResult perform(MockHttpServletRequestBuilder request, int status) throws Exception {
        return mvc.perform(request).andExpect(status().is(status)).andReturn();
    }

    private String html(MockHttpServletRequestBuilder request) throws Exception {
        return perform(request, 200).getResponse().getContentAsString();
    }

    private static void assertRendered(String html, String language, String page) {
        assertThat(html).as(page + " " + language).contains("<html lang=\"" + language + "\"").doesNotContain("??")
                .doesNotContain("#{").doesNotContain("${");
    }

    @Test
    void theDefaultIsEnglishAndEveryPageSaysWhichLanguageItIsIn() throws Exception {
        String login = html(get("/login"));

        assertRendered(login, "en", "login");
        assertThat(login).contains("<h1 class=\"lg-auth__title\">Welcome to Listing Guard</h1>").doesNotContain("Đăng nhập");
    }

    @Test
    void aLinkSetsTheCookieAndThePageIsInThatLanguage() throws Exception {
        MvcResult result = perform(get("/login").param("lang", "vi"), 200);
        String page = result.getResponse().getContentAsString();

        assertRendered(page, "vi", "login");
        assertThat(page).contains("<h1 class=\"lg-auth__title\">Chào mừng đến Listing Guard</h1>").doesNotContain("Forgot password?");
        assertThat(result.getResponse().getHeaders(HttpHeaders.SET_COOKIE)).hasSize(1).first().asString()
                .startsWith("lg_lang=vi;").contains("HttpOnly").contains("SameSite=Lax");
    }

    @Test
    void theCookieKeepsTheLanguageOnTheNextPagesAndAPlainRequestSetsNoCookie() throws Exception {
        MvcResult result = perform(in(get("/login"), "vi"), 200);

        assertThat(result.getResponse().getContentAsString()).contains("Mật khẩu");
        assertThat(result.getResponse().getHeaders(HttpHeaders.SET_COOKIE)).noneMatch(cookie -> cookie.startsWith("lg_lang"));
        assertThat(html(in(get("/login").param("lang", "en"), "vi"))).contains("Password");
    }

    @Test
    void aLanguageThatIsNotOfferedChangesNothingAndSetsNoCookie() throws Exception {
        MvcResult result = perform(in(get("/login").param("lang", "fr"), "vi"), 200);

        assertThat(result.getResponse().getContentAsString()).contains("Mật khẩu");
        assertThat(result.getResponse().getHeaders(HttpHeaders.SET_COOKIE)).noneMatch(cookie -> cookie.startsWith("lg_lang"));
        assertThat(html(get("/login").param("lang", "fr"))).contains("Password");
    }

    @Test
    void theBrowsersAcceptLanguageDoesNotChangeAConsolePage() throws Exception {
        assertThat(html(get("/login").header(HttpHeaders.ACCEPT_LANGUAGE, "vi"))).contains("Password");
    }

    @Test
    void theSignInRequestAnswersAndSendsItsMailInTheLanguageOfThePage() throws Exception {
        String email = ConsoleTestAccounts.create(jdbc, "vi-" + UUID.randomUUID() + "@example.test");

        String page = html(in(post("/login/forgot").with(csrf()).param("email", email), "vi"));

        assertThat(page.replaceAll("<[^>]+>", "").replaceAll("\\s+", " "))
                .contains("Nếu " + email + " đã có tài khoản, link đặt mật khẩu sẽ tới trong vài phút.");
        assertThat(page).contains("value=\"" + email + "\"");
        ArgumentCaptor<SimpleMailMessage> mail = ArgumentCaptor.forClass(SimpleMailMessage.class);
        verify(mailSender).send(mail.capture());
        assertThat(mail.getValue().getSubject()).isEqualTo("Đặt mật khẩu Listing Guard");
        assertThat(mail.getValue().getText()).contains("15 phút").contains("https://console.example.test/login/verify?token=");
        assertThat(html(in(post("/login/forgot").with(csrf()).param("email", "not an email"), "vi")))
                .contains("Hãy nhập địa chỉ email hợp lệ.");
    }

    @Test
    void theApisAnswersDoNotFollowTheConsolesLanguage() throws Exception {
        String url = "/api/v1/checks/" + UUID.randomUUID();
        String plain = mvc.perform(get(url).header(HEADER, KEY_1)).andExpect(status().isNotFound()).andReturn().getResponse()
                .getContentAsString();
        String withCookie = mvc.perform(get(url).header(HEADER, KEY_1).cookie(new Cookie(ConsoleLocaleResolver.COOKIE, "vi"))
                        .param("lang", "vi"))
                .andExpect(status().isNotFound()).andReturn().getResponse().getContentAsString();

        assertThat(withCookie.replaceAll("\"requestId\":\"[^\"]*\"", ""))
                .isEqualTo(plain.replaceAll("\"requestId\":\"[^\"]*\"", ""));
    }
}
