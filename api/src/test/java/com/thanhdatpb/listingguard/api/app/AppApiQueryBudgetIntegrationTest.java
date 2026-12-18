package com.thanhdatpb.listingguard.api.app;

import static com.thanhdatpb.listingguard.api.app.AppApiTestBase.CLIENT;
import static com.thanhdatpb.listingguard.api.app.AppApiTestBase.account;
import static com.thanhdatpb.listingguard.api.app.AppApiTestBase.user;
import static com.thanhdatpb.listingguard.api.console.ConsoleTestSupport.signedIn;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import com.thanhdatpb.listingguard.api.console.ConsoleUser;
import com.thanhdatpb.listingguard.api.perf.CountingDataSourceConfig;
import com.thanhdatpb.listingguard.api.perf.QueryCounter;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.web.context.request.RequestContextHolder;

/**
 * Số câu SQL mỗi yêu cầu của hai màn /app-api (ADR-065, bước 3 của gói A): trang listing và báo cáo công ty.
 * Mỗi yêu cầu chạy một lần làm nóng rồi lần thứ hai được đếm (giống ListingIndexIntegrationTest), in ra số câu để theo dõi.
 */
@Import(CountingDataSourceConfig.class)
class AppApiQueryBudgetIntegrationTest extends AppApiTestBase {

    static final int LISTING_PAGE_LIMIT = 15;
    static final int COMPANY_REPORT_LIMIT = 25;

    private static final UUID SHOP = UUID.fromString("00000000-0000-4000-8000-0000000a0001");

    @BeforeEach
    void seed() {
        jdbc.update("DELETE FROM workspace_audit_run WHERE client_id = ?", CLIENT);
        jdbc.update("DELETE FROM workspace_listing WHERE client_id = ?", CLIENT);
        jdbc.update("DELETE FROM workspace_template WHERE client_id = ?", CLIENT);
        jdbc.update("DELETE FROM workspace_account WHERE client_id = ?", CLIENT);
        jdbc.update("INSERT INTO workspace_account (id, client_id, marketplace, name, brand, project_id) VALUES (?, ?, ?, ?, ?, ?)",
                SHOP, CLIENT, "AMAZON", "Test Shop", "Synthetic Brand", ALPHA);
        jdbc.update("INSERT INTO workspace_template (client_id, account_id, kind, version, source_format, field_row, first_data_row, header_rows, columns, header_hash) "
                + "VALUES (?, ?, ?, 1, 'BUILTIN', 1, 2, '[]'::jsonb, '[]'::jsonb, repeat('0', 64))", CLIENT, SHOP, "AMAZON_BULK");
        jdbc.update("INSERT INTO workspace_listing (id, client_id, account_id, template_id, sku, parent_sku, role, title, data, fields, content_hash, status, source, "
                + "owner_account_id, created_at, updated_at) SELECT ?, ?, ?, t.id, ?, NULL, 'PARENT', ?, '{}'::jsonb, '{}'::jsonb, encode(sha256(convert_to(?, 'UTF8')), 'hex'), 'DRAFT', 'IMPORT', ?, "
                + "TIMESTAMPTZ '2026-12-05 03:00:00+00', TIMESTAMPTZ '2026-12-05 03:00:00+00' FROM workspace_template t WHERE t.account_id = ?",
                listingId(1), CLIENT, SHOP, "T-001", "Mug one", "Mug one", account("seller"), SHOP);
        jdbc.update("INSERT INTO workspace_listing (id, client_id, account_id, template_id, sku, parent_sku, role, title, data, fields, content_hash, status, source, "
                + "owner_account_id, created_at, updated_at) SELECT ?, ?, ?, t.id, ?, NULL, 'PARENT', ?, '{}'::jsonb, '{}'::jsonb, encode(sha256(convert_to(?, 'UTF8')), 'hex'), 'READY_TO_EXPORT', 'IMPORT', ?, "
                + "TIMESTAMPTZ '2026-12-05 03:00:00+00', TIMESTAMPTZ '2026-12-05 03:00:00+00' FROM workspace_template t WHERE t.account_id = ?",
                listingId(2), CLIENT, SHOP, "T-002", "Mug two", "Mug two", account("seller"), SHOP);
        RequestContextHolder.resetRequestAttributes();
    }

    private static UUID listingId(int n) {
        return UUID.fromString("00000000-0000-4000-8000-0000000b" + String.format("%04d", n));
    }

    private MvcResult listings(ConsoleUser who) throws Exception {
        return mvc.perform(get("/app-api/listings?tab=ALL&owner=all&size=200").with(signedIn(who))).andReturn();
    }

    @Test
    void listingPageStaysInTheBudget() throws Exception {
        MvcResult warmed = listings(user("lead"));
        assertThat(warmed.getResponse().getStatus()).isEqualTo(200);

        QueryCounter.Counted<MvcResult> counted = QueryCounter.count(() -> listings(user("lead")));
        assertThat(counted.result().getResponse().getStatus()).isEqualTo(200);
        assertThat(counted.count()).as("statements of /app-api/listings%n%s", counted.describe())
                .isLessThanOrEqualTo(LISTING_PAGE_LIMIT);
    }

    @Test
    void companyReportStaysInTheBudget() throws Exception {
        MvcResult warmed = mvc.perform(get("/app-api/overview/report")
                .with(signedIn(user("lead"))).param("project", "ALPHA")).andReturn();
        assertThat(warmed.getResponse().getStatus()).isEqualTo(200);

        QueryCounter.Counted<MvcResult> counted = QueryCounter.count(() -> mvc.perform(get("/app-api/overview/report")
                .with(signedIn(user("lead"))).param("project", "ALPHA")).andReturn());
        assertThat(counted.result().getResponse().getStatus()).isEqualTo(200);
        assertThat(counted.count()).as("statements of /app-api/overview/report%n%s", counted.describe())
                .isLessThanOrEqualTo(COMPANY_REPORT_LIMIT);
    }
}
