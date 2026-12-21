package com.thanhdatpb.listingguard.api.console;

import java.util.Locale;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * An account that exists before anybody asks for a password link (ADR-108): the password path never makes one. A test that signs a person in by
 * link makes the account first, the way an account import or the Google sign-in does in production.
 */
final class ConsoleTestAccounts {

    private ConsoleTestAccounts() {
    }

    /** Makes a client and an ADMIN account of it for {@code email} (an {@code example.test} address); returns the lower-case address. */
    static String create(JdbcTemplate jdbc, String email) {
        String address = email.strip().toLowerCase(Locale.ROOT);
        UUID client = UUID.randomUUID();
        jdbc.update("INSERT INTO client (id, name) VALUES (?, ?)", client, "web-" + client.toString().replace("-", "").substring(0, 24));
        jdbc.update("INSERT INTO account (id, email, client_id, role) VALUES (?, ?, ?, 'ADMIN')", UUID.randomUUID(), address, client);
        return address;
    }
}
