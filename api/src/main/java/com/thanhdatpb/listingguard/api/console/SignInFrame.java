package com.thanhdatpb.listingguard.api.console;

import com.thanhdatpb.listingguard.api.web.ServerVersion;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.ui.Model;

/**
 * What the sign-in pages show around their card (UX-7): the name of the workspace when there is only one, and the version of the server. It also
 * holds the two settings of their words: how Cloudflare Access asks who a person is ({@code listing-guard.console.access-provider}), and which
 * addresses, besides {@code gmail.com}, are read in Gmail ({@code listing-guard.console.gmail-domains}). Neither changes who may sign in.
 */
@Component
@ConditionalOnProperty(prefix = "listing-guard.console", name = "enabled", havingValue = "true")
class SignInFrame {

    /** A client made for one person at their first e-mail sign-in has a name that means nothing to anybody. */
    private static final Pattern OWN_CLIENT = Pattern.compile("web-[0-9a-f]{24}");

    private final JdbcTemplate jdbc;
    private final String version;
    private final String accessProvider;
    private final Set<String> gmailDomains;

    SignInFrame(JdbcTemplate jdbc, ServerVersion version,
                @Value("${listing-guard.console.access-provider:google}") String accessProvider,
                @Value("${listing-guard.console.gmail-domains:}") String gmailDomains) {
        this.jdbc = jdbc;
        this.version = ServerVersion.DEV.equals(version.value()) ? version.value() : "v" + version.value();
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

    void addTo(Model model) {
        model.addAttribute("workspaceName", workspaceName().orElse(null));
        model.addAttribute("serverVersion", version);
    }

    String version() {
        return version;
    }

    /** The key of a text about the Cloudflare Access sign-in, in the words of the way Access is set up; {@code family} ends with a dot. */
    String accessKey(String family) {
        return family + accessProvider;
    }

    boolean opensGmail(String email) {
        String address = email.strip();
        return gmailDomains.contains(address.substring(address.lastIndexOf('@') + 1).toLowerCase(Locale.ROOT));
    }

    /**
     * The name under the card: that of the only active client that has accounts; empty when there are several, or when the name was made by the
     * server. The one place that chooses it, so that a display name of a client replaces the name here.
     */
    Optional<String> workspaceName() {
        List<String> names = jdbc.queryForList("SELECT c.name FROM client c WHERE c.active "
                + "AND EXISTS (SELECT 1 FROM account a WHERE a.client_id = c.id) LIMIT 2", String.class);
        return names.size() == 1 && !OWN_CLIENT.matcher(names.get(0)).matches() ? Optional.of(names.get(0)) : Optional.empty();
    }
}
