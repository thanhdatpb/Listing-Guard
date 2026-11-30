package com.thanhdatpb.listingguard.api.workspace.profile;

import java.util.UUID;

/**
 * Told, inside the transaction of {@link RuleProfileService#setLevel}, that a person changed the level of a rule of a project (ADR-073 §8). It changes nothing
 * of how the profile is kept; the one implementation exists only while the work queue is on.
 */
public interface LevelChangeListener {

    void levelChanged(UUID clientId, UUID projectId, RuleEntry entry, int profileVersion);
}
