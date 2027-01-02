package com.thanhdatpb.listingguard.api.policy;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.thanhdatpb.listingguard.api.policy.PolicyKnowledge.Fixture;
import com.thanhdatpb.listingguard.api.policy.PolicyKnowledge.Scope;
import com.thanhdatpb.listingguard.rag.embedding.DisabledEmbeddingProvider;
import com.thanhdatpb.listingguard.rag.embedding.HashingEmbeddingProvider;
import com.thanhdatpb.listingguard.rag.embedding.EmbeddingProvider;
import com.thanhdatpb.listingguard.rag.policy.ParsedPolicy;
import com.thanhdatpb.listingguard.rag.policy.PolicyChunk;
import com.thanhdatpb.listingguard.rag.policy.PolicyChunker;
import com.thanhdatpb.listingguard.rag.policy.PolicyManifest;
import com.thanhdatpb.listingguard.rag.policy.PolicyManifestLoader;
import com.thanhdatpb.listingguard.rag.policy.PolicyParseException;
import com.thanhdatpb.listingguard.rag.policy.PolicyParser;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Loads the policy corpus from disk into the database. Reads only local files (no network except the
 * embedding backend), and is idempotent: a document whose file, manifest entry and pipeline are unchanged
 * is skipped, a changed document gets its chunks replaced, and a document removed from the manifest is deleted.
 */
@Service
public class PolicyIngestService {

    private static final Logger log = LoggerFactory.getLogger(PolicyIngestService.class);

    /** Separates the chunking settings from the embedding model id in a stored {@code pipeline_version}. */
    static final String MODEL_SEPARATOR = "|";

    public enum Outcome {
        INGESTED,
        UNCHANGED,
        PRUNED
    }

    public record DocumentResult(String marketplace, String file, Outcome outcome, int chunks) {
    }

    public record Report(List<DocumentResult> documents) {

        public long count(Outcome outcome) {
            return documents.stream().filter(result -> result.outcome() == outcome).count();
        }
    }

    private record Pending(PolicyManifest.Entry entry, String sourceHash, List<PolicyChunk> chunks) {
    }

    private static final int MAX_FIXTURE_BYTES = 24_000;
    private static final int MAX_FIXTURE_CHUNKS = 32;
    private static final int VECTOR_DIMENSIONS = 768;

    private final PolicyProperties properties;
    private final EmbeddingProvider embeddings;
    private final PolicyRepository repository;
    private final TransactionTemplate transactions;
    private final PolicyKnowledgeStore knowledge;
    private final ObjectMapper fixtureJson;

    public PolicyIngestService(PolicyProperties properties, EmbeddingProvider embeddings, PolicyRepository repository,
                               TransactionTemplate transactions, PolicyKnowledgeStore knowledge, ObjectMapper mapper) {
        this.properties = properties;
        this.embeddings = embeddings;
        this.repository = repository;
        this.transactions = transactions;
        this.knowledge = knowledge;
        this.fixtureJson = mapper.copy().enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
                .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, DeserializationFeature.FAIL_ON_TRAILING_TOKENS,
                        DeserializationFeature.FAIL_ON_NUMBERS_FOR_ENUMS);
    }

    /**
     * Fails first when no embedding provider is selected. Everything else that can be checked without the embedding
     * backend (files exist, pages parse, versions match, content is not empty) is checked for all documents first,
     * so a bad file fails the run before any change.
     */
    public Report ingest(Path policiesDir) {
        DisabledEmbeddingProvider.requireConfigured(embeddings);
        PolicyManifest manifest = PolicyManifestLoader.load(policiesDir.resolve("manifest.yaml"));
        PolicyChunker chunker = new PolicyChunker(properties.chunkerConfig());
        String pipelineVersion = pipelineVersion();

        List<DocumentResult> results = new ArrayList<>();
        List<Pending> pending = new ArrayList<>();
        for (PolicyManifest.Entry entry : manifest.documents()) {
            Path file = policiesDir.resolve("raw").resolve(entry.marketplace().toLowerCase(Locale.ROOT)).resolve(entry.file());
            byte[] bytes = read(file);
            String sourceHash = sha256(bytes);

            Optional<PolicyRepository.DocumentState> stored = repository.findDocument(entry.marketplace(), entry.file());
            if (stored.isPresent() && isCurrent(stored.get(), entry, sourceHash, pipelineVersion)) {
                if (!stored.get().fetchedAt().equals(entry.fetchedAt())) {
                    repository.updateFetchedAt(stored.get().id(), entry.fetchedAt());
                }
                results.add(new DocumentResult(entry.marketplace(), entry.file(), Outcome.UNCHANGED, repository.countChunks(stored.get().id())));
                continue;
            }

            ParsedPolicy parsed = PolicyParser.forFile(entry.file()).parse(bytes);
            if (parsed.lastUpdated() != null && !parsed.lastUpdated().toString().equals(entry.version())) {
                throw new PolicyParseException(entry.file() + ": manifest version " + entry.version()
                        + " does not match the page's 'Last updated' date " + parsed.lastUpdated()
                        + ". Update the manifest, or save the current page.");
            }
            List<PolicyChunk> chunks = chunker.chunk(entry.title(), parsed);
            if (chunks.isEmpty()) {
                throw new PolicyParseException(entry.file() + ": no content could be extracted; is the saved page complete?");
            }
            pending.add(new Pending(entry, sourceHash, chunks));
        }

        for (Pending document : pending) {
            results.add(store(document, pipelineVersion));
        }
        results.addAll(prune(manifest));
        log.info("Policy ingest done: {} ingested, {} unchanged, {} pruned", countOf(results, Outcome.INGESTED),
                countOf(results, Outcome.UNCHANGED), countOf(results, Outcome.PRUNED));
        return new Report(results);
    }

    DocumentResult ingestFixture(Scope scope, Path file) {
        Fixture fixture;
        try (var input = Files.newInputStream(file)) {
            byte[] bytes = input.readNBytes(MAX_FIXTURE_BYTES + 1);
            if (bytes.length > MAX_FIXTURE_BYTES) {
                throw new IllegalArgumentException("Knowledge fixture is too large");
            }
            fixture = fixtureJson.readValue(bytes, Fixture.class);
        } catch (IOException e) {
            throw new IllegalArgumentException("Cannot read knowledge fixture");
        }
        return ingestFixture(scope, fixture);
    }

    DocumentResult ingestFixture(Scope scope, Fixture input) {
        Fixture fixture = Objects.requireNonNull(input).normalized();
        String hash;
        try {
            hash = sha256(fixtureJson.writeValueAsBytes(fixture));
        } catch (IOException e) {
            throw new IllegalStateException("Cannot checksum knowledge fixture");
        }
        String file = "kb:" + sha256((scope.tenant() + "/" + scope.project() + "/" + scope.marketplace() + "/"
                + fixture.id() + "/" + fixture.version()).getBytes(StandardCharsets.UTF_8));
        var existing = knowledge.existing(scope, fixture);
        if (existing != null) {
            return replay(scope, fixture, hash, existing);
        }
        if (!(embeddings instanceof DisabledEmbeddingProvider || embeddings instanceof HashingEmbeddingProvider)) {
            throw new IllegalStateException("Knowledge fixtures require the none or hashing embedding provider");
        }
        List<PolicyChunk> chunks = new PolicyChunker(properties.chunkerConfig()).chunk(fixture.title(), fixture.parsed());
        if (chunks.isEmpty() || chunks.size() > MAX_FIXTURE_CHUNKS) {
            throw new IllegalArgumentException("Invalid knowledge chunk count");
        }
        List<float[]> vectors = embeddings instanceof DisabledEmbeddingProvider ? null : embedChunks(chunks);
        var rows = rows(chunks, fixture.sourceReference(), vectors);
        DocumentResult result = transactions.execute(ignored -> {
            knowledge.lockActiveTenant(scope);
            var concurrent = knowledge.existing(scope, fixture);
            if (concurrent != null) {
                return replay(scope, fixture, hash, concurrent);
            }
            long id = knowledge.insert(scope, fixture, file, hash, pipelineVersion());
            repository.replaceChunks(id, scope.marketplace(), rows);
            return new DocumentResult(scope.marketplace(), fixture.id(), Outcome.INGESTED, rows.size());
        });
        // after the commit, so no database transaction waits for the sidecar
        knowledge.indexQuietly(scope.tenant());
        return result;
    }

    boolean retireFixture(Scope scope, String key, int version) {
        return knowledge.retire(scope, key, version);
    }

    int indexKnowledge(Scope scope) {
        return knowledge.index(scope.tenant());
    }

    int missingVectors(Scope scope) {
        return knowledge.missingVectors(scope.tenant());
    }

    private DocumentResult replay(Scope scope, Fixture fixture, String hash, PolicyKnowledgeStore.Revision existing) {
        if (!hash.equals(existing.hash())) {
            throw new IllegalArgumentException("Knowledge revisions are immutable; submit a new version");
        }
        return new DocumentResult(scope.marketplace(), fixture.id(), Outcome.UNCHANGED, repository.countChunks(existing.id()));
    }

    private List<float[]> embedChunks(List<PolicyChunk> chunks) {
        List<float[]> vectors = embeddings.embed(chunks.stream().map(PolicyChunk::embeddingText).toList(),
                EmbeddingProvider.Kind.DOCUMENT);
        validateVectors(vectors, chunks.size());
        return vectors;
    }

    static void validateVectors(List<float[]> vectors, int count) {
        if (vectors == null || vectors.size() != count) {
            throw new IllegalArgumentException("Invalid policy embedding count");
        }
        for (float[] vector : vectors) {
            if (vector == null || vector.length != VECTOR_DIMENSIONS) {
                throw new IllegalArgumentException("Invalid policy embedding dimensions");
            }
            for (float value : vector) {
                if (!Float.isFinite(value)) {
                    throw new IllegalArgumentException("Invalid policy embedding value");
                }
            }
        }
    }

    private DocumentResult store(Pending document, String pipelineVersion) {
        PolicyManifest.Entry entry = document.entry();
        List<PolicyRepository.NewChunk> rows = rows(document.chunks(), entry.url(), embedChunks(document.chunks()));
        transactions.executeWithoutResult(status -> {
            long id = repository.upsertDocument(entry, document.sourceHash(), pipelineVersion);
            repository.replaceChunks(id, entry.marketplace(), rows);
        });
        log.info("Ingested {} ({} chunks)", entry.file(), rows.size());
        return new DocumentResult(entry.marketplace(), entry.file(), Outcome.INGESTED, rows.size());
    }

    private static List<PolicyRepository.NewChunk> rows(List<PolicyChunk> chunks, String source, List<float[]> vectors) {
        List<PolicyRepository.NewChunk> rows = new ArrayList<>(chunks.size());
        for (int i = 0; i < chunks.size(); i++) {
            PolicyChunk chunk = chunks.get(i);
            String url = chunk.anchor() == null ? source : source + "#" + chunk.anchor();
            rows.add(new PolicyRepository.NewChunk(chunk.ordinal(), chunk.sectionPath(), url, chunk.content(),
                    chunk.contentHash(), chunk.metadata(), vectors == null ? null : vectors.get(i)));
        }
        return rows;
    }

    /** Deletes stored documents that the manifest no longer lists. A marketplace absent from the manifest is left alone. */
    private List<DocumentResult> prune(PolicyManifest manifest) {
        Set<String> marketplaces = new LinkedHashSet<>();
        manifest.documents().forEach(entry -> marketplaces.add(entry.marketplace()));
        List<DocumentResult> pruned = new ArrayList<>();
        for (String marketplace : marketplaces) {
            Set<String> listed = new LinkedHashSet<>();
            manifest.documents().stream().filter(entry -> entry.marketplace().equals(marketplace)).forEach(entry -> listed.add(entry.file()));
            for (String stored : repository.documentFiles(marketplace)) {
                if (!listed.contains(stored)) {
                    repository.deleteDocument(marketplace, stored);
                    pruned.add(new DocumentResult(marketplace, stored, Outcome.PRUNED, 0));
                    log.info("Pruned {}/{}: not in the manifest any more", marketplace, stored);
                }
            }
        }
        return pruned;
    }

    private boolean isCurrent(PolicyRepository.DocumentState stored, PolicyManifest.Entry entry, String sourceHash, String pipelineVersion) {
        return stored.sourceHash().equals(sourceHash)
                && stored.pipelineVersion().equals(pipelineVersion)
                && stored.title().equals(entry.title())
                && stored.url().equals(entry.url())
                && stored.version().equals(entry.version());
    }

    /** Anything that changes chunk boundaries or vectors changes this, so stored documents get redone. */
    String pipelineVersion() {
        return pipelineVersion(properties.chunking(), embeddings.modelId());
    }

    static String pipelineVersion(PolicyProperties.Chunking chunking, String modelId) {
        return PolicyChunker.VERSION + "|" + chunking.maxChars() + "/" + chunking.minChars() + MODEL_SEPARATOR + modelId;
    }

    /** True when a stored {@code pipeline_version} was built with this embedding model (it always ends with it). */
    static boolean embeddedWith(String storedPipelineVersion, String modelId) {
        return storedPipelineVersion.endsWith(MODEL_SEPARATOR + modelId);
    }

    private static byte[] read(Path file) {
        try {
            return Files.readAllBytes(file);
        } catch (IOException e) {
            throw new PolicyParseException("File listed in the manifest cannot be read: " + file, e);
        }
    }

    private static long countOf(List<DocumentResult> results, Outcome outcome) {
        return results.stream().filter(result -> result.outcome() == outcome).count();
    }

    static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 not available", e);
        }
    }
}
