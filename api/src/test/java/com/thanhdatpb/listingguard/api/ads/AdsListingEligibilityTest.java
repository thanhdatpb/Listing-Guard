package com.thanhdatpb.listingguard.api.ads;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import com.thanhdatpb.listingguard.api.workspace.*;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess.Actor;
import com.thanhdatpb.listingguard.api.workspace.audit.*;
import com.thanhdatpb.listingguard.api.workspace.queue.QueueService;
import java.time.Clock;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

class AdsListingEligibilityTest {
    @SuppressWarnings("unchecked")
    @Test void currentAuditAndGateAreBothRequiredAndAMissingSkuCannotPass() {
        var listings=mock(WorkspaceListings.class);var gate=mock(ListingStatusService.class);var store=mock(AuditStore.class);var access=mock(WorkspaceAccess.class);
        ObjectProvider<AuditStore> audits=mock(ObjectProvider.class);ObjectProvider<QueueService> queue=mock(ObjectProvider.class);
        when(audits.getIfAvailable()).thenReturn(store);
        var adapter=new AdsListingEligibility(listings,gate,audits,queue,access,Clock.systemUTC());
        var actor=new Actor(UUID.randomUUID(),UUID.randomUUID(),"synthetic@example.test",true);UUID account=UUID.randomUUID(),id=UUID.randomUUID();
        var listing=mock(WorkspaceModels.Listing.class);var verdict=mock(ListingStatusService.Verdict.class);var audit=mock(AuditModels.StoredAudit.class);
        when(listings.existing(eq(actor.clientId()),eq(account),anyCollection())).thenReturn(Map.of("SYNTH",new WorkspaceListings.Existing(id,UUID.randomUUID(),"hash",actor.accountId(),1,"STANDALONE")));
        when(listings.findMany(eq(actor.clientId()),anyCollection())).thenReturn(Map.of(id,listing));
        when(gate.verdictsOf(eq(actor.clientId()),anyCollection())).thenReturn(Map.of(id,verdict));
        when(store.audits(eq(actor.clientId()),anyCollection())).thenReturn(Map.of(id,audit));
        when(access.account(actor,account)).thenReturn(Optional.of(mock(WorkspaceModels.SellerAccount.class)));
        when(verdict.mayGo()).thenReturn(true);when(verdict.state()).thenReturn("CLEAN");when(verdict.blocks()).thenReturn(Set.of());
        when(audit.trademarkReason()).thenReturn(AuditTypes.TrademarkReason.RAN);
        assertThat(adapter.eligible(actor,account,List.of("SYNTH","MISSING"))).containsEntry("SYNTH",true).containsEntry("MISSING",false);
        when(verdict.state()).thenReturn("INCOMPLETE");assertThat(adapter.eligible(actor,account,List.of("SYNTH"))).containsEntry("SYNTH",false);
        when(verdict.state()).thenReturn("STALE");assertThat(adapter.eligible(actor,account,List.of("SYNTH"))).containsEntry("SYNTH",false);
        when(verdict.state()).thenReturn("ERROR");when(audit.errorCount()).thenReturn(1);
        assertThat(adapter.eligible(actor,account,List.of("SYNTH"))).containsEntry("SYNTH",false);
    }
}
