package com.thanhdatpb.listingguard.client.model;

import java.util.Map;

/** Feature contribution explaining a shadow risk score (ADR-092/093). */
public record RiskReason(String code, Map<String, String> params, String messageKey, int delta) {
    public RiskReason {
        params = Copies.map(params);
    }
}
