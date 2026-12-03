package com.thanhdatpb.listingguard.api.workspace.duplicates;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.thanhdatpb.listingguard.api.TestcontainersConfig;
import com.thanhdatpb.listingguard.api.console.ConsoleUser;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess.Actor;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/**
 * A client with two projects, the people who see them and listings written by SQL, for the tests of the near-duplicate search (ADR-082 §3). Every test makes a
 * client of its own, so the tests share the database and no row.
 */
@SpringBootTest(properties = {
        "listing-guard.app.nav.enabled=true",
        "listing-guard.console.enabled=true",
        "listing-guard.console.mode=workspace",
        "listing-guard.console.base-url=https://console.example.test",
        "listing-guard.console.mail-from=noreply@example.test",
        "spring.mail.host=mail.example.test",
        "listing-guard.workspace.enabled=true",
        "listing-guard.workspace.projects.enabled=true",
        "listing-guard.workspace.audit.enabled=true",
        "listing-guard.workspace.audit.auto-start=false",
        "listing-guard.workspace.duplicates.auto-start=false",
        "spring.servlet.multipart.max-file-size=25MB",
        "spring.servlet.multipart.max-request-size=60MB"
})
@ActiveProfiles("test")
@AutoConfigureMockMvc
@Import(TestcontainersConfig.class)
abstract class DuplicateTestBase {

    final ObjectMapper json = new ObjectMapper();

    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    WorkspaceAccess access;
    @MockitoBean
    JavaMailSender mailSender;

    /** One client: an OWNER, a SELLER of ALPHA, a MEMBER of no project, and the ids of what the test wrote. */
    final class World {
        final UUID client = UUID.randomUUID();
        final UUID alpha = UUID.randomUUID();
        final UUID beta = UUID.randomUUID();
        final UUID alphaShop = UUID.randomUUID();
        final UUID betaShop = UUID.randomUUID();
        final UUID etsyShop = UUID.randomUUID();
        final UUID alphaTemplate = UUID.randomUUID();
        final UUID betaTemplate = UUID.randomUUID();
        final UUID etsyTemplate = UUID.randomUUID();
        final UUID ownerId = UUID.randomUUID();
        final UUID sellerId = UUID.randomUUID();
        final UUID outsiderId = UUID.randomUUID();
        final ConsoleUser owner = new ConsoleUser("owner-" + client + "@example.test", client);
        final ConsoleUser seller = new ConsoleUser("seller-" + client + "@example.test", client);
        final ConsoleUser outsider = new ConsoleUser("outsider-" + client + "@example.test", client);

        Actor actor(ConsoleUser user) {
            return access.actor(user).orElseThrow();
        }

        /** An Amazon listing of the shop with the title as the only text; {@code angle=N} in it says where its vector lies (see {@link FakeSidecar}). */
        UUID listing(UUID shop, String sku, String parentSku, String title) {
            UUID template = shop.equals(betaShop) ? betaTemplate : shop.equals(etsyShop) ? etsyTemplate : alphaTemplate;
            return insertListing(client, shop, template, sku, parentSku, title, List.of());
        }

        UUID listing(UUID shop, String sku, String title) {
            return listing(shop, sku, null, title);
        }
    }

    /** Rows that earlier tests left (of other contexts, with no job) must not be worked on by this test: its calls to the sidecar are counted. */
    @org.junit.jupiter.api.BeforeEach
    void leaveTheRowsOfEarlierTests() {
        jdbc.update("UPDATE workspace_listing SET embedding_source_hash = content_hash");
    }

    World world() {
        World w = new World();
        jdbc.update("INSERT INTO client (id, name) VALUES (?, ?)", w.client, "dup" + w.client.toString().replace("-", "").substring(0, 20));
        account(w, w.ownerId, w.owner, "OWNER");
        account(w, w.sellerId, w.seller, "MEMBER");
        account(w, w.outsiderId, w.outsider, "MEMBER");
        for (UUID[] project : new UUID[][]{{w.alpha}, {w.beta}}) {
            jdbc.update("INSERT INTO workspace_project (id, client_id, name, code, description, enabled, created_at, updated_at) VALUES (?, ?, ?, ?, NULL, TRUE, now(), now())",
                    project[0], w.client, project[0].equals(w.alpha) ? "Alpha" : "Beta", project[0].equals(w.alpha) ? "ALPHA" : "BETA");
        }
        jdbc.update("INSERT INTO workspace_project_member (client_id, project_id, account_id, role, created_at, created_by) VALUES (?, ?, ?, 'SELLER', now(), NULL)",
                w.client, w.alpha, w.sellerId);
        shop(w, w.alphaShop, "AMAZON", "Alpha Amazon", w.alpha, w.alphaTemplate, "AMAZON_BULK");
        shop(w, w.betaShop, "AMAZON", "Beta Amazon", w.beta, w.betaTemplate, "AMAZON_BULK");
        shop(w, w.etsyShop, "ETSY", "Alpha Etsy", w.alpha, w.etsyTemplate, "ETSY_FIELDS");
        return w;
    }

    private void account(World w, UUID id, ConsoleUser user, String role) {
        jdbc.update("INSERT INTO account (id, email, client_id, role) VALUES (?, ?, ?, ?)", id, user.email(), w.client, role);
    }

    private void shop(World w, UUID id, String marketplace, String name, UUID project, UUID template, String kind) {
        jdbc.update("INSERT INTO workspace_account (id, client_id, marketplace, name, brand, default_export_format, enabled, created_at, updated_at, project_id) "
                + "VALUES (?, ?, ?, ?, NULL, 'XLSM', TRUE, now(), now(), ?)", id, w.client, marketplace, name, project);
        jdbc.update("INSERT INTO workspace_template (id, client_id, account_id, kind, version, source_format, field_row, first_data_row, header_rows, columns, mapping, header_hash) "
                + "VALUES (?, ?, ?, ?, 1, 'BUILTIN', 1, 2, '[]'::jsonb, '[]'::jsonb, '{}'::jsonb, repeat('7', 64))", template, w.client, id, kind);
    }

    UUID insertListing(UUID client, UUID shop, UUID template, String sku, String parentSku, String title, List<String> tags) {
        UUID id = UUID.randomUUID();
        ObjectNode fields = json.createObjectNode();
        fields.put("title", title);
        if (!tags.isEmpty()) {
            fields.putArray("tags").addAll(tags.stream().map(json.getNodeFactory()::textNode).toList());
        }
        jdbc.update("INSERT INTO workspace_listing (id, client_id, account_id, template_id, sku, parent_sku, role, title, data, fields, content_hash, status, source) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, '{}'::jsonb, ?::jsonb, ?, 'DRAFT', 'IMPORT')", id, client, shop, template, sku, parentSku,
                parentSku == null ? "STANDALONE" : "CHILD", title, fields.toString(), contentHash(fields.toString()));
        return id;
    }

    static String contentHash(String text) {
        return DuplicateText.hash("content:" + text);
    }

    /** What a save does to the text of a listing: a new title, a new hash. */
    void retitle(UUID client, UUID listing, String title) {
        ObjectNode fields = json.createObjectNode();
        fields.put("title", title);
        jdbc.update("UPDATE workspace_listing SET title = ?, fields = ?::jsonb, content_hash = ? WHERE id = ? AND client_id = ?", title, fields.toString(),
                contentHash(fields.toString()), listing, client);
    }
}
