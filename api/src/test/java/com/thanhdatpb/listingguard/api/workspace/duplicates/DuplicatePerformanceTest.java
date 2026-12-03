package com.thanhdatpb.listingguard.api.workspace.duplicates;

import static org.assertj.core.api.Assertions.assertThat;

import com.thanhdatpb.listingguard.api.TestcontainersConfig;
import com.thanhdatpb.listingguard.api.perf.CountingDataSourceConfig;
import com.thanhdatpb.listingguard.api.perf.QueryCounter;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess.Actor;
import com.thanhdatpb.listingguard.api.workspace.duplicates.DuplicateFinder.Match;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The measurement of ADR-082 §3.3 / docs/ocr-and-embedding-measurement.md: the time of the search over 10,000 synthetic listings of the measured client (and
 * 20,000 more of two other clients, so that the filters of a client really cut what the index returns), and how many of the true neighbours the index finds.
 * Everything is invented: the vectors are made here (clusters of ten with a controlled cosine similarity, about 0.9 inside a cluster and about 0 between
 * clusters), no model runs. Off unless {@code LG_RUN_DUPLICATE_PERF=1}: it takes a minute and writes {@code api/target/duplicates-perf.md}.
 */
@EnabledIfEnvironmentVariable(named = "LG_RUN_DUPLICATE_PERF", matches = "1")
@Import({TestcontainersConfig.class, CountingDataSourceConfig.class})
class DuplicatePerformanceTest extends DuplicateTestBase {

    static final FakeSidecar SIDECAR = new FakeSidecar();
    static final int MEASURED = 10_000;
    static final int OTHERS = 10_000;
    static final int CLUSTER = 10;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("listing-guard.ai.sidecar.base-url", SIDECAR::baseUrl);
        registry.add("listing-guard.workspace.duplicates.enabled", () -> "true");
    }

    @AfterAll
    static void stop() {
        SIDECAR.stop();
    }

    @Autowired
    DuplicateIndex index;
    @Autowired
    DuplicateFinder finder;
    @Autowired
    TransactionTemplate transaction;

    private final Random random = new Random(20261203L);

    @Test
    void measure() throws Exception {
        World w = world();
        List<UUID> shops = new ArrayList<>(List.of(w.alphaShop, w.betaShop));
        List<UUID> ids = new ArrayList<>(load(w, w.client, shops, MEASURED, "A"));
        for (int other = 0; other < 2; other++) {
            World o = world();
            load(o, o.client, List.of(o.alphaShop, o.betaShop), OTHERS, "O" + other);
        }
        jdbc.execute("VACUUM ANALYZE workspace_listing");
        String version = jdbc.queryForObject("SELECT extversion FROM pg_extension WHERE extname = 'vector'", String.class);

        Actor owner = w.actor(w.owner);
        Actor seller = w.actor(w.seller);
        List<UUID> sample = new ArrayList<>();
        for (int i = 0; i < 300; i++) {
            sample.add(ids.get(random.nextInt(ids.size())));
        }
        for (int i = 0; i < 30; i++) {
            finder.find(owner, sample.get(i));
        }
        double[] ownerMs = time(owner, sample);
        double[] sellerMs = time(seller, sample);
        QueryCounter.Counted<?> counted = QueryCounter.count(() -> finder.find(owner, sample.get(0)));

        // recall against the exact search, for the owner (who sees the whole measured client)
        int expected = 0;
        int found = 0;
        int missed = 0;
        for (int i = 0; i < 200; i++) {
            UUID listing = sample.get(i);
            Set<UUID> truth = exact(w.client, listing);
            Set<UUID> answer = new HashSet<>(finder.find(owner, listing).orElseThrow().matches().stream().map(Match::listingId).toList());
            Set<UUID> hit = new HashSet<>(answer);
            hit.retainAll(truth);
            expected += truth.size();
            found += hit.size();
            if (hit.size() < truth.size()) {
                missed++;
            }
        }
        String plan = String.join("\n", jdbc.queryForList("EXPLAIN (ANALYZE, COSTS OFF, TIMING OFF) SELECT l.id FROM workspace_listing l JOIN workspace_account a ON a.id = l.account_id "
                + "AND a.client_id = l.client_id WHERE l.client_id = ? AND l.deleted_at IS NULL AND l.content_embedding IS NOT NULL AND l.embedding_model = ? AND a.marketplace = 'AMAZON' "
                + "AND (l.content_embedding <=> (SELECT content_embedding FROM workspace_listing WHERE id = ?)) <= 0.22 "
                + "ORDER BY l.content_embedding <=> (SELECT content_embedding FROM workspace_listing WHERE id = ?) LIMIT 100", String.class, w.client, index.model(), sample.get(0), sample.get(0)));
        String size = jdbc.queryForObject("SELECT pg_size_pretty(pg_relation_size('ix_workspace_listing_embedding')) || ' index, ' || pg_size_pretty(pg_table_size('workspace_listing')) || ' table'", String.class);

        String report = "pgvector " + version + ", " + (MEASURED + 2 * OTHERS) + " vectors of 384 dimensions in the index (" + MEASURED + " of the measured client), " + size + ".\n\n"
                + "| who | p50 ms | p95 ms | max ms |\n| --- | --- | --- | --- |\n"
                + row("owner (sees both projects)", ownerMs) + row("seller (sees one project)", sellerMs)
                + "\nSQL statements of one search by the owner: " + counted.count() + "\n\n"
                + "Recall of the index against the exact search, 200 listings: " + found + " of " + expected + " true neighbours (" + String.format("%.1f", 100.0 * found / expected)
                + "%), " + missed + " listings with at least one neighbour missing.\n\nPlan of the nearest-neighbour statement (filters of the client and of the marketplace):\n\n```\n" + plan + "\n```\n";
        Path out = Path.of("target", "duplicates-perf.md");
        Files.createDirectories(out.getParent());
        Files.writeString(out, report);
        System.out.println(report);
        assertThat(counted.count()).isLessThanOrEqualTo(8);
    }

    private static String row(String who, double[] ms) {
        return "| " + who + " | " + String.format("%.1f", ms[0]) + " | " + String.format("%.1f", ms[1]) + " | " + String.format("%.1f", ms[2]) + " |\n";
    }

    private double[] time(Actor actor, List<UUID> sample) {
        double[] ms = new double[sample.size()];
        for (int i = 0; i < sample.size(); i++) {
            long start = System.nanoTime();
            finder.find(actor, sample.get(i));
            ms[i] = (System.nanoTime() - start) / 1e6;
        }
        Arrays.sort(ms);
        return new double[]{ms[ms.length / 2], ms[(int) Math.ceil(ms.length * 0.95) - 1], ms[ms.length - 1]};
    }

    /** What the exact search finds, without the index and without the limit of the candidates: the true top five at 0.78 or more. */
    private Set<UUID> exact(UUID client, UUID listing) {
        return transaction.execute(status -> {
            jdbc.execute("SET LOCAL enable_indexscan = off");
            jdbc.execute("SET LOCAL enable_bitmapscan = off");
            return new HashSet<>(jdbc.queryForList("SELECT l.id FROM workspace_listing l JOIN workspace_account a ON a.id = l.account_id AND a.client_id = l.client_id "
                    + "WHERE l.client_id = ? AND l.deleted_at IS NULL AND l.id <> ? AND l.content_embedding IS NOT NULL AND a.marketplace = 'AMAZON' "
                    + "AND (l.content_embedding <=> (SELECT content_embedding FROM workspace_listing WHERE id = ?)) <= 0.22 "
                    + "ORDER BY l.content_embedding <=> (SELECT content_embedding FROM workspace_listing WHERE id = ?) LIMIT 5", UUID.class, client, listing, listing, listing));
        });
    }

    private List<UUID> load(World w, UUID client, List<UUID> shops, int count, String tag) {
        List<UUID> ids = new ArrayList<>(count);
        List<Object[]> rows = new ArrayList<>(500);
        String model = index.model();
        float[] center = null;
        for (int i = 0; i < count; i++) {
            if (i % CLUSTER == 0) {
                center = unit(gaussian());
            }
            float[] noise = unit(gaussian());
            float[] vector = new float[384];
            for (int d = 0; d < 384; d++) {
                vector[d] = center[d] + 0.33f * noise[d];
            }
            UUID id = UUID.randomUUID();
            ids.add(id);
            String title = "Invented design " + tag + (i / CLUSTER) + " variant " + (i % CLUSTER);
            UUID shop = shops.get(i % shops.size());
            UUID template = shop.equals(w.betaShop) ? w.betaTemplate : w.alphaTemplate;
            String hash = DuplicateText.hash("content:" + id);
            rows.add(new Object[]{id, client, shop, template, tag + "-" + i, title, "{\"title\":\"" + title + "\"}", hash, DuplicateIndex.literal(unit(vector)), model, hash});
            if (rows.size() == 500) {
                flush(rows);
            }
        }
        flush(rows);
        return ids;
    }

    private void flush(List<Object[]> rows) {
        if (rows.isEmpty()) {
            return;
        }
        jdbc.batchUpdate("INSERT INTO workspace_listing (id, client_id, account_id, template_id, sku, role, title, data, fields, content_hash, status, source, content_embedding, "
                + "embedding_model, embedding_source_hash, embedding_input_hash, embedded_at) VALUES (?, ?, ?, ?, ?, 'STANDALONE', ?, '{}'::jsonb, ?::jsonb, ?, 'DRAFT', 'IMPORT', ?::vector, ?, ?, "
                + "repeat('1', 64), now())", rows.stream().map(r -> new Object[]{r[0], r[1], r[2], r[3], r[4], r[5], r[6], r[7], r[8], r[9], r[10]}).toList());
        rows.clear();
    }

    private float[] gaussian() {
        float[] v = new float[384];
        for (int i = 0; i < v.length; i++) {
            v[i] = (float) random.nextGaussian();
        }
        return v;
    }

    private static float[] unit(float[] v) {
        double norm = 0;
        for (float x : v) {
            norm += x * x;
        }
        norm = Math.sqrt(norm);
        float[] out = new float[v.length];
        for (int i = 0; i < v.length; i++) {
            out[i] = (float) (v[i] / norm);
        }
        return out;
    }
}
