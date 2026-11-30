package com.thanhdatpb.listingguard.api.workspace.audit;

import static org.assertj.core.api.Assertions.assertThat;

import com.thanhdatpb.listingguard.api.client.ClientRepository;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceDataCommandsAccess;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

/** The export and the purge of a client's workspace (ADR-062) take what the work queue stores (ADR-073): the runs of bulk fixes and the chosen start page. */
class QueueDataIntegrationTest extends QueueBase {

    @Autowired
    private ClientRepository clients;
    @Autowired
    private TransactionTemplate transaction;

    @Test
    void theExportHasTheRunsAndAPurgeLeavesNothingOfThem(@TempDir Path dir) throws Exception {
        Marked m = marked();
        var w = m.w();
        UUID run = apply(w.lead(), previewOfMark(w.lead(), w, replace(MARK, "Plain")));
        nextRequest();
        queue.chooseStartPage(actorOf(w.seller()), "HOME");

        WorkspaceDataCommandsAccess.export(jdbc, clients, mapper, transaction, w.team().client(), dir.resolve("out"));

        String runs;
        try (var files = Files.walk(dir.resolve("out"))) {
            Path file = files.filter(path -> path.getFileName().toString().equals("bulk-runs.json")).findFirst().orElseThrow();
            runs = Files.readString(file, StandardCharsets.UTF_8);
        }
        assertThat(runs).contains(run.toString()).contains("REPLACE");

        WorkspaceDataCommandsAccess.purge(jdbc, clients, mapper, transaction, w.team().client());

        for (String table : List.of("workspace_bulk_run", "workspace_bulk_run_row", "workspace_queue_pref", "workspace_listing")) {
            assertThat(jdbc.queryForObject("SELECT count(*) FROM " + table + " WHERE client_id = ?", Long.class, w.client())).as(table).isZero();
        }
    }
}
