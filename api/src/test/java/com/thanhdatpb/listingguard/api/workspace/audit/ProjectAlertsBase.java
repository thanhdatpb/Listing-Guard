package com.thanhdatpb.listingguard.api.workspace.audit;

import static org.mockito.Mockito.reset;

import com.thanhdatpb.listingguard.api.console.ConsoleAccount;
import com.thanhdatpb.listingguard.api.console.ConsoleRole;
import com.thanhdatpb.listingguard.api.plan.PlanTestClockConfig;
import com.thanhdatpb.listingguard.api.plan.PlanTestSupport;
import com.thanhdatpb.listingguard.api.trademark.AuditCatalogFixtures;
import com.thanhdatpb.listingguard.api.trademark.CatalogActivations;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess.Actor;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.SellerAccount;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Template;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ExportFormat;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.Marketplace;
import com.thanhdatpb.listingguard.api.workspace.alerts.AlertActions;
import com.thanhdatpb.listingguard.api.workspace.alerts.AlertDispatcher;
import com.thanhdatpb.listingguard.api.workspace.alerts.AlertStore;
import com.thanhdatpb.listingguard.api.workspace.alerts.ProjectAlerts;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.Project;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.ProjectRole;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectStore;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;

/**
 * The alerts by project (ADR-077): the projects and {@code alerts.mode=project} on, the console in Vietnamese at UTC+7, a clock the test sets (08:00 of
 * the console on the first working day it uses) and one holiday. Every person, shop, SKU and mark is invented and every address is of example.test.
 */
@TestPropertySource(properties = {
        "listing-guard.workspace.projects.enabled=true",
        "listing-guard.workspace.alerts.mode=project",
        "listing-guard.workspace.alerts.holidays=2027-03-03",
        "listing-guard.console.time-zone=Asia/Ho_Chi_Minh",
        "listing-guard.console.default-locale=vi"
})
@Import(PlanTestClockConfig.class)
abstract class ProjectAlertsBase extends AuditIntegrationBase {

    static final ZoneId ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
    /** A Monday. The Wednesday after it is the configured holiday. */
    static final LocalDate MONDAY = LocalDate.of(2027, 3, 1);

    @Autowired
    protected PlanTestSupport.MutableClock clock;
    @Autowired
    protected ProjectStore projectStore;
    @Autowired
    protected ProjectAlerts projectAlerts;
    @Autowired
    protected AlertDispatcher dispatcher;
    @Autowired
    protected AlertStore alertStore;
    @Autowired
    protected AlertActions actions;

    @BeforeEach
    void monday() {
        morningOf(MONDAY);
        reset(mailer);
    }

    protected void morningOf(LocalDate day) {
        clock.set(ZonedDateTime.of(day, LocalTime.of(8, 0), ZONE).toInstant());
    }

    protected record World(Team team, Project alpha, Project beta, ConsoleAccount sellerA, ConsoleAccount leadA, ConsoleAccount reviewerA,
                           ConsoleAccount sellerB, ConsoleAccount leadB, ConsoleAccount owner, SellerAccount shopA, SellerAccount shopB,
                           Template templateA, Template templateB) {

        UUID client() {
            return team.client().getId();
        }

        Set<String> everybody() {
            return new LinkedHashSet<>(List.of(sellerA.getEmail(), leadA.getEmail(), reviewerA.getEmail(), sellerB.getEmail(), leadB.getEmail(),
                    owner.getEmail(), team.admin().email(), team.member().email()));
        }
    }

    protected ConsoleAccount person(Team team, String name, ConsoleRole role) {
        return console.saveAndFlush(new ConsoleAccount(name + "-" + UUID.randomUUID().toString().substring(0, 8) + "@example.test", team.client().getId(), role));
    }

    protected SellerAccount shop(UUID client, Project project, String name) {
        return accounts.create(client, Marketplace.ETSY, name, null, ExportFormat.XLSM, project.id(), null);
    }

    /** Two projects with a seller and a lead each, a reviewer in the first, an owner, and the client's admin and member who are in neither. */
    protected World world() {
        Team team = team();
        UUID client = team.client().getId();
        Project alpha = projectStore.createProject(client, "Alpha", "ALPHA", null);
        Project beta = projectStore.createProject(client, "Beta", "BETA", null);
        ConsoleAccount sellerA = person(team, "seller-a", ConsoleRole.MEMBER);
        ConsoleAccount leadA = person(team, "lead-a", ConsoleRole.MEMBER);
        ConsoleAccount reviewerA = person(team, "reviewer-a", ConsoleRole.MEMBER);
        ConsoleAccount sellerB = person(team, "seller-b", ConsoleRole.MEMBER);
        ConsoleAccount leadB = person(team, "lead-b", ConsoleRole.MEMBER);
        ConsoleAccount owner = person(team, "owner", ConsoleRole.OWNER);
        projectStore.putMember(client, alpha.id(), sellerA.getId(), ProjectRole.SELLER, null);
        projectStore.putMember(client, alpha.id(), leadA.getId(), ProjectRole.LEAD, null);
        projectStore.putMember(client, alpha.id(), reviewerA.getId(), ProjectRole.REVIEWER, null);
        projectStore.putMember(client, beta.id(), sellerB.getId(), ProjectRole.SELLER, null);
        projectStore.putMember(client, beta.id(), leadB.getId(), ProjectRole.LEAD, null);
        SellerAccount shopA = shop(client, alpha, "Alpha Shop");
        SellerAccount shopB = shop(client, beta, "Beta Shop");
        return new World(team, alpha, beta, sellerA, leadA, reviewerA, sellerB, leadB, owner, shopA, shopB, etsyTemplate(team, shopA),
                etsyTemplate(team, shopB));
    }

    protected Listing listing(Team team, SellerAccount shop, Template template, String sku, String title, UUID owner, String status) {
        Listing listing = insert(team, shop, template, sku, fields(title, "A plain description."), owner);
        jdbc.update("UPDATE workspace_listing SET status = ? WHERE id = ?", status, listing.id());
        return listings.find(team.client().getId(), listing.id()).orElseThrow();
    }

    protected Listing inAlpha(World w, String sku, String title, String status) {
        return listing(w.team(), w.shopA(), w.templateA(), sku, title, w.sellerA().getId(), status);
    }

    /** A catalog with these registered marks and these applied-for ones, activated and served. */
    protected String serveCatalog(List<String> registered, List<String> pending) {
        List<String> lines = new ArrayList<>();
        for (String mark : registered) {
            lines.add(AuditCatalogFixtures.registered(mark, "R-" + mark));
        }
        for (String mark : pending) {
            lines.add(AuditCatalogFixtures.registered(mark, "P-" + mark).replace("REGISTERED", "PENDING"));
        }
        String version = AuditCatalogFixtures.importCatalog(importer, trademarkRulesets, "pa-" + UUID.randomUUID().toString().substring(0, 8),
                lines.toArray(String[]::new));
        activations.activate(version, CatalogActivations.Reason.MANUAL, null, "test");
        runtime.refreshActivation();
        return version;
    }

    /** The catalog changes and the audit runs, as the worker would do it. */
    protected void catalogAndAudit(String... registered) {
        serveCatalog(List.of(registered), List.of());
        audit();
    }

    protected record Mail(String to, String subject, String body) {
    }

    /** The e-mails to the people of this world: other tests share the database and their people get e-mails too. */
    protected List<Mail> mails(World w) {
        Set<String> addresses = w.everybody();
        List<Mail> mails = new ArrayList<>();
        for (var invocation : org.mockito.Mockito.mockingDetails(mailer).getInvocations()) {
            if (invocation.getMethod().getName().equals("send") && addresses.contains((String) invocation.getArgument(0))) {
                mails.add(new Mail(invocation.getArgument(0), invocation.getArgument(1), invocation.getArgument(2)));
            }
        }
        return mails;
    }

    protected Set<String> recipients(World w) {
        return mails(w).stream().map(Mail::to).collect(Collectors.toSet());
    }

    protected String bodyFor(World w, ConsoleAccount person) {
        return mails(w).stream().filter(m -> m.to().equals(person.getEmail())).map(Mail::body).collect(Collectors.joining("\n"));
    }

    protected List<Map<String, Object>> alertsOf(Listing listing) {
        return jdbc.queryForList("SELECT * FROM workspace_alert WHERE listing_id = ? ORDER BY mark_label", listing.id());
    }

    protected Map<String, Object> alertOf(Listing listing) {
        List<Map<String, Object>> found = alertsOf(listing);
        org.assertj.core.api.Assertions.assertThat(found).as("one alert of " + listing.sku()).hasSize(1);
        return found.get(0);
    }

    protected UUID alertId(Listing listing) {
        return (UUID) alertOf(listing).get("id");
    }

    protected static Actor actorOf(ConsoleAccount account) {
        return new Actor(account.getId(), account.getClientId(), account.getEmail(), account.getRole() == ConsoleRole.ADMIN, account.getRole());
    }
}
