package com.thanhdatpb.listingguard.api.workspace.audit;

import static com.thanhdatpb.listingguard.api.console.ConsoleTestSupport.signedIn;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.thanhdatpb.listingguard.api.workspace.ListingEditor;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.SellerAccount;
import com.thanhdatpb.listingguard.api.workspace.page.DraftChecker;
import com.thanhdatpb.listingguard.api.workspace.page.WorkspaceFindingFeedback;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.test.web.servlet.MockMvc;

/**
 * With {@code listing-guard.workspace.listing-page.enabled} off (the default), the workspace is what it was (ADR-068 §1): the detail page and the editor are the old
 * pages, the routes of the new page do not exist, the rows of the list link to the listing with no query, nothing of V65 is read or written, and the beans are not there.
 */
class ListingPageDisabledIntegrationTest extends AuditIntegrationBase {

    @Autowired
    MockMvc mvc;
    @Autowired
    ApplicationContext context;
    @Autowired
    ListingEditor editor;
    @Autowired
    WorkspaceAccess access;

    @Test
    void theOldPagesAreTheOnlyPagesAndNoBeanOrRouteOfTheNewOneExists() throws Exception {
        Team team = team();
        SellerAccount shop = etsyShop(team, "Shop");
        Map<String, String> typed = new LinkedHashMap<>();
        typed.put("sku", "OFF-1");
        typed.put("title", "Plain mug");
        typed.put("description", "Plain.");
        typed.put("tags", "gift");
        Listing listing = editor.create(access.actor(team.admin()).orElseThrow(), shop.id(), typed);
        String path = "/console/workspace/listings/" + listing.id();

        String detail = mvc.perform(get(path).with(signedIn(team.admin()))).andReturn().getResponse().getContentAsString();
        assertThat(detail).contains("id=\"detail-edit\"").doesNotContain("id=\"listing-form\"").doesNotContain("workspace-listing.css");
        MvcResultHolder edit = new MvcResultHolder(mvc.perform(get(path + "/edit").with(signedIn(team.admin()))).andReturn());
        assertThat(edit.status()).isEqualTo(200);
        assertThat(edit.body()).contains("id=\"editor-form\"");
        // the routes of the new page are not there (a path with only a GET answers 405 to a POST)
        assertThat(mvc.perform(post(path + "/check").with(signedIn(team.admin())).with(csrf()).param("v.title", "x")).andReturn().getResponse().getStatus()).isIn(404, 405);
        assertThat(mvc.perform(post(path).with(signedIn(team.admin())).with(csrf()).param("version", "0")).andReturn().getResponse().getStatus()).isIn(404, 405);
        // the list links to the listing with no query
        String list = mvc.perform(get("/console/workspace?status=DRAFT").with(signedIn(team.admin()))).andReturn().getResponse().getContentAsString();
        assertThat(list).contains("href=\"" + path + "\"").doesNotContain(path + "?");
        // a feedback address of the workspace is not answered, and no row of V65 exists
        String audit = jdbc.queryForObject("SELECT input_hash FROM workspace_listing_audit WHERE listing_id = ?", String.class, listing.id());
        assertThat(mvc.perform(post("/console/feedback").with(signedIn(team.admin())).with(csrf()).param("pack", "listing-rules").param("checkId", listing.id().toString())
                .param("position", "0").param("audit", audit).param("verdict", "CORRECT")).andReturn().getResponse().getStatus()).isEqualTo(404);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM workspace_finding_verdict WHERE client_id = ?", Long.class, team.client().getId())).isZero();
        assertThat(context.getBeanNamesForType(DraftChecker.class)).isEmpty();
        assertThat(context.getBeanNamesForType(WorkspaceFindingFeedback.class)).isEmpty();
    }

    private record MvcResultHolder(org.springframework.test.web.servlet.MvcResult result) {
        int status() {
            return result.getResponse().getStatus();
        }

        String body() throws Exception {
            return result.getResponse().getContentAsString();
        }
    }
}
