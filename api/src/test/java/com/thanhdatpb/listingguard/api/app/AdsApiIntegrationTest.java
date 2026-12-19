package com.thanhdatpb.listingguard.api.app;

import static com.thanhdatpb.listingguard.api.console.ConsoleTestSupport.signedIn;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import com.thanhdatpb.listingguard.api.perf.CountingDataSourceConfig;
import com.thanhdatpb.listingguard.api.perf.QueryCounter;
import com.thanhdatpb.listingguard.api.workspace.*;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.*;
import com.thanhdatpb.listingguard.workspace.sheets.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.TestPropertySource;

@TestPropertySource(properties="listing-guard.ads.sp.enabled=true")
@Import(CountingDataSourceConfig.class)
class AdsApiIntegrationTest extends AppApiTestBase {
    @Autowired WorkspaceAccounts accounts;
    String path() {
        var account=accounts.create(CLIENT,Marketplace.AMAZON,"Synthetic ads "+UUID.randomUUID(),null,ExportFormat.XLSM,ALPHA,null);
        return "/app-api/ads/accounts/"+account.id();
    }
    private org.springframework.test.web.servlet.request.RequestPostProcessor authorized(String who) throws Exception {
        var session=new org.springframework.mock.web.MockHttpSession();
        String token=body(mvc.perform(get("/app-api/nav").session(session).with(signedIn(user(who)))).andReturn()).path("csrfToken").asText();
        return request->{ request.setSession(session); request.addHeader("X-XSRF-TOKEN",token); return signedIn(user(who)).postProcessRequest(request); };
    }
    @Test void templatesCreateValidateExportAndFreshRolesUseTheExistingSessionAndCsrfRules() throws Exception {
        String base=path();
        mvc.perform(post(base+"/batches").with(signedIn(user("admin"))).contentType("application/json").content("{}"))
            .andExpect(status().isForbidden());
        mvc.perform(post(base+"/batches").with(authorized("reviewer")).contentType("application/json").content("{}"))
            .andExpect(status().isForbidden()).andExpect(jsonPath("$.type").value(org.hamcrest.Matchers.containsString("ads-ads-export")));
        var headers=List.of("Product","Entity","Operation","Campaign ID","Campaign Name","Daily Budget","Start Date","Targeting Type","Bidding Strategy","State");
        byte[] file=SheetWriter.table(headers,List.of(),SheetLimits.defaults());
        mvc.perform(multipart(base+"/templates").file(new MockMultipartFile("file","synthetic.xlsx","application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",file))
            .file(new MockMultipartFile("validValues","","application/json", "{\"biddingStrategy\":[\"Synthetic Fixed\"]}".getBytes(java.nio.charset.StandardCharsets.UTF_8)))
            .param("sheet","Sponsored Products").with(authorized("admin")))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.template.columns.campaign").value(4));
        String input=json.writeValueAsString(Map.of("name","Synthetic plan","marketplace","US","rows",List.of(Map.of(
            "id",UUID.randomUUID().toString(),"entity","CAMPAIGN","operation","CREATE","campaign","Synthetic campaign","budget",2,
            "startDate","2026-01-02","targeting","MANUAL","biddingStrategy","Synthetic Fixed","state","ENABLED"))));
        var created=mvc.perform(post(base+"/batches").with(authorized("admin")).contentType("application/json").content(input))
            .andExpect(status().isOk()).andReturn();
        String id=body(created).path("data").path("id").asText();
        mvc.perform(post(base+"/batches/"+id+"/validate").with(authorized("admin")))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.findings[0].level").value("WATCH"));
        mvc.perform(post(base+"/batches/"+id+"/export").param("version","1").with(authorized("admin")))
            .andExpect(status().isOk()).andExpect(header().string("Content-Disposition","attachment; filename=ads-sp.xlsx"));
        jdbc.update("UPDATE account SET role='MEMBER' WHERE id=?",account("admin"));
        try {
            mvc.perform(post(base+"/batches").with(authorized("admin")).contentType("application/json").content(input))
                .andExpect(status().isNotFound());
        } finally { jdbc.update("UPDATE account SET role='ADMIN' WHERE id=?",account("admin")); }
    }
    @Test void theAdsTemplateOfTheUatPackTakesOneCampaignToAFile() throws Exception {
        String base=path();
        byte[] file=java.nio.file.Files.readAllBytes(java.nio.file.Path.of("../docs/uat/fixtures/ads-sp-template.xlsx"));
        mvc.perform(multipart(base+"/templates").file(new MockMultipartFile("file","ads-sp-template.xlsx","application/octet-stream",file))
            .param("sheet","Sponsored Products").with(authorized("admin"))).andExpect(status().isOk());
        String input=json.writeValueAsString(Map.of("name","UAT plan","marketplace","US","rows",List.of(Map.of(
            "id",UUID.randomUUID().toString(),"entity","CAMPAIGN","operation","CREATE","campaign","UAT campaign","budget",2,
            "startDate","2026-12-31","targeting","MANUAL","biddingStrategy","Synthetic Fixed","state","PAUSED"))));
        var created=mvc.perform(post(base+"/batches").with(authorized("admin")).contentType("application/json").content(input))
            .andExpect(status().isOk()).andReturn();
        String id=body(created).path("data").path("id").asText();
        mvc.perform(post(base+"/batches/"+id+"/export").param("version","1").with(authorized("admin"))).andExpect(status().isOk());
    }
    @Test void invisibleProjectAndMissingColumnsReturnScopedProblems() throws Exception {
        String base=path();
        mvc.perform(get(base+"/batches").with(signedIn(user("outsider")))).andExpect(status().isNotFound());
        byte[] file=SheetWriter.table(List.of("Entity","State"),List.of(),SheetLimits.defaults());
        mvc.perform(multipart(base+"/templates").file(new MockMultipartFile("file","synthetic.xlsx","application/octet-stream",file))
            .param("sheet","Sponsored Products").with(authorized("admin")).header("Accept-Language","en"))
            .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.detail").value("Missing required column: Campaign Name."));
    }

    private static final List<String> SHEET=List.of("Product","Entity","Operation","Campaign ID","Ad Group ID","Keyword ID","Campaign Name","Ad Group Name",
        "SKU","Keyword Text","Match Type","Bid","Daily Budget","Start Date","Targeting Type","Bidding Strategy","State");
    private void template(String base,String who,org.springframework.test.web.servlet.ResultMatcher expected) throws Exception {
        byte[] file=SheetWriter.table(SHEET,List.of(),SheetLimits.defaults());
        mvc.perform(multipart(base+"/templates").file(new MockMultipartFile("file","synthetic.xlsx","application/octet-stream",file))
            .file(new MockMultipartFile("validValues","","application/json",
                "{\"biddingStrategy\":[\"Synthetic Fixed\"],\"matchType\":[\"Exact\"]}".getBytes(java.nio.charset.StandardCharsets.UTF_8)))
            .param("sheet","Sponsored Products").with(authorized(who))).andExpect(expected);
    }
    private static Map<String,Object> campaignRow(String name) {
        return new LinkedHashMap<>(Map.of("id",UUID.randomUUID().toString(),"entity","CAMPAIGN","operation","CREATE","campaign",name,"budget",2,
            "startDate","2026-01-02","targeting","MANUAL","biddingStrategy","Synthetic Fixed","state","PAUSED"));
    }
    private String plan(String name,List<?> rows) throws Exception {
        return json.writeValueAsString(Map.of("name",name,"marketplace","US","rows",rows));
    }
    private String created(String base,String who,String name) throws Exception {
        var answer=mvc.perform(post(base+"/batches").with(authorized(who)).contentType("application/json").content(plan(name,List.of(campaignRow(name)))))
            .andExpect(status().isOk()).andReturn();
        return body(answer).path("data").path("id").asText();
    }
    private String policy(String base,String roleMapping) throws Exception {
        var current=(com.fasterxml.jackson.databind.node.ObjectNode)body(mvc.perform(get(base+"/policy").with(signedIn(user("admin")))).andReturn()).path("data");
        return json.writeValueAsString(current.put("roleMapping",roleMapping));
    }

    @Test void theLeadRunsTheAccountTheSellerWorksOnTheirOwnAndTheReviewerOnlyReads() throws Exception {
        String base=path();
        template(base,"seller",status().isForbidden());
        template(base,"reviewer",status().isForbidden());
        template(base,"lead",status().isOk());
        mvc.perform(get(base+"/setup").with(signedIn(user("lead")))).andExpect(status().isOk())
            .andExpect(jsonPath("$.data.rights.manage").value(true)).andExpect(jsonPath("$.data.sellers[0].id").value(account("seller").toString()));
        mvc.perform(get(base+"/setup").with(signedIn(user("seller")))).andExpect(jsonPath("$.data.rights.write").value(true))
            .andExpect(jsonPath("$.data.rights.manage").value(false)).andExpect(jsonPath("$.data.sellers").isEmpty());
        mvc.perform(get(base+"/setup").with(signedIn(user("reviewer")))).andExpect(jsonPath("$.data.rights.write").value(false))
            .andExpect(jsonPath("$.data.rights.readAll").value(true));

        String leads=created(base,"lead","Lead plan");
        String own=created(base,"seller","Seller plan");
        // the seller sees only their own batch until the lead gives them another one
        mvc.perform(get(base+"/batches").with(signedIn(user("seller")))).andExpect(jsonPath("$.data.length()").value(1))
            .andExpect(jsonPath("$.data[0].id").value(own));
        mvc.perform(get(base+"/batches/"+leads).with(signedIn(user("seller")))).andExpect(status().isNotFound());
        mvc.perform(post(base+"/batches/"+leads+"/validate").with(authorized("seller"))).andExpect(status().isNotFound());
        mvc.perform(post(base+"/batches/"+leads+"/export").param("version","1").with(authorized("seller"))).andExpect(status().isNotFound());
        String toSeller=json.writeValueAsString(Map.of("assignee",account("seller").toString()));
        mvc.perform(put(base+"/batches/"+leads+"/assignee").with(authorized("seller")).contentType("application/json").content(toSeller))
            .andExpect(status().isForbidden());
        mvc.perform(put(base+"/batches/"+leads+"/assignee").with(authorized("lead")).contentType("application/json")
            .content(json.writeValueAsString(Map.of("assignee",account("reviewer").toString())))).andExpect(status().isUnprocessableEntity());
        mvc.perform(put(base+"/batches/"+leads+"/assignee").with(authorized("lead")).contentType("application/json").content(toSeller))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.version").value(1));
        mvc.perform(get(base+"/batches/"+leads).with(signedIn(user("seller")))).andExpect(status().isOk());
        mvc.perform(post(base+"/batches/"+leads+"/validate").with(authorized("seller"))).andExpect(status().isOk())
            .andExpect(jsonPath("$.data.blocked").value(false));
        mvc.perform(post(base+"/batches/"+leads+"/export").param("version","1").with(authorized("seller"))).andExpect(status().isOk());

        mvc.perform(get(base+"/batches").with(signedIn(user("reviewer")))).andExpect(jsonPath("$.data.length()").value(2));
        mvc.perform(get(base+"/batches/"+own).with(signedIn(user("reviewer")))).andExpect(status().isOk());
        mvc.perform(post(base+"/batches/"+own+"/validate").with(authorized("reviewer"))).andExpect(status().isForbidden());
        mvc.perform(post(base+"/batches/"+own+"/export").param("version","1").with(authorized("reviewer"))).andExpect(status().isForbidden());
        mvc.perform(put(base+"/batches/"+own).param("version","1").with(authorized("reviewer")).contentType("application/json")
            .content(plan("Changed",List.of(campaignRow("Changed"))))).andExpect(status().isForbidden());
        mvc.perform(post(base+"/batches/"+own+"/copy").with(authorized("reviewer")).contentType("application/json").content("{}"))
            .andExpect(status().isForbidden());

        // an exported batch is copied into a new draft, never changed
        mvc.perform(post(base+"/batches/"+leads+"/copy").with(authorized("seller")).contentType("application/json").content("{\"name\":\"Copy\"}"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("DRAFT")).andExpect(jsonPath("$.data.name").value("Copy"))
            .andExpect(jsonPath("$.data.rows[0].campaign").value("Lead plan"));
        mvc.perform(get(base+"/batches").with(signedIn(user("outsider")))).andExpect(status().isNotFound());
    }

    private org.springframework.test.web.servlet.ResultActions hint(String who,String action,Map<String,String> values) throws Exception {
        return mvc.perform(post("/app-api/settings/hints/"+action).with(authorized(who)).header("Accept-Language","en").contentType("application/json")
            .content(json.writeValueAsString(Map.of("values",values))));
    }
    @Test void aLeadWritesAHintForTheProjectAndItStandsBesideTheMessageOfTheAdsFile() throws Exception {
        String base=path();
        template(base,"lead",status().isOk());
        String id=created(base,"lead","Hint plan");
        String project=jdbc.queryForObject("SELECT project_id::text FROM workspace_account WHERE id=?",String.class,
            UUID.fromString(base.substring(base.lastIndexOf('/')+1)));
        mvc.perform(post(base+"/batches/"+id+"/export").param("version","1").with(authorized("lead"))).andExpect(status().isOk());
        mvc.perform(get("/app-api/export/files").with(signedIn(user("lead"))).param("kind","ADS"))
            .andExpect(jsonPath("$.data.files[?(@.href =~ /.*"+id+"/)].status").value("WAITING"));
        byte[] results=SheetWriter.table(List.of("Entity","Campaign Name","Error Code","Error Message"),
            List.of(List.of(SheetCell.text("Campaign"),SheetCell.text("Hint plan"),SheetCell.text("E-77"),SheetCell.text("Invented budget message"))),SheetLimits.defaults());
        var upload=multipart(base+"/batches/"+id+"/results").file(new MockMultipartFile("file","synthetic.xlsx","application/octet-stream",results))
            .param("sheet","Sponsored Products").with(authorized("lead"));
        mvc.perform(upload).andExpect(status().isOk()).andExpect(jsonPath("$.data.canAddHint").value(true))
            .andExpect(jsonPath("$.data.rows[0].hint").doesNotExist());

        Map<String,String> wanted=new LinkedHashMap<>(Map.of("scope","ADS_RESULTS","project",project,"code","e-77","contains","budget","text","Gợi ý tổng hợp"));
        hint("seller","add",wanted).andExpect(status().isNotFound());
        hint("lead","add",Map.of("scope","ADS_RESULTS","project","","code","E-77","text","Cả công ty")).andExpect(status().isForbidden());
        hint("lead","add",wanted).andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("ok"));
        mvc.perform(get(base+"/batches/"+id+"/results").with(signedIn(user("seller")))).andExpect(status().isNotFound());
        mvc.perform(get(base+"/batches/"+id+"/results").with(signedIn(user("lead")))).andExpect(jsonPath("$.data.result.rows[0].hint").value("Gợi ý tổng hợp"))
            .andExpect(jsonPath("$.data.result.rows[0].message").value("Invented budget message"));
        mvc.perform(get("/app-api/export/files").with(signedIn(user("lead"))).param("kind","ADS").param("status","ERRORS"))
            .andExpect(jsonPath("$.data.files[0].errors").value(1));
        String hintId=jdbc.queryForObject("SELECT id::text FROM workspace_error_hint WHERE project_id=?",String.class,UUID.fromString(project));
        mvc.perform(get("/app-api/settings/hints").with(signedIn(user("lead")))).andExpect(status().isOk())
            .andExpect(jsonPath("$.data.blocks[1].items[0].forms.length()").value(2));
        hint("seller","delete",Map.of("id",hintId)).andExpect(status().isNotFound());
        hint("lead","delete",Map.of("id",hintId)).andExpect(status().isOk());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM workspace_error_hint WHERE project_id=?",Long.class,UUID.fromString(project))).isZero();
    }

    @Test void anAccountCanFallBackToAdminOnly() throws Exception {
        String base=path();
        template(base,"admin",status().isOk());
        String body=policy(base,"ADMIN_ONLY");
        mvc.perform(put(base+"/policy").with(authorized("seller")).contentType("application/json").content(body)).andExpect(status().isForbidden());
        mvc.perform(put(base+"/policy").with(authorized("admin")).contentType("application/json").content(body)).andExpect(status().isOk());
        for(String who:List.of("lead","seller")) {
            mvc.perform(post(base+"/batches").with(authorized(who)).contentType("application/json").content(plan("No",List.of(campaignRow("No")))))
                .andExpect(status().isForbidden());
            mvc.perform(get(base+"/setup").with(signedIn(user(who)))).andExpect(jsonPath("$.data.rights.manage").value(false))
                .andExpect(jsonPath("$.data.rights.write").value(false));
        }
        mvc.perform(put(base+"/policy").with(authorized("lead")).contentType("application/json").content(policy(base,"PROJECT_ROLES")))
            .andExpect(status().isForbidden());
        created(base,"admin","Admin plan");
    }

    @Test void suggestedBidsAreImportedFilledClampedAndTheMissingOnesReported() throws Exception {
        String base=path();
        template(base,"lead",status().isOk());
        byte[] bids=("Keyword,Match Type,Low,Suggested,High\n"
            + "synthetic mug,Exact,0.30,0.455,0.60\n"
            + "synthetic cup,,0.001,0.001,2000\n").getBytes(java.nio.charset.StandardCharsets.UTF_8);
        mvc.perform(multipart(base+"/suggested-bids").file(new MockMultipartFile("file","bids.csv","text/csv",bids)).with(authorized("seller")))
            .andExpect(status().isForbidden());
        mvc.perform(multipart(base+"/suggested-bids").file(new MockMultipartFile("file","bids.csv","text/csv",bids)).with(authorized("lead")))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.keywords").value(2));
        mvc.perform(get(base+"/setup").with(signedIn(user("seller")))).andExpect(jsonPath("$.data.bids.keywords").value(2));

        var group=Map.of("id",UUID.randomUUID().toString(),"entity","AD_GROUP","operation","CREATE","campaign","Bids","adGroup","Group","bid",0.11,"state","PAUSED");
        var rows=new ArrayList<Object>(List.of(campaignRow("Bids"),group));
        for(String word:List.of("Synthetic  Mug","synthetic cup","synthetic jug")) {
            rows.add(Map.of("id",UUID.randomUUID().toString(),"entity","KEYWORD","operation","CREATE","campaign","Bids","adGroup","Group","keyword",word,
                "matchType","Exact","state","PAUSED"));
        }
        var filled=body(mvc.perform(post(base+"/suggested-bids/fill").with(authorized("seller")).contentType("application/json")
            .content(json.writeValueAsString(Map.of("marketplace","US","level","SUGGESTED","rows",rows)))).andExpect(status().isOk()).andReturn()).path("data");
        assertThat(filled.path("filled").asInt()).isEqualTo(2);
        // rounded to cents, raised to the marketplace minimum, and the ad group's own bid where there is no suggestion
        assertThat(filled.path("rows").get(2).path("bid").decimalValue()).isEqualByComparingTo("0.46");
        assertThat(filled.path("rows").get(3).path("bid").decimalValue()).isEqualByComparingTo("0.02");
        assertThat(filled.path("rows").get(4).path("bid").decimalValue()).isEqualByComparingTo("0.11");
        assertThat(filled.path("missing").size()).isEqualTo(1);

        var draft=Map.of("name","Bids","marketplace","US","bidLevel","SUGGESTED","rows",json.treeToValue(filled.path("rows"),List.class));
        var saved=body(mvc.perform(post(base+"/batches").with(authorized("seller")).contentType("application/json").content(json.writeValueAsString(draft)))
            .andExpect(status().isOk()).andReturn()).path("data");
        var findings=body(mvc.perform(post(base+"/batches/"+saved.path("id").asText()+"/validate").with(authorized("seller"))).andReturn())
            .path("data").path("findings");
        var missing=new ArrayList<String>();
        findings.forEach(f->{ if(f.path("code").asText().equals("no-suggested-bid")) { missing.add(f.path("rowId").asText()); assertThat(f.path("level").asText()).isEqualTo("WATCH"); } });
        assertThat(missing).containsExactly(saved.path("rows").get(4).path("id").asText());
    }

    @Test void aSkuThatCannotBeAdvertisedIsRefusedWithTheReason() throws Exception {
        String base=path();
        template(base,"admin",status().isOk());
        var ad=Map.of("id",UUID.randomUUID().toString(),"entity","PRODUCT_AD","operation","CREATE","campaign","C","adGroup","G","sku","NO-SUCH-SKU","state","PAUSED");
        mvc.perform(post(base+"/batches").with(authorized("admin")).header("Accept-Language","en").contentType("application/json").content(plan("Ads",List.of(ad))))
            .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.type").value(org.hamcrest.Matchers.containsString("ads-sku-not-found")))
            .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.startsWith("NO-SUCH-SKU: ")));
        mvc.perform(get(base+"/skus").with(signedIn(user("seller")))).andExpect(status().isOk()).andExpect(jsonPath("$.data.items").isEmpty());
        mvc.perform(get("/app-api/ads/accounts").with(signedIn(user("outsider")))).andExpect(status().isOk()).andExpect(jsonPath("$.data").isEmpty());
    }

    @Test void theReadsOfTheScreenStayInTheStatementBudget() throws Exception {
        String base=path();
        UUID shop=UUID.fromString(base.substring(base.lastIndexOf('/')+1));
        template(base,"admin",status().isOk());
        jdbc.update("INSERT INTO workspace_template (client_id, account_id, kind, version, source_format, field_row, first_data_row, header_rows, columns, header_hash) "
            + "VALUES (?, ?, 'AMAZON_BULK', 1, 'BUILTIN', 1, 2, '[]'::jsonb, '[]'::jsonb, repeat('0', 64))",CLIENT,shop);
        for(int n=0;n<50;n++) {
            jdbc.update("INSERT INTO workspace_listing (id, client_id, account_id, template_id, sku, role, title, data, fields, content_hash, status, source, owner_account_id) "
                + "SELECT ?, ?, ?, t.id, ?, 'PARENT', 'Synthetic mug', '{}'::jsonb, '{}'::jsonb, repeat('0', 64), 'DRAFT', 'IMPORT', ? "
                + "FROM workspace_template t WHERE t.account_id = ?",UUID.randomUUID(),CLIENT,shop,"SYN-"+n,account("seller"),shop);
        }
        String batch=created(base,"lead","Budget");
        for(String address:List.of(base+"/setup",base+"/skus",base+"/batches",base+"/batches/"+batch,"/app-api/ads/accounts")) {
            mvc.perform(get(address).with(signedIn(user("lead")))).andExpect(status().isOk());
            var counted=QueryCounter.count(()->mvc.perform(get(address).with(signedIn(user("lead")))).andReturn());
            assertThat(counted.result().getResponse().getStatus()).isEqualTo(200);
            assertThat(counted.count()).as("statements of %s%n%s",address,counted.describe()).isLessThanOrEqualTo(15);
        }
    }
}
