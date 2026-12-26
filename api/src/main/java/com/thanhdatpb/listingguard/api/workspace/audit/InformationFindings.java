package com.thanhdatpb.listingguard.api.workspace.audit;

import com.thanhdatpb.listingguard.api.workspace.audit.AuditModels.NewFinding;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditTypes.Level;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditTypes.Source;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Predicate;

/**
 * Keeps the information findings of one listing short (ADR-130). With the real USPTO catalog dozens of ordinary words of a listing are marks, and a row for each
 * is noise and size: the first few marks stay as examples, and one finding of {@link #TOTAL_RULE} says how many information findings there are. A catalog
 * mark that an open alert or a dashboard risk still speaks of stays, so that both can say why it no longer asks for work.
 */
public final class InformationFindings {

    /** The rule id of the finding that says how many information findings there are; its {@code about} is that number. */
    public static final String TOTAL_RULE = "information_total";

    private InformationFindings() {
    }

    /**
     * @param examples how many marks stay as examples
     * @param spokenOf whether a mark, as it is written, has to stay whatever the number of examples
     * @return every finding that is not information of the catalog, the examples, and the total when some were left out
     */
    static List<NewFinding> capped(List<NewFinding> findings, int examples, Predicate<String> spokenOf) {
        return capped(findings, examples, 0, spokenOf);
    }

    static List<NewFinding> capped(List<NewFinding> findings, int examples, int omitted, Predicate<String> spokenOf) {
        List<NewFinding> kept = new ArrayList<>(findings.size());
        Set<String> shown = new HashSet<>();
        int information = omitted;
        int left = omitted;
        String catalogVersion = null;
        for (NewFinding finding : findings) {
            if (!informs(finding)) {
                kept.add(finding);
                continue;
            }
            information++;
            catalogVersion = finding.catalogVersion();
            if (spokenOf.test(finding.mark()) || shown.size() < examples && shown.add(finding.mark().toLowerCase(Locale.ROOT))) {
                kept.add(finding);
            } else {
                left++;
            }
        }
        if (left > 0) {
            kept.add(new NewFinding(ListingAuditor.TRADEMARK_PACK, TOTAL_RULE, Level.INFO, Source.CATALOG, null, null, null, null, null, catalogVersion, null,
                    null, "Có " + information + " mục từ catalog nhãn hiệu chỉ để ghi nhận; ở đây chỉ liệt kê vài ví dụ.", null, false)
                    .about(Integer.toString(information)));
        }
        return kept;
    }

    private static boolean informs(NewFinding finding) {
        return finding.level() == Level.INFO && finding.source() == Source.CATALOG && finding.mark() != null
                && ListingAuditor.TRADEMARK_PACK.equals(finding.pack());
    }
}
