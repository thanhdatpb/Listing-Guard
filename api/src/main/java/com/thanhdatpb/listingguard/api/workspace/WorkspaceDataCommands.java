package com.thanhdatpb.listingguard.api.workspace;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.thanhdatpb.listingguard.api.client.Client;
import com.thanhdatpb.listingguard.api.client.ClientRepository;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The operator's commands over a client's workspace data (ADR-059): {@code workspace export --client=<id|name> [--out=<dir>]} and
 * {@code workspace purge --client=<id|name> [--confirm=<code>]}. They run in the one-shot {@code admin} job and need no HTTP endpoint. They
 * are not tied to {@code listing-guard.workspace.enabled}: data that was stored while the workspace was on must stay exportable and
 * removable after it is switched off. Every statement filters by {@code client_id}; the log names the client and counts, never a cell.
 *
 * <p>Export writes, in a new folder: one TSV per template version (the verbatim rows above the data, the field-name row with one extra
 * column {@code _json}, then a row per listing with the full JSON of the listing), the Amazon Custom rows the same way, the original
 * Excel file of every template that has one, and {@code manifest.json}. Values are written as stored: nothing is trimmed or escaped for a
 * spreadsheet, so open the files as data, not by double-click.
 *
 * <p>Purge is two steps. Without {@code --confirm} it only counts and prints a code that depends on those counts; with that code it
 * deletes, in one transaction, every {@code workspace_*} and {@code ads_*} row of the client (listings, history, Amazon Custom rows, templates with their
 * files, staged uploads, seller accounts). Nothing outside those tables is touched. If anything changed meanwhile the code no longer fits
 * and the command refuses, so the operator sees the new counts first.
 */
@Component
@Profile("admin")
public class WorkspaceDataCommands {

    private static final Logger log = LoggerFactory.getLogger(WorkspaceDataCommands.class);

    public static final String USAGE = """
              workspace export --client=<id|name> [--out=<dir>] [--include-deleted]   (ADR-059: TSV per template version with the full JSON, template files, manifest)
              workspace purge --client=<id|name> [--confirm=<code>]   (ADR-059: deletes every workspace row of the client; run once to see the counts and the code)
              workspace template requirements --file=<template> [--sheet=<name>] [--field-row=<n>]   (ADR-071: report what the workspace understands of a template file — the definition sheet, the levels, the lists of valid values — and how much; touches no database)
              workspace template requirements --client=<id|name> [--template=<id>] [--refresh]   (ADR-071: the stored requirements of the client's Amazon templates; --refresh reads the file again and keeps the marks made by hand; needs listing-guard.workspace.template-requirements.enabled)
              workspace roundtrip --file=<template> [--sheet=<name>] [--field-row=<n>] [--clone-to=<template 2>] [--simulate-changed=<sku,sku>] [--simulate-stopped=<sku,sku>] [--simulate-no-parent] [--simulate-update=<text>] [--simulate-delete=<text>] [--simulate-only-changed-cells --simulate-previous=<file>]   (ADR-063: export the file again into a temporary folder and report every difference; ADR-070: also make the file of an export of only the new or changed rows; ADR-101: with only the changed cells of a partial update; touches no database)
              workspace duplicates status|rebuild [--client=<id|name>]   (ADR-082 §3: how many listings have a vector and how many wait for one; rebuild puts every listing of the client, or of all clients, back on the list so the job makes its vector again; needs no sidecar)
            """;

    /** The requirements of the templates (ADR-071); absent while the flag is off. */
    private org.springframework.beans.factory.ObjectProvider<com.thanhdatpb.listingguard.api.workspace.requirements.TemplateRequirementService> requirements;
    private com.thanhdatpb.listingguard.api.workspace.requirements.TemplateRequirementProperties requirementProperties =
            com.thanhdatpb.listingguard.api.workspace.requirements.TemplateRequirementProperties.defaults();

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setRequirements(org.springframework.beans.factory.ObjectProvider<com.thanhdatpb.listingguard.api.workspace.requirements.TemplateRequirementService> service,
                         org.springframework.beans.factory.ObjectProvider<com.thanhdatpb.listingguard.api.workspace.requirements.TemplateRequirementProperties> properties) {
        this.requirements = service;
        com.thanhdatpb.listingguard.api.workspace.requirements.TemplateRequirementProperties bound = properties.getIfAvailable();
        if (bound != null) {
            this.requirementProperties = bound;
        }
    }

    /** The workspace tables in delete order (children first). */
    public static final List<String> TABLES = List.of(
            // ADR-097: ads belong to seller accounts; remove them before workspace_account.
            "ads_upload_result_row", "ads_upload_result", "ads_export_log", "ads_keyword", "ads_target", "ads_product_ad", "ads_ad_group", "ads_campaign",
            "ads_batch", "ads_entity_index", "ads_policy", "ads_template", "ads_bid_suggestion",
            // ADR-077 (V72): what was sent and the false positives before the alerts, the alerts before their groups, all before the listings and the projects
            "workspace_alert_delivery", "workspace_alert_dismissal", "workspace_alert", "workspace_alert_group",
            // ADR-074 (V71): the counts of the dashboards, before the listings, the accounts and the projects they point to
            "workspace_dashboard_count", "workspace_dashboard_state", "workspace_dashboard_group", "workspace_dashboard_breakdown", "workspace_dashboard_risk",
            // ADR-072 (V69): what people were told, the comments (which point at a round) and the rounds, before the listings, the accounts and the projects
            "workspace_notification", "workspace_review_comment", "workspace_review", "workspace_review_template", "workspace_review_pref", "workspace_alert_log", "workspace_alert_pref", "workspace_listing_finding",
            "workspace_catalog_audit_history", "workspace_listing_audit", "workspace_audit_run", "workspace_status_override", "workspace_finding_verdict",
            // ADR-073 (V70): the rows of the bulk fixes before the runs, both before the listings and the projects (the history and the saves are set null)
            "workspace_bulk_run_row", "workspace_bulk_run", "workspace_queue_pref",
            // ADR-119 (V113): what was taken down points at a listing or a design check, and its rows at each other (one statement deletes them all)
            "workspace_takedown_picture", "workspace_takedown", "workspace_picture_hash",
            // ADR-124 (V115): the steps of the designs point at a design check and at the listing it was used in
            "workspace_design_step",
            // ADR-081 (V79): the pictures point at the listings
            "workspace_listing_asset",
            // ADR-107 (V104): the design declarations and reviews point at the listings
            "workspace_design_review", "workspace_design_declaration",
            // ADR-111 (V108): the designs checked before a listing exists point at a project; their pictures are in the same folder
            "workspace_design_check",
            // ADR-112 (V109): what was seen in pictures and what people answered; they name pictures, with no foreign key
            "workspace_picture_answer", "workspace_picture_vector", "workspace_picture_look",
            // ADR-113 (V110): who asked for the USPTO status of a mark; a serial number and a person, with no foreign key to a listing
            "workspace_tsdr_request",
            "workspace_feed_report_row", "workspace_feed_report",
            // ADR-101 (V97): the hints of the leaders, before the projects they may point to
            "workspace_error_hint",
            // ADR-069 (V66): the history rows say which family save they are part of (the save is set null on delete), and the save points at its root listing
            "workspace_family_save", "workspace_family_pref", "workspace_listing_history", "workspace_customization", "workspace_listing",
            "workspace_export_log",
            // ADR-071 (V68): the requirements of a template point at the template, the events and the rows before the set
            "workspace_template_requirement_event", "workspace_template_requirement", "workspace_template_requirement_set",
            "workspace_template", "workspace_import_stage", "workspace_account",
            // ADR-070 (V67): the counters of the numbers of the sets point at a brand and a project
            "workspace_sku_counter",
            // ADR-066 (V63): the brands and projects come after the accounts that point to them
            "workspace_brand", "workspace_listing_transfer", "workspace_project_pref", "workspace_project_watchlist_entry", "workspace_project_watchlist",
            // ADR-067 (V64): the history, the allowlist, the levels and the profile come before the project they point to
            "workspace_rule_event", "workspace_rule_allow", "workspace_rule_level", "workspace_rule_profile",
            "workspace_project_setting", "workspace_project_member",
            // V98: the maps of the tracking import, by project id (no foreign key to the project)
            "workspace_tracking_map", "workspace_project");

    private final JdbcTemplate jdbc;
    private final ClientRepository clients;
    private final ObjectMapper mapper;
    private final TransactionTemplate transaction;
    private final PrintStream out;

    @org.springframework.beans.factory.annotation.Autowired
    public WorkspaceDataCommands(JdbcTemplate jdbc, ClientRepository clients, ObjectMapper mapper, TransactionTemplate transaction) {
        this(jdbc, clients, mapper, transaction, System.out);
    }

    WorkspaceDataCommands(JdbcTemplate jdbc, ClientRepository clients, ObjectMapper mapper, TransactionTemplate transaction, PrintStream out) {
        this.jdbc = jdbc;
        this.clients = clients;
        this.mapper = mapper;
        this.transaction = transaction;
        this.out = out;
    }

    public void execute(ApplicationArguments arguments) {
        List<String> args = arguments.getNonOptionArgs();
        if (args.size() < 2) {
            throw new IllegalArgumentException("Usage:\n" + USAGE);
        }
        if ("roundtrip".equals(args.get(1))) {
            // reads a file and writes into a temporary folder; no client, no database
            try {
                WorkspaceRoundtrip.Simulate simulate = arguments.containsOption("simulate-changed") || arguments.containsOption("simulate-stopped")
                        ? new WorkspaceRoundtrip.Simulate(WorkspaceRoundtrip.Simulate.skus(option(arguments, "simulate-changed")),
                        WorkspaceRoundtrip.Simulate.skus(option(arguments, "simulate-stopped")), !arguments.containsOption("simulate-no-parent"),
                        option(arguments, "simulate-update"), option(arguments, "simulate-delete"), arguments.containsOption("simulate-only-changed-cells"),
                        option(arguments, "simulate-previous")) : null;
                WorkspaceRoundtrip.run(option(arguments, "file"), option(arguments, "sheet"), option(arguments, "field-row"),
                        option(arguments, "clone-to"), simulate, out);
            } catch (java.io.IOException e) {
                throw new IllegalStateException("The round trip cannot be written: " + e.getMessage(), e);
            }
            return;
        }
        if ("template".equals(args.get(1))) {
            templateCommand(args, arguments);
            return;
        }
        if ("duplicates".equals(args.get(1))) {
            duplicatesCommand(args, arguments);
            return;
        }
        Client client = client(option(arguments, "client"));
        switch (args.get(1)) {
            case "export" -> export(client, option(arguments, "out"), arguments.containsOption("include-deleted"));
            case "purge" -> purge(client, option(arguments, "confirm"));
            default -> throw new IllegalArgumentException("Unknown workspace command '" + args.get(1) + "'.\n" + USAGE);
        }
    }

    /**
     * {@code workspace duplicates status|rebuild} (ADR-082 §3.2). Counts only; no text and no vector is printed. {@code rebuild} changes two hash columns of the
     * listings and nothing else; the job of the running application (which needs the AI sidecar) makes the vectors, and the old ones keep answering until it does.
     * Without {@code --client} it acts on every client.
     */
    private void duplicatesCommand(List<String> args, ApplicationArguments arguments) {
        if (args.size() < 3 || !("status".equals(args.get(2)) || "rebuild".equals(args.get(2)))) {
            throw new IllegalArgumentException("Usage:\n" + USAGE);
        }
        UUID clientId = option(arguments, "client") == null ? null : client(option(arguments, "client")).getId();
        if ("rebuild".equals(args.get(2))) {
            int marked = com.thanhdatpb.listingguard.api.workspace.duplicates.DuplicateIndex.rebuild(jdbc, clientId);
            log.info("workspace duplicates rebuild: {} listings to be embedded again ({})", marked, clientId == null ? "all clients" : "client " + clientId);
            out.println(marked + " listings are to be embedded again. The vectors are made by the job of the running application (it needs the AI sidecar).");
        }
        long[] status = com.thanhdatpb.listingguard.api.workspace.duplicates.DuplicateIndex.status(jdbc, clientId);
        out.println(status[0] + " listings have a vector; " + status[1] + " wait for one.");
    }

    /** {@code workspace template requirements} (ADR-071 §3): the report of a file on this computer, or the stored requirements of a client's templates. */
    private void templateCommand(List<String> args, ApplicationArguments arguments) {
        if (args.size() < 3 || !"requirements".equals(args.get(2))) {
            throw new IllegalArgumentException("Usage:\n" + USAGE);
        }
        if (arguments.containsOption("file")) {
            try {
                com.thanhdatpb.listingguard.api.workspace.requirements.TemplateRequirementsReport.ofFile(option(arguments, "file"), option(arguments, "sheet"),
                        option(arguments, "field-row"), requirementProperties, out);
            } catch (java.io.IOException e) {
                throw new IllegalStateException("The file cannot be read: " + e.getMessage(), e);
            }
            return;
        }
        var service = requirements == null ? null : requirements.getIfAvailable();
        if (service == null) {
            throw new IllegalArgumentException("The stored requirements need listing-guard.workspace.template-requirements.enabled=true. To check a template file without the database, use --file=<template>.");
        }
        Client client = client(option(arguments, "client"));
        String wanted = option(arguments, "template");
        boolean refresh = arguments.containsOption("refresh");
        int shown = 0;
        for (var template : service.amazonTemplates(client.getId())) {
            if (wanted != null && !template.id().toString().equalsIgnoreCase(wanted.strip())) {
                continue;
            }
            shown++;
            if (refresh) {
                service.refresh(client.getId(), template.id(), null);
            }
            com.thanhdatpb.listingguard.api.workspace.requirements.TemplateRequirementsReport.ofSnapshot(template,
                    service.fresh(client.getId(), template.id()).orElse(null), out);
        }
        if (shown == 0) {
            out.println(wanted == null ? "The client has no Amazon template." : "No Amazon template of this client has this id.");
        }
    }

    private static String option(ApplicationArguments arguments, String name) {
        List<String> values = arguments.getOptionValues(name);
        return values == null || values.isEmpty() ? null : values.get(0);
    }

    private Client client(String id) {
        if (id == null || id.isBlank()) {
            throw new IllegalArgumentException("--client=<id|name> is required.");
        }
        try {
            return clients.findById(UUID.fromString(id.strip()))
                    .orElseThrow(() -> new IllegalArgumentException("No client has this id."));
        } catch (IllegalArgumentException notAnId) {
            if (id.strip().matches("[0-9a-fA-F-]{36}")) {
                throw notAnId;
            }
            return clients.findByName(id.strip()).orElseThrow(() -> new IllegalArgumentException("No client is named '" + id.strip() + "'."));
        }
    }

    // ------------------------------------------------------------------ purge

    Map<String, Long> counts(UUID clientId) {
        Map<String, Long> counts = new LinkedHashMap<>();
        for (String table : TABLES) {
            counts.put(table, jdbc.queryForObject("SELECT COUNT(*) FROM " + table + " WHERE client_id = ?", Long.class, clientId));
        }
        return counts;
    }

    /** The code the operator must pass back: it depends on the client and on every count, so it stops fitting when the data changes. */
    static String confirmationCode(UUID clientId, Map<String, Long> counts) {
        return WorkspaceJson.sha256("workspace-purge:" + clientId + ":" + counts).substring(0, 8);
    }

    public void purge(Client client, String confirm) {
        Map<String, Long> counts = counts(client.getId());
        String code = confirmationCode(client.getId(), counts);
        long total = counts.values().stream().mapToLong(Long::longValue).sum();
        if (confirm == null) {
            out.println("Workspace data of client " + client.getId() + " (" + client.getName() + "):");
            counts.forEach((table, count) -> out.println("  " + table + ": " + count));
            out.println(total == 0 ? "Nothing to delete." : "Nothing was deleted. To delete all of it permanently, run again with --confirm=" + code);
            out.println("Export first if you may need it: workspace export --client=" + client.getId());
            return;
        }
        if (!confirm.equals(code)) {
            throw new IllegalArgumentException("The confirmation code does not fit the current data (it changes with every count). "
                    + "Run the command without --confirm to see the counts and the new code.");
        }
        // asked before anything is deleted: rows are the only record of which objects exist
        var store = assetStoreFor(counts.get("workspace_listing_asset") + counts.get("workspace_design_check"));
        transaction.executeWithoutResult(status -> {
            for (String table : TABLES) {
                jdbc.update("DELETE FROM " + table + " WHERE client_id = ?", client.getId());
            }
        });
        if (store != null) {
            store.deleteClient(client.getId());
        }
        log.info("Workspace data of client {} purged: {}", client.getId(), counts);
        out.println("Deleted " + total + " rows of client " + client.getId() + ".");
    }

    // ------------------------------------------------------------------ the pictures (ADR-081)

    /** The folder the pictures are in; null where none is named, and then a client with pictures can be neither purged nor exported. */
    private com.thanhdatpb.listingguard.api.workspace.assets.AssetStore assets;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setAssetStore(com.thanhdatpb.listingguard.api.workspace.assets.AssetStore assets) {
        this.assets = assets;
    }

    private com.thanhdatpb.listingguard.api.workspace.assets.AssetStore assetStoreFor(long rows) {
        if (rows > 0 && assets == null) {
            throw new IllegalStateException("The client has " + rows + " pictures of listings, and this job cannot reach their folder. Set "
                    + "LISTING_GUARD_WORKSPACE_ASSETS_DIRECTORY (listing-guard.workspace.assets.directory) and run it again.");
        }
        return assets;
    }

    private boolean writeAssets(UUID clientId, Map<UUID, String> emails, Path directory, boolean includeDeleted) throws IOException {
        record Row(UUID id, UUID listing, String sku, String account, String kind, String mime, String sha, long bytes, String ocrStatus, String ocrText,
                   UUID by, String createdAt, boolean deleted, Boolean containsAiPerson) {
        }
        List<Row> rows = jdbc.query("SELECT s.id, s.listing_id, l.sku, a.name AS account, s.kind, s.mime, s.sha256, s.bytes, s.ocr_status, s.ocr_text, "
                        + "s.created_by, s.created_at::text AS created_at, s.deleted_at IS NOT NULL AS deleted, s.contains_ai_person FROM workspace_listing_asset s "
                        + "JOIN workspace_listing l ON l.id = s.listing_id AND l.client_id = s.client_id "
                        + "JOIN workspace_account a ON a.id = l.account_id AND a.client_id = l.client_id WHERE s.client_id = ? "
                        + (includeDeleted ? "" : "AND s.deleted_at IS NULL ") + "ORDER BY a.name, l.sku, s.position",
                (rs, n) -> new Row(rs.getObject("id", UUID.class), rs.getObject("listing_id", UUID.class), rs.getString("sku"), rs.getString("account"),
                        rs.getString("kind"), rs.getString("mime"), rs.getString("sha256"), rs.getLong("bytes"), rs.getString("ocr_status"),
                        rs.getString("ocr_text"), rs.getObject("created_by", UUID.class), rs.getString("created_at"), rs.getBoolean("deleted"),
                        rs.getObject("contains_ai_person", Boolean.class)), clientId);
        if (rows.isEmpty()) {
            return false;
        }
        var store = assetStoreFor(rows.stream().filter(row -> !row.deleted()).count());
        Files.createDirectories(directory.resolve("assets"));
        ObjectNode root = mapper.createObjectNode();
        var list = root.putArray("assets");
        for (Row row : rows) {
            ObjectNode entry = list.addObject().put("id", row.id().toString()).put("listing_id", row.listing().toString()).put("account", row.account())
                    .put("sku", row.sku()).put("kind", row.kind()).put("mime", row.mime()).put("sha256", row.sha()).put("bytes", row.bytes())
                    .put("ocr_status", row.ocrStatus()).put("ocr_text", row.ocrText()).put("created_by", row.by() == null ? null : emails.get(row.by()))
                    .put("created_at", row.createdAt()).put("deleted", row.deleted()).put("contains_ai_person", row.containsAiPerson());
            if (!row.deleted()) {
                String name = "assets/" + row.id() + ("image/png".equals(row.mime()) ? ".png" : ".jpg");
                var bytes = store.read(new com.thanhdatpb.listingguard.api.workspace.assets.AssetStore.Key(clientId, row.listing(), row.id()));
                if (bytes.isPresent()) {
                    Files.write(directory.resolve(name), bytes.get());
                    entry.put("file", name);
                } else {
                    // said, not hidden: the row is there and its object is not
                    entry.put("file", (String) null);
                    out.println("The file of picture " + row.id() + " is missing from the asset folder.");
                }
            }
        }
        Files.writeString(directory.resolve("assets.json"), mapper.writerWithDefaultPrettyPrinter().writeValueAsString(root), StandardCharsets.UTF_8);
        return true;
    }

    // ------------------------------------------------------------------ export

    public Path export(Client client, String outDir, boolean includeDeleted) {
        Path directory;
        try {
            String stamp = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss").withZone(ZoneOffset.UTC).format(Instant.now());
            directory = Path.of(outDir == null || outDir.isBlank() ? "workspace-export-" + client.getName() + "-" + stamp : outDir);
            if (Files.exists(directory) && Files.list(directory).findAny().isPresent()) {
                throw new IllegalArgumentException("The output folder exists and is not empty: " + directory);
            }
            Files.createDirectories(directory.resolve("templates"));
            return write(client, directory, includeDeleted);
        } catch (IOException e) {
            throw new IllegalStateException("The export cannot be written: " + e.getMessage(), e);
        }
    }

    private Path write(Client client, Path directory, boolean includeDeleted) throws IOException {
        UUID clientId = client.getId();
        Map<UUID, String> emails = new LinkedHashMap<>();
        jdbc.query("SELECT id, email FROM account WHERE client_id = ?", rs -> {
            emails.put(rs.getObject("id", UUID.class), rs.getString("email"));
        }, clientId);
        record Tpl(UUID id, String account, String kind, int version, String sourceFormat, String sha, List<List<String>> headerRows,
                   List<String> headers, List<String> keys, String itemIdColumn, int firstDataRow, boolean hasFile) {
        }
        List<Tpl> templates = jdbc.query("SELECT t.id, a.name AS account, t.kind, t.version, t.source_format, t.file_sha256, "
                + "t.header_rows::text AS header_rows, t.columns::text AS columns, t.mapping::text AS mapping, t.first_data_row, (t.file_bytes IS NOT NULL) AS has_file "
                + "FROM workspace_template t JOIN workspace_account a ON a.id = t.account_id AND a.client_id = t.client_id "
                + "WHERE t.client_id = ? ORDER BY a.name, t.kind, t.version", (rs, n) -> {
            var columns = parse(rs.getString("columns"));
            List<String> headers = new ArrayList<>();
            List<String> keys = new ArrayList<>();
            columns.forEach(c -> {
                headers.add(c.path("header").asText());
                keys.add(c.path("key").asText());
            });
            List<List<String>> headerRows = new ArrayList<>();
            parse(rs.getString("header_rows")).forEach(row -> {
                List<String> cells = new ArrayList<>();
                row.forEach(cell -> cells.add(cell.asText()));
                headerRows.add(cells);
            });
            var targets = parse(rs.getString("mapping")).path("targets");
            String itemIdColumn = keys.stream().filter(key -> "marketplace_item_id".equals(targets.path(key).asText())).findFirst().orElse(null);
            return new Tpl(rs.getObject("id", UUID.class), rs.getString("account"), rs.getString("kind"), rs.getInt("version"),
                    rs.getString("source_format"), rs.getString("file_sha256"), headerRows, headers, keys, itemIdColumn, rs.getInt("first_data_row"),
                    rs.getBoolean("has_file"));
        }, clientId);

        ObjectNode manifest = mapper.createObjectNode();
        manifest.put("client_id", clientId.toString());
        manifest.put("exported_at", Instant.now().toString());
        manifest.put("include_deleted", includeDeleted);
        var files = manifest.putArray("templates");
        long listingRows = 0;
        long customizationRows = 0;
        for (Tpl t : templates) {
            String base = safe(t.account()) + "__" + t.kind() + "__v" + t.version();
            ObjectNode entry = files.addObject();
            entry.put("account", t.account()).put("kind", t.kind()).put("version", t.version()).put("tsv", base + ".tsv");
            if (t.hasFile()) {
                String extension = "XLSM".equals(t.sourceFormat()) ? "xlsm" : "xlsx";
                byte[] bytes = jdbc.queryForObject("SELECT file_bytes FROM workspace_template WHERE id = ? AND client_id = ?", byte[].class,
                        t.id(), clientId);
                Files.write(directory.resolve("templates").resolve(base + "." + extension), bytes);
                entry.put("template_file", "templates/" + base + "." + extension).put("sha256", t.sha());
            }
            StringBuilder tsv = new StringBuilder();
            for (int r = 0; r < t.headerRows().size(); r++) {
                List<String> row = new ArrayList<>(t.headerRows().get(r));
                if (r == t.headerRows().size() - 1 && t.headerRows().size() >= 1 && isFieldRow(t.headerRows(), t.headers())) {
                    while (row.size() < t.headers().size()) {
                        row.add("");
                    }
                    row.add("_json");
                }
                appendRow(tsv, row);
            }
            if (t.headerRows().isEmpty() || !isFieldRow(t.headerRows(), t.headers())) {
                List<String> row = new ArrayList<>(t.headers());
                row.add("_json");
                appendRow(tsv, row);
            }
            if ("AMAZON_CUSTOM".equals(t.kind())) {
                customizationRows += rowsOfCustomization(clientId, t.id(), t.keys(), tsv);
            } else {
                listingRows += rowsOfListings(clientId, t.id(), t.keys(), t.itemIdColumn(), emails, includeDeleted, tsv);
            }
            Files.writeString(directory.resolve(base + ".tsv"), tsv, StandardCharsets.UTF_8);
        }
        manifest.put("listing_rows", listingRows);
        manifest.put("customization_rows", customizationRows);
        // ADR-097: ads hold plans and identity projections only; export the same tenant scope that purge counts.
        if (writeAds(clientId, directory)) {
            manifest.put("ads", "ads.json");
        }
        // the export log (ADR-063): counts only; a workspace that never exported has no file and no member
        long exportRows = writeExportLog(clientId, emails, directory);
        if (exportRows > 0) {
            manifest.put("export_log_rows", exportRows).put("export_log", "export-log.tsv");
        }
        if (writeFeedReports(clientId, directory)) {
            manifest.put("feed_reports", "feed-reports.jsonl");
            manifest.put("feed_report_rows", "feed-report-rows.jsonl");
        }
        // the projects (ADR-066): a client that never used them has no file and no member
        if (writeProjects(clientId, emails, directory)) {
            manifest.put("projects", "projects.json");
        }
        // the saves of the Amazon product families (ADR-069): who, when and how many; no listing text
        if (writeFamilySaves(clientId, emails, directory)) {
            manifest.put("family_saves", "family-saves.json");
        }
        // the numbers of the sets (ADR-070): which number the next set of each brand and month gets; numbers only
        if (writeErrorHints(clientId, emails, directory)) {
            manifest.put("error_hints", "error-hints.json");
        }
        // what the tracking import was told about the headers and words of a sheet (V98); no listing text
        if (writeTrackingMaps(clientId, directory)) {
            manifest.put("tracking_maps", "tracking-maps.json");
        }
        if (writeSkuCounters(clientId, directory)) {
            manifest.put("sku_counters", "sku-counters.json");
        }
        // the requirements of the templates (ADR-071): the levels, the marks made by hand with their reasons and the history; a workspace that never read one has no file
        if (writeTemplateRequirements(clientId, emails, directory)) {
            manifest.put("template_requirements", "template-requirements.json");
        }
        // the review (ADR-072): the rounds with their times, the comments and the saved sentences as people wrote them; a workspace that never sent anything has no file
        if (writeReview(clientId, emails, directory)) {
            manifest.put("review", "review.json");
        }
        // the bulk fixes (ADR-073): each run with the words typed into it and what each row came to; no cell of a listing
        if (writeBulkRuns(clientId, emails, directory)) {
            manifest.put("bulk_runs", "bulk-runs.json");
        }
        // the history only the dashboards keep (ADR-074): when each new risk and group of work came and went. Their counts are made again from the data
        if (writeDashboardHistory(clientId, emails, directory)) {
            manifest.put("dashboard_history", "dashboard-history.json");
        }
        // the trademark alerts by project (ADR-077): the alerts, their groups, what was sent and the false positives
        if (writeAlerts(clientId, emails, directory)) {
            manifest.put("alerts", "alerts.json");
        }
        // the pictures of the listings (ADR-081): one file each and their facts; a workspace that never kept one has no file
        if (writeAssets(clientId, emails, directory, includeDeleted)) {
            manifest.put("assets", "assets.json");
        }
        Files.writeString(directory.resolve("manifest.json"), mapper.writerWithDefaultPrettyPrinter().writeValueAsString(manifest),
                StandardCharsets.UTF_8);
        log.info("Workspace export of client {}: {} listing rows, {} customization rows, {} template versions", clientId, listingRows,
                customizationRows, templates.size());
        out.println("Exported " + listingRows + " listings and " + customizationRows + " customization rows in " + templates.size()
                + " template versions to " + directory);
        return directory;
    }

    /** The rule profile of a project (ADR-067): version, levels with their reasons, the allowlist and the history. The words of the people who wrote them, no listing text. */
    private void writeRuleProfile(UUID clientId, UUID projectId, Map<UUID, String> emails, ObjectNode project) {
        Integer version = jdbc.query("SELECT version FROM workspace_rule_profile WHERE client_id = ? AND project_id = ?", r -> r.next() ? r.getInt(1) : null,
                clientId, projectId);
        if (version == null) {
            return;
        }
        ObjectNode profile = project.putObject("ruleProfile");
        profile.put("version", version);
        ObjectNode levels = profile.putObject("levels");
        jdbc.query("SELECT rule_key, level, reason FROM workspace_rule_level WHERE client_id = ? AND project_id = ? ORDER BY rule_key", r -> {
            ObjectNode level = levels.putObject(r.getString(1));
            level.put("level", r.getString(2));
            if (r.getString(3) != null) {
                level.put("reason", r.getString(3));
            }
        }, clientId, projectId);
        var allowed = profile.putArray("allowlist");
        jdbc.query("SELECT mark_label, reason, created_at, created_by, removed_at, removed_by FROM workspace_rule_allow WHERE client_id = ? AND project_id = ? "
                + "ORDER BY created_at", r -> {
            UUID by = r.getObject("created_by", UUID.class);
            UUID removedBy = r.getObject("removed_by", UUID.class);
            ObjectNode entry = allowed.addObject().put("mark", r.getString(1)).put("reason", r.getString(2))
                    .put("at", String.valueOf(r.getObject("created_at", java.time.OffsetDateTime.class))).put("by", by == null ? "" : emails.getOrDefault(by, by.toString()));
            if (r.getObject("removed_at", java.time.OffsetDateTime.class) != null) {
                entry.put("removedAt", String.valueOf(r.getObject("removed_at", java.time.OffsetDateTime.class)))
                        .put("removedBy", removedBy == null ? "" : emails.getOrDefault(removedBy, removedBy.toString()));
            }
        }, clientId, projectId);
        var events = profile.putArray("events");
        jdbc.query("SELECT kind, rule_key, mark_label, from_level, to_level, reason, profile_version, created_at, created_by, false_positives FROM workspace_rule_event "
                + "WHERE client_id = ? AND project_id = ? ORDER BY id", r -> {
            UUID by = r.getObject("created_by", UUID.class);
            ObjectNode event = events.addObject().put("kind", r.getString("kind")).put("version", r.getInt("profile_version"))
                    .put("at", String.valueOf(r.getObject("created_at", java.time.OffsetDateTime.class))).put("by", by == null ? "" : emails.getOrDefault(by, by.toString()));
            // ADR-073: set only for a change made while the work queue was on
            if (r.getObject("false_positives") != null) {
                event.put("false_positives", r.getInt("false_positives"));
            }
            for (String column : new String[] {"rule_key", "mark_label", "from_level", "to_level", "reason"}) {
                if (r.getString(column) != null) {
                    event.put(column, r.getString(column));
                }
            }
        }, clientId, projectId);
    }

    /**
     * The projects of the client in {@code projects.json} (ADR-066): each project with its settings, brands, people (by e-mail, with the role), the
     * seller accounts placed in it, its own watchlist and the history of moves of listings. Values are written as stored; no listing text is in it.
     * @return whether the client has a project
     */
    private boolean writeProjects(UUID clientId, Map<UUID, String> emails, Path directory) throws IOException {
        ObjectNode root = mapper.createObjectNode();
        var projects = root.putArray("projects");
        jdbc.query("SELECT id, name, code, description, enabled FROM workspace_project WHERE client_id = ? ORDER BY lower(name)", rs -> {
            UUID id = rs.getObject("id", UUID.class);
            ObjectNode project = projects.addObject();
            project.put("id", id.toString()).put("name", rs.getString("name")).put("code", rs.getString("code")).put("enabled", rs.getBoolean("enabled"));
            if (rs.getString("description") != null) {
                project.put("description", rs.getString("description"));
            }
            ObjectNode settings = project.putObject("settings");
            jdbc.query("SELECT setting_key, setting_value FROM workspace_project_setting WHERE client_id = ? AND project_id = ? ORDER BY setting_key",
                    r -> {
                        settings.put(r.getString(1), r.getString(2));
                    }, clientId, id);
            var brands = project.putArray("brands");
            jdbc.query("SELECT name, code, enabled FROM workspace_brand WHERE client_id = ? AND project_id = ? ORDER BY lower(name)", r -> {
                brands.addObject().put("name", r.getString(1)).put("code", r.getString(2)).put("enabled", r.getBoolean(3));
            }, clientId, id);
            var members = project.putArray("members");
            jdbc.query("SELECT account_id, role, enabled FROM workspace_project_member WHERE client_id = ? AND project_id = ? ORDER BY role, account_id", r -> {
                UUID person = r.getObject(1, UUID.class);
                members.addObject().put("email", emails.getOrDefault(person, person.toString())).put("role", r.getString(2)).put("enabled", r.getBoolean(3));
            }, clientId, id);
            var accounts = project.putArray("accounts");
            jdbc.query("SELECT a.name, a.marketplace, b.name AS brand FROM workspace_account a LEFT JOIN workspace_brand b ON b.id = a.brand_id "
                    + "AND b.client_id = a.client_id WHERE a.client_id = ? AND a.project_id = ? ORDER BY lower(a.name)", r -> {
                ObjectNode account = accounts.addObject().put("name", r.getString(1)).put("marketplace", r.getString(2));
                if (r.getString(3) != null) {
                    account.put("brand", r.getString(3));
                }
            }, clientId, id);
            var watchlist = project.putArray("watchlist");
            jdbc.query("SELECT mark, aliases::text AS aliases, nice_classes::text AS classes, serial_number, enabled FROM workspace_project_watchlist_entry "
                    + "WHERE client_id = ? AND project_id = ? ORDER BY position", r -> {
                ObjectNode entry = watchlist.addObject().put("mark", r.getString("mark")).put("aliases", r.getString("aliases"))
                        .put("niceClasses", r.getString("classes")).put("enabled", r.getBoolean("enabled"));
                if (r.getString("serial_number") != null) {
                    entry.put("serialNumber", r.getString("serial_number"));
                }
            }, clientId, id);
            var transfers = project.putArray("transfers");
            jdbc.query("SELECT created_at, from_account, to_account, moved_by, listings FROM workspace_listing_transfer WHERE client_id = ? AND project_id = ? "
                    + "ORDER BY created_at", r -> {
                UUID from = r.getObject("from_account", UUID.class);
                UUID to = r.getObject("to_account", UUID.class);
                UUID by = r.getObject("moved_by", UUID.class);
                transfers.addObject().put("at", String.valueOf(r.getObject("created_at", java.time.OffsetDateTime.class)))
                        .put("from", from == null ? "" : emails.getOrDefault(from, from.toString())).put("to", to == null ? "" : emails.getOrDefault(to, to.toString()))
                        .put("by", by == null ? "" : emails.getOrDefault(by, by.toString())).put("listings", r.getInt("listings"));
            }, clientId, id);
            writeRuleProfile(clientId, id, emails, project);
        }, clientId);
        if (projects.isEmpty()) {
            return false;
        }
        Files.writeString(directory.resolve("projects.json"), mapper.writerWithDefaultPrettyPrinter().writeValueAsString(root), StandardCharsets.UTF_8);
        return true;
    }

    /**
     * The saves of the families of the client in {@code family-saves.json} (ADR-069): the account, the parent SKU, what kind of save, when, by whom (by e-mail) and how
     * many listings it wrote and left. Counts only: the text of the listings is in the TSV of their template and in their history. No file when there is no save.
     */
    private boolean writeAds(UUID clientId, Path directory) throws IOException {
        ObjectNode root = mapper.createObjectNode();
        for (String table : TABLES.stream().filter(name -> name.startsWith("ads_")).toList()) {
            List<String> rows = jdbc.query("SELECT to_jsonb(t)::text FROM " + table + " t WHERE client_id = ? ORDER BY to_jsonb(t)::text",
                    (rs, n) -> rs.getString(1), clientId);
            if (!rows.isEmpty()) {
                var array = root.putArray(table);
                for (String row : rows) { array.add(mapper.readTree(row)); }
            }
        }
        if (root.isEmpty()) { return false; }
        Files.writeString(directory.resolve("ads.json"), mapper.writerWithDefaultPrettyPrinter().writeValueAsString(root), StandardCharsets.UTF_8);
        return true;
    }

    private boolean writeFamilySaves(UUID clientId, Map<UUID, String> emails, Path directory) throws IOException {
        ObjectNode root = mapper.createObjectNode();
        var saves = root.putArray("family_saves");
        jdbc.query("SELECT s.id, a.name AS account, s.parent_sku, s.kind, s.detail, s.saved_by, s.saved_at, s.changed, s.unchanged FROM workspace_family_save s "
                + "JOIN workspace_account a ON a.id = s.account_id AND a.client_id = s.client_id WHERE s.client_id = ? ORDER BY s.saved_at, s.id", rs -> {
            UUID by = rs.getObject("saved_by", UUID.class);
            saves.addObject().put("id", rs.getString("id")).put("account", rs.getString("account")).put("parent_sku", rs.getString("parent_sku"))
                    .put("kind", rs.getString("kind")).put("detail", rs.getString("detail")).put("by", by == null ? "" : emails.getOrDefault(by, by.toString()))
                    .put("at", String.valueOf(rs.getObject("saved_at", java.time.OffsetDateTime.class))).put("changed", rs.getInt("changed"))
                    .put("unchanged", rs.getInt("unchanged"));
        }, clientId);
        if (saves.isEmpty()) {
            return false;
        }
        Files.writeString(directory.resolve("family-saves.json"), mapper.writerWithDefaultPrettyPrinter().writeValueAsString(root), StandardCharsets.UTF_8);
        return true;
    }

    /** The counters of the numbers of the sets in {@code sku-counters.json} (ADR-070): project, brand code, month and the next number. No file when there is none. */
    /**
     * The requirements of each template version (ADR-071): how much of it was read, the level and the word of the file of each column that has one, the marks of people with
     * their reasons, the size of each list of valid values (not the values), and the history. The words of the file and of the people; no text of any listing.
     */
    private boolean writeTemplateRequirements(UUID clientId, Map<UUID, String> emails, Path directory) throws IOException {
        ObjectNode root = mapper.createObjectNode();
        var sets = root.putArray("templates");
        jdbc.query("SELECT s.template_id, a.name AS account, t.version AS template_version, s.version, s.status, s.column_count, s.with_level, s.unmatched, s.unknown, "
                + "s.with_list, s.definition_sheet FROM workspace_template_requirement_set s JOIN workspace_template t ON t.id = s.template_id AND t.client_id = s.client_id "
                + "JOIN workspace_account a ON a.id = t.account_id AND a.client_id = t.client_id WHERE s.client_id = ? ORDER BY a.name, t.version", rs -> {
            ObjectNode set = sets.addObject().put("account", rs.getString("account")).put("templateVersion", rs.getInt("template_version"))
                    .put("requirementsVersion", rs.getInt("version")).put("status", rs.getString("status")).put("columns", rs.getInt("column_count"))
                    .put("withLevel", rs.getInt("with_level")).put("unmatched", rs.getInt("unmatched")).put("unknown", rs.getInt("unknown"))
                    .put("withList", rs.getInt("with_list"));
            if (rs.getString("definition_sheet") != null) {
                set.put("definitionSheet", rs.getString("definition_sheet"));
            }
            UUID templateId = rs.getObject("template_id", UUID.class);
            var columns = set.putArray("columns");
            jdbc.query("SELECT column_key, level, source, raw_text, applies_to_parent, reason, needs_confirm, updated_by, jsonb_array_length(valid_values) AS values_count "
                    + "FROM workspace_template_requirement WHERE client_id = ? AND template_id = ? ORDER BY column_index", r -> {
                ObjectNode column = columns.addObject().put("column", r.getString("column_key")).put("source", r.getString("source"))
                        .put("appliesToParent", r.getBoolean("applies_to_parent")).put("needsConfirm", r.getBoolean("needs_confirm"));
                for (String name : new String[] {"level", "raw_text", "reason"}) {
                    if (r.getString(name) != null) {
                        column.put(name, r.getString(name));
                    }
                }
                UUID by = r.getObject("updated_by", UUID.class);
                if (by != null && "MANUAL".equals(r.getString("source"))) {
                    column.put("by", emails.getOrDefault(by, by.toString()));
                }
                if (r.getObject("values_count") != null) {
                    column.put("validValues", r.getInt("values_count"));
                }
            }, clientId, templateId);
            var events = set.putArray("events");
            jdbc.query("SELECT kind, column_key, level_from, level_to, reason, requirement_version, by_account, at FROM workspace_template_requirement_event "
                    + "WHERE client_id = ? AND template_id = ? ORDER BY id", r -> {
                ObjectNode event = events.addObject().put("kind", r.getString("kind")).put("version", r.getInt("requirement_version"))
                        .put("at", String.valueOf(r.getObject("at", java.time.OffsetDateTime.class)));
                for (String name : new String[] {"column_key", "level_from", "level_to", "reason"}) {
                    if (r.getString(name) != null) {
                        event.put(name, r.getString(name));
                    }
                }
                UUID by = r.getObject("by_account", UUID.class);
                if (by != null) {
                    event.put("by", emails.getOrDefault(by, by.toString()));
                }
            }, clientId, templateId);
        }, clientId);
        if (sets.isEmpty()) {
            return false;
        }
        Files.writeString(directory.resolve("template-requirements.json"), mapper.writerWithDefaultPrettyPrinter().writeValueAsString(root), StandardCharsets.UTF_8);
        return true;
    }

    /** The review of the client in {@code review.json} (ADR-072): rounds (times and counts), comments, saved sentences and notices; people by e-mail. */
    private boolean writeReview(UUID clientId, Map<UUID, String> emails, Path directory) throws IOException {
        ObjectNode root = mapper.createObjectNode();
        int rows = reviewRows(clientId, emails, root, "rounds", "SELECT id, root_listing_id, outcome, from_status, submitted_by, submitted_at, decided_by, decided_at, "
                + "rows_new, rows_changed, rows_approved, comment_count, bulk FROM workspace_review WHERE client_id = ? ORDER BY submitted_at, id")
                + reviewRows(clientId, emails, root, "comments", "SELECT id, root_listing_id, listing_id, column_key, reply_to, author_id, body, listing_version, created_at, "
                        + "resolved_by, resolved_at FROM workspace_review_comment WHERE client_id = ? ORDER BY created_at, id")
                + reviewRows(clientId, emails, root, "sentences", "SELECT id, project_id, body, created_by, created_at FROM workspace_review_template WHERE client_id = ? "
                        + "ORDER BY created_at, id")
                + reviewRows(clientId, emails, root, "notices", "SELECT id, recipient_id, root_listing_id, kind, actor_id, row_count, comment_count, created_at, read_at, emailed_at "
                        + "FROM workspace_notification WHERE client_id = ? ORDER BY id");
        if (rows == 0) {
            return false;
        }
        Files.writeString(directory.resolve("review.json"), mapper.writerWithDefaultPrettyPrinter().writeValueAsString(root), StandardCharsets.UTF_8);
        return true;
    }

    /** The history of the dashboards in {@code dashboard-history.json} (ADR-074): the new risks and the groups of work with their times; ids, codes and marks. */
    private boolean writeDashboardHistory(UUID clientId, Map<UUID, String> emails, Path directory) throws IOException {
        ObjectNode root = mapper.createObjectNode();
        int rows = reviewRows(clientId, emails, root, "new_risks", "SELECT project_id, account_id, listing_id, mark, trigger_kind, trigger_version, opened_at, resolved_at, "
                + "resolution FROM workspace_dashboard_risk WHERE client_id = ? ORDER BY opened_at, id")
                + reviewRows(clientId, emails, root, "work_groups", "SELECT project_id, kind, cause, tier, opened_at, resolved_at FROM workspace_dashboard_group "
                        + "WHERE client_id = ? ORDER BY opened_at, id");
        if (rows == 0) {
            return false;
        }
        Files.writeString(directory.resolve("dashboard-history.json"), mapper.writerWithDefaultPrettyPrinter().writeValueAsString(root), StandardCharsets.UTF_8);
        return true;
    }

    /** The alerts of the client in {@code alerts.json} (ADR-077): ids, codes, times, marks, the matched words and the reasons typed; people by e-mail. */
    private boolean writeAlerts(UUID clientId, Map<UUID, String> emails, Path directory) throws IOException {
        ObjectNode root = mapper.createObjectNode();
        int rows = reviewRows(clientId, emails, root, "alerts", "SELECT id, project_id, listing_id, subject_kind, mark_label, phrase, field, level, urgency, "
                + "mark_status, mark_status_date, status, group_id, opened_at, resolved_at, resolved_by, resolution_note FROM workspace_alert WHERE client_id = ? "
                + "ORDER BY opened_at, id")
                + reviewRows(clientId, emails, root, "groups", "SELECT id, project_id, subject_kind, mark_label, opened_on, listing_count FROM workspace_alert_group "
                        + "WHERE client_id = ? ORDER BY opened_at, id")
                + reviewRows(clientId, emails, root, "deliveries", "SELECT alert_id, group_id, recipient_id, channel, kind, sent_at FROM workspace_alert_delivery "
                        + "WHERE client_id = ? ORDER BY id")
                + reviewRows(clientId, emails, root, "false_positives", "SELECT id, project_id, alert_id, mark_norm, phrase_norm, reason, requested_by, requested_at, "
                        + "confirmed_by, confirmed_at, rejected_by, rejected_at FROM workspace_alert_dismissal WHERE client_id = ? ORDER BY requested_at, id");
        if (rows == 0) {
            return false;
        }
        Files.writeString(directory.resolve("alerts.json"), mapper.writerWithDefaultPrettyPrinter().writeValueAsString(root), StandardCharsets.UTF_8);
        return true;
    }

    /** The bulk fixes of the client in {@code bulk-runs.json} (ADR-073): the runs and their rows, ids, codes and counts and the words typed into each operation. */
    private boolean writeBulkRuns(UUID clientId, Map<UUID, String> emails, Path directory) throws IOException {
        ObjectNode root = mapper.createObjectNode();
        int rows = reviewRows(clientId, emails, root, "runs", "SELECT id, project_id, operation, find_text, replace_text, whole_word, ignore_case, column_name, rule_id, "
                + "group_key, created_by, created_at, undo_until, status, sets_changed, rows_changed, rows_clean, rows_findings, rows_skipped, undone_by, undone_at, "
                + "rows_restored FROM workspace_bulk_run WHERE client_id = ? ORDER BY created_at, id")
                + reviewRows(clientId, emails, root, "rows", "SELECT run_id, listing_id, root_listing_id, outcome, skip_reason, before_version, result, errors, warnings, "
                        + "new_findings, undo_outcome FROM workspace_bulk_run_row WHERE client_id = ? ORDER BY run_id, listing_id");
        if (rows == 0) {
            return false;
        }
        Files.writeString(directory.resolve("bulk-runs.json"), mapper.writerWithDefaultPrettyPrinter().writeValueAsString(root), StandardCharsets.UTF_8);
        return true;
    }

    private int reviewRows(UUID clientId, Map<UUID, String> emails, ObjectNode root, String name, String sql) {
        var list = root.putArray(name);
        jdbc.query(sql, rs -> {
            ObjectNode row = list.addObject();
            var meta = rs.getMetaData();
            for (int i = 1; i <= meta.getColumnCount(); i++) {
                Object value = rs.getObject(i);
                if (value != null) {
                    String text = value instanceof UUID id ? emails.getOrDefault(id, id.toString()) : value.toString();
                    row.put(meta.getColumnLabel(i), text);
                }
            }
        }, clientId);
        return list.size();
    }

    private boolean writeSkuCounters(UUID clientId, Path directory) throws IOException {
        ObjectNode root = mapper.createObjectNode();
        var counters = root.putArray("sku_counters");
        jdbc.query("SELECT p.name AS project, b.code AS brand, c.period, c.next_value FROM workspace_sku_counter c JOIN workspace_project p ON p.id = c.project_id AND p.client_id = c.client_id "
                + "JOIN workspace_brand b ON b.id = c.brand_id AND b.project_id = c.project_id WHERE c.client_id = ? ORDER BY p.name, b.code, c.period", rs -> {
            counters.addObject().put("project", rs.getString("project")).put("brand", rs.getString("brand")).put("period", rs.getString("period")).put("next", rs.getInt("next_value"));
        }, clientId);
        if (counters.isEmpty()) {
            return false;
        }
        Files.writeString(directory.resolve("sku-counters.json"), mapper.writerWithDefaultPrettyPrinter().writeValueAsString(root), StandardCharsets.UTF_8);
        return true;
    }

    private boolean writeTrackingMaps(UUID clientId, Path directory) throws IOException {
        ObjectNode root = mapper.createObjectNode();
        var maps = root.putArray("tracking_maps");
        jdbc.query("SELECT project_key::text, columns::text, status_values::text, live_values::text FROM workspace_tracking_map "
                + "WHERE client_id = ? ORDER BY project_key", (org.springframework.jdbc.core.RowCallbackHandler) rs -> {
                    ObjectNode map = maps.addObject().put("project_id", rs.getString(1));
                    map.set("columns", parse(rs.getString(2)));
                    map.set("status_values", parse(rs.getString(3)));
                    map.set("live_values", parse(rs.getString(4)));
                }, clientId);
        if (maps.isEmpty()) {
            return false;
        }
        Files.writeString(directory.resolve("tracking-maps.json"), mapper.writerWithDefaultPrettyPrinter().writeValueAsString(root),
                StandardCharsets.UTF_8);
        return true;
    }

    /** The hints the leaders wrote for error codes (ADR-101). */
    private boolean writeErrorHints(UUID clientId, Map<UUID, String> emails, Path directory) throws IOException {
        ObjectNode root = mapper.createObjectNode();
        var hints = root.putArray("error_hints");
        jdbc.query("SELECT p.name AS project, h.scope, h.error_code, h.message_contains, h.hint, h.author, h.updated_at::text AS updated_at "
                + "FROM workspace_error_hint h LEFT JOIN workspace_project p ON p.id = h.project_id AND p.client_id = h.client_id WHERE h.client_id = ? ORDER BY h.id",
                (org.springframework.jdbc.core.RowCallbackHandler) rs -> {
                    UUID by = rs.getObject("author", UUID.class);
                    hints.addObject().put("project", rs.getString("project")).put("scope", rs.getString("scope")).put("code", rs.getString("error_code"))
                            .put("messageContains", rs.getString("message_contains")).put("hint", rs.getString("hint"))
                            .put("author", by == null ? null : emails.getOrDefault(by, by.toString())).put("updatedAt", rs.getString("updated_at"));
                }, clientId);
        if (hints.isEmpty()) {
            return false;
        }
        Files.writeString(directory.resolve("error-hints.json"), mapper.writerWithDefaultPrettyPrinter().writeValueAsString(root), StandardCharsets.UTF_8);
        return true;
    }

    /** Full tenant export of imported report facts; the original uploaded bytes were never retained. */
    private boolean writeFeedReports(UUID clientId, Path directory) throws IOException {
        Long count = jdbc.queryForObject("SELECT count(*) FROM workspace_feed_report WHERE client_id = ?", Long.class, clientId);
        if (count == null || count == 0) return false;
        try (var reports = Files.newBufferedWriter(directory.resolve("feed-reports.jsonl"), StandardCharsets.UTF_8);
             var rows = Files.newBufferedWriter(directory.resolve("feed-report-rows.jsonl"), StandardCharsets.UTF_8)) {
            jdbc.query("""
                    SELECT id, account_id, file_name, layout, row_count, error_count, warning_count, unmatched_count,
                           uploaded_by, uploaded_at::text AS uploaded_at, export_log_id
                    FROM workspace_feed_report WHERE client_id = ? ORDER BY id
                    """, (org.springframework.jdbc.core.RowCallbackHandler) rs -> {
                ObjectNode item = mapper.createObjectNode();
                item.put("id", rs.getLong("id"));
                item.put("account_id", rs.getString("account_id"));
                item.put("file_name", rs.getString("file_name"));
                item.put("layout", rs.getString("layout"));
                item.put("row_count", rs.getInt("row_count"));
                item.put("error_count", rs.getInt("error_count"));
                item.put("warning_count", rs.getInt("warning_count"));
                item.put("unmatched_count", rs.getInt("unmatched_count"));
                item.put("uploaded_by", rs.getString("uploaded_by"));
                item.put("uploaded_at", rs.getString("uploaded_at"));
                if (rs.getObject("export_log_id") != null) item.put("export_log_id", rs.getLong("export_log_id"));
                try { reports.write(mapper.writeValueAsString(item)); reports.newLine(); }
                catch (IOException e) { throw new java.io.UncheckedIOException(e); }
            }, clientId);
            jdbc.query("""
                    SELECT id, report_id, sku, severity, code, raw_message, field_name, listing_id, matched_content_hash, raw_level
                    FROM workspace_feed_report_row WHERE client_id = ? ORDER BY report_id, id
                    """, (org.springframework.jdbc.core.RowCallbackHandler) rs -> {
                ObjectNode item = mapper.createObjectNode();
                item.put("id", rs.getLong("id"));
                item.put("report_id", rs.getLong("report_id"));
                item.put("sku", rs.getString("sku"));
                item.put("severity", rs.getString("severity"));
                item.put("code", rs.getString("code"));
                item.put("raw_level", rs.getString("raw_level"));
                item.put("raw_message", rs.getString("raw_message"));
                item.put("field_name", rs.getString("field_name"));
                item.put("listing_id", rs.getString("listing_id"));
                item.put("matched_content_hash", rs.getString("matched_content_hash"));
                try { rows.write(mapper.writeValueAsString(item)); rows.newLine(); }
                catch (IOException e) { throw new java.io.UncheckedIOException(e); }
            }, clientId);
        } catch (java.io.UncheckedIOException e) {
            throw e.getCause();
        }
        return true;
    }

    private long writeExportLog(UUID clientId, Map<UUID, String> emails, Path directory) throws IOException {
        StringBuilder tsv = new StringBuilder();
        appendRow(tsv, List.of("id", "exported_at", "account", "template_kind", "template_version", "format", "encoding", "listings", "blocked",
                "opened_by_reason", "unchecked_for_trademark", "value_warnings", "replaced_cells", "exported_by", "unchecked_for_catalog"));
        long[] count = {0};
        jdbc.query("SELECT e.id, e.exported_at, a.name AS account, e.template_kind, e.template_version, e.format, e.encoding, e.listing_count, "
                + "e.blocked_count, e.opened_count, e.untrademarked_count, e.warning_count, e.replaced_cells, e.exported_by, e.uncatalogued_count "
                + "FROM workspace_export_log e JOIN workspace_account a ON a.id = e.account_id AND a.client_id = e.client_id "
                + "WHERE e.client_id = ? ORDER BY e.id", rs -> {
            UUID by = rs.getObject("exported_by", UUID.class);
            appendRow(tsv, List.of(rs.getString("id"), String.valueOf(rs.getObject("exported_at", java.time.OffsetDateTime.class)),
                    rs.getString("account"), rs.getString("template_kind"), String.valueOf(rs.getObject("template_version")), rs.getString("format"),
                    rs.getString("encoding") == null ? "" : rs.getString("encoding"), rs.getString("listing_count"), rs.getString("blocked_count"),
                    rs.getString("opened_count"), rs.getString("untrademarked_count"), rs.getString("warning_count"), rs.getString("replaced_cells"),
                    by == null ? "" : emails.getOrDefault(by, by.toString()), rs.getString("uncatalogued_count")));
            count[0]++;
        }, clientId);
        if (count[0] > 0) {
            Files.writeString(directory.resolve("export-log.tsv"), tsv, StandardCharsets.UTF_8);
        }
        return count[0];
    }

    private static boolean isFieldRow(List<List<String>> headerRows, List<String> headers) {
        return !headerRows.isEmpty() && headerRows.get(headerRows.size() - 1).equals(trim(headers));
    }

    private static List<String> trim(List<String> cells) {
        int end = cells.size();
        while (end > 0 && cells.get(end - 1).isEmpty()) {
            end--;
        }
        return cells.subList(0, end);
    }

    private long rowsOfListings(UUID clientId, UUID templateId, List<String> keys, String itemIdColumn, Map<UUID, String> emails,
                                boolean includeDeleted, StringBuilder tsv) {
        long[] count = {0};
        jdbc.query("SELECT l.id, l.sku, l.parent_sku, l.role, l.data::text AS data, l.fields::text AS fields, l.owner_account_id, l.status, "
                + "l.source, l.cloned_from, l.version, l.created_at, l.updated_at, l.deleted_at, l.exported_at, l.exported_hash, l.added_at, l.discontinued_at, a.state AS audit_state, a.trademark_reason AS audit_reason, "
                + "l.marketplace_item_id, l.store_account_name, l.live_status, l.live_status_at, l.design_ref, l.tracking_note, l.posted_on::text AS posted_on, a.audited_at AS audit_at, a.catalog_version AS audit_catalog, a.watchlist_version AS audit_watchlist, "
                + "(SELECT COALESCE(json_agg(json_build_object('rule', f.rule_id, 'level', f.level, 'source', f.source, 'field', f.field, "
                + "'start', f.span_start, 'end', f.span_end, 'mark', f.mark, 'serial', f.serial, 'new', f.is_new) ORDER BY f.position)::text, '[]') "
                + "FROM workspace_listing_finding f WHERE f.listing_id = l.id AND f.client_id = l.client_id) AS audit_findings, "
                + "(SELECT COALESCE(json_agg(to_jsonb(ch) - 'client_id' - 'listing_id' ORDER BY ch.audited_at)::text, '[]') "
                + "FROM workspace_catalog_audit_history ch WHERE ch.listing_id = l.id AND ch.client_id = l.client_id) AS catalog_audit_history, "
                + "(SELECT COALESCE(json_agg(json_build_object('opened_by', o.opened_by, 'reason', o.reason, 'opened_at', o.opened_at, "
                + "'content_hash', o.content_hash, 'audit_state', o.audit_state, 'block_reasons', o.block_reasons) ORDER BY o.id)::text, '[]') "
                + "FROM workspace_status_override o WHERE o.listing_id = l.id AND o.client_id = l.client_id) AS status_overrides, "
                // ADR-068 §5: the verdicts on the findings of the listing, without the reviewer's note (their own words) and without any text of the listing
                + "(SELECT COALESCE(json_agg(json_build_object('pack', v.pack_id, 'rule', v.rule_id, 'position', v.finding_position, 'verdict', v.verdict, "
                + "'updated_at', v.updated_at) ORDER BY v.id)::text, '[]') FROM workspace_finding_verdict v WHERE v.listing_id = l.id AND v.client_id = l.client_id) AS finding_verdicts "
                + "FROM workspace_listing l LEFT JOIN workspace_listing_audit a ON a.listing_id = l.id AND a.client_id = l.client_id "
                + "WHERE l.client_id = ? AND l.template_id = ? "
                + (includeDeleted ? "" : "AND l.deleted_at IS NULL ") + "ORDER BY l.sku, l.id", rs -> {
            var data = parse(rs.getString("data"));
            List<String> row = new ArrayList<>();
            String itemId = rs.getString("marketplace_item_id");
            for (String key : keys) {
                row.add(key.equals(itemIdColumn) ? java.util.Objects.toString(itemId, "") : data.path(key).asText(""));
            }
            ObjectNode json = mapper.createObjectNode();
            for (String column : List.of("marketplace_item_id", "store_account_name", "live_status", "live_status_at", "design_ref", "tracking_note",
                    "posted_on")) {
                String value = rs.getString(column);
                if (value != null) {
                    json.put(column, value);
                }
            }
            json.put("id", rs.getString("id")).put("sku", rs.getString("sku")).put("parent_sku", rs.getString("parent_sku"))
                    .put("role", rs.getString("role")).put("status", rs.getString("status")).put("source", rs.getString("source"))
                    .put("cloned_from", rs.getString("cloned_from")).put("version", rs.getLong("version"));
            UUID owner = rs.getObject("owner_account_id", UUID.class);
            json.put("owner", owner == null ? null : emails.getOrDefault(owner, owner.toString()));
            json.put("created_at", String.valueOf(rs.getObject("created_at", java.time.OffsetDateTime.class)))
                    .put("updated_at", String.valueOf(rs.getObject("updated_at", java.time.OffsetDateTime.class)))
                    .put("deleted_at", rs.getObject("deleted_at") == null ? null : String.valueOf(rs.getObject("deleted_at", java.time.OffsetDateTime.class)));
            // when the listing was last exported or posted (ADR-063); a listing that never was has no member, so an export of a workspace
            // that never exported is what it was
            if (rs.getObject("exported_at") != null) {
                json.put("exported_at", String.valueOf(rs.getObject("exported_at", java.time.OffsetDateTime.class)));
                if (rs.getString("exported_hash") != null) {
                    // the content hash at that export (ADR-064 §4); a listing whose content hash differs needs to be exported again
                    json.put("exported_hash", rs.getString("exported_hash"));
                }
            }
            // ADR-070: when a child was added to a set that was posted, and when it was stopped; a listing that was neither has no member
            if (rs.getObject("added_at") != null) {
                json.put("added_at", String.valueOf(rs.getObject("added_at", java.time.OffsetDateTime.class)));
            }
            if (rs.getObject("discontinued_at") != null) {
                json.put("discontinued_at", String.valueOf(rs.getObject("discontinued_at", java.time.OffsetDateTime.class)));
            }
            json.set("data", data);
            json.set("fields", parse(rs.getString("fields")));
            if (rs.getString("audit_state") != null) {
                // the latest background audit (ADR-061); a listing that was never audited has no member, so an export of a workspace
                // that never turned the audit on is what it was
                ObjectNode audit = json.putObject("audit");
                audit.put("state", rs.getString("audit_state")).put("audited_at", String.valueOf(rs.getObject("audit_at", java.time.OffsetDateTime.class)))
                        .put("catalog_version", rs.getString("audit_catalog")).put("watchlist_version", rs.getString("audit_watchlist"));
                if (rs.getString("audit_reason") != null) {
                    audit.put("trademark_reason", rs.getString("audit_reason"));
                }
                audit.set("findings", parse(rs.getString("audit_findings")));
            }
            var historicalAudits = parse(rs.getString("catalog_audit_history"));
            if (!historicalAudits.isEmpty()) {
                json.set("catalog_audit_history", historicalAudits);
            }
            // the reasons an ADMIN gave for letting a blocked listing go (ADR-062); a workspace that never used them exports as before
            com.fasterxml.jackson.databind.JsonNode overrides = parse(rs.getString("status_overrides"));
            if (overrides.size() > 0) {
                json.set("status_overrides", overrides);
            }
            // the verdicts on the findings (ADR-068); a workspace that never gave one exports as before
            com.fasterxml.jackson.databind.JsonNode verdicts = parse(rs.getString("finding_verdicts"));
            if (verdicts.size() > 0) {
                json.set("finding_verdicts", verdicts);
            }
            row.add(json.toString());
            appendRow(tsv, row);
            count[0]++;
        }, clientId, templateId);
        return count[0];
    }

    private long rowsOfCustomization(UUID clientId, UUID templateId, List<String> keys, StringBuilder tsv) {
        long[] count = {0};
        jdbc.query("SELECT sku, data::text AS data, version FROM workspace_customization WHERE client_id = ? AND template_id = ? ORDER BY sku",
                rs -> {
            var data = parse(rs.getString("data"));
            List<String> row = new ArrayList<>();
            for (String key : keys) {
                row.add(data.path(key).asText(""));
            }
            ObjectNode json = mapper.createObjectNode();
            json.put("sku", rs.getString("sku")).put("version", rs.getLong("version"));
            json.set("data", data);
            row.add(json.toString());
            appendRow(tsv, row);
            count[0]++;
        }, clientId, templateId);
        return count[0];
    }

    private com.fasterxml.jackson.databind.JsonNode parse(String json) {
        try {
            return mapper.readTree(json);
        } catch (IOException e) {
            throw new IllegalStateException("A stored JSON document cannot be read.", e);
        }
    }

    /** One tab-separated row; a cell with a tab, a line break or a quote is quoted with doubled quotes, so the file reads back as it was. */
    static void appendRow(StringBuilder out, List<String> cells) {
        for (int i = 0; i < cells.size(); i++) {
            if (i > 0) {
                out.append('\t');
            }
            String cell = cells.get(i) == null ? "" : cells.get(i);
            if (cell.indexOf('\t') >= 0 || cell.indexOf('\n') >= 0 || cell.indexOf('\r') >= 0 || cell.indexOf('"') >= 0) {
                out.append('"').append(cell.replace("\"", "\"\"")).append('"');
            } else {
                out.append(cell);
            }
        }
        out.append('\n');
    }

    private static String safe(String name) {
        String clean = name.replaceAll("[^A-Za-z0-9._-]+", "_");
        return clean.isEmpty() ? "account" : clean;
    }
}
