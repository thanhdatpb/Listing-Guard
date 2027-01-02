package com.thanhdatpb.listingguard.api.policy;

import com.thanhdatpb.listingguard.api.llm.LlmClient;
import com.thanhdatpb.listingguard.api.llm.LlmRuntime;
import com.thanhdatpb.listingguard.api.llm.LlmUnavailableException;
import com.thanhdatpb.listingguard.core.listing.Listing;
import com.thanhdatpb.listingguard.rag.analysis.AnalysisEvidence;
import com.thanhdatpb.listingguard.rag.analysis.PolicyAnalyzer;
import com.thanhdatpb.listingguard.rag.analysis.PolicyAnalyzer.Reason;
import com.thanhdatpb.listingguard.rag.analysis.PolicyAnalyzer.Result;
import com.thanhdatpb.listingguard.rag.llm.LlmProvider;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

/** Optional internal orchestration. No controller or deterministic check depends on this service. */
@Service
@ConditionalOnProperty(prefix = "listing-guard.analyzer", name = "enabled", havingValue = "true")
public class PolicyAnalysisService {
    private static final Logger AUDIT = LoggerFactory.getLogger(LlmClient.AUDIT_LOGGER);
    private final Semaphore permits = new Semaphore(4);
    private final AnalyzerPolicyRetrieval retrieval;
    private final PolicyAnalyzer analyzer;
    private final Clock clock;
    private final LlmProvider provider;
    private final LlmRuntime runtime;

    PolicyAnalysisService(AnalyzerPolicyRetrieval retrieval, LlmProvider provider, Clock clock) {
        this(retrieval, provider, clock, null);
    }

    @Autowired
    public PolicyAnalysisService(AnalyzerPolicyRetrieval retrieval, @Qualifier("policyLlmProvider") LlmProvider provider,
                                 Clock clock, LlmRuntime runtime) {
        this.retrieval = retrieval;
        this.provider = provider;
        this.analyzer = new PolicyAnalyzer(provider);
        this.clock = clock;
        this.runtime = runtime;
    }

    boolean managed() {
        return runtime != null && runtime.enabled();
    }

    public java.util.Optional<String> cacheVersion(String language) {
        return retrieval.currentDescriptor()
                .map(descriptor -> PolicyAnalyzer.analysisVersion(analyzer.describe(retrieval.profile(), descriptor, language)));
    }

    public Result analyze(String marketplace, String language, Listing listing) {
        return analyze(null, marketplace, language, listing, 100);
    }

    Result analyze(UUID client, String marketplace, String language, Listing listing, int dailyLimit) {
        if (!permits.tryAcquire()) {
            return Result.incomplete(Reason.ANALYZER_BUSY);
        }
        var answered = new AtomicReference<LlmRuntime.Receipt>();
        var task = new FutureTask<>(() -> {
            var result = analyzeOnce(marketplace, language, listing, managed()
                    ? new PolicyAnalyzer(runtime.policyProvider(client, provider, dailyLimit, answered::set)) : analyzer);
            // an answer the citation check could not use is not a success of the provider in the ledger
            if (answered.get() != null && (result.reason() == Reason.LLM_INVALID_OUTPUT || result.reason() == Reason.LLM_TRUNCATED
                    || result.reason() == Reason.LLM_REFUSED)) {
                runtime.rejected(answered.get(), "SCHEMA_REJECTED");
            }
            return result;
        });
        Thread.startVirtualThread(() -> {
            try {
                task.run();
            } finally {
                permits.release();
            }
        });
        try {
            return task.get(40, TimeUnit.SECONDS);
        } catch (TimeoutException e) {
            task.cancel(true);
            return Result.incomplete(Reason.ANALYZER_TIMEOUT);
        } catch (InterruptedException e) {
            task.cancel(true);
            Thread.currentThread().interrupt();
            return Result.incomplete(Reason.ANALYZER_TIMEOUT);
        } catch (ExecutionException e) {
            if (e.getCause() instanceof LlmUnavailableException failure) {
                if (failure.reason() == LlmUnavailableException.Reason.QUOTA_EXHAUSTED) {
                    throw failure;
                }
                return Result.incomplete(Reason.LLM_ERROR);
            }
            return Result.incomplete(Reason.RETRIEVAL_FAILED);
        }
    }

    private Result analyzeOnce(String marketplace, String language, Listing listing, PolicyAnalyzer activeAnalyzer) {
        var snapshot = retrieval.retrieve(marketplace, language, listing);
        if (snapshot.status() != AnalyzerPolicyRetrieval.Status.READY) {
            return Result.incomplete(switch (snapshot.status()) {
                case READY -> throw new IllegalStateException("Unexpected ready snapshot");
                case UNSUPPORTED_MARKETPLACE -> Reason.UNSUPPORTED_MARKETPLACE;
                case UNSUPPORTED_LOCALE -> Reason.UNSUPPORTED_LOCALE;
                case INVALID_PROVENANCE -> Reason.INVALID_PROVENANCE;
                case STALE_CORPUS -> Reason.STALE_POLICY_SOURCE;
                case POLICY_VERSION_MISMATCH -> Reason.POLICY_VERSION_MISMATCH;
                case MISSING_CORPUS, EMPTY_CORPUS, NO_USABLE_EVIDENCE -> Reason.NO_POLICY_CONTEXT;
                case RETRIEVAL_TIMEOUT -> Reason.ANALYZER_TIMEOUT;
                case EMBEDDING_NOT_CONFIGURED, CORPUS_MODEL_MISMATCH, CORPUS_PIPELINE_MISMATCH, EMBEDDING_FAILED,
                     RETRIEVAL_ERROR -> Reason.RETRIEVAL_FAILED;
            });
        }
        var evidence = snapshot.evidence().stream().map(row ->
                new AnalysisEvidence(row.chunk(), row.documentId(), row.sourceHash(), row.fetchedAt(), row.sourceLocale())).toList();
        var result = activeAnalyzer.analyze(retrieval.profile(), snapshot.descriptor(), marketplace.toUpperCase(Locale.ROOT),
                language.toLowerCase(Locale.ROOT), listing, evidence, LocalDate.ofInstant(clock.instant(), ZoneOffset.UTC));
        // What the citation check did with the model's answer (ADR-146): reasons and counts, never its text.
        AUDIT.info("llm_output purpose=policy-analysis outcome={} proposed={} kept={}", result.reason(),
                result.verification().proposed(), result.verification().kept());
        return result;
    }
}
