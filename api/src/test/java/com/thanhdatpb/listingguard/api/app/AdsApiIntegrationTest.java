package com.thanhdatpb.listingguard.api.app;

import static com.thanhdatpb.listingguard.api.console.ConsoleTestSupport.signedIn;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import com.thanhdatpb.listingguard.api.workspace.*;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.*;
import com.thanhdatpb.listingguard.workspace.sheets.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.TestPropertySource;

@TestPropertySource(properties="listing-guard.ads.sp.enabled=true")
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
        mvc.perform(post(base+"/batches").with(authorized("seller")).contentType("application/json").content("{}"))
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
}
