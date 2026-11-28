package com.thanhdatpb.listingguard.api.console;

import static com.thanhdatpb.listingguard.api.console.ConsoleTestSupport.signedIn;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import com.thanhdatpb.listingguard.api.TestcontainersConfig;
import com.thanhdatpb.listingguard.api.brand.BrandAssets;
import com.thanhdatpb.listingguard.api.client.Client;
import com.thanhdatpb.listingguard.api.client.ClientProvisioning;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/**
 * The cache headers of the console (ADR-065): a file asked for with the version of the build is kept for a year and never asked about again; the same file asked for without it, or
 * with an old version, is kept but asked about (no-cache, so a 304 answers); and the HTML of a page is never stored. The files are the base sheet at {@code /brand/app.css}, the
 * scripts of {@code /console/js/}, the sheets and scripts of a page, and htmx.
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
class ConsoleAssetCacheIntegrationTest {

    @Autowired
    MockMvc mvc;
    @Autowired
    BrandAssets assets;
    @Autowired
    ClientProvisioning provisioning;
    @Autowired
    ConsoleAccountRepository accounts;
    @MockitoBean
    JavaMailSender mailSender;

    private ConsoleUser user() {
        Client client = provisioning.createClient("ac" + UUID.randomUUID().toString().replace("-", "").substring(0, 20));
        ConsoleUser user = new ConsoleUser("cache-" + UUID.randomUUID() + "@example.test", client.getId());
        accounts.saveAndFlush(new ConsoleAccount(user.email(), client.getId(), ConsoleRole.MEMBER));
        return user;
    }

    private MockHttpServletResponse fetch(String path, ConsoleUser user) throws Exception {
        var request = get(path);
        return mvc.perform(user == null ? request : request.with(signedIn(user))).andReturn().getResponse();
    }

    @Test
    void aFileOfTheConsoleAskedForWithTheVersionOfTheBuildIsKeptForAYearAndNeverAskedAbout() throws Exception {
        ConsoleUser user = user();
        String v = "?v=" + assets.version();
        for (String path : new String[] {"/console/js/dialog.js", "/console/js/selection.js", "/console/js/clipboard.js", "/console/editor.js", "/console/editor.css",
                "/console/role-home.css", "/console/css/pages/workspace-listing.css", "/console/vendor/htmx.min.js"}) {
            MockHttpServletResponse response = fetch(path + v, user);
            assertThat(response.getStatus()).as(path).isEqualTo(200);
            assertThat(response.getHeader("Cache-Control")).as(path).contains("max-age=31536000").contains("public").contains("immutable");
            assertThat(response.getContentAsByteArray()).as(path).isNotEmpty();
        }
    }

    @Test
    void theSameFileWithoutTheVersionOrWithAnotherOneIsKeptButAskedAboutEveryTime() throws Exception {
        ConsoleUser user = user();
        for (String path : new String[] {"/console/js/dialog.js", "/console/editor.js", "/console/vendor/htmx.min.js", "/console/js/dialog.js?v=0123456789ab",
                "/console/js/dialog.js?v="}) {
            MockHttpServletResponse response = fetch(path, user);
            assertThat(response.getStatus()).as(path).isEqualTo(200);
            assertThat(response.getHeader("Cache-Control")).as(path).isEqualTo("no-cache");
        }
    }

    @Test
    void aFileOfTheConsoleStaysBehindTheSignIn() throws Exception {
        assertThat(fetch("/console/js/dialog.js?v=" + assets.version(), null).getStatus()).isEqualTo(302);
    }

    @Test
    void theBaseSheetIsOneFileCachedForAYearUnderTheVersionOfTheBuild() throws Exception {
        MockHttpServletResponse response = fetch("/brand/app.css?v=" + assets.version(), null);
        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(response.getHeader("Cache-Control")).contains("max-age=31536000").contains("immutable");
        assertThat(response.getContentType()).startsWith("text/css");
        String css = response.getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        assertThat(css).contains("@layer tokens, base, layout, components, utilities;").contains(".lg-bulkbar").contains(".lg-btn");
    }

    @Test
    void theHtmlOfAPageIsNeverStored() throws Exception {
        ConsoleUser user = user();
        assertThat(fetch("/console", user).getHeader("Cache-Control")).contains("no-store");
        assertThat(fetch("/console/api-keys", user).getHeader("Cache-Control")).contains("no-store");
        assertThat(fetch("/login", null).getHeader("Cache-Control")).containsAnyOf("no-store", "no-cache");
    }

    @Test
    void theVersionTheClassicConsoleWritesIsTheOneTheFilesAreKeptUnder() throws Exception {
        ConsoleUser user = user();
        String html = fetch("/console/api-keys", user).getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        assertThat(html).contains("/brand/app.css?v=" + assets.version()).contains("/console/keys.js?v=" + assets.version());
    }
}
