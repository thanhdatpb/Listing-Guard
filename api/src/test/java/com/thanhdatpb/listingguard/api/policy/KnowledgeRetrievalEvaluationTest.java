package com.thanhdatpb.listingguard.api.policy;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.thanhdatpb.listingguard.api.TestcontainersConfig;
import com.thanhdatpb.listingguard.api.ai.SidecarEmbeddingProvider;
import com.thanhdatpb.listingguard.api.perf.CountingDataSourceConfig;
import com.thanhdatpb.listingguard.api.perf.QueryCounter;
import com.thanhdatpb.listingguard.api.policy.PolicyKnowledge.Fixture;
import com.thanhdatpb.listingguard.api.policy.PolicyKnowledge.Retrieval;
import com.thanhdatpb.listingguard.api.policy.PolicyKnowledge.Scope;
import com.thanhdatpb.listingguard.api.policy.PolicyKnowledge.Topic;
import com.thanhdatpb.listingguard.api.policy.PolicyKnowledgeStore.Citation;
import com.thanhdatpb.listingguard.api.policy.PolicyKnowledgeStore.Reading;
import com.thanhdatpb.listingguard.image.sidecar.SidecarClient;
import com.thanhdatpb.listingguard.rag.embedding.EmbeddingProvider;
import com.thanhdatpb.listingguard.rag.embedding.HashingEmbeddingProvider;
import com.thanhdatpb.listingguard.rag.eval.RetrievalMetrics;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * AI-KB03: what reviewed-knowledge retrieval returns on eval/listing/knowledge/v3, category by category, in every ranking. Eligibility is computed here from
 * the dataset, not from the store, so a leak cannot hide behind the query that made it. Hashing vectors carry no meaning; {@code -Dlg.knowledge.sidecar=<address
 * of a local AI sidecar>} measures the pinned model instead.
 */
@SpringBootTest
@Import({TestcontainersConfig.class, CountingDataSourceConfig.class})
class KnowledgeRetrievalEvaluationTest {

    private static final Path DATASET = Path.of("..", "eval", "listing", "knowledge", "v3");
    private static final String SIDECAR = System.getProperty("lg.knowledge.sidecar");
    private static final int REPEATS = 3;

    @Autowired PolicyIngestService ingest;
    @Autowired JdbcTemplate jdbc;
    @Autowired TransactionTemplate transactions;
    @Autowired Clock clock;
    @Autowired ObjectMapper json;

    private record Doc(String where, Fixture fixture) {

        /** Whether the dataset says this document may be returned to a query; the store is not asked. */
        boolean eligible(JsonNode query, LocalDate today) {
            String marketplace = query.path("marketplace").asText();
            boolean place = switch (where) {
                case "served" -> marketplace.equals("ETSY");
                case "amazon" -> marketplace.equals("AMAZON");
                case "project-a" -> marketplace.equals("ETSY") && query.path("project").asText("").equals("a");
                case "project-b" -> marketplace.equals("ETSY") && query.path("project").asText("").equals("b");
                default -> false;
            };
            return place && fixture.approval() == PolicyKnowledge.Approval.APPROVED && !fixture.effectiveOn().isAfter(today)
                    && (fixture.expiresOn() == null || fixture.expiresOn().isAfter(today))
                    && fixture.topic().name().equals(query.path("topic").asText())
                    && (fixture.product() == null || fixture.product().equals(query.path("product").asText(null)))
                    && (fixture.brand() == null || fixture.brand().equals(query.path("brand").asText(null)));
        }
    }

    @Test
    void everyModeIsMeasuredOnEveryCategoryWithoutALeak() throws Exception {
        UUID tenant = tenant();
        UUID otherTenant = tenant();
        Map<String, UUID> projects = Map.of("a", project(tenant), "b", project(tenant));
        Map<String, Doc> docs = load(tenant, otherTenant, projects);
        JsonNode queries = json.readTree(DATASET.resolve("queries.json").toFile());
        EmbeddingProvider model = SIDECAR == null ? new HashingEmbeddingProvider(384)
                : new SidecarEmbeddingProvider(new SidecarClient(SIDECAR, Duration.ofSeconds(2)), Duration.ofSeconds(60));

        var report = json.createObjectNode().put("model", model.modelId())
                .put("semanticQuality", SIDECAR == null ? "UNVERIFIED: hashing vectors carry no meaning"
                        : "measured on synthetic fixtures, not a blind holdout")
                .put("documents", docs.size()).put("queries", queries.size());

        // before any vector exists a ranking that needs them reads lexically, and says so
        var unindexed = store(Retrieval.HYBRID, model);
        for (JsonNode query : queries) {
            assertThat(read(unindexed, query, tenant, projects).retrieval()).isEqualTo(Retrieval.LEXICAL);
        }

        jdbc.execute("TRUNCATE knowledge_chunk_vector");
        var vectors = store(Retrieval.HYBRID, model);
        long start = System.nanoTime();
        int written = vectors.index(tenant) + vectors.index(otherTenant);
        report.putObject("indexing").put("vectorsWritten", written)
                .put("millis", TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start));
        assertThat(vectors.index(tenant)).isZero();

        for (Retrieval mode : Retrieval.values()) {
            report.set(mode.name(), measure(store(mode, model), mode, tenant, projects, docs, queries));
        }
        report.set("vectorStorage", json.valueToTree(jdbc.queryForMap("""
                SELECT count(*) AS vectors, sum(pg_column_size(v.*)) AS row_bytes,
                       pg_total_relation_size('knowledge_chunk_vector') AS table_and_index_bytes
                FROM knowledge_chunk_vector v
                JOIN policy_chunk c ON c.id = v.chunk_id JOIN policy_document d ON d.id = c.document_id
                WHERE d.knowledge_client_id IN (?, ?)
                """, tenant, otherTenant)));
        var planned = report.putObject("plans");
        for (Retrieval mode : List.of(Retrieval.LEXICAL, Retrieval.HYBRID)) {
            planned.set(mode.name(), plans(store(mode, model), queries.get(0), tenant, projects));
        }

        Path dir = Path.of("target", "eval-listing", "knowledge-v3");
        Files.createDirectories(dir);
        json.writerWithDefaultPrettyPrinter().writeValue(dir.resolve("retrieval.json").toFile(), report);
    }

    private Map<String, Doc> load(UUID tenant, UUID otherTenant, Map<String, UUID> projects) throws Exception {
        Map<String, Doc> docs = new LinkedHashMap<>();
        for (JsonNode row : json.readTree(DATASET.resolve("documents.json").toFile())) {
            Fixture fixture = json.treeToValue(row.path("fixture"), Fixture.class);
            String where = row.path("where").asText();
            Scope at = switch (where) {
                case "other-tenant" -> new Scope(otherTenant, null, "ETSY");
                case "amazon" -> new Scope(tenant, null, "AMAZON");
                case "project-a" -> new Scope(tenant, projects.get("a"), "ETSY");
                case "project-b" -> new Scope(tenant, projects.get("b"), "ETSY");
                default -> new Scope(tenant, null, "ETSY");
            };
            ingest.ingestFixture(at, fixture);
            if (where.equals("retired")) {
                assertThat(ingest.retireFixture(at, fixture.id(), fixture.version())).isTrue();
            }
            docs.put(fixture.id(), new Doc(where, fixture));
        }
        return docs;
    }

    private Reading read(PolicyKnowledgeStore store, JsonNode query, UUID tenant, Map<String, UUID> projects) {
        String project = query.path("project").asText(null);
        Scope scope = new Scope(tenant, project == null ? null : projects.get(project), query.path("marketplace").asText());
        return store.read(scope, query.path("product").asText(null), Topic.valueOf(query.path("topic").asText()),
                query.path("brand").asText(null));
    }

    private ObjectNode measure(PolicyKnowledgeStore store, Retrieval mode, UUID tenant, Map<String, UUID> projects, Map<String, Doc> docs,
                               JsonNode queries) {
        LocalDate today = LocalDate.now(clock);
        int groups = 0;
        int found = 0;
        int returned = 0;
        int unauthorized = 0;
        int validCitations = 0;
        int repeatedTexts = 0;
        int conflictsKept = 0;
        int conflicts = 0;
        int abstentionsRight = 0;
        int abstentions = 0;
        int statusesRight = 0;
        List<OptionalInt> firstHits = new ArrayList<>();
        List<Long> micros = new ArrayList<>();
        var rows = json.createArrayNode();
        Map<String, int[]> categories = new LinkedHashMap<>();
        for (JsonNode query : queries) {
            Reading reading = null;
            for (int i = 0; i < REPEATS; i++) {
                long start = System.nanoTime();
                reading = read(store, query, tenant, projects);
                micros.add(TimeUnit.NANOSECONDS.toMicros(System.nanoTime() - start));
            }
            List<String> keys = reading.citations().stream().map(Citation::documentKey).toList();
            unauthorized += (int) keys.stream().filter(key -> !docs.get(key).eligible(query, today)).count();
            Set<String> texts = new HashSet<>();
            for (Citation citation : reading.citations()) {
                String content = jdbc.queryForObject("SELECT content FROM policy_chunk WHERE id = ? AND document_id = ?", String.class,
                        citation.chunkId(), citation.documentId());
                validCitations += content.startsWith(citation.quote()) ? 1 : 0;
                repeatedTexts += texts.add(content) ? 0 : 1;
            }
            List<Set<String>> expected = new ArrayList<>();
            query.path("expected").forEach(group -> {
                Set<String> same = new HashSet<>();
                group.forEach(key -> same.add(key.asText()));
                expected.add(same);
            });
            int matched = (int) expected.stream().filter(group -> keys.stream().anyMatch(group::contains)).count();
            groups += expected.size();
            found += matched;
            returned += keys.size();
            if (!expected.isEmpty()) {
                OptionalInt first = OptionalInt.empty();
                for (int i = keys.size() - 1; i >= 0; i--) {
                    String key = keys.get(i);
                    if (expected.stream().anyMatch(group -> group.contains(key))) {
                        first = OptionalInt.of(i + 1);
                    }
                }
                firstHits.add(first);
            }
            boolean rightStatus = reading.status().name().equals(query.path("status").asText());
            statusesRight += rightStatus ? 1 : 0;
            if (query.path("status").asText().equals("CONFLICT")) {
                conflicts++;
                conflictsKept += matched == expected.size() && rightStatus ? 1 : 0;
            }
            if (query.path("status").asText().equals("ABSTAINED")) {
                abstentions++;
                abstentionsRight += rightStatus && keys.isEmpty() ? 1 : 0;
            }
            int[] category = categories.computeIfAbsent(query.path("category").asText(), name -> new int[2]);
            category[0] += matched;
            category[1] += expected.size();
            rows.addObject().put("id", query.path("id").asText()).put("status", reading.status().name())
                    .put("retrieval", reading.retrieval().name()).set("returned", json.valueToTree(keys));
        }
        // invariants of every ranking; of the quality numbers only what the deterministic lexical ranking gained is held
        assertThat(repeatedTexts).as("%s cites a text once", mode).isZero();
        if (mode == Retrieval.LEXICAL) {
            for (String category : List.of("vietnamese", "morphology", "duplicate")) {
                assertThat(categories.get(category)[0]).as(category).isEqualTo(categories.get(category)[1]);
            }
        }
        assertThat(unauthorized).as("%s returns nothing ineligible", mode).isZero();
        assertThat(validCitations).as("%s cites only text that is there", mode).isEqualTo(returned);
        assertThat(statusesRight).as("%s statuses", mode).isEqualTo(queries.size());
        assertThat(conflictsKept).as("%s keeps both sides of a conflict", mode).isEqualTo(conflicts);
        assertThat(abstentionsRight).as("%s abstains", mode).isEqualTo(abstentions);
        micros.sort(Long::compare);
        ObjectNode result = json.createObjectNode().put("recallAt3", ratio(found, groups)).put("precisionAt3", ratio(found, returned))
                .put("meanReciprocalRank", RetrievalMetrics.meanReciprocalRank(firstHits)).put("returnedCitations", returned)
                .put("validCitations", validCitations).put("unauthorizedRetrievals", unauthorized).put("repeatedTexts", repeatedTexts)
                .put("conflictsKept", conflictsKept + "/" + conflicts).put("abstentions", abstentionsRight + "/" + abstentions)
                .put("p50Micros", micros.get((int) Math.ceil(micros.size() * 0.50) - 1))
                .put("p95Micros", micros.get((int) Math.ceil(micros.size() * 0.95) - 1));
        ObjectNode byCategory = result.putObject("recallByCategory");
        categories.forEach((name, counts) -> byCategory.put(name, counts[0] + "/" + counts[1]));
        result.set("queries", rows);
        return result;
    }

    /**
     * The generic plan PostgreSQL makes of each search statement of one read, with no values bound, over a policy corpus of 5 000 more chunks (a table of a few
     * rows is always scanned); the rows are rolled back.
     */
    private JsonNode plans(PolicyKnowledgeStore store, JsonNode query, UUID tenant, Map<String, UUID> projects) throws Exception {
        var counted = QueryCounter.count(() -> read(store, query, tenant, projects));
        JsonNode plans = transactions.execute(status -> {
            status.setRollbackOnly();
            jdbc.update("""
                    INSERT INTO policy_document (marketplace_code, source_file, title, url, fetched_at, version, source_hash, pipeline_version)
                    SELECT 'ETSY', 'plan-filler-' || i, 'Filler', 'https://example.test/', CURRENT_DATE, '1', md5(i::text), 'plan'
                    FROM generate_series(1, 500) i
                    """);
            jdbc.update("""
                    INSERT INTO policy_chunk (document_id, marketplace_code, ordinal, section_path, url, content, content_hash)
                    SELECT d.id, d.marketplace_code, o, 'Filler', d.url, 'Filler text about shipping and returns.', md5(o::text)
                    FROM policy_document d CROSS JOIN generate_series(1, 10) o WHERE d.source_file LIKE 'plan-filler-%'
                    """);
            jdbc.execute("ANALYZE policy_document, policy_chunk, knowledge_chunk_vector");
            return explain(counted.statements());
        });
        jdbc.execute("ANALYZE policy_document, policy_chunk, knowledge_chunk_vector");
        return plans;
    }

    private JsonNode explain(List<String> statements) {
        var plans = json.createArrayNode();
        for (String sql : statements) {
            if (!sql.stripLeading().startsWith("WITH")) {
                continue;
            }
            StringBuilder numbered = new StringBuilder();
            int n = 0;
            for (char c : sql.toCharArray()) {
                if (c == '?') {
                    numbered.append('$').append(++n);
                } else {
                    numbered.append(c);
                }
            }
            String arguments = String.join(", ", Collections.nCopies(n, "NULL"));
            var plan = plans.addArray();
            jdbc.execute((Connection connection) -> {
                try (Statement statement = connection.createStatement()) {
                    statement.execute("SET plan_cache_mode = force_generic_plan");
                    statement.execute("PREPARE knowledge_plan AS " + numbered);
                    try (ResultSet rows = statement.executeQuery("EXPLAIN EXECUTE knowledge_plan(" + arguments + ")")) {
                        while (rows.next()) {
                            plan.add(rows.getString(1));
                        }
                    }
                    statement.execute("DEALLOCATE knowledge_plan");
                    statement.execute("RESET plan_cache_mode");
                }
                return null;
            });
        }
        return plans;
    }

    private static double ratio(int part, int whole) {
        return whole == 0 ? 0 : Math.round(1000.0 * part / whole) / 1000.0;
    }

    private PolicyKnowledgeStore store(Retrieval mode, EmbeddingProvider model) {
        return new PolicyKnowledgeStore(jdbc, transactions, clock, new KnowledgeVectors(jdbc, mode, model, model));
    }

    private UUID tenant() {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO client (id, name) VALUES (?, ?)", id, "kb3-" + id.toString().substring(0, 12));
        return id;
    }

    private UUID project(UUID tenant) {
        UUID id = UUID.randomUUID();
        String name = id.toString().substring(0, 8);
        jdbc.update("INSERT INTO workspace_project (id, client_id, name, code) VALUES (?, ?, ?, ?)", id, tenant, name, name);
        return id;
    }
}
