package com.thanhdatpb.listingguard.api.ads;

import com.thanhdatpb.listingguard.api.workspace.*;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess.Actor;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.Marketplace;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.ListingFilter;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.ListingSummary;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.SellerAccount;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.ProjectRole;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectStore;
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
    /** What a person may do with the ads of one account (ADR-100). {@code writeAll} and {@code readAll} are false for a seller: own and assigned only. */
    @io.swagger.v3.oas.annotations.media.Schema(name="AdsSpRights")
    public record Rights(boolean manage, boolean write, boolean writeAll, boolean readAll) {
        static final Rights ALL = new Rights(true,true,true,true);
        static final Rights SELLER = new Rights(false,true,false,false);
        static final Rights READ = new Rights(false,false,false,true);
        static final Rights NONE = new Rights(false,false,false,false);
    }
    @io.swagger.v3.oas.annotations.media.Schema(name="AdsSpPerson")
    public record Person(UUID id, String email) {}
    public record Setup(Policy policy, Rights rights, AdsStore.Stored template, int indexedEntities, AdsStore.BidFileSummary bids, List<Person> sellers,
                        Product product, List<Product> products) {}
    /** A listing of the account as a person picks it for a product ad. */
    public record SkuChoice(String sku, Sku answer) {}
    public record SkuPage(List<SkuChoice> items, long total, int page, int pages) {}
    public record Filled(List<Row> rows, List<UUID> missing, int filled) {}
    private record Scope(Policy policy, SellerAccount seller, Rights rights) {}

    private final AdsStore store;
    private final AdsSheets sheets;
    private final AdsBids bidFiles;
    private final AdsConfiguration config;
    private final AdsValidator validator;
    private final AdsListingEligibility listings;
    private final AdsKeywordChecks keywords;
    private final WorkspaceAccess access;
    private final WorkspaceListings workspace;
    private final org.springframework.beans.factory.ObjectProvider<ProjectStore> projects;
    private final WorkspaceProperties bounds;
    private final com.thanhdatpb.listingguard.api.workspace.feed.ErrorHints hints;
    private final org.springframework.core.env.Environment environment;
    public AdsService(AdsStore store, AdsSheets sheets, AdsBids bidFiles, AdsConfiguration config, AdsValidator validator,
            AdsListingEligibility listings, AdsKeywordChecks keywords, WorkspaceAccess access, WorkspaceListings workspace,
            org.springframework.beans.factory.ObjectProvider<ProjectStore> projects, WorkspaceProperties bounds,
            com.thanhdatpb.listingguard.api.workspace.feed.ErrorHints hints, org.springframework.core.env.Environment environment) {
        this.environment=environment;
        this.hints=hints;
        this.store=store; this.sheets=sheets; this.bidFiles=bidFiles; this.config=config; this.validator=validator;
        this.listings=listings; this.keywords=keywords; this.access=access; this.workspace=workspace; this.projects=projects; this.bounds=bounds;
    }
    private Scope scope(Actor actor, UUID account, boolean write) {
        if(write) { store.lock(actor.clientId(),account); }
        var seller=access.account(actor,account).orElseThrow(AdsFailure::missing);
        if(write && access.projects()!=null && access.projects().visibleProjects(actor).stream()
                .noneMatch(project->Objects.equals(project.id(),seller.projectId()) && project.enabled())) {
            throw new AdsFailure(HttpStatus.FORBIDDEN,"project-disabled");
        }
        if(seller.marketplace()!=Marketplace.AMAZON || !seller.enabled()) { throw AdsFailure.invalid("amazon-account-required"); }
        Policy policy=store.policy(actor.clientId(),account,config.defaults());
        return new Scope(policy,seller,rights(actor,seller,policy));
    }
    /** ADMIN keeps everything. Others follow their role in the account's project, unless the account's policy says ADMIN only. */
    private Rights rights(Actor actor, SellerAccount seller, Policy policy) {
        if(actor.admin()) { return Rights.ALL; }
        var rules=access.projects();
        // Without projects there are no roles to map: reading stays open to the client, writing is an ADMIN's.
        if(rules==null || policy.roleMapping()==RoleMapping.ADMIN_ONLY) { return Rights.READ; }
        return rules.roleIn(actor,seller.projectId()).map(role->switch(role) {
            case LEAD -> Rights.ALL;
            case SELLER -> Rights.SELLER;
            case REVIEWER -> Rights.READ;
            // ADR-111: never answered by roleIn, which does not count a designer's membership
            case DESIGNER -> Rights.NONE;
        }).orElse(Rights.NONE);
    }
    /** The products switched on, in their own order. */
    public List<Product> products() {
        return Arrays.stream(Product.values()).filter(product->AdsProducts.enabled(environment,product)).toList();
    }
    /** A product that is switched off is not there. */
    private Product on(Product product) {
        Product wanted=product!=null ? product : products().getFirst();
        if(!AdsProducts.enabled(environment,wanted)) { throw AdsFailure.missing(); }
        return wanted;
    }
    private static void require(boolean may, String code) {
        if(!may) { throw new AdsFailure(HttpStatus.FORBIDDEN,code); }
    }
    private Scope writer(Actor actor, UUID account) {
        Scope scope=scope(actor,account,true); require(scope.rights().write(),EXPORT_PERMISSION); return scope;
    }
    private Scope manager(Actor actor, UUID account) {
        Scope scope=scope(actor,account,true); require(scope.rights().manage(),"manage-required"); return scope;
    }
    /** The batch, unless it is another person's and this one sees only their own: then it is not there. */
    private Batch visible(Actor actor, Scope scope, UUID account, UUID batch) {
        Batch b=store.batch(actor.clientId(),account,batch);
        if(!scope.rights().readAll() && !actor.accountId().equals(b.createdBy()) && !actor.accountId().equals(b.assignedTo())) { throw AdsFailure.missing(); }
        return b;
    }

    /** The accounts an ad plan can be made for: Amazon, switched on, and seen by this person. */
    @Transactional(readOnly=true)
    public List<SellerAccount> accounts(Actor actor) {
        return access.accounts(actor).stream().filter(a->a.marketplace()==Marketplace.AMAZON && a.enabled()).toList();
    }
    public Setup setup(Actor actor, UUID account, Product asked) {
        Product product=on(asked);
        Scope scope=scope(actor,account,false);
        List<Person> sellers=List.of();
        ProjectStore people=projects.getIfAvailable();
        if(scope.rights().manage() && people!=null && scope.seller().projectId()!=null) {
            sellers=people.members(actor.clientId(),scope.seller().projectId()).stream().filter(m -> m.enabled() && m.role() == ProjectRole.SELLER)
                .map(m->new Person(m.accountId(),m.email())).toList();
        }
        return new Setup(scope.policy(),scope.rights(),store.currentTemplate(actor.clientId(),account,product).orElse(null),
            store.indexSize(actor.clientId(),account,product),store.bidSummary(actor.clientId(),account).orElse(null),sellers,product,products());
    }
    public Policy policy(Actor actor,UUID account) { return scope(actor,account,false).policy(); }
    public Policy policy(Actor actor,UUID account,Policy policy) {
        manager(actor,account); config.validate(policy); store.savePolicy(actor.clientId(),account,policy); return policy;
    }
    public String name(Actor actor,UUID account,Map<String,String> tokens) { return AdsNaming.generate(scope(actor,account,false).policy().namingPattern(),tokens); }
    /** A first look at a file, so a person picks the sheet and the header row and reads how the columns are taken. Nothing is stored. */
    public AdsSheets.Preview preview(Actor actor,UUID account,Product product,byte[] bytes,String sheet,int headerRow) {
        require(scope(actor,account,false).rights().write(),EXPORT_PERMISSION);
        return sheets.preview(on(product),bytes,sheet,headerRow);
    }
    public TemplateSaved template(Actor actor,UUID account,Product asked,byte[] bytes,String sheet,int headerRow,Map<String,Set<String>> validValues,boolean index) {
        manager(actor,account);
        Product product=on(asked);
        var parsed=sheets.parse(product,bytes,sheet,headerRow,validValues);
        sheets.require(parsed.template(),"entity","campaign","state");
        if(!parsed.template().dialect().equals("legacy")) { sheets.require(parsed.template(),"operation","product"); }
        // Parse all entities before any write so a malformed download cannot replace a good index.
        var entries=index?sheets.index(parsed):List.<Indexed>of();
        UUID id=store.template(actor.clientId(),account,actor.accountId(),product,parsed.template());
        if(index) { store.replaceIndex(actor.clientId(),account,product,entries); }
        return new TemplateSaved(id,parsed.template(),entries.size());
    }
    public int suggestedBids(Actor actor,UUID account,byte[] bytes,String sheet,int headerRow) {
        manager(actor,account);
        var bids=bidFiles.parse(bytes,sheet,headerRow);
        store.replaceBids(actor.clientId(),account,bids);
        return bids.size();
    }
    /** Puts the suggested bid of the chosen level on the new keywords of a plan that is not saved yet. A keyword without one keeps its bid, else its ad group's. */
    public Filled fill(Actor actor,UUID account,Product product,String marketplace,BidLevel level,List<Row> rows) {
        Scope scope=writer(actor,account);
        if(level==null || rows==null || rows.size()>bounds.importMaxRows() || rows.stream().anyMatch(Objects::isNull)) { throw AdsFailure.invalid("batch"); }
        Limits limits=scope.policy().limits(on(product),marketplace);
        if(limits==null) { throw AdsFailure.invalid("marketplace-unconfigured"); }
        var bids=store.bids(actor.clientId(),account);
        var groupBids=new HashMap<String,java.math.BigDecimal>();
        for(Row row:rows) {
            if(row.entity()==Entity.AD_GROUP && row.bid()!=null) { groupBids.put(AdsSheets.key(row.campaign(),row.adGroup()),row.bid()); }
        }
        var result=new ArrayList<Row>(rows.size());
        var missing=new ArrayList<UUID>();
        int filled=0;
        for(Row row:rows) {
            if(!AdsBids.takesSuggestion(row)) { result.add(row); continue; }
            var suggested=AdsBids.lookup(bids,row).map(bid->bid.at(level));
            if(suggested.isPresent()) {
                filled++;
                result.add(row.withBid(AdsBids.within(suggested.get(),limits)));
            } else {
                missing.add(row.id());
                result.add(row.bid()!=null ? row : row.withBid(groupBids.get(AdsSheets.key(row.campaign(),row.adGroup()))));
            }
        }
        return new Filled(List.copyOf(result),List.copyOf(missing),filled);
    }
    /** The listings of the account, a page at a time, each with its level, whether it is live and why it cannot be advertised. */
    public SkuPage skus(Actor actor,UUID account,String query,int page) {
        Scope scope=scope(actor,account,false);
        var found=workspace.list(actor.clientId(),new ListingFilter(account,null,null,null,false,query==null?"":query,
            scope.seller().projectId()==null?null:Set.of(scope.seller().projectId())),page);
        var ids=new LinkedHashMap<String,UUID>();
        found.items().forEach(item->ids.put(item.sku(),item.id()));
        var answers=listings.listed(actor,scope.seller(),ids);
        var items=new ArrayList<SkuChoice>(ids.keySet().stream().map(sku->new SkuChoice(sku,answers.get(sku))).toList());
        // A SKU typed in full that this account does not hold is answered too, with the reason.
        String typed=query==null?"":query.strip();
        if(items.isEmpty() && !typed.isEmpty()) {
            var answer=listings.assess(actor,account,List.of(typed)).get(typed);
            if(answer!=null && answer.state()==SkuState.OTHER_ACCOUNT) { items.add(new SkuChoice(typed,answer)); }
        }
        return new SkuPage(items,found.total(),found.page(),found.pages());
    }
    public List<Summary> list(Actor actor,UUID account) {
        Scope scope=scope(actor,account,false);
        var on=products();
        return store.list(actor.clientId(),account,scope.rights().readAll()?null:actor.accountId()).stream().filter(line->on.contains(line.product())).toList();
    }
    public Batch batch(Actor actor,UUID account,UUID batch) { return visible(actor,scope(actor,account,false),account,batch); }
    public Batch create(Actor actor,UUID account,Draft input) {
        writer(actor,account);
        Draft draft=shape(input);
        on(draft.product());
        // Listing admission is checked on addition AND again immediately before export.
        requireListings(actor,account,draft.rows());
        UUID id=store.create(actor.clientId(),account,actor.accountId(),draft);
        return store.batch(actor.clientId(),account,id);
    }
    public Batch save(Actor actor,UUID account,UUID batch,long version,Draft input) {
        Scope scope=writer(actor,account);
        Batch stored=visible(actor,scope,account,batch);
        Draft draft=shape(input);
        // The template of a batch is of one product, so the product stays.
        if(on(draft.product())!=stored.product()) { throw AdsFailure.invalid("batch"); }
        requireListings(actor,account,draft.rows());
        store.save(actor.clientId(),account,batch,version,draft);
        return store.batch(actor.clientId(),account,batch);
    }
    /** A new draft with the rows of a batch under new row ids, on the current template. It is checked like any draft when it is saved, checked and exported. */
    public Batch copy(Actor actor,UUID account,UUID batch,String name) {
        Scope scope=writer(actor,account);
        Batch from=visible(actor,scope,account,batch);
        var draft=shape(new Draft(name==null || name.isBlank()?from.name():name,from.marketplace(),
            from.rows().stream().map(row->row.withId(UUID.randomUUID())).toList(),from.bidLevel(),on(from.product())));
        return store.batch(actor.clientId(),account,store.create(actor.clientId(),account,actor.accountId(),draft));
    }
    /** A lead gives a batch to a seller of the project, or takes it back with null. No approval step follows. */
    public Batch assign(Actor actor,UUID account,UUID batch,UUID assignee) {
        Scope scope=manager(actor,account);
        visible(actor,scope,account,batch);
        if(assignee!=null) {
            ProjectStore people=projects.getIfAvailable();
            boolean seller=people!=null && people.memberships(actor.clientId(),assignee).get(scope.seller().projectId())==ProjectRole.SELLER;
            if(!seller) { throw AdsFailure.invalid("assignee"); }
        }
        store.assign(actor.clientId(),account,batch,assignee);
        return store.batch(actor.clientId(),account,batch);
    }
    public Validation validate(Actor actor,UUID account,UUID batch) {
        Scope scope=writer(actor,account);
        Batch b=visible(actor,scope,account,batch);
        return validation(actor,account,b,store.template(actor.clientId(),account,batch),scope.policy(),store.index(actor.clientId(),account,on(b.product())));
    }
    private Validation validation(Actor actor,UUID account,Batch b,Template t,Policy p,Map<String,Indexed> index) {
        var findings=new ArrayList<>(validator.validate(b,t,p,index).findings());
        var answers=listings.assess(actor,account,skus(b.rows()));
        for(Row row:b.rows()) {
            if(row.entity()!=Entity.PRODUCT_AD) { continue; }
            var answer=answers.get(row.sku());
            if(answer==null || !answer.usable()) { AdsValidator.add(findings,row.id(),Level.FIX,code(answer)); }
        }
        if(b.bidLevel()!=null) {
            var bids=store.bids(actor.clientId(),account);
            for(Row row:b.rows()) {
                if(AdsBids.takesSuggestion(row) && AdsBids.lookup(bids,row).map(bid->bid.at(b.bidLevel())).isEmpty()) {
                    AdsValidator.add(findings,row.id(),Level.WATCH,"no-suggested-bid");
                }
            }
        }
        findings.addAll(keywords.check(actor,b.rows(),p.brandKeywordLevel()));
        return new Validation(List.copyOf(findings));
    }
    private static String code(Sku answer) {
        return "sku-" + (answer==null?SkuState.NOT_FOUND:answer.state()).name().toLowerCase(Locale.ROOT).replace('_','-');
    }
    public Exported export(Actor actor,UUID account,UUID batch,long version) {
        Scope scope=writer(actor,account);
        Batch b=visible(actor,scope,account,batch);
        if(b.status()!=Status.DRAFT || b.version()!=version) { throw new AdsFailure(HttpStatus.CONFLICT,"batch-changed"); }
        Template t=store.template(actor.clientId(),account,batch);
        var index=store.index(actor.clientId(),account,on(b.product()));
        Validation result=validation(actor,account,b,t,scope.policy(),index);
        if(result.blocked()) {
            var failure=AdsFailure.invalid("export-blocked"); failure.getBody().setProperty("findings",result.findings()); throw failure;
        }
        byte[] bytes=sheets.export(b.product(),t,b.rows(),index);
        int count=(int)b.rows().stream().map(Row::campaign).distinct().count();
        // Freeze only the identities used by this batch, never another campaign's downloaded metadata.
        Map<String,Indexed> used=new LinkedHashMap<>();
        b.rows().forEach(r->{ var entry=index.get(AdsSheets.identity(r)); if(entry!=null) { used.put(AdsSheets.identity(r),entry); } });
        store.exported(actor.clientId(),account,b,used,count,actor.accountId());
        return new Exported(bytes,count,b.rows().size(),b.product());
    }
    public UploadResult results(Actor actor,UUID account,UUID batch,byte[] bytes,String sheet,int headerRow) {
        Scope scope=writer(actor,account);
        Batch b=visible(actor,scope,account,batch);
        if(b.status()!=Status.EXPORTED) { throw AdsFailure.invalid("not-exported"); }
        var parsed=sheets.parse(on(b.product()),bytes,sheet,headerRow,Map.of());
        return hinted(actor,scope,store.results(actor.clientId(),account,batch,actor.accountId(),sheets.results(parsed,b.rows(),store.exportedIndex(actor.clientId(),account,batch))));
    }
    public UploadResult results(Actor actor,UUID account,UUID batch,UUID result) {
        Scope scope=scope(actor,account,false);
        visible(actor,scope,account,batch);
        return hinted(actor,scope,store.results(actor.clientId(),account,batch,result));
    }
    public Optional<UploadResult> latestResults(Actor actor,UUID account,UUID batch) {
        Scope scope=scope(actor,account,false);
        visible(actor,scope,account,batch);
        return store.latestResult(actor.clientId(),account,batch).map(id->hinted(actor,scope,store.results(actor.clientId(),account,batch,id)));
    }
    /** The rows with the hint of each error code beside the message of Amazon (ADR-101). */
    private UploadResult hinted(Actor actor,Scope scope,UploadResult found) {
        UUID project=scope.seller().projectId();
        var known=hints.load(actor.clientId(),com.thanhdatpb.listingguard.api.workspace.feed.ErrorHints.Scope.ADS_RESULTS);
        return new UploadResult(found.id(),found.rows().stream().map(row->new ResultRow(row.fileRow(),row.rowId(),row.code(),row.message(),row.resolution(),
            com.thanhdatpb.listingguard.api.workspace.feed.ErrorHints.pick(known,project,row.code(),row.message()))).toList(),project,hints.mayManage(actor,project));
    }
    /** The ads files of these accounts that this person may see: the same rule as for a batch. */
    @Transactional(readOnly=true)
    public List<AdsStore.ExportedFile> exportedFiles(Actor actor,List<SellerAccount> sellers,int limit) {
        var amazon=sellers.stream().filter(a->a.marketplace()==Marketplace.AMAZON).toList();
        var found=store.exportedFiles(actor.clientId(),amazon.stream().map(SellerAccount::id).toList(),limit);
        Map<UUID,Rights> rights=new java.util.HashMap<>();
        for(SellerAccount seller:amazon) {
            if(found.stream().anyMatch(f->f.account().equals(seller.id()))) {
                rights.put(seller.id(),rights(actor,seller,store.policy(actor.clientId(),seller.id(),config.defaults())));
            }
        }
        return found.stream().filter(f->rights.get(f.account()).readAll() || actor.accountId().equals(f.createdBy()) || actor.accountId().equals(f.assignedTo())).toList();
    }
    /** Refused with the first reason and the SKU it belongs to. */
    private void requireListings(Actor actor,UUID account,List<Row> rows) {
        var answers=listings.assess(actor,account,skus(rows));
        for(Row row:rows) {
            if(row.entity()!=Entity.PRODUCT_AD) { continue; }
            var answer=answers.get(row.sku());
            if(answer==null || !answer.usable()) {
                var failure=AdsFailure.invalid(code(answer));
                if(row.sku()!=null) { failure.getBody().setProperty("at",row.sku()); }
                throw failure;
            }
        }
    }
    private static Set<String> skus(List<Row> rows) {
        var skus=new LinkedHashSet<String>();
        rows.stream().filter(r->r.entity()==Entity.PRODUCT_AD && r.sku()!=null).forEach(r->skus.add(r.sku()));
        return skus;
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
            // Only fields this product knows are stored: nothing else a client sends is kept.
            if(!AdsProducts.fields(draft.product(),row.entity()).containsAll(row.extra().keySet())) { throw AdsFailure.invalid("field-product"); }
            if(row.extra().values().stream().anyMatch(value->value.length()>1000)) { throw AdsFailure.invalid("row-length"); }
            for(var number:Arrays.asList(row.bid(),row.budget())) {
                if(number!=null && (number.precision()>30 || Math.abs((long)number.scale())>10)) { throw AdsFailure.invalid("number"); }
            }
        }
        return draft;
    }
}
