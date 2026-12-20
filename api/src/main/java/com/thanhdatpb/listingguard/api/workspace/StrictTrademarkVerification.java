package com.thanhdatpb.listingguard.api.workspace;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.thanhdatpb.listingguard.api.trademark.TrademarkCatalogRuntime;
import com.thanhdatpb.listingguard.api.workspace.ListingStatusService.Block;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceListings.CustomizationRow;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Template;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditContexts;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditHasher;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditModels.StoredAudit;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditTypes.State;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditTypes.TrademarkReason;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditWorker;
import com.thanhdatpb.listingguard.api.workspace.design.DesignReviews;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectSettings;
import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** Resolves project policy and verification evidence for the shared workspace gate. */
@Component
@ConditionalOnProperty(prefix = "listing-guard.workspace", name = "enabled", havingValue = "true")
public class StrictTrademarkVerification {

    private record Policy(UUID projectId, String marketplace, String revision) {}
    private record Scope(UUID projectId, String marketplace) {}
    private record Evidence(String key, java.time.Instant auditedAt, boolean pending, boolean failed) {}

    public record Context(String catalogVersion, String watchlistVersion, String key) {}
    public record AuditInput(boolean required, Context context) {}

    record Batch(Map<UUID, Context> contexts, Collection<UUID> requiredAccounts,
                        Map<UUID, String> expectedKeys, Map<UUID, Evidence> evidence, boolean auditAvailable,
                        Collection<UUID> designAccounts, Map<UUID, DesignReviews.Design> designs) {

        static Batch legacy() {
            return new Batch(Map.of(), List.of(), Map.of(), Map.of(), false, List.of(), Map.of());
        }

        /** What the project's policy on the printed design holds against the listing (ADR-107), or null. */
        Block design(Listing listing) {
            if (!designAccounts.contains(listing.accountId())) {
                return null;
            }
            DesignReviews.Design design = designs.get(listing.id());
            if (design == null || !design.stated()) {
                return Block.DESIGN_TEXT_MISSING;
            }
            return switch (design.state()) {
                case CONFIRMED -> null;
                case CHANGED -> Block.DESIGN_CHANGED;
                case NOT_REVIEWED -> Block.DESIGN_UNCONFIRMED;
            };
        }

        boolean required(UUID accountId) {
            return requiredAccounts.contains(accountId);
        }

        Block block(Listing listing, StoredAudit audit, boolean current) {
            if (!required(listing.accountId())) {
                return null;
            }
            if (!auditAvailable) {
                return Block.TRADEMARK_SERVICE_UNAVAILABLE;
            }
            Evidence observed = evidence.get(listing.id());
            if (observed != null && observed.pending()) {
                return Block.TRADEMARK_PENDING;
            }
            if (audit == null) {
                return Block.TRADEMARK_UNCHECKED;
            }
            if (!current) {
                return Block.TRADEMARK_CONTENT_CHANGED;
            }
            if (observed != null && observed.failed()) {
                return Block.TRADEMARK_UNVERIFIED;
            }
            if (audit.trademarkReason() == TrademarkReason.WATCHLIST_ONLY) {
                return Block.TRADEMARK_WATCHLIST_ONLY;
            }
            if (audit.trademarkReason() == TrademarkReason.NOT_CONFIGURED) {
                return Block.TRADEMARK_CATALOG_UNAVAILABLE;
            }
            if (audit.trademarkReason() == TrademarkReason.UNAVAILABLE) {
                return Block.TRADEMARK_SERVICE_UNAVAILABLE;
            }
            Context context = contexts.get(listing.accountId());
            if (context == null) {
                return Block.TRADEMARK_CATALOG_UNAVAILABLE;
            }
            if (audit.state() == State.INCOMPLETE || !audit.trademarkRan() || audit.trademarkReason() != TrademarkReason.RAN
                    || audit.trademarkAnalysis() == null || audit.rulesAnalysis() == null) {
                return Block.TRADEMARK_UNVERIFIED;
            }
            if (!Objects.equals(audit.catalogVersion(), context.catalogVersion())) {
                return Block.TRADEMARK_CATALOG_CHANGED;
            }
            if (observed == null || observed.key() == null || !Objects.equals(observed.auditedAt(), audit.auditedAt())
                    || !Objects.equals(observed.key(), expectedKeys.get(listing.id()))) {
                return Block.TRADEMARK_UNVERIFIED;
            }
            return null;
        }
    }

    private final JdbcTemplate jdbc;
    private final TrademarkCatalogRuntime catalog;
    private final ObjectProvider<AuditContexts> auditContexts;
    private final ObjectProvider<AuditWorker> workers;
    private final WorkspaceListings listings;
    private final WorkspaceTemplates templates;
    private final ObjectMapper mapper;
    private final DesignReviews designReviews;

    public StrictTrademarkVerification(JdbcTemplate jdbc, TrademarkCatalogRuntime catalog, ObjectProvider<AuditContexts> auditContexts,
                                       ObjectProvider<AuditWorker> workers,
                                       WorkspaceListings listings, WorkspaceTemplates templates, ObjectMapper mapper, DesignReviews designReviews) {
        this.designReviews = designReviews;
        this.jdbc = jdbc;
        this.catalog = catalog;
        this.auditContexts = auditContexts;
        this.workers = workers;
        this.listings = listings;
        this.templates = templates;
        this.mapper = mapper;
    }

    /** Serialize project setting updates with publication for these accounts only. */
    public void lockPolicies(UUID clientId, Collection<UUID> accounts) {
        if (accounts.isEmpty()) {
            return;
        }
        jdbc.query("""
                SELECT id FROM workspace_account
                WHERE client_id = ? AND id = ANY (?) ORDER BY id FOR SHARE
                """, ps -> {
            ps.setObject(1, clientId);
            ps.setArray(2, ps.getConnection().createArrayOf("uuid", accounts.toArray()));
        }, (org.springframework.jdbc.core.RowCallbackHandler) rs -> {});
        jdbc.query("""
                SELECT p.id FROM workspace_project p
                WHERE p.client_id = ? AND EXISTS (
                    SELECT 1 FROM workspace_account a WHERE a.client_id = p.client_id
                      AND a.project_id = p.id AND a.id = ANY (?)
                )
                ORDER BY p.id FOR SHARE
                """, ps -> {
            ps.setObject(1, clientId);
            ps.setArray(2, ps.getConnection().createArrayOf("uuid", accounts.toArray()));
        }, (org.springframework.jdbc.core.RowCallbackHandler) rs -> {});
    }

    /** Hold the listing rows while a strict export renders. Image/OCR changes update those same rows. */
    public void lockExportRows(UUID clientId, UUID accountId, Collection<UUID> ids) {
        if (ids.isEmpty() || publicationPolicies(clientId, List.of(accountId)).isEmpty()) {
            return;
        }
        jdbc.query("""
                SELECT id FROM workspace_listing
                WHERE client_id = ? AND account_id = ? AND id = ANY (?) AND deleted_at IS NULL
                ORDER BY id FOR UPDATE
                """, ps -> {
            ps.setObject(1, clientId);
            ps.setObject(2, accountId);
            ps.setArray(3, ps.getConnection().createArrayOf("uuid", ids.toArray()));
        }, (org.springframework.jdbc.core.RowCallbackHandler) rs -> {});
    }

    public boolean required(UUID clientId, UUID accountId) {
        return !policies(clientId, List.of(accountId)).isEmpty();
    }

    private Map<UUID, Policy> policies(UUID clientId, Collection<UUID> accounts) {
        return publicationPolicies(clientId, accounts).trademark();
    }

    /** The accounts whose project asks for something before publication: the complete trademark check, or a human look at the design. */
    private record Publication(Map<UUID, Policy> trademark, Set<UUID> design) {
        boolean isEmpty() {
            return trademark.isEmpty() && design.isEmpty();
        }
    }

    private Publication publicationPolicies(UUID clientId, Collection<UUID> accounts) {
        Map<UUID, Policy> trademark = new HashMap<>();
        Set<UUID> design = new HashSet<>();
        if (accounts.isEmpty()) {
            return new Publication(trademark, design);
        }
        jdbc.query("""
                SELECT a.id, a.project_id, a.marketplace, s.updated_at, s.setting_key
                FROM workspace_account a JOIN workspace_project_setting s
                  ON s.client_id = a.client_id AND s.project_id = a.project_id
                WHERE a.client_id = ? AND a.id = ANY (?)
                  AND (s.setting_key = ? AND s.setting_value <> ? OR s.setting_key = ? AND s.setting_value <> ?)
                """, ps -> {
            ps.setObject(1, clientId);
            ps.setArray(2, ps.getConnection().createArrayOf("uuid", accounts.toArray()));
            ps.setString(3, ProjectSettings.TRADEMARK_VERIFICATION);
            ps.setString(4, ProjectSettings.TrademarkVerification.LEGACY.name());
            ps.setString(5, ProjectSettings.DESIGN_REVIEW);
            ps.setString(6, ProjectSettings.DesignReview.OFF.name());
        }, (org.springframework.jdbc.core.RowCallbackHandler) rs -> {
            UUID account = rs.getObject("id", UUID.class);
            if (ProjectSettings.DESIGN_REVIEW.equals(rs.getString("setting_key"))) {
                design.add(account);
            } else {
                trademark.put(account, new Policy(rs.getObject("project_id", UUID.class),
                        rs.getString("marketplace"), rs.getObject("updated_at", OffsetDateTime.class).toInstant().toString()));
            }
        });
        return new Publication(trademark, design);
    }

    private Context context(UUID clientId, Policy policy, AuditContexts.Context context, String generation) {
        if (generation == null || context.catalogVersion() == null || catalog.demoStatus(clientId).isPresent()
                || !Objects.equals(policy.projectId(), context.projectId())) {
            return null;
        }
        return new Context(context.catalogVersion(), context.watchlistVersion(),
                AuditHasher.analysis(List.of("catalog-verification-v1", generation, context.key(), policy.projectId().toString(), policy.revision())));
    }

    private String generation() {
        try {
            return catalog.verificationGeneration().orElse(null);
        } catch (org.springframework.dao.DataAccessException unavailable) {
            return null;
        }
    }

    public AuditInput auditInput(UUID clientId, UUID accountId, AuditContexts.Context context) {
        Policy policy = policies(clientId, List.of(accountId)).get(accountId);
        return policy == null ? new AuditInput(false, null) : new AuditInput(true, context(clientId, policy, context, generation()));
    }

    public CustomizationRow customization(Listing listing) {
        return listings.customizationRows(listing.clientId(), listing.accountId(), List.of(listing.sku())).get(listing.sku());
    }

    public String key(Context context, Listing listing, Template template, CustomizationRow custom) {
        String customInput = custom == null ? "" : custom.templateId() + ":" + AuditHasher.input(mapper.valueToTree(custom.data()));
        return AuditHasher.analysis(List.of(context.key(), listing.contentHash(), template.id().toString(),
                AuditHasher.input(mapper.valueToTree(template.mapping())), customInput));
    }

    public Batch read(UUID clientId, Collection<Listing> rows, boolean auditAvailable) {
        Map<UUID, List<Listing>> byAccount = rows.stream().collect(Collectors.groupingBy(Listing::accountId));
        Publication publication = publicationPolicies(clientId, byAccount.keySet());
        if (publication.isEmpty()) {
            return Batch.legacy();
        }
        Map<UUID, Policy> policies = publication.trademark();
        Map<UUID, DesignReviews.Design> designs = designReviews.read(clientId,
                rows.stream().filter(row -> publication.design().contains(row.accountId())).toList());
        Map<UUID, Context> contexts = new HashMap<>();
        Map<UUID, String> keys = new HashMap<>();
        AuditContexts source = auditContexts.getIfAvailable();
        AuditWorker worker = workers.getIfAvailable();
        boolean backgroundAvailable = auditAvailable && source != null && worker != null && worker.backgroundAvailable();
        String generation = backgroundAvailable && !policies.isEmpty() ? generation() : null;
        if (generation != null) {
            Map<UUID, Template> byTemplate = new HashMap<>();
            Map<Scope, AuditContexts.Context> byScope = new HashMap<>();
            policies.forEach((account, policy) -> {
                AuditContexts.Context current = byScope.computeIfAbsent(new Scope(policy.projectId(), policy.marketplace()),
                        scope -> source.of(clientId, scope.marketplace(), scope.projectId()));
                Context context = context(clientId, policy, current, generation);
                if (context != null) {
                    contexts.put(account, context);
                    List<Listing> members = byAccount.get(account);
                    Map<String, CustomizationRow> custom = "AMAZON".equals(policy.marketplace())
                            ? listings.customizationRows(clientId, account, members.stream().map(Listing::sku).toList()) : Map.of();
                    for (Listing row : members) {
                        Template template = byTemplate.computeIfAbsent(row.templateId(), id -> templates.find(clientId, id).orElse(null));
                        if (template != null) {
                            keys.put(row.id(), key(context, row, template, custom.get(row.sku())));
                        }
                    }
                }
            });
        }
        Map<UUID, Evidence> evidence = backgroundAvailable && !policies.isEmpty() ? evidence(clientId, rows.stream()
                .filter(row -> policies.containsKey(row.accountId())).map(Listing::id).toList()) : Map.of();
        return new Batch(contexts, policies.keySet(), keys, evidence, backgroundAvailable, publication.design(), designs);
    }

    private Map<UUID, Evidence> evidence(UUID clientId, List<UUID> ids) {
        Map<UUID, Evidence> result = new HashMap<>();
        jdbc.query("""
                SELECT l.id, a.trademark_verification_key, a.audited_at,
                    EXISTS (SELECT 1 FROM workspace_audit_run r
                        WHERE r.client_id = l.client_id AND r.account_id = l.account_id
                          AND r.status IN ('QUEUED', 'RUNNING')
                          AND (r.listing_ids IS NULL OR l.id = ANY(r.listing_ids))) AS pending,
                    EXISTS (SELECT 1 FROM workspace_audit_run r
                        WHERE r.client_id = l.client_id AND r.account_id = l.account_id
                          AND r.status = 'FAILED' AND (r.created_at >= a.audited_at OR r.id = a.run_id)
                          AND (r.listing_ids IS NULL OR l.id = ANY(r.listing_ids))) AS failed
                FROM workspace_listing l
                LEFT JOIN workspace_listing_audit a ON a.client_id = l.client_id AND a.listing_id = l.id
                WHERE l.client_id = ? AND l.id = ANY (?)
                """, ps -> {
            ps.setObject(1, clientId);
            ps.setArray(2, ps.getConnection().createArrayOf("uuid", ids.toArray()));
        }, rs -> {
            OffsetDateTime auditedAt = rs.getObject("audited_at", OffsetDateTime.class);
            result.put(rs.getObject("id", UUID.class), new Evidence(rs.getString("trademark_verification_key"),
                    auditedAt == null ? null : auditedAt.toInstant(), rs.getBoolean("pending"), rs.getBoolean("failed")));
        });
        return result;
    }
}
