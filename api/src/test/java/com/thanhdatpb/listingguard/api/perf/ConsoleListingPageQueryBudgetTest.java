package com.thanhdatpb.listingguard.api.perf;

import static com.thanhdatpb.listingguard.api.console.ConsoleTestSupport.signedIn;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import com.thanhdatpb.listingguard.api.TestcontainersConfig;
import com.thanhdatpb.listingguard.api.client.Client;
import com.thanhdatpb.listingguard.api.client.ClientProvisioning;
import com.thanhdatpb.listingguard.api.console.ConsoleAccount;
import com.thanhdatpb.listingguard.api.console.ConsoleAccountRepository;
import com.thanhdatpb.listingguard.api.console.ConsoleRole;
import com.thanhdatpb.listingguard.api.console.ConsoleUser;
import com.thanhdatpb.listingguard.api.workspace.ListingEditor;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccounts;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.SellerAccount;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ExportFormat;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.Marketplace;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.Brand;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.Project;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectStore;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/**
 * The query budget of the page of a listing (ADR-068 §8, ADR-065): at most {@value ConsoleQueryBudgetBase#BUDGET} statements, with the projects, the rule profiles and the
 * audit on, and the page opened from a list (previous and next), and the number does not grow with the findings the listing has (no N+1). The test of unsaved text
 * is held to a number too. A failure prints every statement.
 */
@SpringBootTest(properties = {
        "listing-guard.workspace.enabled=true",
        "listing-guard.workspace.projects.enabled=true",
        "listing-guard.workspace.rule-profiles.enabled=true",
        "listing-guard.workspace.listing-page.enabled=true",
        "listing-guard.workspace.audit.enabled=true",
        "listing-guard.workspace.audit.auto-start=false",
        "listing-guard.console.enabled=true",
        "listing-guard.console.mode=workspace",
        "listing-guard.console.base-url=https://console.example.test",
        "listing-guard.console.mail-from=noreply@example.test",
        "spring.mail.host=mail.example.test",
        "spring.servlet.multipart.max-file-size=25MB",
        "spring.servlet.multipart.max-request-size=60MB"
})
@ActiveProfiles("test")
@AutoConfigureMockMvc
@Import({TestcontainersConfig.class, CountingDataSourceConfig.class})
class ConsoleListingPageQueryBudgetTest {

    @Autowired
    MockMvc mvc;
    @Autowired
    ClientProvisioning provisioning;
    @Autowired
    ConsoleAccountRepository people;
    @Autowired
    ProjectStore projects;
    @Autowired
    WorkspaceAccounts accounts;
    @Autowired
    ListingEditor editor;
    @Autowired
    WorkspaceAccess access;
    @MockitoBean
    JavaMailSender mailSender;

    private record World(ConsoleUser owner, Listing quiet, Listing noisy, Listing last) {
    }

    private Listing listing(ConsoleUser owner, SellerAccount shop, String sku, String title, String description) {
        Map<String, String> typed = new LinkedHashMap<>();
        typed.put("sku", sku);
        typed.put("title", title);
        typed.put("description", description);
        typed.put("tags", "gift, mug");
        typed.put("price", "19.99");
        typed.put("quantity", "5");
        typed.put("category", "Mugs");
        typed.put("who_made", "i_did");
        typed.put("when_made", "made_to_order");
        return editor.create(access.actor(owner).orElseThrow(), shop.id(), typed);
    }

    private World world() {
        Client client = provisioning.createClient("lq" + UUID.randomUUID().toString().replace("-", "").substring(0, 20));
        ConsoleUser owner = new ConsoleUser("owner-" + UUID.randomUUID() + "@example.test", client.getId());
        people.saveAndFlush(new ConsoleAccount(owner.email(), client.getId(), ConsoleRole.OWNER));
        Project project = projects.createProject(client.getId(), "Alpha", "ALPHA", null);
        Brand brand = projects.createBrand(client.getId(), project.id(), "Zeta Brand", "ZB");
        SellerAccount shop = accounts.create(client.getId(), Marketplace.ETSY, "Shop", "Zeta Brand", ExportFormat.XLSM, project.id(), brand.id());
        Listing quiet = listing(owner, shop, "AAA-1", "Plain mug", "Plain.");
        // a long title, and a description that repeats a tag: several findings
        Listing noisy = listing(owner, shop, "BBB-2", "Mug ".repeat(40).strip(), "x".repeat(10));
        Listing last = listing(owner, shop, "CCC-3", "Third mug", "Plain.");
        return new World(owner, quiet, noisy, last);
    }

    private QueryCounter.Counted<MvcResult> page(ConsoleUser user, String path) throws Exception {
        // the first request warms what a process keeps; a budget is for the steady state
        mvc.perform(get(path).with(signedIn(user))).andReturn();
        QueryCounter.Counted<MvcResult> counted = QueryCounter.count(() -> mvc.perform(get(path).with(signedIn(user))).andReturn());
        assertThat(counted.result().getResponse().getStatus()).as(path).isEqualTo(200);
        System.out.printf("[query budget] %s %s: %d statements%n", getClass().getSimpleName(), path.replaceAll("[0-9a-f]{8}-[0-9a-f-]{27}", "{id}"), counted.count());
        return counted;
    }

    @Test
    void thePageOfAListingStaysInTheBudgetWithTheNeighboursAndWhateverTheFindings() throws Exception {
        World w = world();
        String quiet = "/console/workspace/listings/" + w.quiet().id();
        String noisy = "/console/workspace/listings/" + w.noisy().id();
        QueryCounter.Counted<MvcResult> plain = page(w.owner(), quiet);
        QueryCounter.Counted<MvcResult> many = page(w.owner(), noisy);
        QueryCounter.Counted<MvcResult> opened = page(w.owner(), noisy + "?nav=1&status=DRAFT");
        assertThat(plain.count()).as("statements of a quiet listing%n%s", plain.describe()).isLessThanOrEqualTo(ConsoleQueryBudgetBase.BUDGET);
        assertThat(many.count()).as("statements of a listing with findings%n%s", many.describe()).isLessThanOrEqualTo(ConsoleQueryBudgetBase.BUDGET);
        assertThat(opened.count()).as("statements of a listing opened from a list%n%s", opened.describe()).isLessThanOrEqualTo(ConsoleQueryBudgetBase.BUDGET);
        // no N+1: the findings and the neighbours are one statement each, so a listing with findings costs a few statements more than a quiet one, not one for each finding
        assertThat(many.count()).as("findings are not read one by one%n%s", many.describe()).isLessThanOrEqualTo(plain.count() + 4);
        assertThat(opened.count()).as("the neighbours are one statement%n%s", opened.describe()).isLessThanOrEqualTo(many.count() + 1);
        assertThat(opened.result().getResponse().getContentAsString()).contains("id=\"listing-next\"").contains("id=\"listing-prev\"");
    }
    @Test
    void marketplaceMetadataAddsNoStatementsToTheListingPage() throws Exception {
        World w = world();
        String path = "/console/workspace/listings/" + w.noisy().id() + "?nav=1&status=DRAFT";
        var before = page(w.owner(), path);
        editor.saveMarketplaceState(access.actor(w.owner()).orElseThrow(), w.noisy().id(), w.noisy().version(),
                "SYNTHETIC-ID", "Sample store", com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.LiveStatus.LIVE);
        var after = page(w.owner(), path);
        assertThat(after.count()).as(after.describe()).isEqualTo(before.count()).isLessThanOrEqualTo(ConsoleQueryBudgetBase.BUDGET);
        assertThat(after.result().getResponse().getContentAsString()).contains("listing-status-mismatch", "SYNTHETIC-ID");
    }

}
