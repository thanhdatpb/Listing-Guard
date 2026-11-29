package com.thanhdatpb.listingguard.api.workspace.audit;

import com.thanhdatpb.listingguard.api.console.ConsoleAccount;
import com.thanhdatpb.listingguard.api.console.ConsoleRole;
import com.thanhdatpb.listingguard.api.console.ConsoleUser;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess.Actor;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.SellerAccount;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ExportFormat;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.Marketplace;
import com.thanhdatpb.listingguard.api.workspace.page.DraftChecker;
import com.thanhdatpb.listingguard.api.workspace.profile.RuleProfileService;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.Brand;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.Project;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.ProjectRole;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectStore;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

/**
 * What the tests of the unified listing page (ADR-068) share: the workspace with the audit, the projects, the rule profiles and the page on, and a client with two
 * projects, each with an Etsy shop, and the people of the matrix of ADR-066 (an owner, a lead, two sellers, a reviewer, and a member of the client who is in no
 * project). Every client, listing, mark and address is synthetic.
 */
@TestPropertySource(properties = {"listing-guard.workspace.projects.enabled=true", "listing-guard.workspace.rule-profiles.enabled=true",
        "listing-guard.workspace.listing-page.enabled=true", "listing-guard.workspace.listing-page.check-per-minute=6"})
abstract class ListingPageBase extends CloneAuditBase {

    @Autowired
    protected ProjectStore projectStore;
    @Autowired
    protected RuleProfileService profileService;
    @Autowired
    protected DraftChecker checker;
    @Autowired
    protected MockMvc mvc;

    protected record World(Team team, Project alpha, Project beta, Brand brand, SellerAccount alphaShop, SellerAccount betaShop, ConsoleAccount owner,
                           ConsoleAccount lead, ConsoleAccount seller, ConsoleAccount otherSeller, ConsoleAccount reviewer, ConsoleAccount outsider) {

        UUID client() {
            return team.client().getId();
        }
    }

    protected Actor actorOf(ConsoleAccount account) {
        return new Actor(account.getId(), account.getClientId(), account.getEmail(), account.getRole() == ConsoleRole.ADMIN, account.getRole());
    }

    protected ConsoleUser userOf(ConsoleAccount account) {
        return new ConsoleUser(account.getEmail(), account.getClientId());
    }

    private ConsoleAccount person(UUID client, String prefix, ConsoleRole role) {
        return console.saveAndFlush(new ConsoleAccount(prefix + "-" + UUID.randomUUID() + "@example.test", client, role));
    }

    protected World world() {
        Team team = team();
        UUID client = team.client().getId();
        Project alpha = projectStore.createProject(client, "Alpha", "ALPHA", null);
        Project beta = projectStore.createProject(client, "Beta", "BETA", null);
        Brand brand = projectStore.createBrand(client, alpha.id(), "Zeta Brand", "ZB");
        ConsoleAccount owner = person(client, "ow", ConsoleRole.OWNER);
        ConsoleAccount lead = person(client, "ld", ConsoleRole.MEMBER);
        ConsoleAccount seller = person(client, "s1", ConsoleRole.MEMBER);
        ConsoleAccount otherSeller = person(client, "s2", ConsoleRole.MEMBER);
        ConsoleAccount reviewer = person(client, "rv", ConsoleRole.MEMBER);
        ConsoleAccount outsider = person(client, "ou", ConsoleRole.MEMBER);
        projectStore.putMember(client, alpha.id(), lead.getId(), ProjectRole.LEAD, null);
        projectStore.putMember(client, alpha.id(), seller.getId(), ProjectRole.SELLER, null);
        projectStore.putMember(client, alpha.id(), otherSeller.getId(), ProjectRole.SELLER, null);
        projectStore.putMember(client, alpha.id(), reviewer.getId(), ProjectRole.REVIEWER, null);
        SellerAccount alphaShop = accounts.create(client, Marketplace.ETSY, "Alpha Shop", null, ExportFormat.XLSM, alpha.id(), brand.id());
        // the text of the brand follows the brand row (ADR-066): the service that assigns a brand keeps them together, and so does this
        jdbc.update("UPDATE workspace_account SET brand = ? WHERE id = ?", brand.name(), alphaShop.id());
        SellerAccount betaShop = accounts.create(client, Marketplace.ETSY, "Beta Shop", null, ExportFormat.XLSM, beta.id(), null);
        return new World(team, alpha, beta, brand, alphaShop, betaShop, owner, lead, seller, otherSeller, reviewer, outsider);
    }

    /** A valid Etsy listing made the way a person makes one: through the editor, so its columns, its standard fields and its first audit are real. */
    protected Listing etsyListing(World w, ConsoleAccount by, SellerAccount shop, String sku, String title, String description, String tags) {
        Map<String, String> typed = new LinkedHashMap<>();
        typed.put("sku", sku);
        typed.put("title", title);
        typed.put("description", description);
        typed.put("tags", tags);
        typed.put("price", "19.99");
        typed.put("quantity", "5");
        typed.put("category", "Mugs");
        typed.put("who_made", "i_did");
        typed.put("when_made", "made_to_order");
        return editor.create(actorOf(by), shop.id(), typed);
    }

    protected List<String> rulesOf(Listing listing) {
        return jdbc.queryForList("SELECT rule_id FROM workspace_listing_finding WHERE listing_id = ? ORDER BY position", String.class, listing.id());
    }
}
