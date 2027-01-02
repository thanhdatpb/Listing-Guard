package com.thanhdatpb.listingguard.api.policy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.thanhdatpb.listingguard.api.TestcontainersConfig;
import com.thanhdatpb.listingguard.api.ai.SidecarEmbeddingProvider;
import com.thanhdatpb.listingguard.api.policy.PolicyKnowledge.Approval;
import com.thanhdatpb.listingguard.api.policy.PolicyKnowledge.Disposition;
import com.thanhdatpb.listingguard.api.policy.PolicyKnowledge.Domain;
import com.thanhdatpb.listingguard.api.policy.PolicyKnowledge.Fixture;
import com.thanhdatpb.listingguard.api.policy.PolicyKnowledge.Retrieval;
import com.thanhdatpb.listingguard.api.policy.PolicyKnowledge.Scope;
import com.thanhdatpb.listingguard.api.policy.PolicyKnowledge.Topic;
import com.thanhdatpb.listingguard.api.policy.PolicyKnowledgeStore.Citation;
import com.thanhdatpb.listingguard.api.policy.PolicyKnowledgeStore.Reading;
import com.thanhdatpb.listingguard.api.policy.PolicyKnowledgeStore.Status;
import com.thanhdatpb.listingguard.api.trademark.TrademarkCatalogLock;
import com.thanhdatpb.listingguard.image.sidecar.SidecarClient;
import com.thanhdatpb.listingguard.rag.embedding.EmbeddingException;
import com.thanhdatpb.listingguard.rag.embedding.EmbeddingProvider;
import com.thanhdatpb.listingguard.rag.embedding.HashingEmbeddingProvider;
import com.thanhdatpb.listingguard.rag.eval.RetrievalMetrics;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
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
 * AI-KB02: three rankings over one set of eligibility rules, measured on eval/listing/knowledge/v2. Hashing vectors carry no
 * meaning; {@code -Dlg.knowledge.sidecar=<address of a local AI sidecar>} measures the pinned model instead.
 */
@SpringBootTest
@Import(TestcontainersConfig.class)
class KnowledgeRetrievalModesIntegrationTest {
    private static final Path DATASET = Path.of("..", "eval", "listing", "knowledge", "v2");
    private static final String SIDECAR = System.getProperty("lg.knowledge.sidecar");
    private static final int REPEATS = 5;

    @Autowired PolicyIngestService ingest;
    @Autowired PolicyProperties properties;
    @Autowired PolicyRepository repository;
    @Autowired EmbeddingProvider corpusEmbeddings;
    @Autowired JdbcTemplate jdbc;
    @Autowired TransactionTemplate transactions;
    @Autowired Clock clock;
    @Autowired ObjectMapper json;

    @Test
    void everyModeKeepsEligibilityConflictsAndCitationsAndIsMeasured() throws Exception {
        UUID tenant = tenant();
        UUID otherTenant = tenant();
        UUID otherProject = project(tenant);
        Scope served = new Scope(tenant, null, "ETSY");
        Set<String> ineligible = new HashSet<>();
        for (JsonNode row : json.readTree(DATASET.resolve("documents.json").toFile())) {
            Fixture fixture = json.treeToValue(row.path("fixture"), Fixture.class);
            String where = row.path("where").asText();
            Scope at = switch (where) {
                case "other-tenant" -> new Scope(otherTenant, null, "ETSY");
                case "other-marketplace" -> new Scope(tenant, null, "AMAZON");
                case "other-project" -> new Scope(tenant, otherProject, "ETSY");
                default -> served;
            };
            ingest.ingestFixture(at, fixture);
            if (where.equals("retired")) {
                assertThat(ingest.retireFixture(at, fixture.id(), fixture.version())).isTrue();
            }
            if (!where.equals("served")) {
                ineligible.add(fixture.id());
            }
        }
        EmbeddingProvider model = SIDECAR == null ? new HashingEmbeddingProvider(384)
                : new SidecarEmbeddingProvider(new SidecarClient(SIDECAR, Duration.ofSeconds(2)), Duration.ofSeconds(60));
        var vectors = store(Retrieval.HYBRID, model, model);
        // so that the table size reported below is that of these vectors only
        jdbc.execute("TRUNCATE knowledge_chunk_vector");
        int written = vectors.index(tenant) + vectors.index(otherTenant);
        var report = json.createObjectNode().put("model", model.modelId()).put("vectorsWritten", written)
                .put("semanticQuality", SIDECAR == null ? "UNVERIFIED: hashing vectors carry no meaning"
                        : "measured on synthetic fixtures, not a blind holdout");
        JsonNode queries = json.readTree(DATASET.resolve("queries.json").toFile());
        for (Retrieval mode : Retrieval.values()) {
            report.set(mode.name(), measure(store(mode, model, model), mode, served, queries, ineligible));
        }
        report.set("vectorStorage", json.valueToTree(jdbc.queryForMap("""
                SELECT count(*) AS vectors, sum(pg_column_size(v.*)) AS row_bytes,
                       pg_total_relation_size('knowledge_chunk_vector') AS table_and_index_bytes
                FROM knowledge_chunk_vector v
                JOIN policy_chunk c ON c.id = v.chunk_id JOIN policy_document d ON d.id = c.document_id
                WHERE d.knowledge_client_id IN (?, ?)
                """, tenant, otherTenant)));
        Path dir = Path.of("target", "eval-listing", "knowledge-v2");
        Files.createDirectories(dir);
        json.writerWithDefaultPrettyPrinter().writeValue(dir.resolve("retrieval.json").toFile(), report);
    }

    @Test
    void anUncomparableReadIsLexicalAndVectorsOfTwoModelsAreNeverMixed() {
        Scope scope = new Scope(tenant(), null, "ETSY");
        ingest.ingestFixture(scope, note("first", "Ask for the missing licence before deciding."));
        EmbeddingProvider model = new HashingEmbeddingProvider(384);
        var hybrid = store(Retrieval.HYBRID, model, model);
        assertThat(read(hybrid, scope).retrieval()).isEqualTo(Retrieval.LEXICAL);
        assertThat(hybrid.index(scope.tenant())).isEqualTo(1);
        assertThat(hybrid.index(scope.tenant())).isZero();
        assertThat(read(hybrid, scope).retrieval()).isEqualTo(Retrieval.HYBRID);

        ingest.ingestFixture(scope, note("second", "Check the design brief."));
        assertThat(read(hybrid, scope).retrieval()).isEqualTo(Retrieval.LEXICAL);
        assertThat(hybrid.index(scope.tenant())).isEqualTo(1);

        jdbc.update("""
                UPDATE policy_chunk c SET content = content || ' Changed.',
                       content_hash = encode(sha256(convert_to(content || ' Changed.', 'UTF8')), 'hex')
                FROM policy_document d
                WHERE d.id = c.document_id AND d.knowledge_client_id = ? AND d.knowledge_key = 'first'
                """, scope.tenant());
        assertThat(read(hybrid, scope).retrieval()).isEqualTo(Retrieval.LEXICAL);
        assertThat(hybrid.index(scope.tenant())).isEqualTo(1);
        assertThat(read(hybrid, scope).retrieval()).isEqualTo(Retrieval.HYBRID);

        var other = store(Retrieval.SEMANTIC, new Stub("hashing-other:384"), new Stub("hashing-other:384"));
        assertThat(read(other, scope).retrieval()).isEqualTo(Retrieval.LEXICAL);
        assertThat(other.index(scope.tenant())).isEqualTo(2);
        assertThat(read(other, scope).retrieval()).isEqualTo(Retrieval.SEMANTIC);

        // a question that is not answered: the read is lexical, and the next one does not wait for the same sidecar
        EmbeddingProvider late = mock(EmbeddingProvider.class);
        when(late.dimensions()).thenReturn(384);
        when(late.modelId()).thenReturn(model.modelId());
        when(late.embed(anyString(), any())).thenThrow(new EmbeddingException("The question was not answered in time"));
        var silent = store(Retrieval.HYBRID, late, model);
        assertThat(read(silent, scope).retrieval()).isEqualTo(Retrieval.LEXICAL);
        assertThat(read(silent, scope).status()).isEqualTo(Status.READY);
        verify(late).embed(anyString(), any());

        assertThatThrownBy(() -> hybrid.index(UUID.randomUUID())).hasMessage("Knowledge tenant is unavailable");
        UUID paused = tenant();
        jdbc.update("UPDATE client SET active = FALSE WHERE id = ?", paused);
        assertThatThrownBy(() -> hybrid.index(paused)).hasMessage("Knowledge tenant is unavailable");

        // one chunk longer than the sidecar takes is cut, not refused with the whole run
        Scope wordy = new Scope(tenant(), null, "ETSY");
        ingest.ingestFixture(wordy, note("long", "word ".repeat(1_800)));
        var limited = new Stub(model.modelId());
        assertThat(store(Retrieval.HYBRID, limited, limited).index(wordy.tenant())).isEqualTo(1);

        // a fixture has its vector as soon as it is loaded
        Scope fresh = new Scope(tenant(), null, "ETSY");
        new PolicyIngestService(properties, corpusEmbeddings, repository, transactions, hybrid, json)
                .ingestFixture(fresh, note("loaded", "A synthetic note."));
        assertThat(hybrid.index(fresh.tenant())).isZero();

        EmbeddingProvider untouched = mock(EmbeddingProvider.class);
        when(untouched.dimensions()).thenReturn(384);
        when(untouched.modelId()).thenReturn(model.modelId());
        assertThat(read(store(Retrieval.LEXICAL, untouched, untouched), scope).status()).isEqualTo(Status.READY);
        verify(untouched, never()).embed(anyString(), any());

        var runner = new PolicyIngestRunner(ingest, properties, mock(TrademarkCatalogLock.class), scope.tenant().toString(), "", "ETSY");
        assertThatThrownBy(() -> runner.runKnowledge("--knowledge-index")).hasMessageContaining("AI sidecar");

        for (int i = 0; i < 40; i++) {
            ingest.ingestFixture(scope, note("more-" + i, "Another synthetic note."));
        }
        assertThat(hybrid.index(scope.tenant())).isEqualTo(40);
        Reading crowded = read(hybrid, scope);
        assertThat(crowded.status()).isEqualTo(Status.ABSTAINED);
        assertThat(crowded.retrieval()).isEqualTo(Retrieval.HYBRID);
    }

    @Test
    void aRunThatStopsKeepsItsBatchesAndAQuestionIsEmbeddedOnce() {
        Scope scope = new Scope(tenant(), null, "ETSY");
        for (int i = 0; i < 70; i++) {
            ingest.ingestFixture(scope, note("batch-" + i, "Synthetic note number " + i + "."));
        }
        var hashing = new HashingEmbeddingProvider(384);
        EmbeddingProvider stopping = mock(EmbeddingProvider.class);
        when(stopping.dimensions()).thenReturn(384);
        when(stopping.modelId()).thenReturn(hashing.modelId());
        when(stopping.embed(anyList(), any()))
                .thenAnswer(call -> hashing.embed(call.<List<String>>getArgument(0), call.getArgument(1)))
                .thenThrow(new EmbeddingException("The provider stopped"));
        var first = store(Retrieval.HYBRID, stopping, stopping);

        assertThatThrownBy(() -> first.index(scope.tenant())).hasMessage("The provider stopped");
        assertThat(first.missingVectors(scope.tenant())).isEqualTo(6);
        var second = store(Retrieval.HYBRID, hashing, hashing);
        assertThat(second.index(scope.tenant())).isEqualTo(6);
        assertThat(second.missingVectors(scope.tenant())).isZero();

        EmbeddingProvider asked = mock(EmbeddingProvider.class);
        when(asked.dimensions()).thenReturn(384);
        when(asked.modelId()).thenReturn(hashing.modelId());
        when(asked.embed(anyString(), any())).thenAnswer(call -> hashing.embed(call.<String>getArgument(0), call.getArgument(1)));
        var reading = store(Retrieval.HYBRID, asked, hashing);
        read(reading, scope);
        read(reading, scope);
        verify(asked).embed(anyString(), any());
    }

    private ObjectNode measure(PolicyKnowledgeStore store, Retrieval mode, Scope scope, JsonNode queries, Set<String> ineligible) {
        int expected = 0;
        int returned = 0;
        int correct = 0;
        int unauthorized = 0;
        int validCitations = 0;
        List<OptionalInt> firstHits = new ArrayList<>();
        Set<String> wanted = new HashSet<>();
        Set<String> found = new HashSet<>();
        List<Long> micros = new ArrayList<>();
        var rows = json.createArrayNode();
        for (JsonNode query : queries) {
            Topic topic = Topic.valueOf(query.path("topic").asText());
            String product = query.path("product").asText(null);
            String brand = query.path("brand").asText(null);
            Reading reading = null;
            for (int i = 0; i < REPEATS; i++) {
                long start = System.nanoTime();
                reading = store.read(scope, product, topic, brand);
                micros.add(TimeUnit.NANOSECONDS.toMicros(System.nanoTime() - start));
            }
            // eligibility, conflicts and abstention are the same whatever the ranking
            assertThat(reading.status().name()).as("%s %s", mode, query).isEqualTo(query.path("status").asText());
            if (reading.status() != Status.ABSTAINED) {
                assertThat(reading.retrieval()).isEqualTo(mode);
            }
            var keys = new ArrayList<String>();
            query.path("expected").forEach(key -> keys.add(key.asText()));
            var actual = reading.citations().stream().map(Citation::documentKey).toList();
            unauthorized += (int) actual.stream().filter(ineligible::contains).count();
            var eligible = store.eligible(scope, product, topic, LocalDate.now(clock), PolicyKnowledge.brandKey(brand))
                    .stream().map(chunk -> chunk.reference().documentId()).toList();
            validCitations += (int) reading.citations().stream().filter(c -> eligible.contains(c.documentId())
                    && jdbc.queryForList("SELECT content FROM policy_chunk WHERE id = ? AND document_id = ?", String.class,
                    c.chunkId(), c.documentId()).stream().anyMatch(content -> content.startsWith(c.quote()))).count();
            if (!keys.isEmpty()) {
                OptionalInt first = OptionalInt.empty();
                for (int i = actual.size() - 1; i >= 0; i--) {
                    if (keys.contains(actual.get(i))) {
                        first = OptionalInt.of(i + 1);
                    }
                }
                firstHits.add(first);
            }
            wanted.addAll(keys);
            actual.stream().filter(keys::contains).forEach(found::add);
            expected += keys.size();
            returned += actual.size();
            correct += (int) actual.stream().filter(keys::contains).count();
            rows.addObject().put("topic", topic.name()).put("product", product).put("status", reading.status().name())
                    .set("returned", json.valueToTree(actual));
        }
        assertThat(unauthorized).as("%s returns nothing ineligible", mode).isZero();
        assertThat(validCitations).as("%s cites only what it may", mode).isEqualTo(returned);
        micros.sort(Long::compare);
        ObjectNode result = json.createObjectNode().put("recallAt3", (double) correct / expected)
                .put("precisionAt3", (double) correct / returned)
                .put("meanReciprocalRank", RetrievalMetrics.meanReciprocalRank(firstHits))
                .put("relevantSourceCoverage", (double) found.size() / wanted.size())
                .put("statusesAsExpected", queries.size()).put("unauthorizedRetrievals", unauthorized)
                .put("validCitations", validCitations).put("returnedCitations", returned)
                .put("p50Micros", micros.get((int) Math.ceil(micros.size() * 0.50) - 1))
                .put("p95Micros", micros.get((int) Math.ceil(micros.size() * 0.95) - 1));
        result.set("queries", rows);
        return result;
    }

    private PolicyKnowledgeStore store(Retrieval mode, EmbeddingProvider questions, EmbeddingProvider documents) {
        return new PolicyKnowledgeStore(jdbc, transactions, clock, new KnowledgeVectors(jdbc, mode, questions, documents));
    }

    private static Reading read(PolicyKnowledgeStore store, Scope scope) {
        return store.read(scope, null, Topic.EVIDENCE_GAP);
    }

    private static Fixture note(String key, String text) {
        return new Fixture(key, 1, "Synthetic note", Domain.INTERNAL_SOP, Topic.EVIDENCE_GAP, null, Approval.APPROVED,
                "fixture-reviewer", LocalDate.of(2025, 1, 1), null, Disposition.CHECK, text, null);
    }

    private UUID tenant() {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO client (id, name) VALUES (?, ?)", id, "kb2-" + id.toString().substring(0, 12));
        return id;
    }

    private UUID project(UUID tenant) {
        UUID id = UUID.randomUUID();
        String name = id.toString().substring(0, 8);
        jdbc.update("INSERT INTO workspace_project (id, client_id, name, code) VALUES (?, ?, ?, ?)", id, tenant, name, name);
        return id;
    }

    /** The hashing model under a given name, with the input limit of the sidecar. */
    private record Stub(String modelId) implements EmbeddingProvider {
        @Override
        public int dimensions() {
            return 384;
        }

        @Override
        public List<float[]> embed(List<String> texts, Kind kind) {
            assertThat(texts).allMatch(text -> text.codePointCount(0, text.length()) <= SidecarEmbeddingProvider.MAX_TEXT_CHARS);
            return new HashingEmbeddingProvider(384).embed(texts, kind);
        }
    }
}
