package com.thanhdatpb.listingguard.api.workspace.audit;

import com.thanhdatpb.listingguard.api.workspace.audit.AuditModels.NewFinding;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditTypes.Source;
import com.thanhdatpb.listingguard.trademark.RiskLevel;
import java.util.HashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;

/** Compares evidence the detached audit actually exposes, with the V122 projection for cited serials. */
final class ShadowEvidence {
    private ShadowEvidence() {}

    record Counts(int expected, int found) {}

    record Presentation(String mark, String message, String suggestion, String url) {
        static Presentation of(NewFinding finding) {
            return finding == null ? null : new Presentation(finding.mark(), finding.message(), finding.suggestion(), finding.tsdrUrl());
        }
    }

    record Change(String key, Presentation before, Presentation after, boolean metadataChanged) {}

    record Delta(Set<Change> evidence, Set<String> metadata, RiskLevel newRisk) {
        boolean affected() {
            return !evidence.isEmpty() || !metadata.isEmpty() || newRisk != null;
        }
    }

    static Delta compare(Map<String, NewFinding> before, Map<String, NewFinding> after, Set<String> changedSerials) {
        Set<Change> evidence = new HashSet<>();
        Set<String> metadata = serials(before);
        metadata.retainAll(serials(after));
        metadata.retainAll(changedSerials);
        var keys = new HashSet<>(before.keySet());
        keys.addAll(after.keySet());
        for (String key : keys) {
            NewFinding current = after.get(key);
            boolean metadataChanged = current != null && current.source() == Source.CATALOG && metadata.contains(current.serial());
            var oldPresentation = Presentation.of(before.get(key));
            var newPresentation = Presentation.of(current);
            if (metadataChanged || !Objects.equals(oldPresentation, newPresentation)) {
                evidence.add(new Change(key, oldPresentation, newPresentation, metadataChanged));
            }
        }
        RiskLevel oldRisk = risk(before);
        RiskLevel newRisk = risk(after);
        return new Delta(evidence, metadata, oldRisk == newRisk ? null : newRisk);
    }

    static Set<String> serials(Map<String, NewFinding> findings) {
        Set<String> serials = new HashSet<>();
        findings.values().forEach(finding -> {
            if (finding.source() == Source.CATALOG && finding.serial() != null) {
                serials.add(finding.serial());
            }
        });
        return serials;
    }

    static Set<String> symmetricDifference(Set<String> before, Set<String> after) {
        Set<String> result = new TreeSet<>(before);
        for (String key : after) {
            if (!result.add(key)) {
                result.remove(key);
            }
        }
        return result;
    }

    static <T> Counts counts(Set<T> expected, Set<T> found) {
        return new Counts(expected.size(), (int) expected.stream().filter(found::contains).count());
    }

    static Counts riskCounts(Delta expected, Delta found) {
        return new Counts(expected.newRisk() == null ? 0 : 1,
                expected.newRisk() != null && expected.newRisk() == found.newRisk() ? 1 : 0);
    }

    private static RiskLevel risk(Map<String, NewFinding> findings) {
        return switch (findings.values().stream().mapToInt(finding -> finding.level().weight()).max().orElse(0)) {
            case 3 -> RiskLevel.HIGH;
            case 2 -> RiskLevel.MEDIUM;
            default -> RiskLevel.LOW;
        };
    }
}
