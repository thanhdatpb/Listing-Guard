package com.thanhdatpb.listingguard.api.ads;

import static org.assertj.core.api.Assertions.*;
import static com.thanhdatpb.listingguard.api.ads.AdsFixtures.*;
import static com.thanhdatpb.listingguard.api.ads.AdsModels.*;
import com.thanhdatpb.listingguard.api.TestcontainersConfig;
import com.thanhdatpb.listingguard.api.client.ClientProvisioning;
import com.thanhdatpb.listingguard.api.console.*;
import com.thanhdatpb.listingguard.api.workspace.*;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/** Uses the real proxied keyword service: a mock cannot reveal rollback-only propagation. */
@SpringBootTest(properties={"listing-guard.workspace.enabled=true","listing-guard.ads.sp.enabled=true","listing-guard.phrase-screening.enabled=false",
    "spring.servlet.multipart.max-file-size=25MB","spring.servlet.multipart.max-request-size=60MB","listing-guard.console.enabled=true",
    "listing-guard.console.base-url=https://console.example.test","listing-guard.console.mail-from=noreply@example.test","spring.mail.host=mail.example.test"})
@ActiveProfiles("test") @Import(TestcontainersConfig.class)
class AdsScreeningTransactionIntegrationTest {
    @Autowired AdsService service;
    @Autowired ClientProvisioning clients;
    @Autowired ConsoleAccountRepository users;
    @Autowired WorkspaceAccess access;
    @Autowired WorkspaceAccounts accounts;
    @Autowired JdbcTemplate jdbc;
    @Autowired org.springframework.transaction.support.TransactionTemplate transaction;
    @MockitoBean JavaMailSender mail;
    @Test void screeningRefusalReturnsFixFindingsWithoutPoisoningTheBatchTransaction() {
        var client=clients.createClient("ads-tx-"+UUID.randomUUID().toString().substring(0,16));
        var user=users.saveAndFlush(new ConsoleAccount("ads-tx-"+UUID.randomUUID()+"@example.test",client.getId(),ConsoleRole.ADMIN));
        var actor=access.actor(new ConsoleUser(user.getEmail(),client.getId())).orElseThrow();
        var account=accounts.create(client.getId(),Marketplace.AMAZON,"Synthetic transaction account",null,ExportFormat.XLSM);
        service.template(actor,account.id(),Product.SP,workbook(CURRENT,List.of()),"Sponsored Products",1,VALUES,false);
        Row c=campaign("C"),g=group("C","G"),k=keyword("C","G","synthetic phrase","Exact");
        var b=service.create(actor,account.id(),new Draft("Synthetic","US",List.of(c,g,k)));
        transaction.executeWithoutResult(status->{
            var validation=service.validate(actor,account.id(),b.id());
            assertThat(validation.findings()).anyMatch(f->f.rowId().equals(k.id()) && f.level()==Level.FIX && f.code().equals("keyword-unchecked"));
            jdbc.update("UPDATE ads_batch SET name='Still usable' WHERE client_id=? AND account_id=? AND id=?",client.getId(),account.id(),b.id());
        });
        assertThat(service.batch(actor,account.id(),b.id()).name()).isEqualTo("Still usable");
        assertThatThrownBy(()->service.export(actor,account.id(),b.id(),1)).isInstanceOf(AdsFailure.class);
        assertThat(service.batch(actor,account.id(),b.id()).status()).isEqualTo(Status.DRAFT);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM ads_export_log WHERE client_id=? AND batch_id=?",Integer.class,client.getId(),b.id())).isZero();
    }
}
