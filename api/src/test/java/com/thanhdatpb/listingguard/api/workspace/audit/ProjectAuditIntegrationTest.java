package com.thanhdatpb.listingguard.api.workspace.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.reset;

import com.thanhdatpb.listingguard.api.console.ConsoleAccount;
import com.thanhdatpb.listingguard.api.console.ConsoleRole;
import com.thanhdatpb.listingguard.api.trademark.watchlist.WatchlistModels.EntryInput;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.SellerAccount;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Template;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.Project;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.ProjectRole;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectStore;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;

/**
 * The background audit with the projects on (ADR-066): the watchlist of a project is added to the client's for the listings of that project and of no
 * other, so changing it queues a run for the accounts of that project only and leaves the other project's accounts, their context and their runs alone; and the
 * alert e-mail goes to the person responsible for a listing and to the people who run its project, not to a lead of another project.
 */
@TestPropertySource(properties = "listing-guard.workspace.projects.enabled=true")
class ProjectAuditIntegrationTest extends AuditIntegrationBase {

    @Autowired
    ProjectStore projectStore;
    @Autowired
    AlertService alerts;

    @BeforeEach
    void freshMailer() {
        reset(mailer);
    }

    private record World(Team team, Project alpha, Project beta, SellerAccount alphaShop, SellerAccount betaShop, Listing alphaListing, Listing betaListing) {
    }

    private World world(UUID alphaOwner, UUID betaOwner) {
        Team team = team();
        UUID client = team.client().getId();
        Project alpha = projectStore.createProject(client, "Alpha", "ALPHA", null);
        Project beta = projectStore.createProject(client, "Beta", "BETA", null);
        SellerAccount alphaShop = accounts.create(client, com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.Marketplace.ETSY, "Alpha Shop", null,
                com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ExportFormat.XLSM, alpha.id(), null);
        SellerAccount betaShop = accounts.create(client, com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.Marketplace.ETSY, "Beta Shop", null,
                com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ExportFormat.XLSM, beta.id(), null);
        Template alphaTemplate = etsyTemplate(team, alphaShop);
        Template betaTemplate = etsyTemplate(team, betaShop);
        serve("p", "Qualmark");
        // the same text in both projects: the title has the word that a watchlist will name
        Listing alphaListing = insert(team, alphaShop, alphaTemplate, "A-1", fields("Soft Zorvex hoodie for you", "A plain description."), alphaOwner);
        Listing betaListing = insert(team, betaShop, betaTemplate, "B-1", fields("Soft Zorvex hoodie for you", "A plain description."), betaOwner);
        audit();
        return new World(team, alpha, beta, alphaShop, betaShop, alphaListing, betaListing);
    }

    private long runs(SellerAccount shop) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM workspace_audit_run WHERE account_id = ?", Long.class, shop.id());
    }

    private List<String> reasons(SellerAccount shop) {
        return jdbc.queryForList("SELECT reason FROM workspace_audit_run WHERE account_id = ? ORDER BY created_at, id", String.class, shop.id());
    }

    private String contextKeyOfLastRun(SellerAccount shop) {
        return jdbc.queryForObject("SELECT context_key FROM workspace_audit_run WHERE account_id = ? AND status = 'DONE' ORDER BY created_at DESC, id DESC LIMIT 1",
                String.class, shop.id());
    }

    @Test
    void aProjectWatchlistOnlyMakesTheListingsOfThatProjectRisky() {
        World w = world(null, null);
        assertThat(stateOf(w.alphaListing())).isEqualTo("CLEAN");
        assertThat(stateOf(w.betaListing())).isEqualTo("CLEAN");
        long betaRunsBefore = runs(w.betaShop());
        long alphaRunsBefore = runs(w.alphaShop());
        String betaContext = contextKeyOfLastRun(w.betaShop());
        String alphaContext = contextKeyOfLastRun(w.alphaShop());
        assertThat(alphaContext).isEqualTo(betaContext);

        watchlists.replaceProject(w.team().client().getId(), w.alpha().id(), List.of(new EntryInput("Zorvex", List.of(), List.of(), null, "synthetic", true)),
                "test", null);
        // the context is read, not announced: the drift check finds that the context of the accounts of Alpha changed, and of Beta did not
        int queued = triggers.checkDrift();
        assertThat(queued).isPositive();
        assertThat(runs(w.alphaShop())).as("a run was queued for the account of the project whose list changed").isEqualTo(alphaRunsBefore + 1);
        assertThat(reasons(w.alphaShop())).last().isEqualTo("WATCHLIST");
        assertThat(runs(w.betaShop())).as("no run for the other project").isEqualTo(betaRunsBefore);
        worker.drain();

        assertThat(stateOf(w.alphaListing())).as("the listing of the project with the mark").isIn("NEW_RISK", "ERROR", "WARNING");
        assertThat(findingsOf(w.alphaListing())).anySatisfy(f -> assertThat(String.valueOf(f.get("source"))).isEqualTo("WATCHLIST"));
        assertThat(stateOf(w.betaListing())).as("the same text in the other project stays clean").isEqualTo("CLEAN");
        assertThat(findingsOf(w.betaListing())).isEmpty();
        assertThat(contextKeyOfLastRun(w.alphaShop())).isNotEqualTo(alphaContext);
        assertThat(contextKeyOfLastRun(w.betaShop())).as("Beta's context did not move").isEqualTo(betaContext);
        assertThat(runs(w.betaShop())).isEqualTo(betaRunsBefore);

        // the client's own list reaches every project
        watch(w.team(), "Zorvex");
        watchlists.replaceProject(w.team().client().getId(), w.alpha().id(), List.of(), "test", null);
        audit();
        assertThat(stateOf(w.betaListing())).isIn("NEW_RISK", "ERROR", "WARNING");
        assertThat(runs(w.betaShop())).isGreaterThan(betaRunsBefore);
    }

    @Test
    void aMarkOfTheClientAndOfTheProjectIsScannedOnce() {
        World w = world(null, null);
        watch(w.team(), "Zorvex");
        watchlists.replaceProject(w.team().client().getId(), w.alpha().id(), List.of(new EntryInput("zorvex", List.of(), List.of(), null, "the same mark", true)),
                "test", null);
        var active = watchlists.activeFor(w.team().client().getId(), w.alpha().id());
        assertThat(active.watchlist().entries()).as("the client's entry wins and the repeat is left out").hasSize(1);
        assertThat(watchlists.activeFor(w.team().client().getId(), null).watchlist().contentHash()).isEqualTo(active.watchlist().contentHash());
        watchlists.replaceProject(w.team().client().getId(), w.alpha().id(), List.of(new EntryInput("Brimwick", List.of(), List.of(), null, null, true)), "test", null);
        assertThat(watchlists.activeFor(w.team().client().getId(), w.alpha().id()).watchlist().entries()).hasSize(2);
        assertThat(watchlists.activeFor(w.team().client().getId(), w.beta().id()).watchlist().entries()).hasSize(1);
        assertThat(watchlists.readProject(w.team().client().getId(), w.alpha().id()).revision()).isEqualTo(2);
        // a stale revision is refused for a project's list too
        org.junit.jupiter.api.Assertions.assertThrows(com.thanhdatpb.listingguard.api.trademark.watchlist.WatchlistService.RevisionMismatchException.class,
                () -> watchlists.replaceProject(w.team().client().getId(), w.alpha().id(), List.of(), "test", 1L));
    }

    @Test
    void theAlertGoesToTheOwnerOfTheListingAndToThePeopleWhoRunItsProjectOnly() {
        // the people: a seller of each project, a lead of each, an owner and the admin of the client
        Team team = team();
        UUID client = team.client().getId();
        ConsoleAccount sellerA = console.saveAndFlush(new ConsoleAccount("sa-" + UUID.randomUUID() + "@example.test", client, ConsoleRole.MEMBER));
        ConsoleAccount sellerB = console.saveAndFlush(new ConsoleAccount("sb-" + UUID.randomUUID() + "@example.test", client, ConsoleRole.MEMBER));
        ConsoleAccount leadA = console.saveAndFlush(new ConsoleAccount("la-" + UUID.randomUUID() + "@example.test", client, ConsoleRole.MEMBER));
        ConsoleAccount leadB = console.saveAndFlush(new ConsoleAccount("lb-" + UUID.randomUUID() + "@example.test", client, ConsoleRole.MEMBER));
        ConsoleAccount owner = console.saveAndFlush(new ConsoleAccount("ow-" + UUID.randomUUID() + "@example.test", client, ConsoleRole.OWNER));
        Project alpha = projectStore.createProject(client, "Alpha", "ALPHA", null);
        Project beta = projectStore.createProject(client, "Beta", "BETA", null);
        projectStore.putMember(client, alpha.id(), sellerA.getId(), ProjectRole.SELLER, null);
        projectStore.putMember(client, alpha.id(), leadA.getId(), ProjectRole.LEAD, null);
        projectStore.putMember(client, beta.id(), sellerB.getId(), ProjectRole.SELLER, null);
        projectStore.putMember(client, beta.id(), leadB.getId(), ProjectRole.LEAD, null);
        var marketplace = com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.Marketplace.ETSY;
        var format = com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ExportFormat.XLSM;
        SellerAccount shopA = accounts.create(client, marketplace, "Shop A", null, format, alpha.id(), null);
        SellerAccount shopB = accounts.create(client, marketplace, "Shop B", null, format, beta.id(), null);
        Template templateA = etsyTemplate(team, shopA);
        Template templateB = etsyTemplate(team, shopB);
        serve("q", "Qualmark");
        insert(team, shopA, templateA, "A-HOODIE", fields("Soft Zorvex hoodie for you", "A plain description."), sellerA.getId());
        insert(team, shopB, templateB, "B-HOODIE", fields("Soft Zorvex hoodie for you", "A plain description."), sellerB.getId());
        audit();
        reset(mailer);

        serve("r", "Qualmark", "Zorvex");
        audit();

        Map<String, String> bodies = new java.util.HashMap<>();
        Set<String> people = new HashSet<>(List.of(sellerA.getEmail(), sellerB.getEmail(), leadA.getEmail(), leadB.getEmail(), owner.getEmail(), team.admin().email()));
        for (var invocation : org.mockito.Mockito.mockingDetails(mailer).getInvocations()) {
            if (invocation.getMethod().getName().equals("send") && people.contains((String) invocation.getArgument(0))) {
                bodies.merge(invocation.getArgument(0), (String) invocation.getArgument(2), String::concat);
            }
        }
        assertThat(bodies.keySet()).as("who was told").containsExactlyInAnyOrder(sellerA.getEmail(), sellerB.getEmail(), leadA.getEmail(), leadB.getEmail(),
                owner.getEmail(), team.admin().email());
        assertThat(bodies.get(sellerA.getEmail())).contains("A-HOODIE").doesNotContain("B-HOODIE");
        assertThat(bodies.get(sellerB.getEmail())).contains("B-HOODIE").doesNotContain("A-HOODIE");
        assertThat(bodies.get(leadA.getEmail())).contains("A-HOODIE").doesNotContain("B-HOODIE");
        assertThat(bodies.get(leadB.getEmail())).contains("B-HOODIE").doesNotContain("A-HOODIE");
        assertThat(bodies.get(owner.getEmail())).contains("A-HOODIE", "B-HOODIE");
        assertThat(bodies.get(team.admin().email())).contains("A-HOODIE", "B-HOODIE");
        // nobody is told twice
        List<Object> again = new ArrayList<>();
        assertThat(alerts.send(client, null)).isZero();
        assertThat(again).isEmpty();
    }
}
