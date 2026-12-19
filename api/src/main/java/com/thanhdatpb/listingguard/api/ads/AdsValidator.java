package com.thanhdatpb.listingguard.api.ads;

import java.math.BigDecimal;
import java.util.*;
import org.springframework.stereotype.Component;
import static com.thanhdatpb.listingguard.api.ads.AdsModels.*;

/** Pure plan checks. Listing eligibility and trademark results are supplied by existing services. */
@Component
@AdsEnabled
public class AdsValidator {
    private final AdsSheets sheets;
    public AdsValidator(AdsSheets sheets) { this.sheets = sheets; }
    public Validation validate(Batch batch, Template template, Policy policy, Map<String, Indexed> index) {
        List<Finding> findings = new ArrayList<>();
        try { AdsSheets.validateIndex(index.values()); }
        catch (AdsFailure failure) { add(findings,null,Level.FIX,failure.getBody().getDetail().replace("ads.","")); }
        Product product = batch.product();
        Limits limits = policy.limits(product,batch.marketplace());
        if (limits == null) { add(findings,null,Level.FIX,"marketplace-unconfigured"); }
        long campaigns = batch.rows().stream().map(Row::campaign).distinct().count();
        if (campaigns > policy.maxCampaigns()) { add(findings,null,Level.FIX,"campaign-limit"); }
        if (batch.rows().isEmpty()) { add(findings,null,Level.FIX,"empty-batch"); }
        Map<String,Row> identities = new HashMap<>();
        Set<String> keywords = new HashSet<>();
        for (Row row:batch.rows()) {
            if (identities.putIfAbsent(AdsSheets.identity(row),row) != null) { add(findings,row.id(),Level.FIX,"duplicate-entity"); }
            if (row.entity() == Entity.KEYWORD && !keywords.add(AdsSheets.key(row.campaign(),row.adGroup(),
                    row.keyword()==null?"":row.keyword().strip().toLowerCase(Locale.ROOT),row.matchType()==null?"":row.matchType().toLowerCase(Locale.ROOT)))) {
                add(findings,row.id(),Level.FIX,"duplicate-keyword");
            }
        }
        for (Row row:batch.rows()) {
            UUID id=row.id();
            if (!AdsProducts.allows(product,row.entity())) { add(findings,id,Level.FIX,"entity-product"); continue; }
            if (!AdsProducts.fields(product,row.entity()).containsAll(row.extra().keySet())
                    || product!=Product.SP && (row.targeting()!=null || !blank(row.biddingStrategy()))) { add(findings,id,Level.FIX,"field-product"); continue; }
            if (blank(row.campaign())) { add(findings,id,Level.FIX,"campaign-required"); }
            if (row.entity()==Entity.CAMPAIGN && !blank(row.adGroup())) { add(findings,id,Level.FIX,"campaign-ad-group"); }
            if (row.entity()!=Entity.CAMPAIGN && blank(row.adGroup())) { add(findings,id,Level.FIX,"ad-group-required"); }
            if (row.entity()==Entity.CAMPAIGN || row.entity()==Entity.AD_GROUP) {
                if (!AdsNaming.matches(policy.namingPattern(),row.entity()==Entity.CAMPAIGN?row.campaign():row.adGroup())) { add(findings,id,Level.WATCH,"naming"); }
            }
            if (row.entity()!=Entity.CAMPAIGN && !parent(row,Entity.CAMPAIGN,identities,index)) { add(findings,id,Level.FIX,"campaign-parent"); }
            if ((row.entity()==Entity.KEYWORD || row.entity()==Entity.PRODUCT_AD || row.entity()==Entity.TARGET) && !parent(row,Entity.AD_GROUP,identities,index)) {
                add(findings,id,Level.FIX,"ad-group-parent");
            }
            if (row.entity()==Entity.KEYWORD && (blank(row.keyword()) || blank(row.matchType()))) { add(findings,id,Level.FIX,"keyword-required"); }
            if (row.entity()==Entity.PRODUCT_AD && blank(row.sku())) { add(findings,id,Level.FIX,"sku-required"); }
            // One expression or one audience, typed by the person: never both, never neither.
            if (row.entity()==Entity.TARGET && row.field("targetingExpression").isEmpty()==row.field("audienceId").isEmpty()) {
                add(findings,id,Level.FIX,"target-required");
            }
            String url=row.field("landingPageUrl");
            if (!url.isEmpty() && !url.matches("https://\\S+")) { add(findings,id,Level.FIX,"landing-url"); }
            if (row.negative() && row.entity()!=Entity.KEYWORD) { add(findings,id,Level.FIX,"negative-entity"); }
            if (row.operation()==Operation.CREATE) {
                if (index.containsKey(AdsSheets.identity(row))) { add(findings,id,Level.FIX,"entity-exists"); }
                if (row.state()==null) { add(findings,id,Level.FIX,"state-required"); }
                if (row.entity()==Entity.CAMPAIGN && (row.budget()==null || row.startDate()==null
                        || product==Product.SP && (row.targeting()==null || blank(row.biddingStrategy())))) {
                    add(findings,id,Level.FIX,product==Product.SP?"campaign-fields":"campaign-budget-date");
                }
                // SB bids sit on keywords and targets; an SB ad group may be left without one.
                if ((row.entity()==Entity.AD_GROUP && product!=Product.SB || row.entity()==Entity.TARGET || row.entity()==Entity.KEYWORD && !row.negative())
                        && row.bid()==null) { add(findings,id,Level.FIX,"bid-required"); }
                for (String field:AdsProducts.required(product,row.entity())) {
                    if (row.field(field).isEmpty()) { add(findings,id,Level.FIX,"field-required-"+field); }
                }
                for (String field:AdsProducts.fields(product,row.entity())) {
                    if (AdsProducts.LISTED.contains(field) && !row.field(field).isEmpty()) { validValue(findings,id,template,field,row.field(field)); }
                }
                // The landing page is a store page address, or the products of the campaign.
                if (product==Product.SB && row.entity()==Entity.CAMPAIGN && url.isEmpty()
                        && batch.rows().stream().noneMatch(r->r.entity()==Entity.PRODUCT_AD && Objects.equals(r.campaign(),row.campaign()))) {
                    add(findings,id,Level.FIX,"landing-page");
                }
                if (row.entity()==Entity.KEYWORD) { validValue(findings,id,template,"matchType",row.matchType()); }
                if (row.entity()==Entity.CAMPAIGN && product==Product.SP) { validValue(findings,id,template,"biddingStrategy",row.biddingStrategy()); }
            } else {
                Indexed own=index.get(AdsSheets.identity(row));
                if (own==null || own.entityId().isBlank()) { add(findings,id,Level.FIX,"update-id"); }
                if (own!=null && !template.dialect().equals("legacy") && (row.entity()!=Entity.CAMPAIGN && own.campaignId().isBlank()
                        || (row.entity()==Entity.PRODUCT_AD || row.entity()==Entity.KEYWORD) && own.adGroupId().isBlank())) {
                    add(findings,id,Level.FIX,"update-parent-id");
                }
                if (row.startDate()!=null || row.endDate()!=null || row.targeting()!=null || !blank(row.biddingStrategy())
                        || !AdsProducts.IDENTITY.containsAll(row.extra().keySet())) {
                    add(findings,id,Level.FIX,"update-fields");
                }
                if (row.bid()==null && row.budget()==null && row.state()==null) { add(findings,id,Level.FIX,"empty-update"); }
            }
            if (row.bid()!=null && (row.entity()!=Entity.AD_GROUP && row.entity()!=Entity.KEYWORD && row.entity()!=Entity.TARGET || row.negative())) { add(findings,id,Level.FIX,"bid-entity"); }
            if (row.budget()!=null && row.entity()!=Entity.CAMPAIGN) { add(findings,id,Level.FIX,"budget-entity"); }
            if (row.entity()!=Entity.CAMPAIGN && (row.targeting()!=null || row.startDate()!=null || row.endDate()!=null || !blank(row.biddingStrategy()))) {
                add(findings,id,Level.FIX,"campaign-only-fields");
            }
            if (row.entity()!=Entity.KEYWORD && (!blank(row.keyword()) || !blank(row.matchType()))) { add(findings,id,Level.FIX,"keyword-only-fields"); }
            if (row.entity()!=Entity.PRODUCT_AD && !blank(row.sku())) { add(findings,id,Level.FIX,"sku-only-fields"); }
            if (row.endDate()!=null && row.startDate()!=null && row.endDate().isBefore(row.startDate())) { add(findings,id,Level.FIX,"date-order"); }
            if (limits!=null) {
                if (!inside(row.budget(),limits.budgetMin(),limits.budgetMax())) { add(findings,id,Level.FIX,"budget-range"); }
                if (!inside(row.bid(),limits.bidMin(),limits.bidMax())) { add(findings,id,Level.FIX,"bid-range"); }
            }
            Row campaign=identities.values().stream().filter(r -> r.entity()==Entity.CAMPAIGN && Objects.equals(r.campaign(),row.campaign())).findFirst().orElse(null);
            if (row.entity()==Entity.KEYWORD && !row.negative() && campaign!=null && campaign.targeting()==Targeting.AUTO) { add(findings,id,Level.FIX,"auto-keyword"); }
            try {
                Map<String,String> values=sheets.values(product,template,row,index);
                for(var entry:values.entrySet()) {
                    if (entry.getValue()!=null && !entry.getValue().isEmpty()) {
                        // Product/operation are optional only for the legacy layout. Never silently drop a requested change.
                        if (template.dialect().equals("legacy") && !template.columns().containsKey(entry.getKey())
                                && Set.of("operation","product").contains(entry.getKey())) { continue; }
                        sheets.require(template,entry.getKey());
                        Set<String> allowed=template.validValues().get(entry.getKey());
                        if (allowed!=null && !allowed.contains(entry.getValue())) { add(findings,id,Level.FIX,"template-value-"+entry.getKey()); }
                    }
                }
            } catch (AdsFailure failure) { add(findings,id,Level.FIX,failure.getBody().getDetail().replace("ads.","")); }
        }
        return new Validation(List.copyOf(findings));
    }
    private static boolean parent(Row child, Entity entity, Map<String,Row> rows, Map<String,Indexed> index) {
        String identity=AdsSheets.identity(new Indexed(entity,false,child.campaign(),entity==Entity.AD_GROUP?child.adGroup():"","","","","","","",""));
        return rows.containsKey(identity) || index.containsKey(identity);
    }
    private static boolean inside(BigDecimal value,BigDecimal min,BigDecimal max) { return value==null || value.compareTo(min)>=0 && value.compareTo(max)<=0; }
    private static boolean blank(String s) { return s==null || s.isBlank(); }
    private static void validValue(List<Finding> findings,UUID id,Template template,String field,String value) {
        if (!template.validValues().containsKey(field)) { add(findings,id,Level.FIX,"valid-values-required-"+field); }
        else if (value == null || !template.validValues().get(field).contains(value)) { add(findings,id,Level.FIX,"template-value-"+field); }
    }
    static void add(List<Finding> findings,UUID id,Level level,String code) { findings.add(new Finding(id,level,code,"ads."+code,null)); }
}
