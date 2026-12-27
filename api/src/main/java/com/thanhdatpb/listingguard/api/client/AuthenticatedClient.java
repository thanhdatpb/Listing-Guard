package com.thanhdatpb.listingguard.api.client;

import java.util.UUID;

/** Who is calling: the client and the key it used. Set on the request once the API key is accepted. */
public record AuthenticatedClient(UUID id, String name, String keyId, boolean namesCaller) {

    /** A key without the right to name its caller. */
    public AuthenticatedClient(UUID id, String name, String keyId) {
        this(id, name, keyId, false);
    }
}
