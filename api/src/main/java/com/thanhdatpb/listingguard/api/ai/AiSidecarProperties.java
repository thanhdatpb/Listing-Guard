package com.thanhdatpb.listingguard.api.ai;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * The AI sidecar (ADR-081). An empty {@code base-url} (the default) means there is none.
 *
 * @param baseUrl        the address on the internal network, for example {@code http://ai-sidecar:8000}
 * @param connectTimeout the deadline to connect, also of the health question
 * @param embedTimeout   the deadline of one embed call
 * @param ocrTimeout     the deadline of one OCR call
 * @param lookTimeout    the deadline of one call that looks for objects in a picture (ADR-112)
 */
@ConfigurationProperties(prefix = "listing-guard.ai.sidecar")
public record AiSidecarProperties(@DefaultValue("") String baseUrl,
                                  @DefaultValue("2s") Duration connectTimeout,
                                  @DefaultValue("10s") Duration embedTimeout,
                                  @DefaultValue("30s") Duration ocrTimeout,
                                  @DefaultValue("60s") Duration lookTimeout) {
}
