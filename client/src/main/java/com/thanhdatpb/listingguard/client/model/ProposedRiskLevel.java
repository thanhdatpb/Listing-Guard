package com.thanhdatpb.listingguard.client.model;

import com.fasterxml.jackson.annotation.JsonEnumDefaultValue;

/** Proposed risk level computed by the shadow scorer (ADR-092). */
public enum ProposedRiskLevel {
    INFO,
    LOW,
    MEDIUM,
    HIGH,
    @JsonEnumDefaultValue
    UNRECOGNIZED
}
