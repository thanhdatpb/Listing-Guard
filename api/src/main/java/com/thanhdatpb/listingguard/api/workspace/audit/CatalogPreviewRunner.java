package com.thanhdatpb.listingguard.api.workspace.audit;

import com.thanhdatpb.listingguard.api.trademark.TrademarkCatalogLock;
import com.thanhdatpb.listingguard.api.trademark.TrademarkCatalogRuntime;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccounts;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceListings;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.SellerAccount;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Template;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTemplates;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * One-shot job {@code --spring.profiles.active=catalog-preview} (ADR-140): how many stored listings would change level with another trademark
 * catalog. It checks at most {@value #MOST} of them twice, with the served catalog and then with {@code --catalog=<version>}, prints totals only
 * and writes nothing: the profile's database session is read-only. {@code scripts/vps/trademark-setup.sh catalog latest} runs it for the staged candidate.
 */
@Component
@Profile("catalog-preview")
@AuditEnabled
public class CatalogPreviewRunner implements ApplicationRunner {

    /** What the script prints: the lines between these two. */
    static final String BEGIN = "=== catalog-preview ===";
    static final String END = "=== catalog-preview: end ===";
    static final int MOST = 200;

    private static final Logger log = LoggerFactory.getLogger(CatalogPreviewRunner.class);
    /** The listings that are checked at all: on sale, of an account that is on. */
    private static final String ON_SALE = "FROM workspace_listing l JOIN workspace_account a ON a.id = l.account_id AND a.client_id = l.client_id "
            + "WHERE l.deleted_at IS NULL AND l.discontinued_at IS NULL AND a.enabled";

    private final JdbcTemplate jdbc;
    private final TrademarkCatalogLock lock;
    private final TrademarkCatalogRuntime runtime;
    private final ListingAuditor auditor;
    private final AuditContexts contexts;
    private final WorkspaceAccounts accounts;
    private final WorkspaceTemplates templates;
    private final WorkspaceListings listings;

    public CatalogPreviewRunner(JdbcTemplate jdbc, TrademarkCatalogRuntime runtime, ListingAuditor auditor, AuditContexts contexts,
                                WorkspaceAccounts accounts, WorkspaceTemplates templates, WorkspaceListings listings, TrademarkCatalogLock lock) {
        this.jdbc = jdbc;
        this.lock = lock;
        this.runtime = runtime;
        this.auditor = auditor;
        this.contexts = contexts;
        this.accounts = accounts;
        this.templates = templates;
        this.listings = listings;
    }

    private record Key(UUID clientId, UUID id) {
    }

    @Override
    public void run(ApplicationArguments args) {
        List<String> catalog = args.getOptionValues("catalog");
        if (catalog == null || catalog.isEmpty() || catalog.getFirst().isBlank()) {
            throw new IllegalArgumentException("catalog-preview needs --catalog=<version in the database>.");
        }
        String report;
        try (var slot = lock.tryAcquireHeavy(TrademarkCatalogLock.Job.PREVIEW).orElseThrow(
                () -> new IllegalStateException("Heavy job slot busy; retry later."))) {
            report = preview(catalog.getFirst().strip());
        }
        // bytes, so that the words do not depend on the encoding of the terminal of a container
        System.out.writeBytes((BEGIN + "\n" + report + END + "\n").getBytes(StandardCharsets.UTF_8));
        System.out.flush();
    }

    String preview(String version) {
        long onSale = jdbc.queryForObject("SELECT count(*) " + ON_SALE, Long.class);
        // md5 of the id: a sample that is the same however often the job runs, and not the newest or the oldest rows
        List<Key> sample = jdbc.query("SELECT l.client_id, l.id " + ON_SALE + " ORDER BY md5(l.id::text) LIMIT ?",
                (row, i) -> new Key(row.getObject(1, UUID.class), row.getObject(2, UUID.class)), MOST);
        String served = runtime.operationsView().servingVersion();
        Map<UUID, String> before = levels(sample);
        Map<UUID, String> after;
        try {
            TrademarkCatalogRuntime.Status status = runtime.serveForPreview(version);
            if (status.state() != TrademarkCatalogRuntime.State.READY) {
                throw new IllegalStateException("The catalog cannot be served: " + status.detail());
            }
            after = levels(sample);
        } finally {
            runtime.evaluate();
        }
        int same = 0;
        int missing = 0;
        Map<String, Integer> moves = new TreeMap<>();
        for (Key key : sample) {
            String old = before.get(key.id());
            String now = after.get(key.id());
            if (old == null || now == null) {
                missing++;
            } else if (old.equals(now)) {
                same++;
            } else {
                moves.merge(old + " → " + now, 1, Integer::sum);
            }
        }
        List<String> lines = new ArrayList<>();
        lines.add("Xem trước catalog " + version + " (đang dùng: " + (served == null ? "không có" : served) + "): kiểm thử " + sample.size()
                + " trên " + onSale + " listing đang bán, không ghi gì.");
        if (!sample.isEmpty()) {
            lines.add("Giữ nguyên mức: " + same);
            lines.add("Đổi mức: " + moves.values().stream().mapToInt(Integer::intValue).sum());
            moves.forEach((move, count) -> lines.add("  " + move + ": " + count));
        }
        if (missing > 0) {
            lines.add("Không kiểm được: " + missing);
        }
        return String.join("\n", lines) + "\n";
    }

    /** The level each listing of the sample would show with the catalog served now; a listing that cannot be checked has none. */
    private Map<UUID, String> levels(List<Key> sample) {
        Map<UUID, String> levels = new HashMap<>();
        Map<List<UUID>, ListingAuditor.Env> envs = new HashMap<>();
        for (Key key : sample) {
            try {
                listings.find(key.clientId(), key.id()).ifPresent(listing -> {
                    ListingAuditor.Env env = envs.computeIfAbsent(List.of(listing.accountId(), listing.templateId()), ids -> env(listing));
                    levels.put(key.id(), word(auditor.evaluate(env, listing).state()));
                });
            } catch (RuntimeException e) {
                log.warn("A listing could not be checked ({})", e.getClass().getSimpleName());
            }
        }
        return levels;
    }

    private ListingAuditor.Env env(Listing listing) {
        SellerAccount account = accounts.find(listing.clientId(), listing.accountId()).orElseThrow();
        Template template = templates.find(listing.clientId(), listing.templateId()).orElseThrow();
        return auditor.env(listing.clientId(), account.id(), account.marketplace(), template,
                contexts.of(listing.clientId(), account.marketplace().name(), account.projectId()), Map::of);
    }

    /** The words of the app (workspace.audit.state.*). */
    private static String word(AuditTypes.State state) {
        return switch (state) {
            case CLEAN -> "Ổn";
            case WARNING -> "Nên xem";
            case ERROR, NEW_RISK -> "Cần sửa ngay";
            case INCOMPLETE -> "Chưa rà đủ";
        };
    }
}
