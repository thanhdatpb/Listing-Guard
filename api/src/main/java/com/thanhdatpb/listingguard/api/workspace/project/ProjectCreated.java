package com.thanhdatpb.listingguard.api.workspace.project;

import java.util.UUID;

/** A project was made (ADR-067 §5): whoever keeps something for every project, such as its rule profile, makes it now. Published inside the transaction that made it. */
public record ProjectCreated(UUID clientId, UUID projectId) {
}
