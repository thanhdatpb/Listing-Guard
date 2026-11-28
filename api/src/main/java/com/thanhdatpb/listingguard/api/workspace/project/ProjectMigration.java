package com.thanhdatpb.listingguard.api.workspace.project;

import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.Brand;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.Project;
import java.sql.Timestamp;
import java.time.Clock;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * What happens the first time the projects are turned on for a client (ADR-066 §2): a client that has seller accounts gets the project "Mặc định", every seller account
 * moves into it, a brand is made of each distinct old free-text brand (the column stays as it was) and gets attached to the accounts that said it,
 * and every MEMBER of the client becomes a SELLER of the project, so what people could see before they still see. An ADMIN gets no membership: an ADMIN
 * sees every project and is made a lead only on purpose. Nobody becomes an OWNER here.
 *
 * <p>It is idempotent and runs per client, in one transaction, under the client's row lock: a client that already has a project is left alone, so
 * a second start, a second instance or the lazy call of the first page change nothing. The Amazon accounts that have no brand afterwards are
 * listed by {@link ProjectService#accountsWithoutBrand}; the log names ids and counts only.
 */
@Component
@ProjectsEnabled
public class ProjectMigration {

    public static final String DEFAULT_NAME = "Mặc định";
    public static final String DEFAULT_CODE = "DEFAULT";

    private static final Logger log = LoggerFactory.getLogger(ProjectMigration.class);

    /** What a run did; all zeros and {@code created=false} for a client that already had a project. */
    public record Result(boolean created, int accounts, int brands, int members, int amazonWithoutBrand) {

        static final Result NOTHING = new Result(false, 0, 0, 0, 0);
    }

    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;
    private final ProjectStore store;
    private final Clock clock;

    public ProjectMigration(JdbcTemplate jdbc, TransactionTemplate transactions, ProjectStore store, Clock clock) {
        this.jdbc = jdbc;
        this.transactions = transactions;
        this.store = store;
        this.clock = clock;
    }

    /** Runs for every client that has a seller account in no project (the start-up pass). Returns how many clients were moved. */
    public int migrateAll() {
        List<UUID> clients = jdbc.queryForList("SELECT DISTINCT a.client_id FROM workspace_account a WHERE a.project_id IS NULL", UUID.class);
        int moved = 0;
        for (UUID client : clients) {
            if (ensure(client).created()) {
                moved++;
            }
        }
        return moved;
    }

    /**
     * Makes sure every seller account of the client is in a project. A client that has no project and no account has nothing to move and is left
     * alone (its first project is made by an OWNER or an ADMIN, or by the {@code project import} job). A client that has accounts in no project gets the
     * project "Mặc định" (made if it is not there), the brands of its old free-text brand column and, only when this is the client's first project, the
     * SELLER role of its members.
     */
    public Result ensure(UUID clientId) {
        if (orphans(clientId) == 0) {
            return Result.NOTHING;
        }
        Result result = transactions.execute(status -> {
            jdbc.query("SELECT id FROM client WHERE id = ? FOR UPDATE", rs -> null, clientId);
            if (orphans(clientId) == 0) {
                return Result.NOTHING;
            }
            boolean first = store.projects(clientId).isEmpty();
            Project project = store.projects(clientId).stream().filter(p -> DEFAULT_CODE.equalsIgnoreCase(p.code())).findFirst()
                    .orElseGet(() -> store.createProject(clientId, DEFAULT_NAME, DEFAULT_CODE, null));
            Map<String, String> texts = new LinkedHashMap<>();
            jdbc.query("SELECT brand FROM workspace_account WHERE client_id = ? AND project_id IS NULL AND brand IS NOT NULL AND btrim(brand) <> '' "
                    + "ORDER BY created_at, id", rs -> {
                String text = rs.getString(1).strip();
                texts.putIfAbsent(text.toLowerCase(Locale.ROOT), text);
            }, clientId);
            Set<String> codes = new HashSet<>();
            Map<String, UUID> brandIds = new LinkedHashMap<>();
            for (Brand existing : store.brands(clientId, project.id())) {
                codes.add(existing.code().toLowerCase(Locale.ROOT));
                brandIds.put(existing.name().strip().toLowerCase(Locale.ROOT), existing.id());
            }
            int made = 0;
            for (Map.Entry<String, String> text : texts.entrySet()) {
                if (!brandIds.containsKey(text.getKey())) {
                    String code = ProjectCodes.suggest(text.getValue(), codes);
                    codes.add(code.toLowerCase(Locale.ROOT));
                    brandIds.put(text.getKey(), store.createBrand(clientId, project.id(), text.getValue(), code).id());
                    made++;
                }
            }
            int accounts = jdbc.update("UPDATE workspace_account SET project_id = ?, updated_at = ? WHERE client_id = ? AND project_id IS NULL",
                    project.id(), Timestamp.from(clock.instant()), clientId);
            brandIds.forEach((key, id) -> jdbc.update("UPDATE workspace_account SET brand_id = ? WHERE client_id = ? AND project_id = ? "
                    + "AND brand_id IS NULL AND lower(btrim(brand)) = ?", id, clientId, project.id(), key));
            int members = first ? jdbc.update("INSERT INTO workspace_project_member (client_id, project_id, account_id, role, created_at) "
                    + "SELECT client_id, ?, id, 'SELLER', ? FROM account WHERE client_id = ? AND role = 'MEMBER'", project.id(),
                    Timestamp.from(clock.instant()), clientId) : 0;
            int amazonWithoutBrand = jdbc.queryForObject("SELECT COUNT(*) FROM workspace_account WHERE client_id = ? AND project_id = ? "
                    + "AND marketplace = 'AMAZON' AND brand_id IS NULL", Integer.class, clientId, project.id());
            log.info("Projects turned on for client {}: project {}, {} seller accounts moved, {} brands, {} members, {} Amazon accounts without a brand",
                    clientId, project.id(), accounts, made, members, amazonWithoutBrand);
            return new Result(true, accounts, made, members, amazonWithoutBrand);
        });
        if (result != null && result.created()) {
            analyze();
        }
        return result == null ? Result.NOTHING : result;
    }

    /**
     * The planner learns where the accounts are only from the statistics of {@code workspace_account}, and the list joins on them: with none, the first
     * list after the move chose a slower plan (measured on 100,000 listings: p95 359 ms against 174 ms; with the statistics the same). A short table, so this is cheap;
     * a failure only leaves it to autovacuum.
     */
    private void analyze() {
        try {
            jdbc.execute("ANALYZE workspace_account");
        } catch (RuntimeException e) {
            log.debug("ANALYZE of workspace_account after the move into projects was refused ({})", e.getClass().getSimpleName());
        }
    }

    private long orphans(UUID clientId) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM workspace_account WHERE client_id = ? AND project_id IS NULL", Long.class, clientId);
    }
}
