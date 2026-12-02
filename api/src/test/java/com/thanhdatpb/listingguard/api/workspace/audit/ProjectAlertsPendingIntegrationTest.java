package com.thanhdatpb.listingguard.api.workspace.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.reset;

import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

/** Scenario 5 of ADR-077 §8 with {@code alerts.include-pending} on: an applied-for mark is watched, and told again when it is granted. */
@TestPropertySource(properties = "listing-guard.workspace.alerts.include-pending=true")
class ProjectAlertsPendingIntegrationTest extends ProjectAlertsBase {

    @Test
    void aPendingMarkIsWatchedAndToldAgainWhenGranted() {
        World w = world();
        serveCatalog(List.of("Qualmark"), List.of());
        Listing listing = inAlpha(w, "A-1", "Soft Zorvex hoodie for you", "LIVE");
        audit();
        reset(mailer);

        serveCatalog(List.of("Qualmark"), List.of("Zorvex"));
        audit();
        assertThat(alertOf(listing)).containsEntry("urgency", "WATCH").containsEntry("mark_status", "PENDING").containsEntry("status", "NEW");
        assertThat(mails(w)).as("watched is never sent at once").isEmpty();
        dispatcher.sendSummary(w.client());
        assertThat(bodyFor(w, w.sellerA())).contains("A-1", "Theo dõi");

        morningOf(MONDAY.plusDays(1));
        reset(mailer);
        catalogAndAudit("Qualmark", "Zorvex");
        assertThat(alertOf(listing)).containsEntry("urgency", "FIX_NOW").containsEntry("mark_status", "REGISTERED").containsEntry("status", "NEW");
        assertThat(bodyFor(w, w.sellerA())).contains("A-1", "Cần sửa ngay");
    }
}
