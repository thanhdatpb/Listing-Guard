package com.thanhdatpb.listingguard.api.console;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.thanhdatpb.listingguard.api.web.ServerVersion;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.ui.ExtendedModelMap;

/** What the sign-in pages show around the card (UX-7). */
class SignInFrameTest {

    @Test
    void theWorkspaceIsNamedOnlyWhenThereIsOneWithANameSomebodyGaveIt() {
        assertThat(under(List.of("Example Studio"))).containsEntry("workspaceName", "Example Studio").containsEntry("serverVersion", "v0.12.0");
        assertThat(under(List.of("Example Studio", "Other Studio")).get("workspaceName")).isNull();
        assertThat(under(List.of("web-0123456789abcdef01234567")).get("workspaceName")).isNull();
        assertThat(under(List.of()).get("workspaceName")).isNull();
    }

    @Test
    void gmailIsOfferedForGmailAndForTheDomainsThatAreListed() {
        SignInFrame frame = frame("google", " @Studio.Example.test ,mail.example.test");

        assertThat(frame.opensGmail("someone@GMAIL.com")).isTrue();
        assertThat(frame.opensGmail("lan@studio.example.test")).isTrue();
        assertThat(frame.opensGmail("lan@mail.example.test")).isTrue();
        assertThat(frame.opensGmail("lan@example.test")).isFalse();
        assertThat(frame.opensGmail("lan@gmail.com.example.test")).isFalse();
    }

    @Test
    void theWordsOfTheAccessSignInFollowItsProviderAndAnotherValueStopsTheStart() {
        assertThat(frame("", "").accessKey("login.access.")).isEqualTo("login.access.google");
        assertThat(frame("EMAIL", "").accessKey("login.access.")).isEqualTo("login.access.email");
        assertThatThrownBy(() -> frame("okta", "")).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("LISTING_GUARD_CONSOLE_ACCESS_PROVIDER");
    }

    private static SignInFrame frame(String provider, String gmailDomains) {
        return new SignInFrame(mock(JdbcTemplate.class), ServerVersion.fromBuild("v0.12.0"), provider, gmailDomains);
    }

    private static ExtendedModelMap under(List<String> clients) {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(jdbc.queryForList(anyString(), eq(String.class))).thenReturn(clients);
        ExtendedModelMap model = new ExtendedModelMap();
        new SignInFrame(jdbc, ServerVersion.fromBuild("v0.12.0"), "google", "").addTo(model);
        return model;
    }
}
