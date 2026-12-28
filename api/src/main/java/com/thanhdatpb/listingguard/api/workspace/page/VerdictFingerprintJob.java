package com.thanhdatpb.listingguard.api.workspace.page;

import com.thanhdatpb.listingguard.api.workspace.audit.AuditStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * After a start, gives the verdicts of before V116 the fingerprint of what they are about (ADR-127), a bounded batch at a time, and then rests until the next start.
 * What can no longer be told is left alone ({@link AuditStore#fingerprintVerdicts(long, int)}). The audit does the same for a listing just before it replaces a check,
 * so a new catalog that arrives first takes no reason away.
 */
@Component
@Profile("!catalog-shadow")
@ListingPageAuditEnabled
public class VerdictFingerprintJob {

    private static final Logger log = LoggerFactory.getLogger(VerdictFingerprintJob.class);
    private static final int BATCH = 200;

    private final AuditStore audits;
    private long after;
    private boolean done;

    VerdictFingerprintJob(AuditStore audits) {
        this.audits = audits;
    }

    @Scheduled(initialDelayString = "PT20S", fixedDelayString = "PT5S")
    public synchronized void fill() {
        if (done) {
            return;
        }
        try {
            after = audits.fingerprintVerdicts(after, BATCH);
            done = after == 0;
        } catch (RuntimeException e) {
            // the next start tries again; until then an old verdict counts as it did
            done = true;
            log.warn("The fingerprints of older verdicts could not be filled ({})", e.getClass().getSimpleName());
        }
    }
}
