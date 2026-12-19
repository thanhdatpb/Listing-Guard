package com.thanhdatpb.listingguard.api.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mock.web.MockHttpSession;

class OwnerMagicLinkLandingIntegrationTest extends AppApiTestBase {

    private static final String PASSWORD = "synthetic-password-1";

    @Test
    void ownerOpensThePortfolioAfterMagicLinkSignIn() throws Exception {
        mvc.perform(post("/login/forgot").with(csrf()).param("email", user("owner").email())).andExpect(status().isOk());
        var mail = ArgumentCaptor.forClass(SimpleMailMessage.class);
        verify(mailSender).send(mail.capture());
        String token = Pattern.compile("[?&]token=([A-Za-z0-9_-]{43})").matcher(mail.getValue().getText())
                .results().findFirst().orElseThrow().group(1);
        var login = mvc.perform(post("/login/verify").with(csrf()).param("token", token).param("password", PASSWORD).param("confirm", PASSWORD))
                .andExpect(status().is3xxRedirection()).andReturn();

        assertOwnerPortfolio((MockHttpSession) login.getRequest().getSession(false));
    }

    void assertOwnerPortfolio(MockHttpSession session) throws Exception {
        mvc.perform(get("/console/").session(session))
                .andExpect(redirectedUrl("/app"));
    }
}
