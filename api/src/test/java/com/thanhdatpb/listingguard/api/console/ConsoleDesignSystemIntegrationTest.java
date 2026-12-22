package com.thanhdatpb.listingguard.api.console;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.thanhdatpb.listingguard.api.TestcontainersConfig;
import com.thanhdatpb.listingguard.api.brand.BrandAssets;
import com.thanhdatpb.listingguard.api.client.ClientProvisioning;
import com.thanhdatpb.listingguard.api.client.ClientRepository;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/**
 * The visual identity of the console (ADR-040): the brand files (tokens, fonts, logos, icons and the base style sheet) are public and cached for a year, the sign-in pages use them with their
 * CSRF field intact, and every console page renders in the new shell (the sidebar, the skip link, the current page marked, the account)
 * while keeping the style sheet it had.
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
class ConsoleDesignSystemIntegrationTest {

    private static final Pattern TOKEN = Pattern.compile("name=\"_csrf\"\\s+value=\"([^\"]+)\"");

    @Autowired
    MockMvc mvc;

    @Autowired
    ClientProvisioning provisioning;

    @Autowired
    ClientRepository clients;

    @Autowired
    BrandAssets assets;

    @Autowired
    ConsoleAccountRepository accounts;

    @MockitoBean
    JavaMailSender mailSender;

    private static String body(MvcResult result) throws Exception {
        return result.getResponse().getContentAsString();
    }

    @Test
    void theVersionOfTheAssetsIsTwelveHexadecimalCharacters() {
        assertThat(assets.version()).matches("[0-9a-f]{12}");
    }

    @Test
    void theBrandFilesAndTheStyleSheetAreReadWithoutSigningInAndCachedForAYear() throws Exception {
        for (String path : new String[] {"/brand/tokens.css", "/brand/fonts/be-vietnam-pro-latin-400-normal.woff2",
                "/brand/fonts/be-vietnam-pro-vietnamese-700-normal.woff2", "/brand/logo/lockup-horizontal.svg",
                "/brand/logo/lockup-horizontal-reverse.svg", "/brand/logo/symbol.svg", "/brand/favicon.ico",
                "/brand/icons/icon-180.png", "/brand/app.css"}) {
            MvcResult result = mvc.perform(get(path)).andExpect(status().isOk())
                    .andExpect(header().string("X-Content-Type-Options", "nosniff")).andReturn();
            String cache = result.getResponse().getHeader("Cache-Control");
            assertThat(cache).as(path).contains("max-age=31536000").contains("public").contains("immutable");
            assertThat(result.getResponse().getContentAsByteArray()).as(path + " has content").isNotEmpty();
        }
        assertThat(mvc.perform(get("/brand/tokens.css")).andReturn().getResponse().getContentType()).startsWith("text/css");
        assertThat(mvc.perform(get("/brand/logo/symbol.svg")).andReturn().getResponse().getContentType()).startsWith("image/svg+xml");
        assertThat(body(mvc.perform(get("/brand/tokens.css")).andReturn())).contains("--brand: #1f3fbf").contains("Be Vietnam Pro");
    }

    @Test
    void aBrandFileThatDoesNotExistIsA404NotASignInRedirect() throws Exception {
        mvc.perform(get("/brand/no-such-file.css")).andExpect(status().isNotFound());
    }

    @Test
    void theSignInPageUsesTheBrandAndKeepsItsFormAndItsCsrfField() throws Exception {
        String html = body(mvc.perform(get("/login")).andExpect(status().isOk()).andReturn());

        assertThat(html).contains("/brand/tokens.css?v=" + assets.version()).contains("/brand/app.css?v=" + assets.version())
                .contains("/brand/favicon.ico?v=").contains("rel=\"apple-touch-icon\"").contains("name=\"theme-color\"")
                .contains("class=\"lg-auth__card\"").contains("class=\"lg-auth__brand\"")
                .contains("href=\"/\"").contains("prefers-color-scheme: dark")
                .contains("<h1 class=\"lg-auth__title\">Sign in</h1>")
                .contains("action=\"/login\"").contains("type=\"email\"").contains("name=\"_csrf\"")
                .doesNotContain("app-side").doesNotContain("style=\"");
    }

    @Test
    void aSignInThatCarriesTheTokenOfThePageIsNotRefusedForCsrf() throws Exception {
        MvcResult page = mvc.perform(get("/login")).andExpect(status().isOk()).andReturn();
        Matcher token = TOKEN.matcher(body(page));
        assertThat(token.find()).as("the hidden _csrf field").isTrue();
        MockHttpSession session = (MockHttpSession) page.getRequest().getSession(false);
        assertThat(session).isNotNull();

        MvcResult answer = mvc.perform(post("/login").session(session).param("_csrf", token.group(1))
                .param("email", "design-" + System.nanoTime() + "@example.test")).andReturn();

        assertThat(answer.getResponse().getStatus()).as("a valid token is not a 403").isNotEqualTo(403);
        assertThat(mvc.perform(post("/login").param("email", "x@example.test")).andReturn().getResponse().getStatus())
                .as("without the token it is refused").isEqualTo(403);
    }

    @Test
    void noOldSignInBackgroundPicturesAreServed() throws Exception {
        for (String picture : new String[] {"login-bg.webp", "login-bg.jpg"}) {
            assertThat(mvc.perform(get("/brand/login/" + picture)).andReturn().getResponse().getContentAsString())
                    .doesNotContain("<img", "url(", picture);
        }
    }

    @Test
    void theSignInPageUsesTheMinimalVietnameseHeading() throws Exception {
        MvcResult page = mvc.perform(get("/login").param("lang", "vi")).andExpect(status().isOk()).andReturn();

        assertThat(body(page)).contains("aria-label=\"Listing Guard\"").contains("<h1 class=\"lg-auth__title\">Đăng nhập</h1>")
                .doesNotContain("Chào mừng").doesNotContain("Kiểm tra listing trước khi đăng").doesNotContain("Lần đầu sử dụng").doesNotContain("Giới thiệu").doesNotContain("??");
    }

    @Test
    void theSignInPageIsTheLogoTileAboveOneCardOnThePictureUnderTheOverlayOfTheTheme() throws Exception {
        String html = body(mvc.perform(get("/login")).andExpect(status().isOk()).andReturn());
        String css = mvc.perform(get("/brand/app.css")).andReturn().getResponse().getContentAsString();

        assertThat(html).contains("/brand/logo/symbol-reverse.svg?v=").contains("class=\"lg-auth__brand\"").contains("class=\"lg-auth__foot\"")
                .doesNotContain("Chào mừng").doesNotContain("Welcome to").doesNotContain("First time");
        assertThat(html.indexOf("lg-auth__brand")).isLessThan(html.indexOf("lg-auth__card"));
        assertThat(html.indexOf("lg-auth__card")).isLessThan(html.indexOf("lg-auth__foot"));
        assertThat(css).contains("image-set(url(\"login/login-bg.webp\") type(\"image/webp\"), url(\"login/login-bg.jpg\") type(\"image/jpeg\"))")
                .contains("background-size: cover").contains("background: var(--page-overlay)");
    }

    @Test
    void theConfirmationPageUsesTheSameCard() throws Exception {
        String html = body(mvc.perform(get("/login/verify").param("token", "not-a-token")).andExpect(status().isOk()).andReturn());

        assertThat(html).contains("/brand/app.css?v=" + assets.version()).contains("lg-auth__card")
                .contains("This link has expired or been used").doesNotContain("app-side").doesNotContain("style=\"");
    }

    private static int countOf(String text, String regex) {
        Matcher matcher = Pattern.compile(regex).matcher(text);
        int count = 0;
        while (matcher.find()) {
            count++;
        }
        return count;
    }
}
