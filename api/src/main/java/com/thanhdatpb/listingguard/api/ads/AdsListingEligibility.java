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
import static com.thanhdatpb.listingguard.api.ads.AdsModels.*;

/** Reuses the stored audit, the export gate and the same attention classifier as the listing table. Never runs listing checks. */
@Component
@AdsEnabled
public class AdsListingEligibility {
    private final WorkspaceListings listings;
    private final ListingStatusService gate;
    private final ObjectProvider<AuditStore> audits;
    private final ObjectProvider<QueueService> queue;
    private final WorkspaceAccess access;
    private final AdsStore store;
    private final Clock clock;
    public AdsListingEligibility(WorkspaceListings listings, ListingStatusService gate, ObjectProvider<AuditStore> audits,
            ObjectProvider<QueueService> queue, WorkspaceAccess access, AdsStore store, Clock clock) {
        this.listings=listings; this.gate=gate; this.audits=audits; this.queue=queue; this.access=access; this.store=store; this.clock=clock;
    }
    /** One answer for every SKU asked, with the reason when it may not be advertised. */
    public Map<String,Sku> assess(Actor actor, UUID account, Collection<String> skus) {
        if(skus.isEmpty()) { return Map.of(); }
        var ids=new HashMap<String,UUID>();
        listings.existing(actor.clientId(),account,skus).forEach((sku,existing)->ids.put(sku,existing.id()));
        return judge(actor,access.account(actor,account).orElseThrow(AdsFailure::missing),skus,ids);
    }
    /** The same answer for listings already read from a page of this account: their ids and the account are not read again. */
    public Map<String,Sku> listed(Actor actor, WorkspaceModels.SellerAccount seller, Map<String,UUID> ids) {
        return ids.isEmpty() ? Map.of() : judge(actor,seller,ids.keySet(),ids);
    }
    private Map<String,Sku> judge(Actor actor, WorkspaceModels.SellerAccount seller, Collection<String> skus, Map<String,UUID> ids) {
        UUID account=seller.id();
        var found=listings.findMany(actor.clientId(),ids.values());
        AuditStore auditStore=audits.getIfAvailable();
        var stored=auditStore==null?Map.<UUID,com.thanhdatpb.listingguard.api.workspace.audit.AuditModels.StoredAudit>of():auditStore.audits(actor.clientId(),found.keySet());
        var verdicts=gate.verdictsOf(actor.clientId(),found.values(),stored);
        Map<UUID,ListingAttention.SetAttention> attention=Map.of();
        QueueService work=queue.getIfAvailable();
        if(work!=null && seller.projectId()!=null) { attention=ListingAttention.of(work.setUnits(actor,List.of(seller.projectId())),clock.instant()); }
        var stopped=store.discontinued(actor.clientId(),account,ids.keySet());
        // Only accounts this person sees are asked, so the answer never tells of a project that is not theirs.
        var missing=skus.stream().filter(sku->sku!=null && !ids.containsKey(sku)).toList();
        var elsewhere=missing.isEmpty() ? Set.<String>of() : store.inAccounts(actor.clientId(),
            access.accounts(actor).stream().map(WorkspaceModels.SellerAccount::id).filter(id->!id.equals(account)).toList(),missing);
        Map<String,Sku> result=new HashMap<>();
        for(String sku:skus) {
            UUID id=ids.get(sku);
            var listing=id==null?null:found.get(id);
            if(listing==null) {
                result.put(sku,new Sku(elsewhere.contains(sku)?SkuState.OTHER_ACCOUNT:SkuState.NOT_FOUND,Risk.UNCHECKED,false));
                continue;
            }
            var v=verdicts.get(id);
            var a=stored.get(id);
            var concerns=attention.get(id);
            boolean live=live(listing) && !stopped.contains(sku);
            boolean checked=v!=null && a!=null && a.trademarkReason()!=null && !a.trademarkReason().holdsBack()
                && !Set.of("NONE","STALE","INCOMPLETE").contains(v.state());
            boolean now=concerns!=null && concerns.items().stream().anyMatch(i->i.severity()==ListingAttention.Severity.NOW);
            boolean error=v!=null && a!=null && (a.errorCount()>0 || "ERROR".equals(v.state()));
            Risk risk=error||now ? Risk.FIX : !checked ? Risk.UNCHECKED : "CLEAN".equals(v.state()) ? Risk.OK : Risk.WATCH;
            // An override cannot turn a current FIX/UNCHECKED listing into an eligible ad.
            boolean clean=checked && !error && !now && v.mayGo() && Set.of("CLEAN","WARNING","NEW_RISK").contains(v.state()) && v.blocks().isEmpty();
            SkuState state=listing.role()==WorkspaceTypes.ListingRole.PARENT ? SkuState.PARENT : !live ? SkuState.NOT_LIVE
                : !checked && !error ? SkuState.UNCHECKED : !clean ? SkuState.NOT_CLEAN : SkuState.OK;
            result.put(sku,new Sku(state,risk,live));
        }
        return result;
    }
    /** What the marketplace said of the listing when it is known, else the status a person gave it. */
    private static boolean live(WorkspaceModels.Listing listing) {
        var marketplace=listing.marketplaceState()==null?null:listing.marketplaceState().liveStatus();
        return marketplace!=null ? marketplace==WorkspaceTypes.LiveStatus.LIVE : listing.status()==WorkspaceTypes.ListingStatus.LIVE;
    }
}
