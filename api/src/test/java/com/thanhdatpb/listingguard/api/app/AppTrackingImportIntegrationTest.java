package com.thanhdatpb.listingguard.api.app;

import static com.thanhdatpb.listingguard.api.console.ConsoleTestSupport.signedIn;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.thanhdatpb.listingguard.api.console.ConsoleUser;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccounts;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ExportFormat;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.Marketplace;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;
import org.springframework.web.context.request.RequestContextHolder;

/** {@code /app-api/tracking-import} with synthetic sheets: every name, SKU and link here is made up. */
class AppTrackingImportIntegrationTest extends AppApiTestBase {

    private static final String PATH = "/app-api/tracking-import";

    @Autowired
    WorkspaceAccounts accounts;

    private record Team(UUID client, UUID first, UUID second, ConsoleUser lead, ConsoleUser seller) {
    }

    private Team team() {
        UUID client = UUID.randomUUID();
        UUID project = UUID.randomUUID();
        jdbc.update("INSERT INTO client (id, name) VALUES (?, ?)", client, "tr" + client.toString().substring(0, 20));
        jdbc.update("INSERT INTO workspace_project (id, client_id, name, code, description, enabled, created_at, updated_at) "
                + "VALUES (?, ?, 'Tracking', 'TRACK', NULL, TRUE, now(), now())", project, client);
        ConsoleUser lead = person(client, project, "lead", "ADMIN", "LEAD");
        ConsoleUser seller = person(client, project, "seller", "MEMBER", "SELLER");
        UUID first = accounts.create(client, Marketplace.AMAZON, "Synthetic shop", "Nobrand", ExportFormat.TXT, project, null).id();
        UUID second = accounts.create(client, Marketplace.AMAZON, "Second shop", "Nobrand", ExportFormat.TXT, project, null).id();
        return new Team(client, first, second, lead, seller);
    }

    private ConsoleUser person(UUID client, UUID project, String name, String clientRole, String projectRole) {
        UUID id = UUID.randomUUID();
        ConsoleUser user = new ConsoleUser(name + "-" + id + "@example.test", client);
        jdbc.update("INSERT INTO account (id, email, client_id, role) VALUES (?, ?, ?, ?)", id, user.email(), client, clientRole);
        jdbc.update("INSERT INTO workspace_project_member (client_id, project_id, account_id, role, created_at, created_by) "
                + "VALUES (?, ?, ?, ?, now(), NULL)", client, project, id, projectRole);
        return user;
    }

    private MvcResult send(ConsoleUser who, AbstractMockHttpServletRequestBuilder<?> request) throws Exception {
        RequestContextHolder.resetRequestAttributes();
        return mvc.perform(request.with(signedIn(who)).with(csrf().asHeader())).andReturn();
    }

    private JsonNode ok(ConsoleUser who, AbstractMockHttpServletRequestBuilder<?> request) throws Exception {
        MvcResult result = send(who, request);
        assertThat(result.getResponse().getStatus()).as(result.getResponse().getContentAsString(StandardCharsets.UTF_8)).isEqualTo(200);
        return body(result).path("data");
    }

    private JsonNode step(ConsoleUser who, String step, ObjectNode choice) throws Exception {
        return ok(who, post(PATH + step).contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(choice)));
    }

    /** Uploads the sheet, takes the suggested columns and gives the listed values of the status columns their meaning. */
    private ObjectNode prepare(Team team, String name, byte[] bytes, Map<String, String> statuses, Map<String, String> lives) throws Exception {
        String stage = ok(team.lead(), multipart(PATH + "/files").file(new MockMultipartFile("file", name, "application/octet-stream", bytes)))
                .path("stage").asText();
        ObjectNode choice = json.createObjectNode().put("stage", stage).put("updateContent", false);
        JsonNode sheet = step(team.lead(), "/sheet", choice);
        choice.put("sheet", sheet.path("sheet").asText()).put("headerRow", sheet.path("headerRow").asInt());
        ObjectNode columns = choice.putObject("columns");
        sheet.path("columns").forEach(column -> columns.put(column.path("index").asText(), column.path("target").asText()));
        choice.set("statuses", json.valueToTree(statuses));
        choice.set("lives", json.valueToTree(lives));
        return choice;
    }

    private Map<String, Object> row(Team team, UUID account, String sku) {
        return jdbc.queryForMap("SELECT title, status, live_status, marketplace_item_id, design_ref, tracking_note, posted_on::text AS posted_on, "
                + "owner_account_id, version FROM workspace_listing WHERE client_id = ? AND account_id = ? AND sku = ?", team.client(), account, sku);
    }

    private long listings(Team team) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM workspace_listing WHERE client_id = ?", Long.class, team.client());
    }

    private static byte[] vietnamese(String owner, String firstTitle, String firstNote) throws Exception {
        List<List<String>> rows = List.of(
                List.of("Bảng theo dõi tổng hợp"),
                List.of("Mã SKU", "Cửa hàng", "ASIN", "Người phụ trách", "Tiêu đề", "Loại sản phẩm", "Trạng thái", "Trạng thái trên sàn",
                        "Link design", "Ghi chú", "Ngày đăng", "Cột lạ"),
                List.of("TR-1", "Synthetic shop", "SYN0000001", owner, firstTitle, "MUG", "Đã  đăng", "Đang bán",
                        "https://example.test/design/1", firstNote, "15/01/2026", "x"),
                List.of("TR-2", "", "", "Nobody Known", "Synthetic mug two", "MUG", "đang làm??", "", "D-2", "", "soon"),
                List.of(),
                List.of("TR-3", "Second shop", "", "", "Synthetic mug three", "MUG"),
                List.of("TR-3", "Second shop", "", "", "Synthetic mug three again", "MUG"),
                List.of("TR-4", "second  SHOP", "", "", "Synthetic mug four", "MUG", "Sẵn sàng"),
                List.of("TR-1", "Second shop", "", "", "Synthetic mug one elsewhere", "MUG"),
                List.of("", "Synthetic shop", "", "", "No SKU here"),
                List.of("TR-5", "Ghost shop", "", "", "Unknown shop"));
        try (XSSFWorkbook book = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = book.createSheet("Theo doi");
            for (int r = 0; r < rows.size(); r++) {
                var line = sheet.createRow(r);
                for (int c = 0; c < rows.get(r).size(); c++) {
                    if (!rows.get(r).get(c).isEmpty()) {
                        line.createCell(c).setCellValue(rows.get(r).get(c));
                    }
                }
            }
            // the account of the first row covers the second one too
            sheet.addMergedRegion(new CellRangeAddress(2, 3, 1, 1));
            book.write(out);
            return out.toByteArray();
        }
    }

    private static final Map<String, String> STATUSES = Map.of("đã đăng", "LIVE", "sẵn sàng", "READY_TO_EXPORT", "đang làm??", "");
    private static final Map<String, String> LIVES = Map.of("đang bán", "LIVE");

    @Test
    void aVietnameseSheetGoesInOnceAndAgainWithoutDuplicates() throws Exception {
        Team team = team();
        ObjectNode choice = prepare(team, "tracking.xlsx", vietnamese(team.seller().email(), "Synthetic mug one", "first note"), STATUSES, LIVES);
        assertThat(choice.path("headerRow").asInt()).isEqualTo(2);
        assertThat(choice.path("columns").properties().stream().map(e -> e.getValue().asText()).toList()).containsExactly("SKU", "ACCOUNT",
                "ITEM_ID", "OWNER", "TITLE", "PRODUCT_TYPE", "STATUS", "LIVE_STATE", "DESIGN", "NOTE", "POSTED_ON", "");

        JsonNode values = step(team.lead(), "/values", choice);
        assertThat(values.path("columns").get(0).path("values")).extracting(v -> v.path("key").asText())
                .containsExactly("đã đăng", "đang làm??", "sẵn sàng");

        JsonNode plan = step(team.lead(), "/preview", choice);
        assertThat(plan.path("rows").asInt()).isEqualTo(8);
        assertThat(plan.path("created").asInt()).isEqualTo(4);
        assertThat(plan.path("skipped").asInt()).isEqualTo(4);
        assertThat(plan.path("unknownOwners")).extracting(JsonNode::asText).containsExactly("Nobody Known");
        assertThat(plan.path("ignored")).extracting(JsonNode::asText).containsExactly("Cột lạ");
        assertThat(listings(team)).isZero();

        step(team.lead(), "/commit", choice);
        assertThat(listings(team)).isEqualTo(4);
        Map<String, Object> one = row(team, team.first(), "TR-1");
        assertThat(one).containsEntry("status", "LIVE").containsEntry("live_status", "LIVE")
                .containsEntry("marketplace_item_id", "SYN0000001").containsEntry("design_ref", "https://example.test/design/1")
                .containsEntry("tracking_note", "first note").containsEntry("posted_on", "2026-01-15");
        assertThat(one.get("owner_account_id")).isNotNull();
        // the merged account, a word mapped to "skip" and a date that is none
        assertThat(row(team, team.first(), "TR-2")).containsEntry("status", "DRAFT").containsEntry("live_status", null)
                .containsEntry("posted_on", null).containsEntry("design_ref", "D-2");
        // a sheet never says a listing of a reviewed project is ready
        assertThat(row(team, team.second(), "TR-4")).containsEntry("status", "DRAFT").containsEntry("live_status", null);

        // the same sheet again: the kept maps suggest the same, nothing changes
        ObjectNode again = prepare(team, "tracking.xlsx", vietnamese(team.seller().email(), "Synthetic mug one", "first note"), STATUSES, LIVES);
        JsonNode same = step(team.lead(), "/commit", again).path("plan");
        assertThat(same.path("created").asInt()).isZero();
        assertThat(same.path("updated").asInt()).isZero();
        assertThat(same.path("unchanged").asInt()).isEqualTo(4);
        assertThat(listings(team)).isEqualTo(4);
        assertThat(row(team, team.first(), "TR-1").get("version")).isEqualTo(one.get("version"));

        // a new title and note: the note is updated, the title only when asked
        byte[] changed = vietnamese(team.seller().email(), "Synthetic mug renamed", "second note");
        ObjectNode later = prepare(team, "tracking.xlsx", changed, STATUSES, LIVES);
        assertThat(step(team.lead(), "/commit", later).path("plan").path("updated").asInt()).isEqualTo(1);
        assertThat(row(team, team.first(), "TR-1")).containsEntry("title", "Synthetic mug one").containsEntry("tracking_note", "second note")
                .containsEntry("status", "LIVE").containsEntry("live_status", "LIVE");
        ObjectNode content = prepare(team, "tracking.xlsx", changed, STATUSES, LIVES);
        content.put("updateContent", true);
        step(team.lead(), "/commit", content);
        assertThat(row(team, team.first(), "TR-1")).containsEntry("title", "Synthetic mug renamed");

        String id = jdbc.queryForObject("SELECT id::text FROM workspace_listing WHERE client_id = ? AND account_id = ? AND sku = 'TR-1'",
                String.class, team.client(), team.first());
        JsonNode card = ok(team.seller(), get(PATH + "/listings/" + id));
        assertThat(card.path("rows").get(0).path("design").asText()).isEqualTo("https://example.test/design/1");
        assertThat(card.path("rows").get(0).path("postedOn").asText()).isEqualTo("2026-01-15");
        assertThat(send(team().lead(), get(PATH + "/listings/" + id)).getResponse().getStatus()).isEqualTo(404);
    }

    @Test
    void aColumnOfTheSheetFillsThePrintedTextAndAnEmptyCellKeepsIt() throws Exception {
        Team team = team();
        String header = "SKU,Account,Title,Chữ in trên thiết kế\n";
        String query = "SELECT design_text FROM workspace_listing WHERE client_id = ? AND sku = 'TX-1'";
        byte[] first = (header + "TX-1,Synthetic shop,Synthetic mug,ZORVEX CLUB\n").getBytes(StandardCharsets.UTF_8);
        ObjectNode choice = prepare(team, "tracking.csv", first, Map.of(), Map.of());
        assertThat(choice.path("columns").properties().stream().map(e -> e.getValue().asText()).toList())
                .containsExactly("SKU", "ACCOUNT", "TITLE", "DESIGN_TEXT");
        step(team.lead(), "/commit", choice);
        assertThat(jdbc.queryForObject(query, String.class, team.client())).isEqualTo("ZORVEX CLUB");

        // another text is content: it is written only when asked
        byte[] changed = (header + "TX-1,Synthetic shop,Synthetic mug,ZORVEX TEAM\n").getBytes(StandardCharsets.UTF_8);
        step(team.lead(), "/commit", prepare(team, "tracking.csv", changed, Map.of(), Map.of()));
        assertThat(jdbc.queryForObject(query, String.class, team.client())).isEqualTo("ZORVEX CLUB");
        ObjectNode content = prepare(team, "tracking.csv", changed, Map.of(), Map.of());
        content.put("updateContent", true);
        step(team.lead(), "/commit", content);
        assertThat(jdbc.queryForObject(query, String.class, team.client())).isEqualTo("ZORVEX TEAM");

        byte[] empty = (header + "TX-1,Synthetic shop,Synthetic mug,\n").getBytes(StandardCharsets.UTF_8);
        ObjectNode again = prepare(team, "tracking.csv", empty, Map.of(), Map.of());
        again.put("updateContent", true);
        step(team.lead(), "/commit", again);
        assertThat(jdbc.queryForObject(query, String.class, team.client())).isEqualTo("ZORVEX TEAM");
    }

    @Test
    void anEnglishCsvWithoutAnAccountColumnUsesTheChosenAccount() throws Exception {
        Team team = team();
        String text = "SKU,Title,Status,Notes,Posted date\nEN-1,\"Synthetic, mug\",Published,,2026-02-03\nEN-2,Synthetic mug,Whatever,a note,\n";
        ObjectNode choice = prepare(team, "tracking.csv", text.getBytes(StandardCharsets.UTF_8), Map.of("published", "LIVE"), Map.of());
        MvcResult refused = send(team.lead(), post(PATH + "/preview").contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(choice)));
        assertThat(refused.getResponse().getStatus()).isEqualTo(422);
        assertThat(body(refused).path("code").asText()).isEqualTo("tracking.account.required");

        choice.put("account", team.second().toString());
        assertThat(step(team.lead(), "/commit", choice).path("plan").path("created").asInt()).isEqualTo(2);
        assertThat(row(team, team.second(), "EN-1")).containsEntry("title", "Synthetic, mug").containsEntry("status", "LIVE")
                .containsEntry("live_status", null).containsEntry("posted_on", "2026-02-03");
        assertThat(row(team, team.second(), "EN-2")).containsEntry("status", "DRAFT").containsEntry("tracking_note", "a note");
    }
}
