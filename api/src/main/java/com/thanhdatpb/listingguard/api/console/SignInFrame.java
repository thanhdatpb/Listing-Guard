package com.thanhdatpb.listingguard.api.console;

import java.util.Arrays;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * What the sign-in pages need around their card (UX-7). It holds the two settings of their words: how Cloudflare Access asks who a person is
 * ({@code listing-guard.console.access-provider}), and which addresses, besides {@code gmail.com}, are read in Gmail ({@code listing-guard.console.gmail-domains}). Neither changes who may sign in.
 */
@Component
@ConditionalOnProperty(prefix = "listing-guard.console", name = "enabled", havingValue = "true")
class SignInFrame {

    private final String accessProvider;
    private final Set<String> gmailDomains;

    SignInFrame(@Value("${listing-guard.console.access-provider:google}") String accessProvider,
                @Value("${listing-guard.console.gmail-domains:}") String gmailDomains) {
        this.accessProvider = accessProvider.isBlank() ? "google" : accessProvider.strip().toLowerCase(Locale.ROOT);
        if (!Set.of("google", "email").contains(this.accessProvider)) {
            throw new IllegalStateException("listing-guard.console.access-provider (LISTING_GUARD_CONSOLE_ACCESS_PROVIDER) must be google or "
                    + "email, not '" + accessProvider + "'.");
        }
        this.gmailDomains = Stream.concat(Stream.of("gmail.com"), Arrays.stream(gmailDomains.split(",")))
                .map(domain -> domain.strip().toLowerCase(Locale.ROOT))
                .map(domain -> domain.startsWith("@") ? domain.substring(1) : domain)
                .filter(domain -> !domain.isEmpty())
                .collect(Collectors.toUnmodifiableSet());
    }

    /** The key of a text about the Cloudflare Access sign-in, in the words of the way Access is set up; {@code family} ends with a dot. */
    String accessKey(String family) {
        return family + accessProvider;
    }

    boolean opensGmail(String email) {
        String address = email.strip();
        return gmailDomains.contains(address.substring(address.lastIndexOf('@') + 1).toLowerCase(Locale.ROOT));
    }
}
