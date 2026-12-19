package com.thanhdatpb.listingguard.api.ads;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static com.thanhdatpb.listingguard.api.ads.AdsFixtures.*;
import static com.thanhdatpb.listingguard.api.ads.AdsModels.*;
import com.thanhdatpb.listingguard.api.TestcontainersConfig;
import com.thanhdatpb.listingguard.api.client.*;
import com.thanhdatpb.listingguard.api.console.*;
import com.thanhdatpb.listingguard.api.workspace.*;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess.Actor;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.*;
import com.thanhdatpb.listingguard.workspace.sheets.*;
import java.util.*;
import java.math.BigDecimal;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

@SpringBootTest(properties={"listing-guard.workspace.enabled=true","spring.servlet.multipart.max-file-size=25MB","spring.servlet.multipart.max-request-size=60MB","listing-guard.ads.sp.enabled=true","listing-guard.ads.sb.enabled=true","listing-guard.console.enabled=true",
    "listing-guard.console.base-url=https://console.example.test","listing-guard.console.mail-from=noreply@example.test","spring.mail.host=mail.example.test"})
@ActiveProfiles("test") @Import(TestcontainersConfig.class)
class AdsServiceIntegrationTest {
    @Autowired AdsService service;
    @Autowired ClientProvisioning clients;
    @Autowired ConsoleAccountRepository users;
    @Autowired WorkspaceAccess access;
    @Autowired WorkspaceAccounts accounts;
    @Autowired JdbcTemplate jdbc;
    @Autowired ClientRepository clientRepository;
    @Autowired com.fasterxml.jackson.databind.ObjectMapper objectMapper;
    @Autowired org.springframework.transaction.support.TransactionTemplate transaction;
    @MockitoBean JavaMailSender mail;
    @MockitoBean AdsListingEligibility eligibility;
    @MockitoBean AdsKeywordChecks keywords;
    record Team(Actor admin,Actor member,UUID account) {}
    Team team() {
        var client=clients.createClient("ads-"+UUID.randomUUID().toString().substring(0,20));
        var user=users.saveAndFlush(new ConsoleAccount("admin-"+UUID.randomUUID()+"@example.test",client.getId(),ConsoleRole.ADMIN));
        var member=users.saveAndFlush(new ConsoleAccount("member-"+UUID.randomUUID()+"@example.test",client.getId(),ConsoleRole.MEMBER));
        var actor=access.actor(new ConsoleUser(user.getEmail(),client.getId())).orElseThrow();
        var account=accounts.create(client.getId(),Marketplace.AMAZON,"Synthetic account",null,ExportFormat.XLSM);
        return new Team(actor,access.actor(new ConsoleUser(member.getEmail(),client.getId())).orElseThrow(),account.id());
    }
    @BeforeEach void adapters() {
        when(eligibility.assess(any(),any(),any())).thenReturn(Map.of());
        when(keywords.check(any(),anyList(),any())).thenReturn(List.of());
    }
    void template(Team t) { service.template(t.admin(),t.account(),Product.SP,workbook(CURRENT,List.of()),"Sponsored Products",1,VALUES,false); }
    @Test void aBrandsBatchKeepsItsTypedFieldsAndNeedsItsOwnTemplateAndLimits() {
        Team t=team();template(t);
        var rows=AdsBrandsDisplayTest.brandRows();
        var draft=new Draft("Brands","US",rows,null,Product.SB);
        // a template of Sponsored Products does not serve Sponsored Brands
        assertThatThrownBy(()->service.create(t.admin(),t.account(),draft)).isInstanceOf(AdsFailure.class);
        service.template(t.admin(),t.account(),Product.SB,AdsBrandsDisplayTest.file(Product.SB,AdsBrandsDisplayTest.SB,List.of()),"Sponsored Products",1,
            AdsBrandsDisplayTest.SB_VALUES,false);
        when(eligibility.assess(any(),eq(t.account()),any())).thenReturn(Map.of("SYNTH-SKU",new Sku(SkuState.OK,Risk.OK,true)));
        var b=service.create(t.admin(),t.account(),draft);
        assertThat(service.batch(t.admin(),t.account(),b.id()).rows()).containsExactlyElementsOf(rows);
        assertThat(service.list(t.admin(),t.account())).extracting(Summary::product).containsExactly(Product.SB);
        assertThatThrownBy(()->service.export(t.admin(),t.account(),b.id(),1)).isInstanceOf(AdsFailure.class);
        service.policy(t.admin(),t.account(),AdsBrandsDisplayTest.policy());
        assertThat(service.export(t.admin(),t.account(),b.id(),1).product()).isEqualTo(Product.SB);
        // Sponsored Display is switched off here: it is not there
        assertThatThrownBy(()->service.setup(t.admin(),t.account(),Product.SD)).isInstanceOf(AdsFailure.class);
    }
    @Test void persistsAllEntityTypesAndExportsOnceWithCountsOnly() {
        Team t=team();template(t);
        var c=campaign("Synthetic campaign");var g=group(c.campaign(),"Synthetic group");var k=keyword(c.campaign(),g.adGroup(),"fictional phrase","Exact");
        var ad=new Row(UUID.randomUUID(),Entity.PRODUCT_AD,Operation.CREATE,c.campaign(),g.adGroup(),"SYNTH-SKU",null,null,false,null,null,null,null,null,null,State.ENABLED);
        when(eligibility.assess(any(),eq(t.account()),any())).thenReturn(Map.of("SYNTH-SKU",new Sku(SkuState.OK,Risk.OK,true)));
        var b=service.create(t.admin(),t.account(),new Draft("Synthetic plan","US",List.of(c,g,k,ad)));
        assertThat(service.batch(t.admin(),t.account(),b.id()).rows()).containsExactly(c,g,k,ad);
        var output=service.export(t.admin(),t.account(),b.id(),1);
        assertThat(SheetReader.read(output.bytes(),"Sponsored Products",SheetLimits.defaults()).rowCount()).isEqualTo(5);
        assertThat(service.batch(t.admin(),t.account(),b.id()).status()).isEqualTo(Status.EXPORTED);
        assertThat(jdbc.queryForObject("SELECT row_count FROM ads_export_log WHERE client_id=? AND batch_id=?",Integer.class,t.admin().clientId(),b.id())).isEqualTo(4);
        assertThatThrownBy(()->service.export(t.admin(),t.account(),b.id(),1)).isInstanceOf(AdsFailure.class);
        assertThatThrownBy(()->service.save(t.admin(),t.account(),b.id(),2,new Draft("Changed","US",List.of(c)))).isInstanceOf(AdsFailure.class);
        when(eligibility.assess(any(),eq(t.account()),any())).thenReturn(Map.of("SYNTH-SKU",new Sku(SkuState.NOT_CLEAN,Risk.FIX,true)));
        assertThatThrownBy(()->service.create(t.admin(),t.account(),new Draft("Blocked","US",List.of(ad)))).isInstanceOf(AdsFailure.class);
    }
    @Test void indexUpdatesAndResultsKeepFrozenIdsEvenWhenAccountIndexIsReplaced() {
        Team t=team();var c=campaign("Synthetic campaign");
        var download=workbook(CURRENT,List.of(Map.of("Product","Sponsored Products","Entity","Campaign","Campaign Name",c.campaign(),"Campaign ID","00100","State","Enabled","Spend","12345.67")));
        service.template(t.admin(),t.account(),Product.SP,download,"Sponsored Products",1,VALUES,true);
        var b=service.create(t.admin(),t.account(),new Draft("Update","US",List.of(update(c,null,new BigDecimal("3"),State.PAUSED))));
        var output=service.export(t.admin(),t.account(),b.id(),1);
        assertThat(sheets().cell(AdsFixtures.template(false),SheetReader.read(output.bytes(),"Sponsored Products",SheetLimits.defaults()).row(2),"campaignId")).isEqualTo("00100");
        assertThat(jdbc.queryForObject("SELECT entity_id FROM ads_entity_index WHERE client_id=? AND account_id=?",String.class,t.admin().clientId(),t.account())).isEqualTo("00100");
        download=workbook(CURRENT,List.of(Map.of("Product","Sponsored Products","Entity","Campaign","Campaign Name","Another campaign","Campaign ID","999","State","Enabled")));
        service.template(t.admin(),t.account(),Product.SP,download,"Sponsored Products",1,VALUES,true);
        var headers=new ArrayList<>(CURRENT);headers.add("Error Message");
        var result=service.results(t.admin(),t.account(),b.id(),workbook(headers,List.of(Map.of("Entity","Campaign","Campaign ID","00100","Error Message","Synthetic error"))),"Sponsored Products",1);
        assertThat(result.rows()).hasSize(1);assertThat(result.rows().getFirst().rowId()).isEqualTo(c.id());
        assertThat(service.results(t.admin(),t.account(),b.id(),result.id())).isEqualTo(result);
        assertThatThrownBy(()->service.results(t.admin(),t.account(),UUID.randomUUID(),result.id())).isInstanceOf(AdsFailure.class);
    }
    @Test void staleVersionsTenantIsolationAndDefaultExportPermissionAreEnforced() {
        Team t=team(),other=team();template(t);var draft=new Draft("Synthetic","US",List.of(campaign("Synthetic campaign")));
        assertThatThrownBy(()->service.create(t.member(),t.account(),draft)).isInstanceOf(AdsFailure.class)
            .satisfies(e->assertThat(((AdsFailure)e).getBody().getDetail()).isEqualTo("ads.ads-export"));
        var b=service.create(t.admin(),t.account(),draft);
        assertThatThrownBy(()->service.batch(other.admin(),t.account(),b.id())).isInstanceOf(AdsFailure.class);
        assertThatThrownBy(()->service.batch(other.admin(),other.account(),b.id())).isInstanceOf(AdsFailure.class);
        assertThatThrownBy(()->service.save(t.admin(),t.account(),b.id(),7,draft)).isInstanceOf(AdsFailure.class);
        assertThat(service.batch(t.admin(),t.account(),b.id()).version()).isEqualTo(1);
        assertThat(service.save(t.admin(),t.account(),b.id(),1,draft).version()).isEqualTo(2);
    }
    @Test void exportRevalidatesListingsAndBrandPolicyBeforeWritingAnyLog() {
        Team t=team();template(t);var c=campaign("Synthetic campaign");var g=group(c.campaign(),"Synthetic group");var k=keyword(c.campaign(),g.adGroup(),"fictional phrase","Exact");
        var b=service.create(t.admin(),t.account(),new Draft("Synthetic","US",List.of(c,g,k)));
        when(keywords.check(any(),anyList(),any())).thenReturn(List.of(new Finding(k.id(),Level.FIX,"keyword-mark","ads.keyword-mark","SYNTHMARK")));
        assertThatThrownBy(()->service.export(t.admin(),t.account(),b.id(),1)).isInstanceOf(AdsFailure.class);
        assertThat(service.batch(t.admin(),t.account(),b.id()).status()).isEqualTo(Status.DRAFT);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM ads_export_log WHERE client_id=? AND batch_id=?",Integer.class,t.admin().clientId(),b.id())).isZero();
    }    @Test void tenantExportAndPurgeIncludeAdsWithoutDownloadedPerformance(@org.junit.jupiter.api.io.TempDir java.nio.file.Path folder) throws Exception {
        Team t=team(),other=team();
        byte[] download=workbook(CURRENT,List.of(Map.of("Product","Sponsored Products","Entity","Campaign","Campaign Name","Synthetic campaign","Campaign ID","100","State","Enabled","Spend","12345.67")));
        service.template(t.admin(),t.account(),Product.SP,download,"Sponsored Products",1,VALUES,true);
        var b=service.create(t.admin(),t.account(),new Draft("Synthetic plan","US",List.of(campaign("New synthetic campaign"))));
        template(other);
        var client=clientRepository.findById(t.admin().clientId()).orElseThrow();
        WorkspaceDataCommandsAccess.export(jdbc,clientRepository,objectMapper,transaction,client,folder.resolve("export"));
        String exported=java.nio.file.Files.readString(folder.resolve("export/ads.json"));
        assertThat(exported).contains(b.id().toString(),"ads_campaign").doesNotContain("12345.67",other.admin().clientId().toString());
        WorkspaceDataCommandsAccess.purge(jdbc,clientRepository,objectMapper,transaction,client);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM ads_batch WHERE client_id=?",Integer.class,client.getId())).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM ads_template WHERE client_id=?",Integer.class,other.admin().clientId())).isEqualTo(1);
        assertThat(clientRepository.findById(client.getId())).isPresent();
    }

}
