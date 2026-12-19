package com.thanhdatpb.listingguard.api.ads;

import static org.assertj.core.api.Assertions.*;
import static com.thanhdatpb.listingguard.api.ads.AdsFixtures.*;
import static com.thanhdatpb.listingguard.api.ads.AdsModels.*;
import com.thanhdatpb.listingguard.workspace.sheets.*;
import java.util.*;
import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

class AdsReviewTest {
    private AdsSheets.Parsed parse(List<String> headers,List<Map<String,String>> rows) {
        return sheets().parse(Product.SP,workbook(headers,rows),"Sponsored Products",1,VALUES);
    }
    private void refuses(String code,Runnable action) {
        assertThatThrownBy(action::run).isInstanceOf(AdsFailure.class)
            .satisfies(e->assertThat(((AdsFailure)e).getBody().getDetail()).isEqualTo("ads."+code));
    }
    @Test void indexRejectsBlankProductAndInconsistentIdsBeforeReplacingAnything() {
        refuses("index-product",()->sheets().index(parse(CURRENT,List.of(Map.of("Entity","Campaign","Campaign Name","C","Campaign ID","100","State","Enabled")))));
        var campaign=Map.of("Product","Sponsored Products","Entity","Campaign","Campaign Name","C","Campaign ID","100","State","Enabled");
        var group=Map.of("Product","Sponsored Products","Entity","Ad Group","Campaign Name","C","Campaign ID","999","Ad Group Name","G","Ad Group ID","101","State","Enabled");
        refuses("index-parent-id",()->sheets().index(parse(CURRENT,List.of(campaign,group))));
        var duplicate=Map.of("Product","Sponsored Products","Entity","Campaign","Campaign Name","Different","Campaign ID","100","State","Enabled");
        refuses("index-ambiguous",()->sheets().index(parse(CURRENT,List.of(campaign,duplicate))));
    }
    @Test void currentProductDropdownIsValidatedAndKeywordWhitespaceCannotHideDuplicates() {
        var t=template(false);var allowed=new LinkedHashMap<>(t.validValues());allowed.put("product",Set.of("Other Product"));
        t=new Template(t.headers(),t.columns(),allowed,t.dialect());
        Row c=campaign("C"),g=group("C","G");
        var validation=new AdsValidator(sheets()).validate(batch(List.of(c,g,keyword("C","G","phrase","Exact"),keyword("C","G"," phrase ","Exact"))),t,config().defaults(),Map.of());
        assertThat(validation.findings()).extracting(Finding::code).contains("template-value-product","duplicate-keyword");
    }
    @Test void resultsAcceptSpecificIdsOrCompleteNamesWithoutAnEntityOrMessageColumn() {
        var k=keyword("C","G","phrase","Exact");var indexed=index(List.of(k));
        var result=sheets().results(parse(List.of("Keyword ID","Error Code"),List.of(Map.of("Keyword ID","902","Error Code","SYNTH"))),List.of(k),indexed);
        assertThat(result).hasSize(1);assertThat(result.getFirst().rowId()).isEqualTo(k.id());
        result=sheets().results(parse(List.of("Campaign Name","Ad Group Name","Keyword Text","Match Type","Error Message"),List.of(
            Map.of("Campaign Name","C","Ad Group Name","G","Keyword Text","phrase","Match Type","Exact","Error Message","Synthetic"))),
            List.of(campaign("C"),group("C","G"),k),indexed);
        assertThat(result.getFirst().rowId()).isEqualTo(k.id());
    }
    @Test void resultsNeverFallBackToNamesWhenASuppliedIdContradictsTheSnapshot() {
        Row c=campaign("C"),g=group("C","G"),k=keyword("C","G","phrase","Exact");
        var headers=List.of("Campaign Name","Ad Group Name","Keyword Text","Match Type","Campaign ID","Keyword ID","Error Message");
        var result=sheets().results(parse(headers,List.of(Map.of("Campaign Name","C","Ad Group Name","G","Keyword Text","phrase","Match Type","Exact",
            "Campaign ID","wrong-parent","Keyword ID","902","Error Message","Synthetic"))),List.of(c,g,k),index(List.of(c,g,k)));
        assertThat(result.getFirst().rowId()).isNull();assertThat(result.getFirst().resolution()).isEqualTo("UNMATCHED");
    }
    @Test void legacyResultDialectComesFromRecordTypeEvenWithoutRecordId() {
        var ad=new Row(UUID.randomUUID(),Entity.PRODUCT_AD,Operation.CREATE,"C","G","SYNTH",null,null,false,null,null,null,null,null,null,State.ENABLED);
        var result=sheets().results(parse(List.of("Record Type","Campaign","Ad Group","SKU","Error Code"),List.of(
            Map.of("Record Type","Ad","Campaign","C","Ad Group","G","SKU","SYNTH","Error Code","SYNTH"))),List.of(ad),Map.of());
        assertThat(result.getFirst().rowId()).isEqualTo(ad.id());
    }
    @Test void mixedOrAmbiguousResultIdentitiesStayUnattached() {
        var k=keyword("C","G","phrase","Exact");
        var duplicate=keyword("C","G","phrase","Exact");
        var result=sheets().results(parse(List.of("Campaign Name","Ad Group Name","Keyword Text","Match Type","Error Code"),List.of(
            Map.of("Campaign Name","C","Ad Group Name","G","Keyword Text","phrase","Match Type","Exact","Error Code","SYNTH"))),List.of(k,duplicate),Map.of());
        assertThat(result.getFirst().resolution()).isEqualTo("AMBIGUOUS");
    }
    @Test void informationalNameColumnsAreReadAsFallbacksAndNeverOverrideWritableNames() {
        var headers=new ArrayList<>(CURRENT);headers.addAll(List.of("Campaign Name (Informational only)","Ad Group Name (Informational only)"));
        var parsed=parse(headers,List.of(Map.of("Product","Sponsored Products","Entity","Campaign","Campaign ID","100","State","Enabled",
            "Campaign Name (Informational only)","Exact Case")));
        assertThat(sheets().index(parsed).getFirst().campaign()).isEqualTo("Exact Case");
        var c=campaign("Writable name");
        var output=SheetReader.read(sheets().export(Product.SP,parsed.template(),List.of(c),Map.of()),"Sponsored Products",SheetLimits.defaults());
        assertThat(output.row(2).get(parsed.template().columns().get("campaign"))).isEqualTo("Writable name");
        assertThat(output.row(2).size()).isLessThanOrEqualTo(parsed.template().columns().get("campaignInfo"));
        parsed=parse(headers,List.of(Map.of("Product","Sponsored Products","Entity","Campaign","Campaign ID","100","State","Enabled",
            "Campaign Name","Primary","Campaign Name (Informational only)","Fallback")));
        assertThat(sheets().index(parsed).getFirst().campaign()).isEqualTo("Primary");
    }
    @Test void oldStoredIndexesWithConflictingParentIdsCannotSupplyUpdateRows() {
        Row c=campaign("C"),g=group("C","G");
        var indexed=new LinkedHashMap<>(index(List.of(c,g)));
        var original=indexed.get(AdsSheets.identity(g));
        indexed.put(AdsSheets.identity(g),new Indexed(Entity.AD_GROUP,false,"C","G","","","","wrong-parent",original.adGroupId(),original.entityId(),"Enabled"));
        var report=new AdsValidator(sheets()).validate(batch(List.of(update(g,new BigDecimal("0.05"),null,null))),template(false),config().defaults(),indexed);
        assertThat(report.findings()).anyMatch(f->f.level()==Level.FIX && f.code().equals("index-parent-id"));
    }
    @Test void oldPersistedMappingsCannotWriteNamesIntoInformationalOnlyColumns() {
        var t=template(false);var headers=new ArrayList<>(t.headers());
        headers.set(t.columns().get("campaign"),"Campaign Name (Informational only)");
        var old=new Template(headers,t.columns(),t.validValues(),t.dialect());
        refuses("missing-column-campaign",()->sheets().export(Product.SP,old,List.of(campaign("C")),Map.of()));
        var report=new AdsValidator(sheets()).validate(batch(List.of(campaign("C"))),old,config().defaults(),Map.of());
        assertThat(report.findings()).anyMatch(f->f.level()==Level.FIX && f.code().equals("missing-column-campaign"));
    }
    @Test void everyAmbiguousAliasHasATranslatedProblemAndPolicyRemainsConfigurable() throws Exception {
        var en=new Properties();var vi=new Properties();
        try(var input=new java.io.InputStreamReader(getClass().getResourceAsStream("/messages.properties"),java.nio.charset.StandardCharsets.UTF_8)) { en.load(input); }
        try(var input=new java.io.InputStreamReader(getClass().getResourceAsStream("/messages_vi.properties"),java.nio.charset.StandardCharsets.UTF_8)) { vi.load(input); }
        for(var alias:config().aliases(Product.SP).entrySet()) {
            assertThatThrownBy(()->parse(List.of(alias.getValue().getFirst(),alias.getValue().getFirst()),List.of())).isInstanceOf(AdsFailure.class)
                .satisfies(error->{
                    String key=((AdsFailure)error).getBody().getDetail();
                    assertThat(en).containsKey(key);assertThat(vi).containsKey(key);
                });
        }
        var original=config().defaults();
        assertThatCode(()->config().validate(new Policy(original.namingPattern(),20001,original.brandKeywordLevel(),original.marketplaces(),original.roleMapping(),original.suggestedBidLevel())))
            .doesNotThrowAnyException();
        refuses("policy",()->config().validate(new Policy(original.namingPattern(),200,original.brandKeywordLevel(),Map.of("us",original.marketplaces().get("US")),original.roleMapping(),original.suggestedBidLevel())));
    }
    @Test void everyLiteralAdsFailureAndFindingHasBothMessageTranslations() throws Exception {
        var en=new Properties();var vi=new Properties();
        try(var input=new java.io.InputStreamReader(getClass().getResourceAsStream("/messages.properties"),java.nio.charset.StandardCharsets.UTF_8)) { en.load(input); }
        try(var input=new java.io.InputStreamReader(getClass().getResourceAsStream("/messages_vi.properties"),java.nio.charset.StandardCharsets.UTF_8)) { vi.load(input); }
        var failure=java.util.regex.Pattern.compile("(?:AdsFailure\\.invalid\\(|Level\\.(?:FIX|WATCH|OK),)\\s*\"([a-z-]+)\"\\s*\\)");
        try(var files=java.nio.file.Files.list(java.nio.file.Path.of("src/main/java/com/thanhdatpb/listingguard/api/ads"))) {
            for(var path:files.filter(f->f.toString().endsWith(".java")).toList()) {
                var matcher=failure.matcher(java.nio.file.Files.readString(path));
                while(matcher.find()) {
                    assertThat(en).as(path+":"+matcher.group(1)).containsKey("ads."+matcher.group(1));
                    assertThat(vi).as(path+":"+matcher.group(1)).containsKey("ads."+matcher.group(1));
                }
            }
        }
    }
}
