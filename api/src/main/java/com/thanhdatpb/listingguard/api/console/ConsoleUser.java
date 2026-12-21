package com.thanhdatpb.listingguard.api.console;

import java.io.Serializable;
import java.util.UUID;

/**
 * The signed-in person kept in the session. {@code sessionEpoch} is the epoch of the account when the session began (ADR-108); a session that
 * was kept before the field existed reads as 0, the value every account starts with.
 */
public record ConsoleUser(String email, UUID clientId, int sessionEpoch) implements Serializable {

    public ConsoleUser(String email, UUID clientId) {
        this(email, clientId, 0);
    }
}
