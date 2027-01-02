package com.thanhdatpb.listingguard.api.policy;

import com.thanhdatpb.listingguard.api.trademark.TrademarkCatalogLock;
import com.thanhdatpb.listingguard.api.policy.PolicyKnowledge.Scope;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.CommandLineRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * One-shot job: {@code --spring.profiles.active=ingest} ingests the policy corpus, then the application
 * exits (the profile turns the web server off). A failure makes the process exit with a non-zero code.
 *
 * <p>This is a runner and not an HTTP endpoint on purpose: there is no authentication yet, and ingest is
 * batch work on local files, so exposing it over HTTP would add attack surface for no benefit.
 */
@Component
@Profile("ingest")
public class PolicyIngestRunner implements CommandLineRunner {

    private static final Logger log = LoggerFactory.getLogger(PolicyIngestRunner.class);

    private final PolicyIngestService service;
    private final PolicyProperties properties;
    private final TrademarkCatalogLock lock;

    private final String knowledgeTenant;
    private final String knowledgeProject;
    private final String knowledgeMarketplace;

    public PolicyIngestRunner(PolicyIngestService service, PolicyProperties properties, TrademarkCatalogLock lock,
                              @Value("${listing-guard.knowledge.fixture-tenant:}") String knowledgeTenant,
                              @Value("${listing-guard.knowledge.fixture-project:}") String knowledgeProject,
                              @Value("${listing-guard.knowledge.fixture-marketplace:}") String knowledgeMarketplace) {
        this.service = service;
        this.properties = properties;
        this.lock = lock;
        this.knowledgeTenant = knowledgeTenant;
        this.knowledgeProject = knowledgeProject;
        this.knowledgeMarketplace = knowledgeMarketplace;
    }

    @Override
    public void run(String... args) {
        try (var slot = lock.tryAcquireHeavy(TrademarkCatalogLock.Job.POLICY_INGEST).orElseThrow(
                () -> new IllegalStateException("Heavy job slot busy; retry later."))) {
            var commands = Arrays.stream(args).filter(arg -> arg.startsWith("--knowledge-")).toList();
            if (commands.isEmpty()) {
                ingest();
            } else if (commands.size() == 1) {
                runKnowledge(commands.getFirst());
            } else {
                throw new IllegalArgumentException("Supply exactly one knowledge operation");
            }
        }
    }

    void runKnowledge(String command) {
        if (knowledgeTenant.isBlank()) {
            throw new IllegalStateException("Knowledge fixture operations require an explicit operator tenant");
        }
        var scope = new Scope(UUID.fromString(knowledgeTenant), knowledgeProject.isBlank() ? null : UUID.fromString(knowledgeProject),
                knowledgeMarketplace);
        if (command.startsWith("--knowledge-fixture=")) {
            var result = service.ingestFixture(scope, Path.of(command.substring("--knowledge-fixture=".length())));
            log.info("Knowledge fixture: {} ({} chunks)", result.outcome(), result.chunks());
        } else if (command.startsWith("--knowledge-retire=")) {
            String[] revision = command.substring("--knowledge-retire=".length()).split(":", -1);
            if (revision.length != 2) {
                throw new IllegalArgumentException("Knowledge retirement requires a document key and revision");
            }
            log.info("Knowledge fixture retired: {}", service.retireFixture(scope, revision[0], Integer.parseInt(revision[1])));
        } else if (command.equals("--knowledge-index")) {
            int written = service.indexKnowledge(scope);
            log.info("Knowledge vectors written: {}, still missing: {}", written, service.missingVectors(scope));
        } else {
            throw new IllegalArgumentException("Unknown knowledge operation");
        }
    }

    private void ingest() {
        Path dir = Path.of(properties.dir());
        log.info("Ingesting policies from {}", dir.toAbsolutePath());
        PolicyIngestService.Report report = service.ingest(dir);
        report.documents().forEach(result -> log.info("{} {}/{} ({} chunks)", result.outcome(), result.marketplace(),
                result.file(), result.chunks()));
    }
}
