package com.thanhdatpb.listingguard.api.workspace;

import static com.thanhdatpb.listingguard.api.console.ConsoleTestSupport.signedIn;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.thanhdatpb.listingguard.api.TestcontainersConfig;
import com.thanhdatpb.listingguard.api.client.Client;
import com.thanhdatpb.listingguard.api.client.ClientProvisioning;
import com.thanhdatpb.listingguard.api.console.ConsoleAccount;
import com.thanhdatpb.listingguard.api.console.ConsoleAccountRepository;
import com.thanhdatpb.listingguard.api.console.ConsoleLocaleResolver;
import com.thanhdatpb.listingguard.api.console.ConsoleRole;
import com.thanhdatpb.listingguard.api.console.ConsoleUser;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.SellerAccount;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Template;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ChangeKind;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ExportFormat;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ListingRole;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ListingSource;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ListingStatus;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.Marketplace;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectAccess;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectMigration;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.Brand;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.Project;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.ProjectRole;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectPermissions.Operation;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectStore;
import jakarta.servlet.http.Cookie;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * The projects, brands and project roles on a real database with the flag on (ADR-066): who sees which listing (the list, the detail, the search, the
 * editor, the export, the audit, the watchlist), who may open which page, the brand rules, the transfer of a person's listings, the warning of a brand
 * that differs at import, the move of a client that existed before the projects, and both languages. Every client, address and listing is synthetic.
 */
@SpringBootTest(properties = {
        "listing-guard.workspace.enabled=true",
        "listing-guard.workspace.projects.enabled=true",
        "listing-guard.workspace.import-roles=ADMIN,MEMBER",
        "listing-guard.workspace.import-max-bytes=64KB",
        "listing-guard.workspace.max-template-bytes=64KB",
        "spring.servlet.multipart.max-file-size=25MB",
        "spring.servlet.multipart.max-request-size=60MB",
        "listing-guard.console.enabled=true",
        "listing-guard.console.base-url=https://console.example.test",
        "listing-guard.console.mail-from=noreply@example.test",
        "spring.mail.host=mail.example.test"
})
@ActiveProfiles("test")
@AutoConfigureMockMvc
@Import(TestcontainersConfig.class)
class ProjectsConsoleIntegrationTest {

    /** A client of two projects with one person of each role. */
    private record Studio(Client client, ConsoleAccount owner, ConsoleAccount admin, ConsoleAccount lead, ConsoleAccount seller, ConsoleAccount sellerB,
                          ConsoleAccount reviewer, ConsoleAccount stranger, Project alpha, Project beta, Brand alphaBrand, Brand betaBrand,
                          SellerAccount amazonAlpha, SellerAccount etsyAlpha, SellerAccount etsyBeta, Listing alpha1, Listing alpha2, Listing beta1) {

        ConsoleUser user(ConsoleAccount account) {
            return new ConsoleUser(account.getEmail(), client.getId());
        }
    }

    @Autowired
    MockMvc mvc;
    @Autowired
    ClientProvisioning provisioning;
    @Autowired
    ConsoleAccountRepository console;
    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    ObjectMapper mapper;
    @Autowired
    ProjectStore store;
    @Autowired
    ProjectMigration migration;
    @Autowired
    ProjectAccess rules;
    @Autowired
    WorkspaceAccounts accounts;
    @Autowired
    WorkspaceListings listings;
    @Autowired
    TemplateService templateService;

    @MockitoBean
    JavaMailSender mailSender;

    // ------------------------------------------------------------------ the set-up

    private ConsoleAccount person(Client client, String name, ConsoleRole role) {
        return console.saveAndFlush(new ConsoleAccount(name + "-" + UUID.randomUUID().toString().substring(0, 8) + "@example.test", client.getId(), role));
    }

    private Listing insert(Client client, SellerAccount account, Template template, String sku, String title, UUID owner) {
        UUID id = UUID.randomUUID();
        ObjectNode fields = mapper.createObjectNode();
        fields.put("title", title);
        Listing listing = new Listing(id, client.getId(), account.id(), template.id(), sku, null, ListingRole.STANDALONE, title,
                new LinkedHashMap<>(Map.of("title", title, "sku", sku)), fields, "0".repeat(64), owner, ListingStatus.DRAFT, ListingSource.IMPORT, null, 0,
                null, null, null);
        listings.insertAll(client.getId(), List.of(new WorkspaceListings.Write(id, listing, ChangeKind.IMPORT, owner, 0)));
        return listings.find(client.getId(), id).orElseThrow();
    }

    private Studio studio() {
        Client client = provisioning.createClient("pj" + UUID.randomUUID().toString().replace("-", "").substring(0, 20));
        ConsoleAccount owner = person(client, "owner", ConsoleRole.OWNER);
        ConsoleAccount admin = person(client, "admin", ConsoleRole.ADMIN);
        ConsoleAccount lead = person(client, "lead", ConsoleRole.MEMBER);
        ConsoleAccount seller = person(client, "seller", ConsoleRole.MEMBER);
        ConsoleAccount sellerB = person(client, "sellerb", ConsoleRole.MEMBER);
        ConsoleAccount reviewer = person(client, "reviewer", ConsoleRole.MEMBER);
        ConsoleAccount stranger = person(client, "stranger", ConsoleRole.MEMBER);
        Project alpha = store.createProject(client.getId(), "Alpha", "ALPHA", "The first project");
        Project beta = store.createProject(client.getId(), "Beta", "BETA", null);
        Brand alphaBrand = store.createBrand(client.getId(), alpha.id(), "Alpha Brand", "AB");
        Brand betaBrand = store.createBrand(client.getId(), beta.id(), "Beta Brand", "BB");
        store.putMember(client.getId(), alpha.id(), lead.getId(), ProjectRole.LEAD, null);
        store.putMember(client.getId(), alpha.id(), seller.getId(), ProjectRole.SELLER, null);
        store.putMember(client.getId(), alpha.id(), reviewer.getId(), ProjectRole.REVIEWER, null);
        store.putMember(client.getId(), beta.id(), sellerB.getId(), ProjectRole.SELLER, null);
        SellerAccount amazonAlpha = accounts.create(client.getId(), Marketplace.AMAZON, "Amazon Alpha", alphaBrand.name(), ExportFormat.XLSM, alpha.id(), alphaBrand.id());
        SellerAccount etsyAlpha = accounts.create(client.getId(), Marketplace.ETSY, "Etsy Alpha", null, ExportFormat.XLSM, alpha.id(), null);
        SellerAccount etsyBeta = accounts.create(client.getId(), Marketplace.ETSY, "Etsy Beta", betaBrand.name(), ExportFormat.XLSM, beta.id(), betaBrand.id());
        Template alphaTemplate = templateService.ensureEtsy(client.getId(), etsyAlpha.id());
        Template betaTemplate = templateService.ensureEtsy(client.getId(), etsyBeta.id());
        Listing alpha1 = insert(client, etsyAlpha, alphaTemplate, "ALPHA-1", "Alpha mug one", seller.getId());
        Listing alpha2 = insert(client, etsyAlpha, alphaTemplate, "ALPHA-2", "Alpha mug two", lead.getId());
        Listing beta1 = insert(client, etsyBeta, betaTemplate, "BETA-1", "Beta mug one", sellerB.getId());
        return new Studio(client, owner, admin, lead, seller, sellerB, reviewer, stranger, alpha, beta, alphaBrand, betaBrand, amazonAlpha, etsyAlpha, etsyBeta,
                alpha1, alpha2, beta1);
    }

    private MvcResult run(org.springframework.test.web.servlet.RequestBuilder request) throws Exception {
        return mvc.perform(request).andReturn();
    }

    private int status(ConsoleUser user, String path, String... params) throws Exception {
        MockHttpServletRequestBuilder request = get(path).with(signedIn(user));
        for (int i = 0; i < params.length; i += 2) {
            request.param(params[i], params[i + 1]);
        }
        return run(request).getResponse().getStatus();
    }

    private String page(ConsoleUser user, String path, String... params) throws Exception {
        MockHttpServletRequestBuilder request = get(path).with(signedIn(user));
        for (int i = 0; i < params.length; i += 2) {
            request.param(params[i], params[i + 1]);
        }
        MvcResult result = run(request);
        assertThat(result.getResponse().getStatus()).as(path).isEqualTo(200);
        return result.getResponse().getContentAsString(StandardCharsets.UTF_8);
    }

    private MvcResult send(ConsoleUser user, String path, String... params) throws Exception {
        MockHttpServletRequestBuilder request = post(path).with(signedIn(user)).with(csrf());
        for (int i = 0; i < params.length; i += 2) {
            request.param(params[i], params[i + 1]);
        }
        return run(request);
    }

    private static Object flash(MvcResult result, String key) {
        return result.getFlashMap().get(key);
    }

    // ------------------------------------------------------------------ who sees what

    @Test
    void aSellerSeesTheListingsOfTheirProjectOnly() throws Exception {
        Studio s = studio();
        ConsoleUser seller = s.user(s.seller());

        String list = page(seller, "/console/workspace");
        assertThat(list).contains("ALPHA-1", "ALPHA-2").doesNotContain("BETA-1");
        // the search does not reach into another project either
        assertThat(page(seller, "/console/workspace", "q", "BETA")).doesNotContain("BETA-1");
        assertThat(page(seller, "/console/workspace", "q", "mug")).contains("ALPHA-1").doesNotContain("BETA-1");
        // a project of someone else is not there: 404, never 403
        assertThat(status(seller, "/console/workspace", "project", s.beta().id().toString())).isEqualTo(404);
        assertThat(status(seller, "/console/workspace/listings/" + s.beta1().id())).isEqualTo(404);
        assertThat(status(seller, "/console/workspace/listings/" + s.beta1().id() + "/edit")).isEqualTo(404);
        assertThat(status(seller, "/console/workspace/listings/" + s.beta1().id() + "/history")).isEqualTo(404);
        assertThat(status(seller, "/console/workspace/export", "account", s.etsyBeta().id().toString())).isEqualTo(404);
        assertThat(status(seller, "/console/watchlist", "project", s.beta().id().toString())).isEqualTo(404);
        MvcResult save = send(seller, "/console/workspace/listings/" + s.beta1().id() + "/edit", "version", "0", "v.title", "Taken over");
        assertThat(save.getResponse().getStatus()).isEqualTo(404);
        MvcResult delete = send(seller, "/console/workspace/listings/" + s.beta1().id() + "/delete", "version", "0");
        assertThat(delete.getResponse().getStatus()).isEqualTo(404);
        assertThat(jdbc.queryForObject("SELECT title FROM workspace_listing WHERE id = ?", String.class, s.beta1().id())).isEqualTo("Beta mug one");
        // and the picker offers the one project only
        assertThat(list).contains("project-scope").doesNotContain("Beta");
    }

    @Test
    void anOwnerSeesEveryProjectAndCanChooseOne() throws Exception {
        Studio s = studio();
        ConsoleUser owner = s.user(s.owner());

        String all = page(owner, "/console/workspace", "project", "all");
        assertThat(all).contains("ALPHA-1", "BETA-1").contains("All projects");
        String beta = page(owner, "/console/workspace", "project", s.beta().id().toString());
        assertThat(beta).contains("BETA-1").doesNotContain("ALPHA-1");
        // the choice is remembered per person: the next page without the parameter is still Beta's
        assertThat(page(owner, "/console/workspace")).contains("BETA-1").doesNotContain("ALPHA-1");
        assertThat(page(owner, "/console/workspace", "project", "all")).contains("ALPHA-1", "BETA-1");
        assertThat(status(owner, "/console/workspace/listings/" + s.alpha1().id())).isEqualTo(200);
        // an ADMIN sees every project too, to configure it
        assertThat(page(s.user(s.admin()), "/console/workspace")).contains("ALPHA-1", "BETA-1");
        // a person in no project sees nothing at all
        assertThat(page(s.user(s.stranger()), "/console/workspace")).doesNotContain("ALPHA-1").doesNotContain("BETA-1");
        assertThat(status(s.user(s.stranger()), "/console/workspace/listings/" + s.alpha1().id())).isEqualTo(404);
    }

    @Test
    void aReviewerReadsButNeverChangesAListing() throws Exception {
        Studio s = studio();
        ConsoleUser reviewer = s.user(s.reviewer());
        assertThat(page(reviewer, "/console/workspace")).contains("ALPHA-1");
        assertThat(status(reviewer, "/console/workspace/listings/" + s.alpha1().id())).isEqualTo(200);
        MvcResult save = send(reviewer, "/console/workspace/listings/" + s.alpha1().id() + "/edit", "version", "0", "v.title", "Edited by a reviewer");
        assertThat(save.getResponse().getStatus()).isNotEqualTo(200);
        assertThat(jdbc.queryForObject("SELECT title FROM workspace_listing WHERE id = ?", String.class, s.alpha1().id())).isEqualTo("Alpha mug one");
        assertThat(jdbc.queryForObject("SELECT version FROM workspace_listing WHERE id = ?", Long.class, s.alpha1().id())).isZero();
        // nor does a reviewer write a new listing into the project
        assertThat(status(reviewer, "/console/workspace/new", "account", s.etsyAlpha().id().toString())).isEqualTo(200);
        MvcResult create = send(reviewer, "/console/workspace/new", "account", s.etsyAlpha().id().toString(), "v.title", "New by a reviewer");
        assertThat(create.getResponse().getStatus()).isNotEqualTo(302);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM workspace_listing WHERE client_id = ?", Long.class, s.client().getId())).isEqualTo(3);
    }

    @Test
    void aCloneOfAListingOfAnotherProjectIsNotComparedWithItForSomeoneWhoCannotReadIt() throws Exception {
        Studio s = studio();
        // the owner clones a listing of Beta into Alpha's shop (the clone is the owner's); a seller of Alpha reads the clone but not its original
        UUID cloneId = UUID.randomUUID();
        Listing original = s.beta1();
        jdbc.update("INSERT INTO workspace_listing (id, client_id, account_id, template_id, sku, role, title, data, fields, content_hash, owner_account_id, status, source, "
                + "cloned_from, version) SELECT ?, client_id, ?, (SELECT template_id FROM workspace_listing WHERE id = ?), 'CLONE-1', role, title, data, fields, content_hash, "
                + "?, 'DRAFT', 'CLONE', id, 0 FROM workspace_listing WHERE id = ?", cloneId, s.etsyAlpha().id(), s.alpha1().id(), s.seller().getId(), original.id());
        String seller = page(s.user(s.seller()), "/console/workspace/listings/" + cloneId + "/edit");
        assertThat(seller).doesNotContain("id=\"edit-compared\"").doesNotContain(original.id().toString());
        String owner = page(s.user(s.owner()), "/console/workspace/listings/" + cloneId + "/edit");
        assertThat(owner).contains("id=\"edit-compared\"");
        // and the detail page does not link to an original the person may not open
        assertThat(page(s.user(s.seller()), "/console/workspace/listings/" + cloneId)).doesNotContain(original.id().toString());
        assertThat(page(s.user(s.owner()), "/console/workspace/listings/" + cloneId)).contains(original.id().toString());
    }

    @Test
    void theRulesAnswerTheSameAsTheTable() {
        Studio s = studio();
        com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess.Actor seller = actor(s, s.seller());
        com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess.Actor lead = actor(s, s.lead());
        com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess.Actor owner = actor(s, s.owner());
        com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess.Actor admin = actor(s, s.admin());
        // a seller edits their own listing and not the lead's, in their own project only
        assertThat(rules.canEdit(seller, s.alpha().id(), s.seller().getId())).isTrue();
        assertThat(rules.canEdit(seller, s.alpha().id(), s.lead().getId())).isFalse();
        assertThat(rules.canEdit(seller, s.beta().id(), s.seller().getId())).isFalse();
        assertThat(rules.canView(seller, s.beta().id())).isFalse();
        // the lead edits every listing of their project, not of the other
        assertThat(rules.canEdit(lead, s.alpha().id(), s.seller().getId())).isTrue();
        assertThat(rules.canEdit(lead, s.beta().id(), s.sellerB().getId())).isFalse();
        assertThat(rules.canReview(lead, s.alpha().id())).isTrue();
        assertThat(rules.canExport(seller, s.alpha().id(), s.seller().getId())).isTrue();
        assertThat(rules.canExport(seller, s.alpha().id(), s.lead().getId())).isFalse();
        // an owner does what a lead does in every project; an admin sees and configures but is no reviewer and does not edit
        assertThat(rules.canEdit(owner, s.beta().id(), s.sellerB().getId())).isTrue();
        assertThat(rules.canReview(owner, s.beta().id())).isTrue();
        assertThat(rules.canManageProject(owner, s.beta().id())).isTrue();
        assertThat(rules.canView(admin, s.beta().id())).isTrue();
        assertThat(rules.canReview(admin, s.beta().id())).isFalse();
        assertThat(rules.canEdit(admin, s.beta().id(), null)).isFalse();
        assertThat(rules.canManageProject(admin, s.beta().id())).isTrue();
        assertThat(rules.canManageProject(lead, s.alpha().id())).isFalse();
        // a project that is off is read-only for everyone, owner included
        store.updateProject(s.client().getId(), s.beta().id(), "Beta", "BETA", null, false);
        // what a person holds is read once for a request; the test is one request, so it starts the next one by hand
        org.springframework.web.context.request.RequestContextHolder.setRequestAttributes(
                new org.springframework.web.context.request.ServletRequestAttributes(new org.springframework.mock.web.MockHttpServletRequest()));
        com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess.Actor ownerAgain = actor(s, s.owner());
        assertThat(rules.canView(ownerAgain, s.beta().id())).isTrue();
        assertThat(rules.canEdit(ownerAgain, s.beta().id(), s.sellerB().getId())).isFalse();
    }

    private com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess.Actor actor(Studio s, ConsoleAccount account) {
        return new com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess.Actor(account.getId(), s.client().getId(), account.getEmail(),
                account.getRole() == ConsoleRole.ADMIN, account.getRole());
    }

    // ------------------------------------------------------------------ the pages of the projects

    @Test
    void theProjectPagesBelongToTheirPeopleAndAnythingElseIsRefused() throws Exception {
        Studio s = studio();
        // the list of the projects: an owner and an admin
        assertThat(page(s.user(s.owner()), "/console/projects")).contains("Alpha", "Beta");
        assertThat(page(s.user(s.admin()), "/console/projects")).contains("Alpha", "Beta");
        assertThat(status(s.user(s.lead()), "/console/projects")).isEqualTo(403);
        assertThat(status(s.user(s.seller()), "/console/projects")).isEqualTo(403);
        assertThat(status(s.user(s.owner()), "/console/projects/" + s.alpha().id())).isEqualTo(200);
        assertThat(status(s.user(s.lead()), "/console/projects/" + s.alpha().id())).isEqualTo(403);
        // the people of a project: a lead for their own, an owner and an admin for every one
        assertThat(page(s.user(s.lead()), "/console/project-members")).contains(s.seller().getEmail(), s.reviewer().getEmail());
        assertThat(status(s.user(s.lead()), "/console/project-members", "project", s.beta().id().toString())).isEqualTo(404);
        assertThat(status(s.user(s.seller()), "/console/project-members")).isEqualTo(403);
        assertThat(status(s.user(s.reviewer()), "/console/project-brands")).isEqualTo(403);
        assertThat(page(s.user(s.owner()), "/console/project-members", "project", s.beta().id().toString())).contains(s.sellerB().getEmail())
                .doesNotContain(s.seller().getEmail());
        assertThat(status(s.user(s.admin()), "/console/project-brands", "project", s.beta().id().toString())).isEqualTo(200);
        // creating a project is an owner's and an admin's
        MvcResult created = send(s.user(s.owner()), "/console/projects", "name", "Gamma", "code", "", "description", "Third");
        assertThat(created.getResponse().getStatus()).isEqualTo(302);
        assertThat(jdbc.queryForObject("SELECT code FROM workspace_project WHERE client_id = ? AND name = 'Gamma'", String.class, s.client().getId())).isEqualTo("GAMMA");
        assertThat(send(s.user(s.lead()), "/console/projects", "name", "Delta").getResponse().getStatus()).isEqualTo(403);
        // the name is unique ignoring case
        MvcResult duplicate = send(s.user(s.owner()), "/console/projects", "name", "gamma");
        assertThat(flash(duplicate, "error")).isEqualTo("Another project already has this name.");
        // the settings: a typed key and value, a default for a key that was never set
        assertThat(page(s.user(s.owner()), "/console/projects/" + s.alpha().id())).contains("Who exports a listing");
        MvcResult setting = send(s.user(s.owner()), "/console/projects/" + s.alpha().id() + "/settings", "export.permission", "LEAD_ONLY");
        assertThat(flash(setting, "notice")).isEqualTo("The settings were saved.");
        assertThat(jdbc.queryForObject("SELECT setting_value FROM workspace_project_setting WHERE project_id = ? AND setting_key = 'export.permission'", String.class,
                s.alpha().id())).isEqualTo("LEAD_ONLY");
        MvcResult bad = send(s.user(s.owner()), "/console/projects/" + s.alpha().id() + "/settings", "export.permission", "EVERYBODY");
        assertThat(flash(bad, "error")).isEqualTo("This value does not fit the setting.");
        // with LEAD_ONLY a seller no longer exports their own listings
        assertThat(rules.canExport(actor(s, s.seller()), s.alpha().id(), s.seller().getId())).isFalse();
        assertThat(rules.canExport(actor(s, s.lead()), s.alpha().id(), s.seller().getId())).isTrue();
    }

    @Test
    void theMenuShowsWhatThePersonMayDo() throws Exception {
        Studio s = studio();
        String owner = page(s.user(s.owner()), "/console/workspace");
        assertThat(owner).contains("/console/projects\"").contains("/console/project-members").contains("/console/project-brands");
        String lead = page(s.user(s.lead()), "/console/workspace");
        assertThat(lead).doesNotContain("href=\"/console/projects\"").contains("/console/project-members").contains("/console/project-brands");
        String seller = page(s.user(s.seller()), "/console/workspace");
        assertThat(seller).doesNotContain("/console/projects\"").doesNotContain("/console/project-members").doesNotContain("/console/project-brands");
    }

    // ------------------------------------------------------------------ people, brands, accounts

    @Test
    void aLeadGivesRolesInTheirProjectAndNeverToSomeoneOutsideTheClient() throws Exception {
        Studio s = studio();
        ConsoleUser lead = s.user(s.lead());
        MvcResult added = send(lead, "/console/project-members/add", "project", s.alpha().id().toString(), "email", s.stranger().getEmail(), "role", "SELLER");
        assertThat(flash(added, "notice")).isEqualTo("The person was added to the project.");
        assertThat(store.memberships(s.client().getId(), s.stranger().getId())).containsEntry(s.alpha().id(), ProjectRole.SELLER);
        // the new seller now sees the project
        assertThat(page(s.user(s.stranger()), "/console/workspace")).contains("ALPHA-1");
        MvcResult changed = send(lead, "/console/project-members/role", "project", s.alpha().id().toString(), "account", s.stranger().getId().toString(), "role", "REVIEWER");
        assertThat(flash(changed, "notice")).isEqualTo("The role was changed.");
        assertThat(store.memberships(s.client().getId(), s.stranger().getId())).containsEntry(s.alpha().id(), ProjectRole.REVIEWER);
        MvcResult removed = send(lead, "/console/project-members/remove", "project", s.alpha().id().toString(), "account", s.stranger().getId().toString());
        assertThat(flash(removed, "notice")).isEqualTo("The person was removed from the project.");
        assertThat(page(s.user(s.stranger()), "/console/workspace")).doesNotContain("ALPHA-1");
        // an e-mail that is no account of the client, a lead who takes their own lead away, and the other project
        Client other = provisioning.createClient("ot" + UUID.randomUUID().toString().replace("-", "").substring(0, 20));
        ConsoleAccount foreign = person(other, "foreign", ConsoleRole.MEMBER);
        assertThat(flash(send(lead, "/console/project-members/add", "project", s.alpha().id().toString(), "email", foreign.getEmail(), "role", "SELLER"), "error"))
                .isEqualTo("No console account of this client has this e-mail.");
        assertThat(flash(send(lead, "/console/project-members/role", "project", s.alpha().id().toString(), "account", s.lead().getId().toString(), "role", "SELLER"), "error"))
                .isEqualTo("You cannot take your own lead role away or remove yourself.");
        assertThat(send(lead, "/console/project-members/add", "project", s.beta().id().toString(), "email", s.stranger().getEmail(), "role", "SELLER")
                .getResponse().getStatus()).isEqualTo(404);
        assertThat(store.memberships(s.client().getId(), s.stranger().getId())).isEmpty();
    }

    @Test
    void anAmazonAccountHasExactlyOneBrandOfItsProjectAndBrandsAreUniqueInTheProject() throws Exception {
        Studio s = studio();
        ConsoleUser lead = s.user(s.lead());
        String project = s.alpha().id().toString();
        // brands: the name and the short code are unique in the project ignoring case; another project may reuse them
        assertThat(flash(send(lead, "/console/project-brands/create", "project", project, "name", "alpha brand", "code", "X1"), "error"))
                .isEqualTo("Another brand of this project already has this name.");
        assertThat(flash(send(lead, "/console/project-brands/create", "project", project, "name", "Second", "code", "ab"), "error"))
                .isEqualTo("Another brand of this project already has this short code.");
        assertThat(flash(send(lead, "/console/project-brands/create", "project", project, "name", "Second", "code", "bad code!"), "error"))
                .isEqualTo("The short code has letters, digits, - and _ only, and at most 16 characters.");
        assertThat(flash(send(lead, "/console/project-brands/create", "project", project, "name", "Second", "code", "SB"), "notice")).isEqualTo("The brand was created.");
        assertThat(flash(send(s.user(s.owner()), "/console/project-brands/create", "project", s.beta().id().toString(), "name", "Second", "code", "SB"), "notice"))
                .isEqualTo("The brand was created.");
        // an Amazon account without a brand is refused; with a brand of another project it is refused; with its own it is made
        MvcResult none = send(lead, "/console/workspace/accounts", "name", "Amazon Two", "marketplace", "AMAZON", "project", project, "exportFormat", "XLSM");
        assertThat(flash(none, "error")).isEqualTo("An Amazon account needs exactly one brand.");
        MvcResult foreign = send(lead, "/console/workspace/accounts", "name", "Amazon Two", "marketplace", "AMAZON", "project", project, "brandId", s.betaBrand().id().toString());
        assertThat(flash(foreign, "error")).isEqualTo("This brand is not one of the project.");
        MvcResult made = send(lead, "/console/workspace/accounts", "name", "Amazon Two", "marketplace", "AMAZON", "project", project, "brandId", s.alphaBrand().id().toString());
        assertThat(flash(made, "notice")).isEqualTo("The account was added.");
        SellerAccount two = accounts.list(s.client().getId()).stream().filter(a -> a.name().equals("Amazon Two")).findFirst().orElseThrow();
        assertThat(two.projectId()).isEqualTo(s.alpha().id());
        assertThat(two.brandId()).isEqualTo(s.alphaBrand().id());
        assertThat(two.brand()).isEqualTo("Alpha Brand");
        // a brand may be shared by several accounts, an Etsy shop may have none, and a lead cannot put an account into another project
        assertThat(accounts.list(s.client().getId()).stream().filter(a -> s.alphaBrand().id().equals(a.brandId())).count()).isEqualTo(2);
        MvcResult etsy = send(lead, "/console/workspace/accounts", "name", "Etsy Two", "marketplace", "ETSY", "project", project);
        assertThat(flash(etsy, "notice")).isEqualTo("The account was added.");
        assertThat(send(lead, "/console/workspace/accounts", "name", "Etsy Three", "marketplace", "ETSY", "project", s.beta().id().toString()).getResponse().getStatus())
                .isEqualTo(404);
        // an account of another project cannot be edited by this lead: it is not there
        assertThat(send(lead, "/console/workspace/accounts/" + s.etsyBeta().id(), "name", "Hijacked", "exportFormat", "XLSM").getResponse().getStatus()).isEqualTo(404);
        assertThat(jdbc.queryForObject("SELECT name FROM workspace_account WHERE id = ?", String.class, s.etsyBeta().id())).isEqualTo("Etsy Beta");
        // the database itself refuses a brand of another project
        org.junit.jupiter.api.Assertions.assertThrows(org.springframework.dao.DataIntegrityViolationException.class,
                () -> jdbc.update("UPDATE workspace_account SET brand_id = ? WHERE id = ?", s.betaBrand().id(), s.amazonAlpha().id()));
    }

    @Test
    void movingAnAccountToAnotherProjectIsAnOwnersAndLeavesTheBrandToTheNewLead() throws Exception {
        Studio s = studio();
        // a lead cannot move an account into a project they do not see, an owner can
        MvcResult refused = send(s.user(s.lead()), "/console/workspace/accounts/" + s.amazonAlpha().id(), "name", "Amazon Alpha", "exportFormat", "XLSM",
                "project", s.beta().id().toString(), "brandId", s.betaBrand().id().toString());
        // Beta is not a project the lead sees at all: it is not there (a project that is not allowed is never a 403)
        assertThat(flash(refused, "error")).isEqualTo("This was not found.");
        assertThat(accounts.find(s.client().getId(), s.amazonAlpha().id()).orElseThrow().projectId()).isEqualTo(s.alpha().id());
        // the owner moves it with the brand of the old project: the account goes, the brand does not, and the Amazon account is listed for the new lead
        MvcResult moved = send(s.user(s.owner()), "/console/workspace/accounts/" + s.amazonAlpha().id(), "name", "Amazon Alpha", "exportFormat", "XLSM",
                "project", s.beta().id().toString(), "brandId", s.alphaBrand().id().toString());
        assertThat(flash(moved, "notice")).isEqualTo("The account was saved.");
        SellerAccount after = accounts.find(s.client().getId(), s.amazonAlpha().id()).orElseThrow();
        assertThat(after.projectId()).isEqualTo(s.beta().id());
        assertThat(after.brandId()).isNull();
        assertThat(after.brand()).isNull();
        assertThat(page(s.user(s.owner()), "/console/project-brands", "project", s.beta().id().toString())).contains("id=\"brands-loose\"").contains("Amazon Alpha");
        // the new lead (here the owner) gives it a brand of the new project; a brand of the old project is refused
        MvcResult given = send(s.user(s.owner()), "/console/project-brands/assign", "project", s.beta().id().toString(), "account", s.amazonAlpha().id().toString(),
                "brand", s.betaBrand().id().toString());
        assertThat(flash(given, "notice")).isEqualTo("The brand was given to the account.");
        assertThat(accounts.find(s.client().getId(), s.amazonAlpha().id()).orElseThrow().brandId()).isEqualTo(s.betaBrand().id());
        assertThat(flash(send(s.user(s.owner()), "/console/project-brands/assign", "project", s.beta().id().toString(), "account", s.amazonAlpha().id().toString(),
                "brand", s.alphaBrand().id().toString()), "error")).isEqualTo("This brand is not one of the project.");
        // the listings of a moved account follow it: their project is the account's
        assertThat(page(s.user(s.lead()), "/console/workspace")).contains("ALPHA-1");
        accounts.assign(s.client().getId(), s.etsyAlpha().id(), s.beta().id(), null, null);
        assertThat(page(s.user(s.lead()), "/console/workspace")).doesNotContain("ALPHA-1");
        assertThat(page(s.user(s.sellerB()), "/console/workspace")).contains("ALPHA-1", "BETA-1");
    }

    @Test
    void theBrandOfAnAccountIsTypedOrPickedFromOneListOfTheProjectAndThePageStaysSmall() throws Exception {
        Studio s = studio();
        ConsoleUser lead = s.user(s.lead());
        String project = s.alpha().id().toString();
        // a name, ignoring case, or a short code, of a brand of the project
        MvcResult byName = send(lead, "/console/workspace/accounts/" + s.etsyAlpha().id(), "name", "Etsy Alpha", "exportFormat", "XLSM", "brandName", "alpha BRAND");
        assertThat(flash(byName, "notice")).isEqualTo("The account was saved.");
        assertThat(accounts.find(s.client().getId(), s.etsyAlpha().id()).orElseThrow().brandId()).isEqualTo(s.alphaBrand().id());
        assertThat(accounts.find(s.client().getId(), s.etsyAlpha().id()).orElseThrow().brand()).isEqualTo("Alpha Brand");
        MvcResult none = send(lead, "/console/workspace/accounts/" + s.etsyAlpha().id(), "name", "Etsy Alpha", "exportFormat", "XLSM", "brandName", "");
        assertThat(flash(none, "notice")).isEqualTo("The account was saved.");
        assertThat(accounts.find(s.client().getId(), s.etsyAlpha().id()).orElseThrow().brandId()).isNull();
        // a brand that is not the project's is refused, and so is an Amazon account left without one
        assertThat(flash(send(lead, "/console/workspace/accounts/" + s.etsyAlpha().id(), "name", "Etsy Alpha", "exportFormat", "XLSM", "brandName", "Beta Brand"), "error"))
                .isEqualTo("This brand is not one of the project.");
        assertThat(flash(send(lead, "/console/workspace/accounts/" + s.amazonAlpha().id(), "name", "Amazon Alpha", "exportFormat", "XLSM", "brandName", ""), "error"))
                .isEqualTo("An Amazon account needs exactly one brand.");
        assertThat(accounts.find(s.client().getId(), s.amazonAlpha().id()).orElseThrow().brandId()).isEqualTo(s.alphaBrand().id());
        // many accounts, each with its own brand: one list of the brands for the page, not one for each account, so the page grows by what an account is (about
        // 4 KB: its card and its form) and not by the number of brands as well (ADR-065 holds HTML to 150 KB; the page of 30 accounts was 129 KB before the projects)
        for (int i = 0; i < 20; i++) {
            Brand brand = store.createBrand(s.client().getId(), s.alpha().id(), "Bulk Brand " + i, "BK" + i);
            accounts.create(s.client().getId(), Marketplace.AMAZON, "Bulk Account " + i, brand.name(), ExportFormat.XLSM, s.alpha().id(), brand.id());
        }
        int few = page(lead, "/console/workspace/accounts").getBytes(StandardCharsets.UTF_8).length;
        for (int i = 20; i < 60; i++) {
            Brand brand = store.createBrand(s.client().getId(), s.alpha().id(), "Bulk Brand " + i, "BK" + i);
            accounts.create(s.client().getId(), Marketplace.AMAZON, "Bulk Account " + i, brand.name(), ExportFormat.XLSM, s.alpha().id(), brand.id());
        }
        String html = page(lead, "/console/workspace/accounts");
        assertThat(html).contains("Bulk Account 59").contains("<datalist id=\"brands-" + project + "\"").contains("Bulk Brand 59");
        int perAccount = (html.getBytes(StandardCharsets.UTF_8).length - few) / 40;
        assertThat(perAccount).as("bytes that each further account (with its own brand) adds to the page").isLessThan(5_000);
        assertThat(html.split("<option value=\"Bulk Brand 7\"", -1)).as("each brand is listed once for the page").hasSize(2);
    }

    @Test
    void movingEveryListingOfAPersonShowsACountFirstAndKeepsAHistory() throws Exception {
        Studio s = studio();
        ConsoleUser lead = s.user(s.lead());
        String project = s.alpha().id().toString();
        UUID from = s.seller().getId();
        UUID to = s.lead().getId();
        String preview = page(lead, "/console/project-members", "project", project, "from", from.toString(), "to", to.toString());
        assertThat(preview).contains("id=\"transfer-preview\"").contains("1 listings of " + s.seller().getEmail() + " would go to " + s.lead().getEmail());
        // the preview wrote nothing
        assertThat(listings.find(s.client().getId(), s.alpha1().id()).orElseThrow().ownerAccountId()).isEqualTo(from);
        // a reviewer cannot receive listings
        assertThat(page(lead, "/console/project-members", "project", project, "from", from.toString(), "to", s.reviewer().getId().toString()))
                .contains("The person who receives the listings must be a seller or a lead of the project.");
        // the seller of the other project is not a person of this one
        MvcResult moved = send(lead, "/console/project-members/transfer", "project", project, "from", from.toString(), "to", to.toString());
        assertThat(flash(moved, "notice")).isEqualTo("1 listings were moved.");
        Listing after = listings.find(s.client().getId(), s.alpha1().id()).orElseThrow();
        assertThat(after.ownerAccountId()).isEqualTo(to);
        assertThat(after.version()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM workspace_listing_history WHERE listing_id = ? AND change_kind = 'OWNER' AND owner_account_id = ?", Long.class,
                s.alpha1().id(), to)).isEqualTo(1);
        // the other project's listing is untouched, and the move is in the history of the project
        assertThat(listings.find(s.client().getId(), s.beta1().id()).orElseThrow().ownerAccountId()).isEqualTo(s.sellerB().getId());
        assertThat(jdbc.queryForObject("SELECT listings FROM workspace_listing_transfer WHERE project_id = ? AND from_account = ? AND to_account = ? AND moved_by = ?", Integer.class,
                s.alpha().id(), from, to, to)).isEqualTo(1);
        assertThat(page(lead, "/console/project-members", "project", project)).contains(s.seller().getEmail());
        // a seller may not run it, and a person of another project cannot be moved
        assertThat(send(s.user(s.seller()), "/console/project-members/transfer", "project", project, "from", from.toString(), "to", to.toString()).getResponse().getStatus())
                .isEqualTo(403);
        assertThat(flash(send(lead, "/console/project-members/transfer", "project", project, "from", from.toString(), "to", from.toString()), "error"))
                .isEqualTo("Choose two different people.");
    }

    // ------------------------------------------------------------------ the move of a client that existed before

    @Test
    void theFirstTimeTheProjectsAreOnTheClientMovesIntoAProjectCalledDefault() {
        Client client = provisioning.createClient("old" + UUID.randomUUID().toString().replace("-", "").substring(0, 20));
        ConsoleAccount admin = person(client, "admin", ConsoleRole.ADMIN);
        ConsoleAccount member = person(client, "member", ConsoleRole.MEMBER);
        // what a client has before the projects: seller accounts with a free-text brand and no project
        UUID amazon = insertOldAccount(client, "AMAZON", "Old Amazon", "Acme");
        UUID amazonTwo = insertOldAccount(client, "AMAZON", "Old Amazon Two", " acme ");
        UUID amazonNone = insertOldAccount(client, "AMAZON", "Old Amazon No Brand", null);
        UUID etsy = insertOldAccount(client, "ETSY", "Old Etsy", "Other Brand");

        ProjectMigration.Result first = migration.ensure(client.getId());

        assertThat(first.created()).isTrue();
        assertThat(first.accounts()).isEqualTo(4);
        assertThat(first.brands()).isEqualTo(2);
        assertThat(first.members()).isEqualTo(1);
        assertThat(first.amazonWithoutBrand()).isEqualTo(1);
        Project def = store.projects(client.getId()).get(0);
        assertThat(def.name()).isEqualTo("Mặc định");
        // every account is in it, the brands were made of the old text (the column stays) and are shared by the accounts that said them
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM workspace_account WHERE client_id = ? AND project_id = ?", Long.class, client.getId(), def.id())).isEqualTo(4);
        assertThat(store.brands(client.getId(), def.id())).extracting(Brand::name).containsExactlyInAnyOrder("Acme", "Other Brand");
        UUID acme = store.brands(client.getId(), def.id()).stream().filter(b -> b.name().equals("Acme")).findFirst().orElseThrow().id();
        assertThat(accounts.find(client.getId(), amazon).orElseThrow().brandId()).isEqualTo(acme);
        assertThat(accounts.find(client.getId(), amazonTwo).orElseThrow().brandId()).isEqualTo(acme);
        assertThat(accounts.find(client.getId(), amazon).orElseThrow().brand()).isEqualTo("Acme");
        assertThat(accounts.find(client.getId(), amazonNone).orElseThrow().brandId()).isNull();
        assertThat(accounts.find(client.getId(), etsy).orElseThrow().brandId()).isNotNull();
        // the members of the client keep what they could see (a seller of the project); the admin gets no membership and nobody becomes an owner
        assertThat(store.memberships(client.getId(), member.getId())).containsEntry(def.id(), ProjectRole.SELLER);
        assertThat(store.memberships(client.getId(), admin.getId())).isEmpty();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM account WHERE client_id = ? AND role = 'OWNER'", Long.class, client.getId())).isZero();
        // the Amazon accounts without a brand are listed for the lead to assign
        assertThat(rules.visibleProjects(actorOf(client, admin))).hasSize(1);
        // a second run changes nothing
        ProjectMigration.Result again = migration.ensure(client.getId());
        assertThat(again.created()).isFalse();
        assertThat(store.projects(client.getId())).hasSize(1);
        assertThat(store.brands(client.getId(), def.id())).hasSize(2);
    }

    private com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess.Actor actorOf(Client client, ConsoleAccount account) {
        return new com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess.Actor(account.getId(), client.getId(), account.getEmail(),
                account.getRole() == ConsoleRole.ADMIN, account.getRole());
    }

    private UUID insertOldAccount(Client client, String marketplace, String name, String brand) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO workspace_account (id, client_id, marketplace, name, brand, default_export_format, enabled, created_at, updated_at) "
                + "VALUES (?, ?, ?, ?, ?, 'XLSM', TRUE, now(), now())", id, client.getId(), marketplace, name, brand);
        return id;
    }

    // ------------------------------------------------------------------ the import

    @Test
    void anImportWarnsOfARowWhoseBrandIsNotTheBrandOfTheAccountAndStillWritesIt() throws Exception {
        Studio s = studio();
        ConsoleUser lead = s.user(s.lead());
        // the fixture file says the brand "Nobrand" in every row; the account's brand is "Alpha Brand"
        byte[] file = WorkspaceFixtures.flatFile("PJ-");
        String stage = stage(lead, s.amazonAlpha().id(), file);
        String mapping = page(lead, "/console/workspace/import/mapping", "stage", stage, "mode", "import", "account", s.amazonAlpha().id().toString(), "kind",
                "AMAZON_BULK", "sheet", "Template", "fieldRow", "3", "firstDataRow", "4", "skuCol", "0");
        MockHttpServletRequestBuilder preview = fields(post("/console/workspace/import/preview"), lead, stage, s.amazonAlpha().id(), mapping);
        MvcResult previewed = run(preview);
        assertThat(previewed.getResponse().getStatus()).isEqualTo(200);
        String html = previewed.getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(html).contains("id=\"preview-warnings\"").contains("The brand in the row is not the brand of this account. The row is still written.")
                .contains("PJ-P1", "PJ-S2");
        MvcResult done = run(fields(post("/console/workspace/import/commit"), lead, stage, s.amazonAlpha().id(), mapping));
        assertThat(done.getResponse().getStatus()).isEqualTo(302);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM workspace_listing WHERE account_id = ?", Long.class, s.amazonAlpha().id())).isEqualTo(4);
        // a file whose brand is the account's brand has no warning
        jdbc.update("UPDATE workspace_account SET brand = 'nobrand ' WHERE id = ?", s.amazonAlpha().id());
        String again = stage(lead, s.amazonAlpha().id(), WorkspaceFixtures.flatFile("PK-"));
        String secondMapping = page(lead, "/console/workspace/import/mapping", "stage", again, "mode", "import", "account", s.amazonAlpha().id().toString(), "kind",
                "AMAZON_BULK", "sheet", "Template", "fieldRow", "3", "firstDataRow", "4", "skuCol", "0");
        String quiet = run(fields(post("/console/workspace/import/preview"), lead, again, s.amazonAlpha().id(), secondMapping)).getResponse()
                .getContentAsString(StandardCharsets.UTF_8);
        assertThat(quiet).doesNotContain("preview-warnings");
        // a seller of the other project cannot import into this account at all
        MvcResult refused = run(multipart("/console/workspace/import/upload").with(signedIn(s.user(s.sellerB()))).with(csrf())
                .file(new MockMultipartFile("file", "flat.xlsx", "application/octet-stream", file)).param("account", s.amazonAlpha().id().toString())
                .param("kind", "AMAZON_BULK").param("mode", "import").param("status", "DRAFT"));
        assertThat(refused.getFlashMap().get("error")).isEqualTo("The seller account does not exist.");
        // the project picker comes first: only the accounts of the chosen project are offered
        String offered = page(s.user(s.owner()), "/console/workspace/import", "project", s.beta().id().toString());
        assertThat(offered).contains("Etsy Beta").doesNotContain("Amazon Alpha");
    }

    private String stage(ConsoleUser who, UUID account, byte[] file) throws Exception {
        MvcResult up = run(multipart("/console/workspace/import/upload").with(signedIn(who)).with(csrf())
                .file(new MockMultipartFile("file", "flat.xlsx", "application/octet-stream", file)).param("account", account.toString())
                .param("kind", "AMAZON_BULK").param("mode", "import").param("status", "DRAFT"));
        Matcher matcher = Pattern.compile("stage=([0-9a-f-]{36})").matcher(String.valueOf(up.getResponse().getRedirectedUrl()));
        assertThat(matcher.find()).as("the upload went on to step 2").isTrue();
        return matcher.group(1);
    }

    private MockHttpServletRequestBuilder fields(MockHttpServletRequestBuilder request, ConsoleUser user, String stage, UUID account, String mappingPage) {
        request.with(signedIn(user)).with(csrf()).param("stage", stage).param("mode", "import").param("account", account.toString()).param("kind", "AMAZON_BULK")
                .param("status", "DRAFT").param("sheet", "Template").param("fieldRow", "3").param("firstDataRow", "4").param("skuCol", "0");
        Matcher select = Pattern.compile("<select[^>]*name=\"(col\\.\\d+)\"[^>]*>(.*?)</select>", Pattern.DOTALL).matcher(mappingPage);
        while (select.find()) {
            Matcher selected = Pattern.compile("<option value=\"([^\"]*)\" selected").matcher(select.group(2));
            request.param(select.group(1), selected.find() ? selected.group(1) : "");
        }
        return request;
    }

    // ------------------------------------------------------------------ both languages

    @Test
    void thePagesSpeakVietnameseAndEnglish() throws Exception {
        Studio s = studio();
        ConsoleUser owner = s.user(s.owner());
        MockHttpServletRequestBuilder vi = get("/console/projects").with(signedIn(owner)).cookie(new Cookie(ConsoleLocaleResolver.COOKIE, "vi"));
        String vietnamese = run(vi).getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(vietnamese).contains("Tạo project").contains("Tài khoản bán").contains("Đang bật");
        MockHttpServletRequestBuilder en = get("/console/projects").with(signedIn(owner)).cookie(new Cookie(ConsoleLocaleResolver.COOKIE, "en"));
        assertThat(run(en).getResponse().getContentAsString(StandardCharsets.UTF_8)).contains("New project").contains("Seller accounts");
        for (String language : List.of("vi", "en")) {
            for (String path : List.of("/console/project-members", "/console/project-brands", "/console/workspace", "/console/workspace/accounts", "/console/watchlist")) {
                MvcResult result = run(get(path).with(signedIn(owner)).cookie(new Cookie(ConsoleLocaleResolver.COOKIE, language)));
                assertThat(result.getResponse().getStatus()).as(language + " " + path).isEqualTo(200);
                // no message key is printed raw
                assertThat(result.getResponse().getContentAsString(StandardCharsets.UTF_8)).as(language + " " + path).doesNotContain("??project.").doesNotContain("??workspace.");
            }
        }
    }

    // ------------------------------------------------------------------ the watchlist page

    @Test
    void theWatchlistPageHasTheScopeOfWhatThePersonMayChange() throws Exception {
        Studio s = studio();
        // a lead changes the list of their project, not the client's
        ConsoleUser lead = s.user(s.lead());
        String project = s.alpha().id().toString();
        MvcResult added = send(lead, "/console/watchlist/entries", "project", project, "mark", "Zork Mark", "revision", "0");
        assertThat(added.getResponse().getStatus()).isEqualTo(302);
        assertThat(added.getResponse().getRedirectedUrl()).isEqualTo("/console/watchlist?project=" + project);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM workspace_project_watchlist_entry WHERE project_id = ?", Long.class, s.alpha().id())).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM trademark_watchlist_entry WHERE client_id = ?", Long.class, s.client().getId())).isZero();
        assertThat(send(lead, "/console/watchlist/entries", "mark", "Client Mark", "revision", "0").getResponse().getStatus()).isEqualTo(403);
        assertThat(page(lead, "/console/watchlist", "project", project)).contains("Zork Mark");
        // the other project's list is not there for them, and an owner changes any
        assertThat(status(lead, "/console/watchlist", "project", s.beta().id().toString())).isEqualTo(404);
        assertThat(send(s.user(s.owner()), "/console/watchlist/entries", "mark", "Client Mark", "revision", "0").getResponse().getStatus()).isEqualTo(302);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM trademark_watchlist_entry WHERE client_id = ?", Long.class, s.client().getId())).isEqualTo(1);
        // a seller reads and never changes
        assertThat(status(s.user(s.seller()), "/console/watchlist", "project", project)).isEqualTo(200);
        assertThat(send(s.user(s.seller()), "/console/watchlist/entries", "project", project, "mark", "Nope", "revision", "1").getResponse().getStatus()).isEqualTo(403);
    }
}
