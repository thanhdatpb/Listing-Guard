package com.thanhdatpb.listingguard.image.sidecar;

/** What a feature that needs the AI sidecar can say about it. "Not ready" is never shown as a clean result (ADR-081). */
public enum SidecarState {
    /** No sidecar is configured: the feature is off. */
    NOT_ENABLED,
    /** A sidecar is configured but cannot do this work now: down, loading, slow or answering wrongly. */
    NOT_READY,
    /** The sidecar says it does not load this engine (AI_SIDECAR_ENGINES, ADR-133): there is nothing to wait for. */
    OFF,
    READY
}
