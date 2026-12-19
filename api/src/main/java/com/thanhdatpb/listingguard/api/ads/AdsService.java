package com.thanhdatpb.listingguard.api.ads;

import com.thanhdatpb.listingguard.api.workspace.*;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess.Actor;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.Marketplace;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import static com.thanhdatpb.listingguard.api.ads.AdsModels.*;

@Service
@AdsEnabled
@Transactional
public class AdsService {
    public static final String EXPORT_PERMISSION = "ads-export";
    @io.swagger.v3.oas.annotations.media.Schema(name="AdsSpTemplateSaved")
    public record TemplateSaved(UUID id, Template template, int indexedEntities) {}
    private final AdsStore store;
    private final AdsSheets sheets;
    private final AdsConfiguration config;
    private final AdsValidator validator;
    private final AdsListingEligibility listings;
    private final AdsKeywordChecks keywords;
    private final WorkspaceAccess access;
    private final WorkspaceProperties bounds;
    public AdsService(AdsStore store, AdsSheets sheets, AdsConfiguration config, AdsValidator validator,
            AdsListingEligibility listings, AdsKeywordChecks keywords, WorkspaceAccess access, WorkspaceProperties bounds) {
        this.store=store; this.sheets=sheets; this.config=config; this.validator=validator;
        this.listings=listings; this.keywords=keywords; this.access=access; this.bounds=bounds;
    }
    private Policy scope(Actor actor, UUID account, boolean write) {
        if(write) { store.lock(actor.clientId(),account); }
        var seller=access.account(actor,account).orElseThrow(AdsFailure::missing);
        if(write && access.projects()!=null && access.projects().visibleProjects(actor).stream()
                .noneMatch(project->Objects.equals(project.id(),seller.projectId()) && project.enabled())) {
            throw new AdsFailure(HttpStatus.FORBIDDEN,"project-disabled");
        }
        if(seller.marketplace()!=Marketplace.AMAZON || !seller.enabled()) { throw AdsFailure.invalid("amazon-account-required"); }
        return store.policy(actor.clientId(),account,config.defaults());
    }
    private void exportPermission(Actor actor, Policy policy) {
        if(!policy.exportRoles().contains(actor.role().name())) { throw new AdsFailure(HttpStatus.FORBIDDEN,EXPORT_PERMISSION); }
    }
    private static void admin(Actor actor) { if(!actor.admin()) { throw new AdsFailure(HttpStatus.FORBIDDEN,"admin-required"); } }
    public Policy policy(Actor actor,UUID account) { return scope(actor,account,false); }
    public Policy policy(Actor actor,UUID account,Policy policy) {
        scope(actor,account,true); admin(actor); config.validate(policy); store.savePolicy(actor.clientId(),account,policy); return policy;
    }
    public String name(Actor actor,UUID account,Map<String,String> tokens) { return AdsNaming.generate(scope(actor,account,false).namingPattern(),tokens); }
    public TemplateSaved template(Actor actor,UUID account,byte[] bytes,String sheet,int headerRow,Map<String,Set<String>> validValues,boolean index) {
        scope(actor,account,true); admin(actor);
        var parsed=sheets.parse(bytes,sheet,headerRow,validValues);
        sheets.require(parsed.template(),"entity","campaign","state");
        if(!parsed.template().dialect().equals("legacy")) { sheets.require(parsed.template(),"operation","product"); }
        // Parse all entities before any write so a malformed download cannot replace a good index.
        var entries=index?sheets.index(parsed):List.<Indexed>of();
        UUID id=store.template(actor.clientId(),account,actor.accountId(),parsed.template());
        if(index) { store.replaceIndex(actor.clientId(),account,entries); }
        return new TemplateSaved(id,parsed.template(),entries.size());
    }
    public List<Batch> list(Actor actor,UUID account) { scope(actor,account,false); return store.list(actor.clientId(),account); }
    public Batch batch(Actor actor,UUID account,UUID batch) { scope(actor,account,false); return store.batch(actor.clientId(),account,batch); }
    public Batch create(Actor actor,UUID account,Draft input) {
        Policy policy=scope(actor,account,true); exportPermission(actor,policy);
        Draft draft=shape(input);
        // Listing admission is checked on addition AND again immediately before export.
        requireListings(actor,account,draft.rows());
        UUID id=store.create(actor.clientId(),account,actor.accountId(),draft);
        return store.batch(actor.clientId(),account,id);
    }
    public Batch save(Actor actor,UUID account,UUID batch,long version,Draft input) {
        Policy policy=scope(actor,account,true); exportPermission(actor,policy);
        store.batch(actor.clientId(),account,batch);
        Draft draft=shape(input); requireListings(actor,account,draft.rows());
        store.save(actor.clientId(),account,batch,version,draft);
        return store.batch(actor.clientId(),account,batch);
    }
    public Validation validate(Actor actor,UUID account,UUID batch) {
        Policy policy=scope(actor,account,true); exportPermission(actor,policy);
        Batch b=store.batch(actor.clientId(),account,batch);
        return validation(actor,account,b,store.template(actor.clientId(),account,batch),policy,store.index(actor.clientId(),account));
    }
    private Validation validation(Actor actor,UUID account,Batch b,Template t,Policy p,Map<String,Indexed> index) {
        var findings=new ArrayList<>(validator.validate(b,t,p,index).findings());
        var eligible=listings.eligible(actor,account,skus(b.rows()));
        for(Row row:b.rows()) {
            if(row.entity()==Entity.PRODUCT_AD && !Boolean.TRUE.equals(eligible.get(row.sku()))) { AdsValidator.add(findings,row.id(),Level.FIX,"listing-ineligible"); }
        }
        findings.addAll(keywords.check(actor,b.rows(),p.brandKeywordLevel()));
        return new Validation(List.copyOf(findings));
    }
    public Exported export(Actor actor,UUID account,UUID batch,long version) {
        Policy policy=scope(actor,account,true); exportPermission(actor,policy);
        Batch b=store.batch(actor.clientId(),account,batch);
        if(b.status()!=Status.DRAFT || b.version()!=version) { throw new AdsFailure(HttpStatus.CONFLICT,"batch-changed"); }
        Template t=store.template(actor.clientId(),account,batch);
        var index=store.index(actor.clientId(),account);
        Validation result=validation(actor,account,b,t,policy,index);
        if(result.blocked()) {
            var failure=AdsFailure.invalid("export-blocked"); failure.getBody().setProperty("findings",result.findings()); throw failure;
        }
        byte[] bytes=sheets.export(t,b.rows(),index);
        int count=(int)b.rows().stream().map(Row::campaign).distinct().count();
        // Freeze only the identities used by this batch, never another campaign's downloaded metadata.
        Map<String,Indexed> used=new LinkedHashMap<>();
        b.rows().forEach(r->{ var entry=index.get(AdsSheets.identity(r)); if(entry!=null) { used.put(AdsSheets.identity(r),entry); } });
        store.exported(actor.clientId(),account,b,used,count);
        return new Exported(bytes,count,b.rows().size());
    }
    public UploadResult results(Actor actor,UUID account,UUID batch,byte[] bytes,String sheet,int headerRow) {
        Policy policy=scope(actor,account,true); exportPermission(actor,policy);
        Batch b=store.batch(actor.clientId(),account,batch);
        if(b.status()!=Status.EXPORTED) { throw AdsFailure.invalid("not-exported"); }
        var parsed=sheets.parse(bytes,sheet,headerRow,Map.of());
        return store.results(actor.clientId(),account,batch,actor.accountId(),sheets.results(parsed,b.rows(),store.exportedIndex(actor.clientId(),account,batch)));
    }
    public UploadResult results(Actor actor,UUID account,UUID batch,UUID result) {
        scope(actor,account,false); return store.results(actor.clientId(),account,batch,result);
    }
    private void requireListings(Actor actor,UUID account,List<Row> rows) {
        var requested=skus(rows);
        var eligible=listings.eligible(actor,account,requested);
        if(requested.stream().anyMatch(sku->!Boolean.TRUE.equals(eligible.get(sku)))) { throw AdsFailure.invalid("listing-ineligible"); }
    }
    private static Set<String> skus(List<Row> rows) {
        var skus=new HashSet<String>(); rows.stream().filter(r->r.entity()==Entity.PRODUCT_AD).forEach(r->skus.add(r.sku())); return skus;
    }
    private Draft shape(Draft draft) {
        if(draft==null || draft.name()==null || draft.name().isBlank() || draft.name().length()>200 || draft.marketplace()==null
                || !draft.marketplace().matches("[A-Z0-9_-]{2,32}") || draft.rows().size()>bounds.importMaxRows()) { throw AdsFailure.invalid("batch"); }
        Set<UUID> ids=new HashSet<>();
        for(Row row:draft.rows()) {
            if(row==null || row.id()==null || !ids.add(row.id()) || row.entity()==null || row.operation()==null || row.campaign()==null) { throw AdsFailure.invalid("row"); }
            for(String text:Arrays.asList(row.campaign(),row.adGroup(),row.sku(),row.keyword())) {
                if(text!=null && text.length()>1000) { throw AdsFailure.invalid("row-length"); }
            }
            for(String text:Arrays.asList(row.matchType(),row.biddingStrategy())) {
                if(text!=null && text.length()>200) { throw AdsFailure.invalid("row-length"); }
            }
            for(var number:Arrays.asList(row.bid(),row.budget())) {
                if(number!=null && (number.precision()>30 || Math.abs((long)number.scale())>10)) { throw AdsFailure.invalid("number"); }
            }
        }
        return draft;
    }
}
