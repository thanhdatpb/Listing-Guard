package com.thanhdatpb.listingguard.trademark;

import java.util.Map;

/**
 * One feature contribution explaining a shadow risk score (ADR-092/093).
 *
 * @param code       stable uppercase feature code (for example {@code SERIAL_COUNT_CROWDED}, {@code FIELD_BRAND_OR_SHOP})
 * @param params     structured parameters for localization (non-sensitive counts, field names, levels)
 * @param messageKey i18n key prefix resolved by the API layer ({@code trademark.reason.<code>})
 * @param delta      signed integer contribution to the raw 0-100 score
 */
public record RiskReason(String code, Map<String, String> params, String messageKey, int delta) {
    public RiskReason {
        params = params == null ? Map.of() : Map.copyOf(params);
    }
}
