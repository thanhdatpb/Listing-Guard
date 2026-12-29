package com.thanhdatpb.listingguard.api.workspace.audit;

import org.junit.jupiter.api.Test;

class CombinedQuality11bIntegrationTest extends CombinedQualityFixture {
    @Test
    void xmlAndHfKeepHistoricalRecall() throws Exception {
        evaluate(false);
    }
}
