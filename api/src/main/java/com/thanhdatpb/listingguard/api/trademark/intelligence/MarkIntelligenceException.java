package com.thanhdatpb.listingguard.api.trademark.intelligence;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.http.HttpStatusCode;

/**
 * 4xx request refusal raised by the mark intelligence service and rendered as an RFC 7807 problem.
 */
public final class MarkIntelligenceException extends RuntimeException {

    private final HttpStatusCode status;
    private final String code;
    private final Map<String, Object> properties;

    public MarkIntelligenceException(HttpStatusCode status, String code, String detail) {
        this(status, code, detail, Map.of());
    }

    public MarkIntelligenceException(HttpStatusCode status, String code, String detail, Map<String, Object> properties) {
        super(detail);
        this.status = status;
        this.code = code;
        this.properties = properties == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(properties));
    }

    public HttpStatusCode status() {
        return status;
    }

    public String code() {
        return code;
    }

    public Map<String, Object> properties() {
        return properties;
    }
}
