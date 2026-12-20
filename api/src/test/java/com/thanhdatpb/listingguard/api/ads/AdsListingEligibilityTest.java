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
    private static final java.util.function.Predicate<AdsModels.Sku> USABLE=AdsModels.Sku::usable;
    @SuppressWarnings("unchecked")
    @Test void currentAuditAndGateAreBothRequiredAndAMissingSkuCannotPass() {
        var listings=mock(WorkspaceListings.class);var gate=mock(ListingStatusService.class);var store=mock(AuditStore.class);var access=mock(WorkspaceAccess.class);
        ObjectProvider<AuditStore> audits=mock(ObjectProvider.class);ObjectProvider<QueueService> queue=mock(ObjectProvider.class);
        when(audits.getIfAvailable()).thenReturn(store);
        var ads=mock(AdsStore.class);
        var adapter=new AdsListingEligibility(listings,gate,audits,queue,access,ads,Clock.systemUTC());
        var actor=new Actor(UUID.randomUUID(),UUID.randomUUID(),"synthetic@example.test",true);UUID account=UUID.randomUUID(),id=UUID.randomUUID();
        var listing=mock(WorkspaceModels.Listing.class);var verdict=mock(ListingStatusService.Verdict.class);var audit=mock(AuditModels.StoredAudit.class);
        when(listing.role()).thenReturn(WorkspaceTypes.ListingRole.CHILD);when(listing.status()).thenReturn(WorkspaceTypes.ListingStatus.LIVE);
        when(listings.existing(eq(actor.clientId()),eq(account),anyCollection())).thenReturn(Map.of("SYNTH",new WorkspaceListings.Existing(id,UUID.randomUUID(),"hash",actor.accountId(),1,"STANDALONE")));
        when(listings.findMany(eq(actor.clientId()),anyCollection())).thenReturn(Map.of(id,listing));
        var stored=Map.of(id,audit);
        when(store.audits(eq(actor.clientId()),anyCollection())).thenReturn(stored);
        when(gate.verdictsOf(eq(actor.clientId()),anyCollection(),eq(stored))).thenReturn(Map.of(id,verdict));
        var seller=mock(WorkspaceModels.SellerAccount.class);when(seller.id()).thenReturn(account);when(access.account(actor,account)).thenReturn(Optional.of(seller));
        when(verdict.mayGo()).thenReturn(true);when(verdict.state()).thenReturn("CLEAN");when(verdict.blocks()).thenReturn(Set.of());
        when(audit.trademarkReason()).thenReturn(AuditTypes.TrademarkReason.RAN);
        var answers=adapter.assess(actor,account,List.of("SYNTH","MISSING"));
        assertThat(answers.get("SYNTH")).matches(USABLE).extracting(AdsModels.Sku::risk).isEqualTo(AdsModels.Risk.OK);
        assertThat(answers.get("MISSING").state()).isEqualTo(AdsModels.SkuState.NOT_FOUND);
        var elsewhere=mock(WorkspaceModels.SellerAccount.class);when(elsewhere.id()).thenReturn(UUID.randomUUID());
        when(access.accounts(actor)).thenReturn(List.of(elsewhere));
        when(ads.inAccounts(eq(actor.clientId()),anyCollection(),anyCollection())).thenReturn(Set.of("MISSING"));
        assertThat(adapter.assess(actor,account,List.of("MISSING")).get("MISSING").state()).isEqualTo(AdsModels.SkuState.OTHER_ACCOUNT);
        when(listing.status()).thenReturn(WorkspaceTypes.ListingStatus.EXPORTED);
        assertThat(state(adapter,actor,account)).isEqualTo(AdsModels.SkuState.NOT_LIVE);
        when(listing.status()).thenReturn(WorkspaceTypes.ListingStatus.LIVE);
        when(ads.discontinued(eq(actor.clientId()),eq(account),anyCollection())).thenReturn(Set.of("SYNTH"));
        assertThat(state(adapter,actor,account)).isEqualTo(AdsModels.SkuState.NOT_LIVE);
        when(ads.discontinued(eq(actor.clientId()),eq(account),anyCollection())).thenReturn(Set.of());
        when(listing.role()).thenReturn(WorkspaceTypes.ListingRole.PARENT);
        assertThat(state(adapter,actor,account)).isEqualTo(AdsModels.SkuState.PARENT);
        when(listing.role()).thenReturn(WorkspaceTypes.ListingRole.CHILD);
        when(verdict.state()).thenReturn("INCOMPLETE");assertThat(state(adapter,actor,account)).isEqualTo(AdsModels.SkuState.UNCHECKED);
        when(verdict.state()).thenReturn("STALE");assertThat(state(adapter,actor,account)).isEqualTo(AdsModels.SkuState.UNCHECKED);
        when(verdict.state()).thenReturn("ERROR");when(audit.errorCount()).thenReturn(1);
        assertThat(state(adapter,actor,account)).isEqualTo(AdsModels.SkuState.NOT_CLEAN);
    }
    private static AdsModels.SkuState state(AdsListingEligibility adapter,Actor actor,UUID account) {
        return adapter.assess(actor,account,List.of("SYNTH")).get("SYNTH").state();
    }
}
