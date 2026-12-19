package com.thanhdatpb.listingguard.api.ads;

import java.math.BigDecimal;
import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.time.LocalDate;
import java.util.*;

/** Local plans only. A row's UUID is stable across validations, exports and result uploads. */
public final class AdsModels {
    private AdsModels() {}
    @Schema(name="AdsSpEntity")
    public enum Entity { CAMPAIGN, AD_GROUP, PRODUCT_AD, KEYWORD, TARGET }
    /** A batch, its template and its entity index belong to one ad product (ADR-102). */
    @Schema(name="AdsSpProduct")
    public enum Product { SP, SB, SD }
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
    /** Who besides ADMIN may work on ads (ADR-100): the roles of the account's project, or nobody. */
    @Schema(name="AdsSpRoleMapping")
    public enum RoleMapping { PROJECT_ROLES, ADMIN_ONLY }
    /** The three bid levels Amazon suggests for a keyword. */
    @Schema(name="AdsSpBidLevel")
    public enum BidLevel { LOW, SUGGESTED, HIGH }
    /** Whether a SKU of an account may be in a product ad, and if not, why. */
    @Schema(name="AdsSpSkuState")
    public enum SkuState { OK, NOT_FOUND, OTHER_ACCOUNT, PARENT, NOT_LIVE, UNCHECKED, NOT_CLEAN }
    /** What the listing's stored check says: the three levels, and "not checked". */
    @Schema(name="AdsSpRisk")
    public enum Risk { FIX, WATCH, OK, UNCHECKED }
    public record Sku(SkuState state, Risk risk, boolean live) {
        public boolean usable() { return state == SkuState.OK; }
    }
    @Schema(name="AdsSpRow")
    public record Row(UUID id, Entity entity, Operation operation, String campaign, @Schema(nullable=true) String adGroup,
                      @Schema(nullable=true) String sku, @Schema(nullable=true) String keyword, @Schema(nullable=true) String matchType, boolean negative,
                      @Schema(nullable=true) BigDecimal bid, @Schema(nullable=true) BigDecimal budget, @Schema(nullable=true) LocalDate startDate, @Schema(nullable=true) LocalDate endDate,
                      @Schema(nullable=true) Targeting targeting, @Schema(nullable=true) String biddingStrategy, @Schema(nullable=true) State state,
                      Map<String,String> extra) {
        /** {@code extra}: the typed fields of SB and SD, by the name of the field in the alias file (ADR-102). Blank values are dropped. */
        public Row {
            var kept = new LinkedHashMap<String,String>();
            if (extra != null) { extra.forEach((field,value) -> { if (field != null && value != null && !value.isBlank()) { kept.put(field,value); } }); }
            extra = Collections.unmodifiableMap(kept);
        }
        public Row(UUID id, Entity entity, Operation operation, String campaign, String adGroup, String sku, String keyword, String matchType, boolean negative,
                   BigDecimal bid, BigDecimal budget, LocalDate startDate, LocalDate endDate, Targeting targeting, String biddingStrategy, State state) {
            this(id,entity,operation,campaign,adGroup,sku,keyword,matchType,negative,bid,budget,startDate,endDate,targeting,biddingStrategy,state,Map.of());
        }
        public String field(String name) { return extra.getOrDefault(name,""); }
        public Row withBid(BigDecimal value) {
            return new Row(id,entity,operation,campaign,adGroup,sku,keyword,matchType,negative,value,budget,startDate,endDate,targeting,biddingStrategy,state,extra);
        }
        public Row withId(UUID value) {
            return new Row(value,entity,operation,campaign,adGroup,sku,keyword,matchType,negative,bid,budget,startDate,endDate,targeting,biddingStrategy,state,extra);
        }
    }
    /** {@code bidLevel} is set once a person filled the bids from the suggestions: keywords without one are then reported. */
    @Schema(name="AdsSpDraft")
    public record Draft(String name, String marketplace, List<Row> rows, @Schema(nullable=true) BidLevel bidLevel, Product product) {
        @JsonCreator
        public Draft { rows = rows == null ? List.of() : List.copyOf(rows); product = product == null ? Product.SP : product; }
        public Draft(String name, String marketplace, List<Row> rows) { this(name, marketplace, rows, null, null); }
    }
    @Schema(name="AdsSpBatch")
    public record Batch(UUID id, UUID accountId, String name, String marketplace, Status status, long version, List<Row> rows,
                        @Schema(nullable=true) BidLevel bidLevel, @Schema(nullable=true) UUID createdBy, @Schema(nullable=true) UUID assignedTo, Product product) {
        public Batch(UUID id, UUID accountId, String name, String marketplace, Status status, long version, List<Row> rows) {
            this(id, accountId, name, marketplace, status, version, rows, null, null, null, Product.SP);
        }
    }
    /** A batch in the list: no rows. */
    public record Summary(UUID id, String name, String marketplace, Status status, long version, Instant createdAt,
                          UUID createdBy, UUID assignedTo, String author, String assignee, Product product) {}
    @Schema(name="AdsSpFinding")
    public record Finding(@Schema(nullable=true) UUID rowId, Level level, String code, String messageKey, @Schema(nullable=true) String matchedMark) {}
    @Schema(name="AdsSpValidation")
    public record Validation(List<Finding> findings) {
        public boolean blocked() { return findings.stream().anyMatch(f -> f.level() == Level.FIX); }
    }
    @Schema(name="AdsSpLimits")
    public record Limits(String currency, BigDecimal budgetMin, BigDecimal budgetMax, BigDecimal bidMin, BigDecimal bidMax) {}
    /** A policy saved before ADR-100 lacks the last two members and holds {@code exportRoles}: it is read with the defaults. */
    @Schema(name="AdsSpPolicy")
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Policy(String namingPattern, int maxCampaigns, Level brandKeywordLevel, Map<String, Limits> marketplaces,
                         RoleMapping roleMapping, BidLevel suggestedBidLevel, Map<String, Map<String, Limits>> productLimits) {
        /** {@code marketplaces} holds the limits of SP; {@code productLimits} those of SB and SD, by product and marketplace. Neither has a default for them. */
        public Policy {
            productLimits = productLimits == null ? Map.of() : productLimits;
            roleMapping = roleMapping == null ? RoleMapping.PROJECT_ROLES : roleMapping;
            suggestedBidLevel = suggestedBidLevel == null ? BidLevel.SUGGESTED : suggestedBidLevel;
        }
        public Policy(String namingPattern, int maxCampaigns, Level brandKeywordLevel, Map<String, Limits> marketplaces, RoleMapping roleMapping,
                      BidLevel suggestedBidLevel) {
            this(namingPattern,maxCampaigns,brandKeywordLevel,marketplaces,roleMapping,suggestedBidLevel,null);
        }
        /** Null when nothing is configured for this product and marketplace: such a batch cannot be exported. */
        public Limits limits(Product product, String marketplace) {
            return product == Product.SP ? marketplaces.get(marketplace) : productLimits.getOrDefault(product.name(),Map.of()).get(marketplace);
        }
    }
    /** Columns and list values only; uploaded workbooks and performance cells are never stored. */
    @Schema(name="AdsSpTemplate")
    public record Template(List<String> headers, Map<String, Integer> columns, Map<String, Set<String>> validValues, String dialect) {}
    @Schema(name="AdsSpIndexed")
    public record Indexed(Entity entity, boolean negative, String campaign, String adGroup, String keyword, String matchType, String sku,
                          String campaignId, String adGroupId, String entityId, String state) {}
    @Schema(name="AdsSpResultRow")
    public record ResultRow(int fileRow, @Schema(nullable=true) UUID rowId, String code, String message, String resolution, @Schema(nullable=true) String hint) {
        public ResultRow(int fileRow, UUID rowId, String code, String message, String resolution) { this(fileRow,rowId,code,message,resolution,null); }
    }
    @Schema(name="AdsSpUploadResult")
    /** {@code project} and {@code canAddHint}: where a hint for a code of these rows would be written, and whether this person may write it (ADR-101). */
    public record UploadResult(UUID id, List<ResultRow> rows, @Schema(nullable=true) UUID project, boolean canAddHint) {
        public UploadResult(UUID id, List<ResultRow> rows) { this(id,rows,null,false); }
    }
    @Schema(name="AdsSpExported")
    public record Exported(byte[] bytes, int campaigns, int rows, Product product) {}
    /** One suggested-bid line of the hand-made file: the keyword, its match type ("" for any) and the three levels. */
    public record Bid(String keyword, String matchType, BigDecimal low, BigDecimal suggested, BigDecimal high) {
        public BigDecimal at(BidLevel level) {
            return switch (level) { case LOW -> low; case SUGGESTED -> suggested; case HIGH -> high; };
        }
    }
}
