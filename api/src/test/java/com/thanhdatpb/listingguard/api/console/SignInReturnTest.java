package com.thanhdatpb.listingguard.api.console;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

/** The way back after signing in (UX-7): only a page of this application is ever taken as {@code next}. */
class SignInReturnTest {

    @Test
    void aPageOfTheConsoleOrOfTheAppIsKeptWithItsQuery() {
        assertThat(SignInReturn.safe("/console/workspace/queue?tier=HIGH&project=a1")).contains("/console/workspace/queue?tier=HIGH&project=a1");
        assertThat(SignInReturn.safe("/app")).contains("/app");
        assertThat(SignInReturn.safe("/app/work?back=%2F%2Fevil.example#top")).contains("/app/work?back=%2F%2Fevil.example#top");
        // the Access sign-in redirects /console to /console/ and would lose the query
        assertThat(SignInReturn.safe("/console")).contains("/console/");
        assertThat(SignInReturn.safe("/console?view=home")).contains("/console/?view=home");
    }

    @Test
    void nothingThatLeadsOutsideIsTaken() {
        for (String next : List.of("//evil.example", "//evil.example/console", "https://evil.example/console", "http:/console", "javascript:alert(1)",
                "data:text/html,x", "evil.example", "/\\evil.example", "/console\\..\\x", "/console//evil.example", "/console/../login",
                "/console/%2e%2e/x", "/app/%2F%2Fevil.example", "/consolex", "/apps/a", "/login", "/api/v1/checks", "/", "",
                " /console", "/console/x\r\nSet-Cookie:a=b", "/console/\tx", "/console/x;jsessionid=1", "/console/@evil.example",
                "/console/a?" + "q".repeat(2048))) {
            assertThat(SignInReturn.safe(next)).as(next).isEmpty();
        }
        assertThat(SignInReturn.safe(null)).isEmpty();
    }

    @Test
    void onlyANavigationToAPageOtherThanTheRootIsRemembered() {
        assertThat(SignInReturn.signInAddress(navigation("GET", "/console/workspace/queue", "tier=HIGH")))
                .isEqualTo("/login?next=%2Fconsole%2Fworkspace%2Fqueue%3Ftier%3DHIGH");
        // the plain root has its own landing by role
        assertThat(SignInReturn.signInAddress(navigation("GET", "/console", null))).isEqualTo("/login");
        assertThat(SignInReturn.signInAddress(navigation("GET", "/console/", null))).isEqualTo("/login");
        assertThat(SignInReturn.signInAddress(navigation("POST", "/console/check", null))).isEqualTo("/login");
        MockHttpServletRequest htmx = navigation("GET", "/console/workspace/queue", null);
        htmx.addHeader("HX-Request", "true");
        assertThat(SignInReturn.signInAddress(htmx)).isEqualTo("/login");
        MockHttpServletRequest script = new MockHttpServletRequest("GET", "/console/workspace/queue");
        script.addHeader("Accept", "application/json");
        assertThat(SignInReturn.signInAddress(script)).isEqualTo("/login");
    }

    @Test
    void thePathInsideTheContextIsWhatIsKept() {
        MockHttpServletRequest request = navigation("GET", "/guard/console/report", null);
        request.setContextPath("/guard");

        assertThat(SignInReturn.requested(request)).contains("/console/report");
    }

    private static MockHttpServletRequest navigation(String method, String path, String query) {
        MockHttpServletRequest request = new MockHttpServletRequest(method, path);
        request.setQueryString(query);
        request.addHeader("Accept", "text/html,application/xhtml+xml");
        return request;
    }
}
