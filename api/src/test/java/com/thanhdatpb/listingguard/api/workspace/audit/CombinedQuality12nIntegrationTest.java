package com.thanhdatpb.listingguard.api.workspace.audit;

import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

@TestPropertySource(properties = "listing-guard.trademark.ruleset=classpath:rulesets/trademark-risk-2026-12n.yaml")
class CombinedQuality12nIntegrationTest extends CombinedQualityFixture {
    @Test
    void certifiedXmlAndHfAgreeWithFullFallback() throws Exception {
        evaluate(true);
    }
}
