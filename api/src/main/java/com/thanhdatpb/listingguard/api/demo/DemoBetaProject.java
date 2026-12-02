package com.thanhdatpb.listingguard.api.demo;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.thanhdatpb.listingguard.api.console.ConsoleAccountImporter;
import com.thanhdatpb.listingguard.api.console.ConsoleAccountRepository;
import com.thanhdatpb.listingguard.api.workspace.TemplateService;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccounts;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceListings;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.SellerAccount;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Template;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ChangeKind;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ExportFormat;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ListingRole;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ListingSource;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ListingStatus;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.Marketplace;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectMigration;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.Project;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.ProjectRole;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectStore;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectsEnabled;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The second fictional project of the demo workspace (ADR-077 §8): "Beta Demo" with a lead and a seller whose addresses are of example.test, one seller
 * account and a few listings, so the demo can show that a new mark reaches the people of one project only. Made by {@code demo seed} while the workspace
 * and the projects are on; running it again changes nothing. Every name, SKU and word is invented.
 */
@Component
@ConditionalOnProperty(prefix = "listing-guard.demo", name = "enabled", havingValue = "true")
@ProjectsEnabled
public class DemoBetaProject {

    static final String CODE = "BETA";
    static final String NAME = "Beta Demo";

    private record Sample(String sku, ListingStatus status, String title) {
    }

    /** The word the demo later puts into the catalog is in the first two titles; it is in no catalog until {@code demo catalog add-mark}. */
    private static final List<Sample> SAMPLES = List.of(
            new Sample("BETA-001", ListingStatus.LIVE, "Vellumquist ceramic mug for tea lovers"),
            new Sample("BETA-002", ListingStatus.EXPORTED, "Cozy Vellumquist style canvas tote bag"),
            new Sample("BETA-003", ListingStatus.DRAFT, "Plain cotton shirt with a mountain print"));

    private final ProjectStore projects;
    private final ProjectMigration migration;
    private final WorkspaceAccounts accounts;
    private final TemplateService templates;
    private final WorkspaceListings listings;
    private final ConsoleAccountImporter importer;
    private final ConsoleAccountRepository people;
    private final TransactionTemplate transactions;
    private final ObjectMapper mapper;

    public DemoBetaProject(ProjectStore projects, ProjectMigration migration, WorkspaceAccounts accounts, TemplateService templates,
                           WorkspaceListings listings, ConsoleAccountImporter importer, ConsoleAccountRepository people,
                           TransactionTemplate transactions, ObjectMapper mapper) {
        this.projects = projects;
        this.migration = migration;
        this.accounts = accounts;
        this.templates = templates;
        this.listings = listings;
        this.importer = importer;
        this.people = people;
        this.transactions = transactions;
        this.mapper = mapper;
    }

    /** The address of one of its people. A demo client with another name than "demo" carries it, so two of them never claim one address. */
    static String email(String role, String clientName) {
        return "beta-" + role + ("demo".equals(clientName) ? "" : "+" + clientName) + "@example.test";
    }

    public void ensure(UUID clientId, String clientName) {
        transactions.executeWithoutResult(status -> {
            if (projects.projects(clientId).stream().anyMatch(p -> CODE.equalsIgnoreCase(p.code()))) {
                return;
            }
            // a client that had seller accounts and no project gets its first project before the second one
            migration.ensure(clientId);
            String lead = email("lead", clientName);
            String seller = email("seller", clientName);
            var imported = importer.importTable("email,role,display_name,client\n" + lead + ",MEMBER,Beta Lead," + clientName + "\n" + seller
                    + ",MEMBER,Beta Seller," + clientName, false, false);
            if (!imported.ok()) {
                throw new IllegalArgumentException("Cannot provision the people of the project " + NAME + ".");
            }
            UUID leadId = people.findByEmail(lead).orElseThrow().getId();
            UUID sellerId = people.findByEmail(seller).orElseThrow().getId();
            Project project = projects.createProject(clientId, NAME, CODE, "Fictional project of the demo");
            projects.putMember(clientId, project.id(), leadId, ProjectRole.LEAD, null);
            projects.putMember(clientId, project.id(), sellerId, ProjectRole.SELLER, null);
            SellerAccount shop = accounts.create(clientId, Marketplace.ETSY, "Beta Demo Shop", null, ExportFormat.XLSM, project.id(), null);
            Template template = templates.ensureEtsy(clientId, shop.id());
            List<WorkspaceListings.Write> writes = new ArrayList<>();
            for (Sample sample : SAMPLES) {
                writes.add(write(clientId, shop, template, sample, sellerId));
            }
            listings.insertAll(clientId, writes);
        });
    }

    private WorkspaceListings.Write write(UUID clientId, SellerAccount shop, Template template, Sample sample, UUID seller) {
        ObjectNode fields = mapper.createObjectNode();
        fields.put("title", sample.title());
        fields.put("description", "A fictional product of the demo workspace.");
        fields.putArray("tags").add("demo");
        fields.put("price", "19.99");
        fields.put("quantity", 5);
        fields.put("category", "Mugs");
        fields.put("who_made", "i_did");
        fields.put("when_made", "made_to_order");
        UUID id = UUID.randomUUID();
        Listing listing = new Listing(id, clientId, shop.id(), template.id(), sample.sku(), null, ListingRole.STANDALONE, sample.title(),
                new LinkedHashMap<>(Map.of("title", sample.title())), fields, hash(fields.toString()), seller, sample.status(), ListingSource.IMPORT, null, 0,
                null, null, null);
        return new WorkspaceListings.Write(id, listing, ChangeKind.IMPORT, seller, 0);
    }

    private static String hash(String text) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
