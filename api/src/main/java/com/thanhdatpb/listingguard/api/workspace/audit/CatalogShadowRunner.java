package com.thanhdatpb.listingguard.api.workspace.audit;

import com.thanhdatpb.listingguard.api.check.NormalizerRegistry;
import com.thanhdatpb.listingguard.api.trademark.CatalogChanges;
import com.thanhdatpb.listingguard.api.trademark.TrademarkCatalogLock;
import com.thanhdatpb.listingguard.api.trademark.TrademarkCatalogRuntime;
import com.thanhdatpb.listingguard.api.trademark.TrademarkRulesets;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccounts;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceListings;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTemplates;
import java.util.List;
import java.util.UUID;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;

/** Explicit, detached operator experiment. No web endpoint, scheduler or production release flag. */
@Component
@Profile("catalog-shadow")
@Order(Ordered.HIGHEST_PRECEDENCE)
class CatalogShadowRunner implements ApplicationRunner {
    private static final List<String> WORKSPACE_WORKERS = List.of("audit", "image-text", "design-objects", "takedowns", "duplicates");
    private static final List<String> ISOLATION_FLAGS = List.of(
            "spring.flyway.enabled",
            "listing-guard.trademark.activation.follow",
            "listing-guard.trademark.tsdr.recheck.enabled",
            "listing-guard.workspace.alerts.email.enabled",
            "listing-guard.workspace.review.email.enabled",
            "listing-guard.workspace.design-check.enabled");

    private final CatalogShadow shadow;
    private final JdbcTemplate jdbc;
    private final Environment environment;

    CatalogShadowRunner(JdbcTemplate jdbc, PlatformTransactionManager transactions, TrademarkCatalogLock lock, CatalogChanges comparisons,
                        TrademarkCatalogRuntime runtime, ListingAuditor auditor, AuditContexts contexts, WorkspaceAccounts accounts,
                        WorkspaceListings listings, WorkspaceTemplates templates, AuditStore store, TrademarkRulesets rulesets,
                        NormalizerRegistry normalizers, Environment environment) {
        String configuration = AuditHasher.analysis(List.of("assets.enabled", "template-requirements.enabled",
                "takedowns.enabled", "audit.clone-leftover").stream()
                .map(key -> key + "=" + environment.getProperty("listing-guard.workspace." + key, "false")).toList());
        this.shadow = new CatalogShadow(jdbc, transactions, lock, comparisons, runtime, auditor, contexts, accounts, listings, templates,
                store, rulesets, normalizers, configuration);
        this.jdbc = jdbc;
        this.environment = environment;
    }

    @Override
    public void run(ApplicationArguments arguments) {
        if (!arguments.containsOption("isolated-preview")
                || !"none".equals(environment.getProperty("spring.main.web-application-type"))
                || WORKSPACE_WORKERS.stream()
                    .anyMatch(worker -> environment.getProperty("listing-guard.workspace." + worker + ".auto-start", Boolean.class, true))
                || ISOLATION_FLAGS.stream().anyMatch(flag -> environment.getProperty(flag, Boolean.class, true))
                || !List.of(environment.getActiveProfiles()).stream().allMatch(p -> "prod".equals(p) || "catalog-shadow".equals(p))) {
            throw new IllegalStateException("Shadow requires an isolated no-web process with background jobs and mail off.");
        }
        if (Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace
                    WHERE n.nspname = ANY(current_schemas(false)) AND c.relkind IN ('r', 'p')
                      AND c.relname NOT IN ('trademark_shadow_run','trademark_shadow_listing','trademark_shadow_alert_preview')
                      AND has_table_privilege(current_user, c.oid, 'INSERT, UPDATE, DELETE, TRUNCATE'))
                """, Boolean.class))) {
            throw new IllegalStateException("Use a database role with write privileges limited to the shadow journal.");
        }
        String batches = value(arguments, "max-batches", "10");
        boolean certifiedLongExact = List.of().equals(arguments.getOptionValues("certified-long-exact"));
        var request = new CatalogShadow.Request(Long.parseLong(value(arguments, "comparison", null)),
                UUID.fromString(value(arguments, "tenant", null)), UUID.fromString(value(arguments, "account", null)),
                value(arguments, "experiment", null), Integer.parseInt(batches), certifiedLongExact);
        boolean status = arguments.containsOption("status");
        var result = status ? shadow.status(request) : shadow.run(request);
        System.out.println(result);
        System.out.printf("candidate_recall=%s finding_recall=%s critical_recall=%s missed_listings=%d missed_findings=%d missed_critical=%d candidate_scan_reduction=%s proposed_fixture_gate=%s%n",
                result.candidateRecall(), result.findingRecall(), result.criticalRecall(), result.affected() - result.foundCandidates(),
                result.findings() - result.foundFindings(), result.critical() - result.foundCritical(), result.scanReduction(), result.proposedGate());
        if (!status && List.of("STALE", "FAILED", "BLOCKED").contains(result.state())) {
            throw new IllegalStateException("Keep the existing full audit. Shadow state: " + result.state());
        }
    }

    private static String value(ApplicationArguments arguments, String name, String fallback) {
        List<String> supplied = arguments.getOptionValues(name);
        if (supplied == null && fallback != null) {
            return fallback;
        }
        if (supplied == null || supplied.size() != 1 || supplied.getFirst().isBlank()) {
            throw new IllegalArgumentException("Supply --" + name + " once.");
        }
        return supplied.getFirst();
    }
}
