package com.thanhdatpb.listingguard.api.workspace.workbench;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * The split-pane Workbench (ADR-081 §2). Off by default.
 *
 * @param enabled        whether the Workbench is on; needs the workspace, the Console, the audit and the unified listing page
 * @param checkPerMinute how many live checks of unsaved text one person may ask in a minute (the same {@code DraftCheckLimiter} count as the "Test" button, with this
 *                       ceiling; ADR-081 Đã quyết 5); more is a 429
 * @param minGap         the least time between two live checks of one person; a quicker one is a 429
 * @param ocrPerMinute   how many pictures one person may have read in a minute (ADR-082 §2)
 * @param sidebarWindow  how many listings the left column shows before and after the open one
 */
@ConfigurationProperties(prefix = "listing-guard.workspace.workbench")
public record WorkbenchProperties(@DefaultValue("false") boolean enabled, @DefaultValue("60") int checkPerMinute,
                                  @DefaultValue("1s") Duration minGap, @DefaultValue("5") int ocrPerMinute,
                                  @DefaultValue("25") int sidebarWindow) {

    public WorkbenchProperties {
        if (checkPerMinute < 1 || ocrPerMinute < 1 || sidebarWindow < 1 || sidebarWindow > 100) {
            throw new IllegalStateException("listing-guard.workspace.workbench: check-per-minute and ocr-per-minute must be at least 1 and sidebar-window from 1 to 100.");
        }
        if (minGap == null || minGap.isNegative() || minGap.compareTo(Duration.ofSeconds(30)) > 0) {
            throw new IllegalStateException("listing-guard.workspace.workbench.min-gap must be from 0 to 30 seconds.");
        }
    }
}
