package com.thanhdatpb.listingguard.api.ads;

import static org.assertj.core.api.Assertions.*;
import static com.thanhdatpb.listingguard.api.ads.AdsFixtures.*;
import static com.thanhdatpb.listingguard.api.ads.AdsModels.*;
import java.util.*;
import java.math.BigDecimal;
import java.time.Duration;
import org.junit.jupiter.api.Test;

class AdsValidatorTest {
    final AdsValidator validator = new AdsValidator(sheets());
    Row changed(Row row,String field,Object value) {
        var tree=JSON.valueToTree(row); ((com.fasterxml.jackson.databind.node.ObjectNode)tree).set(field,JSON.valueToTree(value));
        return JSON.convertValue(tree,Row.class);
    }
    Validation validate(List<Row> rows,Policy policy,Map<String,Indexed> index) { return validator.validate(batch(rows),template(false),policy,index); }
    @Test void configuredBoundariesAreInclusiveAndNoOtherMarketplaceGetsUsDefaults() {
        var campaign=campaign("Synthetic campaign");var group=group(campaign.campaign(),"Synthetic group");
        for(String amount:List.of("1","1000000")) {
            assertThat(validate(List.of(changed(campaign,"budget",new BigDecimal(amount)),group),config().defaults(),Map.of()).blocked()).isFalse();
        }
        for(String amount:List.of("0.02","1000")) {
            assertThat(validate(List.of(campaign,changed(group,"bid",new BigDecimal(amount))),config().defaults(),Map.of()).blocked()).isFalse();
        }
        var invalid=validate(List.of(changed(campaign,"budget",new BigDecimal("0.99")),changed(group,"bid",new BigDecimal("0.019"))),config().defaults(),Map.of());
        assertThat(invalid.findings()).extracting(Finding::code).contains("budget-range","bid-range");
        var b=batch(List.of(campaign));
        b=new Batch(b.id(),b.accountId(),b.name(),"UNCONFIGURED",b.status(),b.version(),b.rows());
        assertThat(validator.validate(b,template(false),config().defaults(),Map.of()).findings()).extracting(Finding::code).contains("marketplace-unconfigured");
    }
    @Test void exactParentNamesDuplicateKeywordsAndTemplateListsAreEnforced() {
        var c=campaign("Exact Case");var g=group("exact case","group");
        var k=keyword(c.campaign(),g.adGroup(),"fictional phrase","Exact");
        var duplicate=keyword(c.campaign(),g.adGroup(),"FICTIONAL PHRASE","Exact");
        var invalid=validate(List.of(c,g,k,duplicate,keyword(c.campaign(),g.adGroup(),"other","INVALID")),config().defaults(),Map.of());
        assertThat(invalid.findings()).extracting(Finding::code).contains("campaign-parent","ad-group-parent","duplicate-keyword","template-value-matchType","naming");
        var policy=config().defaults();policy=new Policy(policy.namingPattern(),1,policy.brandKeywordLevel(),policy.marketplaces(),policy.roleMapping(),policy.suggestedBidLevel());
        assertThat(validate(List.of(c,campaign("Another")),policy,Map.of()).findings()).extracting(Finding::code).contains("campaign-limit");
    }
    @Test void updatesNeedIndexedIdsAndOnlyAllowBidBudgetState() {
        var c=campaign("Campaign");var g=group(c.campaign(),"Group");var k=keyword(c.campaign(),g.adGroup(),"phrase","Exact");
        var source=List.of(c,g,k);var index=index(source);
        var update=update(k,new BigDecimal("0.05"),null,State.PAUSED);
        assertThat(validate(List.of(update),config().defaults(),index).blocked()).isFalse();
        assertThat(validate(List.of(update),config().defaults(),Map.of()).findings()).extracting(Finding::code).contains("update-id");
        assertThat(validate(List.of(changed(update,"biddingStrategy","Synthetic Fixed")),config().defaults(),index).findings()).extracting(Finding::code).contains("update-fields");
        assertThat(validate(List.of(changed(update,"budget",new BigDecimal("2"))),config().defaults(),index).findings()).extracting(Finding::code).contains("budget-entity");
    }
    @Test void namingHasLiteralPunctuationAndBoundedMatchingForAdjacentTokens() {
        String pattern="[SKU]-[ddmmyy]-[firstname]";
        String name=AdsNaming.generate(pattern,Map.of("SKU","SYNTH","ddmmyy","020126","firstname","Tester"));
        assertThat(name).isEqualTo("SYNTH-020126-Tester");assertThat(AdsNaming.matches(pattern,name)).isTrue();
        assertThat(AdsNaming.matches(pattern,"SYNTH-wrong-Tester")).isFalse();
        assertThatThrownBy(()->AdsNaming.generate("[unknown]",Map.of())).isInstanceOf(AdsFailure.class);
        org.junit.jupiter.api.Assertions.assertTimeoutPreemptively(Duration.ofSeconds(1),()->
            assertThat(AdsNaming.matches(config().defaults().namingPattern(),"a".repeat(1000))).isFalse());
    }
    @Test void missingTemplateListsNeverBecomeAnInventedSetOfAllowedValues() {
        var t=template(false);t=new Template(t.headers(),t.columns(),Map.of(),t.dialect());
        assertThat(validator.validate(batch(List.of(campaign("Campaign"))),t,config().defaults(),Map.of()).findings()).extracting(Finding::code)
            .contains("valid-values-required-biddingStrategy");
    }
}
