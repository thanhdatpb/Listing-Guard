package com.thanhdatpb.listingguard.api.ads;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceProperties;
import com.thanhdatpb.listingguard.workspace.sheets.*;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;
import static com.thanhdatpb.listingguard.api.ads.AdsModels.*;

final class AdsFixtures {
    static final ObjectMapper JSON = JsonMapper.builder().findAndAddModules().build();
    static final WorkspaceProperties BOUNDS = org.springframework.boot.context.properties.bind.Binder
        .get(new org.springframework.mock.env.MockEnvironment()).bindOrCreate("listing-guard.workspace",WorkspaceProperties.class);
    static AdsConfiguration config() {
        try { return new AdsConfiguration(JSON); } catch(java.io.IOException e) { throw new AssertionError(e); }
    }
    static AdsSheets sheets() { return new AdsSheets(config(),BOUNDS); }
    static final Map<String,Set<String>> VALUES = Map.of("matchType",Set.of("Exact","Phrase","Broad","Negative Exact","Negative Phrase"),
        "biddingStrategy",Set.of("Synthetic Fixed"));
    static final List<String> CURRENT = List.of("SKU","Campaign Name","Product","Entity","Operation","Campaign ID","Ad Group ID","Keyword ID","Ad ID",
        "Ad Group Name","Keyword Text","Match Type","Bid","Ad Group Default Bid","Daily Budget","State","Start Date","End Date","Targeting Type","Bidding Strategy","Spend");
    static final List<String> LEGACY = List.of("Record ID","Record Type","Campaign","Ad Group","Max Bid","Keyword","Match Type","SKU","Status",
        "Daily Budget","Start Date","End Date","Targeting Type","Bidding Strategy","Sales");
    static byte[] workbook(List<String> headers,List<Map<String,String>> values) {
        return SheetWriter.table(headers,values.stream().map(row->headers.stream().map(h->SheetCell.text(row.get(h))).toList()).toList(),SheetLimits.defaults());
    }
    static Template template(boolean legacy) { return sheets().parse(Product.SP,workbook(legacy?LEGACY:CURRENT,List.of()),"Sponsored Products",1,VALUES).template(); }
    static Row campaign(String name) {
        return new Row(UUID.randomUUID(),Entity.CAMPAIGN,Operation.CREATE,name,null,null,null,null,false,null,new BigDecimal("2"),
            LocalDate.of(2026,1,2),null,Targeting.MANUAL,"Synthetic Fixed",State.ENABLED);
    }
    static Row group(String campaign,String name) {
        return new Row(UUID.randomUUID(),Entity.AD_GROUP,Operation.CREATE,campaign,name,null,null,null,false,new BigDecimal("0.05"),null,null,null,null,null,State.ENABLED);
    }
    static Row keyword(String campaign,String group,String text,String match) {
        return new Row(UUID.randomUUID(),Entity.KEYWORD,Operation.CREATE,campaign,group,null,text,match,false,new BigDecimal("0.02"),null,null,null,null,null,State.ENABLED);
    }
    static Row update(Row r,BigDecimal bid,BigDecimal budget,State state) {
        return new Row(r.id(),r.entity(),Operation.UPDATE,r.campaign(),r.adGroup(),r.sku(),r.keyword(),r.matchType(),r.negative(),bid,budget,null,null,null,null,state);
    }
    static Batch batch(List<Row> rows) { return new Batch(UUID.randomUUID(),UUID.randomUUID(),"Synthetic batch","US",Status.DRAFT,1,rows); }
    static Map<String,Indexed> index(List<Row> rows) {
        Map<String,Indexed> result=new LinkedHashMap<>();
        for(Row r:rows) {
            var entry=new Indexed(r.entity(),r.negative(),r.campaign(),Objects.requireNonNullElse(r.adGroup(),""),Objects.requireNonNullElse(r.keyword(),""),
                Objects.requireNonNullElse(r.matchType(),""),Objects.requireNonNullElse(r.sku(),""),"900","901",switch(r.entity()){
                    case CAMPAIGN->"900";case AD_GROUP->"901";case KEYWORD->"902";case PRODUCT_AD->"903";case TARGET->"904";},"Enabled");
            result.put(AdsSheets.identity(entry),entry);
        }
        return result;
    }
}
