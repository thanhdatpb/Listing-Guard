package com.thanhdatpb.listingguard.api.ads;

import com.thanhdatpb.listingguard.api.workspace.*;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess.Actor;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditStore;
import com.thanhdatpb.listingguard.api.workspace.queue.QueueService;
import com.thanhdatpb.listingguard.api.app.listings.ListingAttention;
import java.time.Clock;
import java.util.*;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/** Reuses the stored audit, the export gate and the same attention classifier as the listing table. Never runs listing checks. */
@Component
@AdsEnabled
public class AdsListingEligibility {
    private final WorkspaceListings listings;
    private final ListingStatusService gate;
    private final ObjectProvider<AuditStore> audits;
    private final ObjectProvider<QueueService> queue;
    private final WorkspaceAccess access;
    private final Clock clock;
    public AdsListingEligibility(WorkspaceListings listings, ListingStatusService gate, ObjectProvider<AuditStore> audits,
            ObjectProvider<QueueService> queue, WorkspaceAccess access, Clock clock) {
        this.listings=listings; this.gate=gate; this.audits=audits; this.queue=queue; this.access=access; this.clock=clock;
    }
    public Map<String,Boolean> eligible(Actor actor, UUID account, Collection<String> skus) {
        if(skus.isEmpty()) { return Map.of(); }
        var existing=listings.existing(actor.clientId(),account,skus);
        var found=listings.findMany(actor.clientId(),existing.values().stream().map(WorkspaceListings.Existing::id).toList());
        var verdicts=gate.verdictsOf(actor.clientId(),found.values());
        AuditStore store=audits.getIfAvailable();
        var stored=store==null?Map.<UUID,com.thanhdatpb.listingguard.api.workspace.audit.AuditModels.StoredAudit>of():store.audits(actor.clientId(),found.keySet());
        Map<UUID,ListingAttention.SetAttention> attention=Map.of();
        QueueService work=queue.getIfAvailable();
        var seller=access.account(actor,account).orElseThrow(AdsFailure::missing);
        if(work!=null && seller.projectId()!=null) { attention=ListingAttention.of(work.setUnits(actor,List.of(seller.projectId())),clock.instant()); }
        Map<String,Boolean> result=new HashMap<>();
        for(String sku:skus) {
            var e=existing.get(sku);
            var v=e==null?null:verdicts.get(e.id());
            var a=e==null?null:stored.get(e.id());
            var concerns=e==null?null:attention.get(e.id());
            // An override cannot turn a current FIX/UNCHECKED listing into an eligible ad.
            boolean ready=v!=null && v.mayGo() && Set.of("CLEAN","WARNING","NEW_RISK").contains(v.state()) && v.blocks().isEmpty()
                && a!=null && a.errorCount()==0 && a.trademarkReason()!=null && !a.trademarkReason().holdsBack()
                && (concerns==null || concerns.items().stream().noneMatch(i->i.severity()==ListingAttention.Severity.NOW));
            result.put(sku,ready);
        }
        return result;
    }
}
