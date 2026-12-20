package com.thanhdatpb.listingguard.api.workspace.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doReturn;

import com.thanhdatpb.listingguard.api.workspace.ListingStatusService.Block;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectService;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectSettings;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

@TestPropertySource(properties = "listing-guard.workspace.block-on-error=false")
class StrictTrademarkBusinessGateOffIntegrationTest extends ReviewBase {

    @Autowired private ProjectService projects;
    @MockitoSpyBean private AuditWorker background;

    @Test
    void disablingTheBusinessGateCannotSatisfyMandatoryVerification() {
        doReturn(true).when(background).backgroundAvailable();
        Set_ s = cleanSet(1);
        var ids = java.util.List.of(s.parent().id());
        assertThat(statuses.gateActive()).isFalse();
        assertThat(statuses.verdicts(s.w().client(), ids).get(s.parent().id()).mayGo()).isTrue();

        projects.putSetting(actorOf(s.w().owner()), s.w().alpha().id(), ProjectSettings.TRADEMARK_VERIFICATION,
                ProjectSettings.TrademarkVerification.REQUIRE_COMPLETE_CATALOG.name());

        var verdict = statuses.verdicts(s.w().client(), ids).get(s.parent().id());
        assertThat(verdict.blocks()).contains(Block.TRADEMARK_CATALOG_UNAVAILABLE);
        assertThat(verdict.mayGo()).isFalse();
    }
}
