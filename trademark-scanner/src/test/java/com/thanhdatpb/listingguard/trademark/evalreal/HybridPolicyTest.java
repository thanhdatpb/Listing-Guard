package com.thanhdatpb.listingguard.trademark.evalreal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;

class HybridPolicyTest {
    @Test
    void defaultsOffAndKeepsStep5() {
        String before = System.getProperty("matching.hybrid.mode");
        try {
            System.clearProperty("matching.hybrid.mode");
            assertEquals(HybridPolicy.Mode.OFF, HybridPolicy.configuredMode());
            assertEquals("Ổn", HybridPolicy.decide(HybridPolicy.Mode.OFF,
                    "Cần sửa ngay", "Ổn", true).level());
        } finally {
            if (before == null) System.clearProperty("matching.hybrid.mode");
            else System.setProperty("matching.hybrid.mode", before);
        }
    }

    @Test
    void floorsOnlyTheSpecifiedLegacySignals() {
        assertEquals("Cần sửa ngay", HybridPolicy.combine(HybridPolicy.Mode.H1,
                "Cần sửa ngay", "Ổn", false));
        assertEquals("legacy_signal_review", HybridPolicy.decide(HybridPolicy.Mode.H2,
                "Cần sửa ngay", "Ổn", false).reasonCode());
        assertNull(HybridPolicy.decide(HybridPolicy.Mode.H3,
                "Cần sửa ngay", "Ổn", false).reasonCode());
        assertEquals("Nên xem", HybridPolicy.combine(HybridPolicy.Mode.H3,
                "Cần sửa ngay", "Ổn", true));
    }
}
