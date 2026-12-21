package com.thanhdatpb.listingguard.api.console;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

/** What the sign-in pages show around the card (UX-7). */
class SignInFrameTest {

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
        return new SignInFrame(provider, gmailDomains);
    }
}
