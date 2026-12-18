package com.thanhdatpb.listingguard.trademark.evalreal;

/** Evaluation-only hybrid switch. Production continues to use TrademarkScanner. */
public final class HybridPolicy {
    public enum Mode { OFF, H1, H2, H3 }
    public record Decision(String level, String reasonCode) {}

    private HybridPolicy() {}

    public static Mode configuredMode() {
        return Mode.valueOf(System.getProperty("matching.hybrid.mode", "off").toUpperCase(java.util.Locale.ROOT));
    }

    public static String combine(Mode mode, String oldLevel, String step5Level, boolean eligibleOldCategory) {
        return decide(mode, oldLevel, step5Level, eligibleOldCategory).level();
    }

    public static Decision decide(Mode mode, String oldLevel, String step5Level, boolean eligibleOldCategory) {
        if (mode == Mode.H1) {
            return rank(oldLevel) < rank(step5Level)
                    ? new Decision(oldLevel, "legacy_signal_union") : new Decision(step5Level, null);
        }
        if ((mode == Mode.H2 || mode == Mode.H3 && eligibleOldCategory)
                && "Cần sửa ngay".equals(oldLevel) && "Ổn".equals(step5Level)) {
            return new Decision("Nên xem", "legacy_signal_review");
        }
        return new Decision(step5Level, null);
    }

    private static int rank(String level) {
        return switch (level) {
            case "Cần sửa ngay" -> 0;
            case "Nên xem" -> 1;
            case "Ổn" -> 2;
            case "UNKNOWN" -> 3;
            default -> throw new IllegalArgumentException("Unknown level: " + level);
        };
    }
}
