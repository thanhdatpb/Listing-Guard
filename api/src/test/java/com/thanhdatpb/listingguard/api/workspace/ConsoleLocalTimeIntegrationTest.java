package com.thanhdatpb.listingguard.api.workspace;

import static com.thanhdatpb.listingguard.api.console.ConsoleTestSupport.signedIn;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.thanhdatpb.listingguard.api.TestcontainersConfig;
import com.thanhdatpb.listingguard.api.client.Client;
import com.thanhdatpb.listingguard.api.client.ClientProvisioning;
import com.thanhdatpb.listingguard.api.console.ConsoleAccount;
import com.thanhdatpb.listingguard.api.console.ConsoleAccountRepository;
import com.thanhdatpb.listingguard.api.console.ConsoleLocaleResolver;
import com.thanhdatpb.listingguard.api.console.ConsoleRole;
import com.thanhdatpb.listingguard.api.console.ConsoleUser;
import com.thanhdatpb.listingguard.api.workspace.ImportModels.Params;
import com.thanhdatpb.listingguard.api.workspace.TemplateService.SourceFile;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess.Actor;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.SellerAccount;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ExportFormat;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ListingStatus;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.Marketplace;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.TemplateKind;
import com.thanhdatpb.listingguard.workspace.sheets.SheetGrid;
import com.thanhdatpb.listingguard.workspace.sheets.SheetReader;
import jakarta.servlet.http.Cookie;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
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
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * The console in a Vietnamese deployment ({@code listing-guard.console.time-zone=Asia/Ho_Chi_Minh}, ADR-076): the time of a listing in the
 * list of the workspace and the time in the name of an exported file are the time in Viet Nam, and the list says which zone it is. What is
 * stored is the same instant as before. The files are synthetic.
 */
@SpringBootTest(properties = {
        "listing-guard.workspace.enabled=true",
        "listing-guard.workspace.block-on-error=false",
        "spring.servlet.multipart.max-file-size=25MB",
        "spring.servlet.multipart.max-request-size=60MB",
        "listing-guard.console.enabled=true",
        "listing-guard.console.base-url=https://console.example.test",
        "listing-guard.console.mail-from=noreply@example.test",
        "listing-guard.console.time-zone=Asia/Ho_Chi_Minh",
        "spring.mail.host=mail.example.test"
})
@ActiveProfiles("test")
@AutoConfigureMockMvc
@Import(TestcontainersConfig.class)
class ConsoleLocalTimeIntegrationTest {

    private record Team(Client client, ConsoleUser admin, ConsoleUser member) {
    }

    private static final ZoneId VIET_NAM = ZoneId.of("Asia/Ho_Chi_Minh");
    /** 08:18:23 UTC, 15:18:23 in Viet Nam: the time of the export in the report of the bug (PREVIEW-2, UX list item 1). */
    private static final Instant UPDATED = Instant.parse("2026-12-01T08:18:23Z");
    private static final Pattern STAMP = Pattern.compile("-(\\d{8}-\\d{6})\\.");

    @Autowired
    MockMvc mvc;
    @Autowired
    ClientProvisioning provisioning;
    @Autowired
    ConsoleAccountRepository console;
    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    WorkspaceAccess access;
    @Autowired
    WorkspaceAccounts accounts;
    @Autowired
    ListingImportService imports;
    @Autowired
    ListingStatusService statusService;
    @Autowired
    WorkspaceProperties properties;

    @MockitoBean
    JavaMailSender mailSender;

    private Team team() {
        Client client = provisioning.createClient("lt" + UUID.randomUUID().toString().replace("-", "").substring(0, 20));
        String id = UUID.randomUUID().toString();
        ConsoleUser admin = new ConsoleUser("admin-" + id + "@example.test", client.getId());
        ConsoleUser member = new ConsoleUser("member-" + id + "@example.test", client.getId());
        console.saveAndFlush(new ConsoleAccount(admin.email(), client.getId(), ConsoleRole.ADMIN));
        console.saveAndFlush(new ConsoleAccount(member.email(), client.getId(), ConsoleRole.MEMBER));
        return new Team(client, admin, member);
    }

    private Actor actor(ConsoleUser user) {
        return access.actor(user).orElseThrow();
    }

    /** An Amazon account with the synthetic family of {@link WorkspaceFixtures#flatFile}, responsible person: the member. */
    private SellerAccount account(Team team, String prefix) throws IOException {
        SellerAccount account = accounts.create(team.client().getId(), Marketplace.AMAZON, "Shop " + prefix, null, ExportFormat.XLSM);
        byte[] bytes = WorkspaceFixtures.flatFile(prefix);
        SheetGrid grid = SheetReader.read(bytes, "Template", properties.limits(false));
        var view = imports.mappingView(actor(team.admin()), account.id(), TemplateKind.AMAZON_BULK, grid, 3);
        Map<Integer, String> targets = new LinkedHashMap<>();
        view.columns().forEach(c -> {
            if (!c.target().isEmpty()) {
                targets.put(c.index(), c.target());
            }
        });
        Params params = new Params(account.id(), TemplateKind.AMAZON_BULK, actor(team.member()).accountId(), ListingStatus.DRAFT, "Template", 3, 4,
                targets, Map.of(), Set.of(), Set.of());
        imports.commit(actor(team.admin()), params, grid, new SourceFile(SheetReader.detect(bytes, properties.limits(false)), "f", bytes), null);
        return account;
    }

    private MvcResult perform(MockHttpServletRequestBuilder request, int status) throws Exception {
        MvcResult result = mvc.perform(request).andReturn();
        assertThat(result.getResponse().getStatus()).as(request.toString()).isEqualTo(status);
        return result;
    }

    private String page(MockHttpServletRequestBuilder request, String language) throws Exception {
        return perform(request.cookie(new Cookie(ConsoleLocaleResolver.COOKIE, language)), 200).getResponse().getContentAsString(StandardCharsets.UTF_8);
    }

    @Test
    void theListOfTheWorkspaceShowsTheTimeInVietNamAndSaysItsZone() throws Exception {
        Team team = team();
        SellerAccount account = account(team, "T-");
        int rows = jdbc.update("UPDATE workspace_listing SET updated_at = ? WHERE client_id = ? AND account_id = ?", Timestamp.from(UPDATED),
                team.client().getId(), account.id());
        assertThat(rows).isPositive();

        String vi = page(get("/console/workspace").param("account", account.id().toString()).with(signedIn(team.admin())), "vi");
        assertThat(vi).contains("01/12/2026 15:18 (UTC+7)").doesNotContain("01/12/2026 08:18");

        String en = page(get("/console/workspace").param("account", account.id().toString()).with(signedIn(team.admin())), "en");
        assertThat(en).contains("Dec 1, 2026 15:18 (UTC+7)").doesNotContain("Dec 1, 2026 08:18");

        // the stored instant is the same: only the text moved
        assertThat(jdbc.queryForObject("SELECT min(updated_at) FROM workspace_listing WHERE account_id = ?", Timestamp.class, account.id()).toInstant())
                .isEqualTo(UPDATED);
    }

    @Test
    void theNameOfAnExportedFileCarriesTheTimeInVietNam() throws Exception {
        Team team = team();
        SellerAccount account = account(team, "E-");
        List<UUID> ids = jdbc.queryForList("SELECT id FROM workspace_listing WHERE client_id = ? AND account_id = ? AND deleted_at IS NULL ORDER BY sku",
                UUID.class, team.client().getId(), account.id());
        statusService.markReady(actor(team.admin()), ids, false, null);

        var go = post("/console/workspace/export").with(signedIn(team.admin())).with(csrf()).param("step", "export").param("medium", "EXCEL")
                .param("confirm", Integer.toString(ids.size()));
        ids.forEach(id -> go.param("listing", id.toString()));
        Instant before = Instant.now().truncatedTo(ChronoUnit.SECONDS).minusSeconds(1);
        String disposition = perform(go, 200).getResponse().getHeader("Content-Disposition");
        Instant after = Instant.now().plusSeconds(1);

        assertThat(disposition).contains("attachment");
        Matcher stamp = STAMP.matcher(disposition);
        assertThat(stamp.find()).as(disposition).isTrue();
        Instant named = LocalDateTime.parse(stamp.group(1), DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")).atZone(VIET_NAM).toInstant();
        assertThat(named).as("the time in the name, read as the time in Viet Nam: " + disposition).isBetween(before, after);
    }
}
