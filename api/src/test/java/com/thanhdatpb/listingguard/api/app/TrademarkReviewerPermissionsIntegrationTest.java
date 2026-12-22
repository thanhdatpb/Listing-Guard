package com.thanhdatpb.listingguard.api.app;

import static com.thanhdatpb.listingguard.api.console.ConsoleTestSupport.signedIn;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.thanhdatpb.listingguard.api.console.ConsoleRole;
import com.thanhdatpb.listingguard.api.console.ConsoleUser;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess.Actor;
import com.thanhdatpb.listingguard.api.workspace.assets.ListingAssets;
import com.thanhdatpb.listingguard.api.workspace.assets.ListingAssets.Kind;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectService;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.RequestBuilder;
import org.springframework.web.context.request.RequestContextHolder;

@TestPropertySource(properties = {
        "listing-guard.app.web.enabled=true", "listing-guard.workspace.listing-review.enabled=true",
        "listing-guard.workspace.alerts.mode=project", "listing-guard.app.trademark.enabled=true",
        "listing-guard.workspace.assets.enabled=true", "listing-guard.workspace.image-text.auto-start=false"
})
class TrademarkReviewerPermissionsIntegrationTest extends AppApiTestBase {
    private static final UUID OTHER = UUID.randomUUID();
    private static final UUID GAMMA = UUID.randomUUID();
    private static final UUID DELTA = UUID.randomUUID();
    private static final UUID FIRST_ID = UUID.randomUUID();
    private static final UUID SECOND_ID = UUID.randomUUID();
    private static final UUID SELLER_B_ID = UUID.randomUUID();
    private static final ConsoleUser FIRST = new ConsoleUser("tm-investigator-one@example.test", CLIENT);
    private static final ConsoleUser SECOND = new ConsoleUser("tm-investigator-two@example.test", CLIENT);
    private static Path imageDirectory;

    private record Row(UUID tenant, UUID project, UUID account, UUID listing, UUID alert, String sku, String mark) {
    }

    private final Row a = row(CLIENT, ALPHA, "A");
    private final Row b = row(CLIENT, BETA, "B");
    private final Row c = row(CLIENT, GAMMA, "C");
    private final Row d = row(OTHER, DELTA, "D");

    @Autowired
    ListingAssets assets;

    @Autowired
    ProjectService projects;

    @DynamicPropertySource
    static void imageStorage(DynamicPropertyRegistry registry) throws java.io.IOException {
        imageDirectory = Files.createTempDirectory("lg-reviewer-images");
        registry.add("listing-guard.workspace.assets.directory", () -> imageDirectory.toString());
    }

    @BeforeEach
    void fixtures() {
        jdbc.update("INSERT INTO client (id, name) VALUES (?, 'synthetic-reviewer-isolation') ON CONFLICT DO NOTHING", OTHER);
        for (Row row : List.of(c, d)) {
            jdbc.update("INSERT INTO workspace_project (id, client_id, name, code, enabled, created_at, updated_at)"
                    + " VALUES (?, ?, ?, ?, true, now(), now()) ON CONFLICT DO NOTHING", row.project(), row.tenant(), row.sku(), row.sku());
        }
        person(FIRST_ID, FIRST.email(), "TRADEMARK_REVIEWER");
        person(SECOND_ID, SECOND.email(), "TRADEMARK_REVIEWER");
        person(SELLER_B_ID, "tm-seller-beta@example.test", "MEMBER");
        member(ALPHA, FIRST_ID, "REVIEWER");
        member(GAMMA, FIRST_ID, "REVIEWER");
        member(BETA, SECOND_ID, "REVIEWER");
        member(BETA, SELLER_B_ID, "SELLER");
        insert(a, account("seller"));
        insert(b, SELLER_B_ID);
        insert(c, null);
        insert(d, null);
    }

    @AfterEach
    void removeFixtures() {
        for (Row row : List.of(a, b, c, d)) {
            jdbc.update("DELETE FROM workspace_alert_dismissal WHERE alert_id = ?", row.alert());
            jdbc.update("DELETE FROM workspace_alert WHERE id = ?", row.alert());
            jdbc.update("DELETE FROM workspace_listing_asset WHERE listing_id = ?", row.listing());
            jdbc.update("DELETE FROM workspace_listing WHERE id = ?", row.listing());
            jdbc.update("DELETE FROM workspace_audit_run WHERE client_id = ? AND account_id = ?", row.tenant(), row.account());
            jdbc.update("DELETE FROM workspace_template WHERE account_id = ?", row.account());
            jdbc.update("DELETE FROM workspace_account WHERE id = ?", row.account());
        }
        jdbc.update("DELETE FROM workspace_project_pref WHERE account_id IN (?, ?)", FIRST_ID, SECOND_ID);
        jdbc.update("DELETE FROM workspace_project_member WHERE account_id IN (?, ?, ?)", FIRST_ID, SECOND_ID, SELLER_B_ID);
        jdbc.update("DELETE FROM account WHERE id IN (?, ?, ?)", FIRST_ID, SECOND_ID, SELLER_B_ID);
    }

    private static Row row(UUID client, UUID project, String suffix) {
        return new Row(client, project, UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), "TM-" + suffix, "SyntheticMark" + suffix);
    }

    private void person(UUID id, String email, String role) {
        jdbc.update("INSERT INTO account (id, email, client_id, role) VALUES (?, ?, ?, ?)", id, email, CLIENT, role);
    }

    private void member(UUID project, UUID account, String role) {
        jdbc.update("INSERT INTO workspace_project_member (client_id, project_id, account_id, role, created_at) VALUES (?, ?, ?, ?, now())",
                CLIENT, project, account, role);
    }

    private void insert(Row row, UUID owner) {
        jdbc.update("INSERT INTO workspace_account (id, client_id, marketplace, name, project_id) VALUES (?, ?, 'AMAZON', ?, ?)",
                row.account(), row.tenant(), row.sku(), row.project());
        jdbc.update("INSERT INTO workspace_template (client_id, account_id, kind, version, source_format, field_row, first_data_row, header_rows, columns, header_hash)"
                + " VALUES (?, ?, 'AMAZON_BULK', 1, 'BUILTIN', 1, 2, '[]', '[]', repeat('0', 64))", row.tenant(), row.account());
        jdbc.update("INSERT INTO workspace_listing (id, client_id, account_id, template_id, sku, role, title, data, fields, content_hash, status, source,"
                + " owner_account_id, design_text, created_at, updated_at)"
                + " SELECT ?, ?, ?, t.id, ?, 'PARENT', ?, '{}', '{}', repeat('0', 64), 'LIVE', 'IMPORT', ?, ?, now(), now()"
                + " FROM workspace_template t WHERE t.account_id = ?", row.listing(), row.tenant(), row.account(), row.sku(), row.sku(), owner, "Design " + row.sku(), row.account());
        jdbc.update("INSERT INTO workspace_alert (id, client_id, project_id, listing_id, subject_kind, subject, mark_norm, mark_label, phrase, phrase_norm, field,"
                + " level, urgency, status, input_hash, opened_at, updated_at)"
                + " VALUES (?, ?, ?, ?, 'CATALOG', lower(?), lower(?), ?, ?, lower(?), 'title', 'high', 'FIX_NOW', 'NEW', repeat('0',64), now(), now())",
                row.alert(), row.tenant(), row.project(), row.listing(), row.mark(), row.mark(), row.mark(), row.mark(), row.mark());
    }

    private MvcResult call(RequestBuilder request, int expected) throws Exception {
        RequestContextHolder.resetRequestAttributes();
        return mvc.perform(request).andExpect(status().is(expected)).andReturn();
    }

    private String read(ConsoleUser who, String path, int status) throws Exception {
        return call(get(path).with(signedIn(who)), status).getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
    }

    private MvcResult send(ConsoleUser who, String path, Object payload, int status) throws Exception {
        return call(post(path).with(signedIn(who)).with(csrf().asHeader())
                .contentType("application/json").content(json.writeValueAsString(payload)), status);
    }

    private static String listing(Row row) {
        return "/app-api/listings/" + row.listing();
    }

    @Test
    void scopesNavigationSearchEvidenceDownloadsHistoryAndCountsToTheActiveAssignments() throws Exception {
        String nav = read(FIRST, "/app-api/nav", 200);
        assertThat(nav).contains(ALPHA.toString(), GAMMA.toString(), "TRADEMARK_REVIEWER")
                .doesNotContain(BETA.toString(), DELTA.toString(), "/app/export", "/app/overview");
        assertThat(read(FIRST, "/app-api/listings?project=all&tab=ALL", 200)).contains(a.sku(), c.sku()).doesNotContain(b.sku(), d.sku());
        assertThat(read(FIRST, "/app-api/search?project=all&q=TM-", 200)).contains(a.sku(), c.sku()).doesNotContain(b.sku(), d.sku());
        assertThat(read(FIRST, "/app-api/trademark?project=all", 200)).contains(a.mark(), c.mark()).doesNotContain(b.mark(), d.mark());
        assertThat(read(FIRST, "/app-api/trademark?project=all&q=" + c.mark(), 200)).contains(c.mark()).doesNotContain(a.mark());
        assertThat(read(FIRST, "/app-api/trademark/export?project=all&format=csv", 200)).contains(a.mark(), c.mark()).doesNotContain(b.mark(), d.mark());
        assertThat(read(FIRST, "/app-api/settings/audit?project=all", 200)).contains(a.sku(), c.sku()).doesNotContain(b.sku(), d.sku());
        for (String path : List.of("/app-api/listings", "/app-api/search?q=TM-", "/app-api/trademark", "/app-api/settings/audit", "/app-api/trademark/export")) {
            read(FIRST, path + (path.contains("?") ? "&" : "?") + "project=" + BETA, 404);
            read(FIRST, path + (path.contains("?") ? "&" : "?") + "project=" + DELTA, 404);
        }
        assertThat(read(SECOND, "/app-api/trademark", 200)).contains(b.mark()).doesNotContain(a.mark(), c.mark(), d.mark());
        assertThat(read(user("lead"), "/app-api/trademark", 200)).contains(a.mark());
        assertThat(read(user("seller"), "/app-api/trademark", 200)).contains(a.mark());
        read(user("owner"), listing(b), 200);
        read(user("admin"), listing(b), 200);
    }

    @Test
    void checksBothListingAndEvidenceIdentifiersAndOnlyAcceptsScopedFalsePositiveReports() throws Exception {
        assertThat(read(FIRST, listing(a) + "/design", 200)).contains("Design " + a.sku());
        read(FIRST, listing(a) + "/history", 200);
        for (Row row : List.of(b, d)) {
            for (String suffix : List.of("", "/design", "/history", "/images")) {
                read(FIRST, listing(row) + suffix, 404);
            }
            read(FIRST, listing(a) + "/findings/" + row.listing(), 404);
        }
        ByteArrayOutputStream image = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(16, 16, BufferedImage.TYPE_INT_RGB), "png", image);
        Actor seller = new Actor(account("seller"), CLIENT, user("seller").email(), false);
        Actor sellerB = new Actor(SELLER_B_ID, CLIENT, "tm-seller-beta@example.test", false);
        UUID assetA = assets.add(seller, a.listing(), Kind.MOCKUP, image.toByteArray()).id();
        UUID assetB = assets.add(sellerB, b.listing(), Kind.MOCKUP, image.toByteArray()).id();
        read(FIRST, listing(a) + "/images/" + assetA + "/file", 200);
        read(FIRST, listing(a) + "/images/" + assetB + "/file", 404);
        read(FIRST, listing(b) + "/images/" + assetB + "/file", 404);
        // asking the USPTO about a finding they read is not refused to them (ADR-113); the check is off here, so there is nothing to find
        send(FIRST, "/app-api/trademark/uspto-check", Map.of("serial", "90000001"), 404);
        send(FIRST, listing(a) + "/findings/" + a.listing() + "/uspto-check", Map.of("serial", "90000001"), 404);
        send(FIRST, "/app-api/trademark/report", Map.of("ids", List.of(c.alert()), "reason", " "), 400);
        var report = body(send(FIRST, "/app-api/trademark/report",
                Map.of("ids", List.of(c.alert(), b.alert(), d.alert()), "reason", "Synthetic mismatch"), 200)).path("data");
        assertThat(report.path("asked").asInt()).isEqualTo(1);
        assertThat(report.path("refused").asInt()).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT reason FROM workspace_alert_dismissal WHERE alert_id = ?", String.class, c.alert())).isEqualTo("Synthetic mismatch");
        assertThat(jdbc.queryForObject("SELECT status FROM workspace_alert WHERE id = ?", String.class, c.alert())).isEqualTo("NEW");
    }

    @Test
    void blocksUnrelatedRoutesAndRevokesAccessAfterPausingRemovingOrChangingMembership() throws Exception {
        for (String path : List.of("/app-api/overview", "/app-api/overview/report.csv", "/app-api/settings/members", "/app-api/settings/keys",
                "/app-api/check/history", "/app-api/export", "/app-api/export/templates/" + a.account())) {
            read(FIRST, path, 403);
        }
        assertThat(call(get("/console/workspace/export").with(signedIn(FIRST)), 301).getResponse().getHeader("Location")).isEqualTo("/app/export");
        assertThat(call(get("/console/workspace/dashboard").with(signedIn(FIRST)), 301).getResponse().getHeader("Location")).isEqualTo("/app/overview");
        for (String path : List.of("/app-api/export/preview", "/app-api/export/file", "/app-api/export/paste", "/app-api/export/sets/file",
                "/app-api/settings/projects/update", "/app-api/listings/assign", "/app-api/listings/send",
                "/app-api/listings/remove/file", "/app-api/review/approve", listing(a) + "/design/confirm", listing(a) + "/save")) {
            send(FIRST, path, Map.of(), 403);
        }
        Actor lead = new Actor(account("lead"), CLIENT, user("lead").email(), false);
        Actor owner = new Actor(account("owner"), CLIENT, user("owner").email(), false, ConsoleRole.OWNER);
        projects.setMemberEnabled(lead, ALPHA, FIRST_ID, false);
        read(FIRST, listing(a), 404);
        read(FIRST, listing(c), 200);
        projects.setMemberEnabled(lead, ALPHA, FIRST_ID, true);
        read(FIRST, listing(a), 200);
        projects.removeMember(lead, ALPHA, FIRST_ID);
        read(FIRST, listing(a), 404);
        // A leftover incompatible role from a formerly unrestricted account cannot widen the new account's permissions.
        jdbc.update("UPDATE workspace_project_member SET role = 'LEAD' WHERE project_id = ? AND account_id = ?", GAMMA, FIRST_ID);
        read(FIRST, listing(c), 404);
        read(FIRST, "/app-api/overview", 403);
        assertThat(read(FIRST, "/app-api/listings", 200)).doesNotContain(a.sku(), b.sku(), c.sku(), d.sku());
        projects.putMember(owner, GAMMA, FIRST.email(), com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.ProjectRole.REVIEWER);
        read(FIRST, listing(c), 200);
    }
}
