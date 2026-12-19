package com.thanhdatpb.listingguard.api.ads;

import java.math.BigDecimal;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.LocalDate;
import java.util.*;

/** Local plans only. A row's UUID is stable across validations, exports and result uploads. */
public final class AdsModels {
    private AdsModels() {}
    @Schema(name="AdsSpEntity")
    public enum Entity { CAMPAIGN, AD_GROUP, PRODUCT_AD, KEYWORD }
    @Schema(name="AdsSpOperation")
    public enum Operation { CREATE, UPDATE }
    @Schema(name="AdsSpState")
    public enum State { ENABLED, PAUSED, ARCHIVED }
    @Schema(name="AdsSpTargeting")
    public enum Targeting { AUTO, MANUAL }
    @Schema(name="AdsSpStatus")
    public enum Status { DRAFT, EXPORTED }
    @Schema(name="AdsSpLevel")
    public enum Level { FIX, WATCH, OK }
    @Schema(name="AdsSpRow")
    public record Row(UUID id, Entity entity, Operation operation, String campaign, @Schema(nullable=true) String adGroup,
                      @Schema(nullable=true) String sku, @Schema(nullable=true) String keyword, @Schema(nullable=true) String matchType, boolean negative,
                      @Schema(nullable=true) BigDecimal bid, @Schema(nullable=true) BigDecimal budget, @Schema(nullable=true) LocalDate startDate, @Schema(nullable=true) LocalDate endDate,
                      @Schema(nullable=true) Targeting targeting, @Schema(nullable=true) String biddingStrategy, @Schema(nullable=true) State state) {}
    @Schema(name="AdsSpDraft")
    public record Draft(String name, String marketplace, List<Row> rows) {
        public Draft { rows = rows == null ? List.of() : List.copyOf(rows); }
    }
    @Schema(name="AdsSpBatch")
    public record Batch(UUID id, UUID accountId, String name, String marketplace, Status status, long version, List<Row> rows) {}
    @Schema(name="AdsSpFinding")
    public record Finding(@Schema(nullable=true) UUID rowId, Level level, String code, String messageKey, @Schema(nullable=true) String matchedMark) {}
    @Schema(name="AdsSpValidation")
    public record Validation(List<Finding> findings) {
        public boolean blocked() { return findings.stream().anyMatch(f -> f.level() == Level.FIX); }
    }
    @Schema(name="AdsSpLimits")
    public record Limits(String currency, BigDecimal budgetMin, BigDecimal budgetMax, BigDecimal bidMin, BigDecimal bidMax) {}
    @Schema(name="AdsSpPolicy")
    public record Policy(String namingPattern, int maxCampaigns, Level brandKeywordLevel, Map<String, Limits> marketplaces,
                         Set<String> exportRoles) {}
    /** Columns and list values only; uploaded workbooks and performance cells are never stored. */
    @Schema(name="AdsSpTemplate")
    public record Template(List<String> headers, Map<String, Integer> columns, Map<String, Set<String>> validValues, String dialect) {}
    @Schema(name="AdsSpIndexed")
    public record Indexed(Entity entity, boolean negative, String campaign, String adGroup, String keyword, String matchType, String sku,
                          String campaignId, String adGroupId, String entityId, String state) {}
    @Schema(name="AdsSpResultRow")
    public record ResultRow(int fileRow, @Schema(nullable=true) UUID rowId, String code, String message, String resolution) {}
    @Schema(name="AdsSpUploadResult")
    public record UploadResult(UUID id, List<ResultRow> rows) {}
    @Schema(name="AdsSpExported")
    public record Exported(byte[] bytes, int campaigns, int rows) {}
}
