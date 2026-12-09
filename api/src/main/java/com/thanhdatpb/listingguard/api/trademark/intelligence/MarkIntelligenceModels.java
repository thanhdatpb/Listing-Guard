package com.thanhdatpb.listingguard.api.trademark.intelligence;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import com.thanhdatpb.listingguard.api.trademark.TrademarkCheckResult.CatalogStatus;
import com.thanhdatpb.listingguard.api.trademark.TrademarkCheckResult.DataVersionsView;
import com.thanhdatpb.listingguard.api.trademark.TrademarkCheckResult.RiskReasonView;
import com.thanhdatpb.listingguard.api.trademark.TrademarkCheckResult.SourceLinkView;
import com.thanhdatpb.listingguard.trademark.Completeness;
import com.thanhdatpb.listingguard.trademark.MatchType;
import com.thanhdatpb.listingguard.trademark.PhraseScreening.Verdict;
import com.thanhdatpb.listingguard.trademark.ProposedRiskLevel;
import com.thanhdatpb.listingguard.trademark.RiskLevel;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/**
 * DTOs for the read-only mark intelligence endpoints (ADR-093 section 5).
 */
public final class MarkIntelligenceModels {

    private MarkIntelligenceModels() {
    }

    @Schema(name = "MarkLookupResult", description = "Everything the deployment knows about one normalized mark text (reference warning, not legal advice).")
    @JsonPropertyOrder({"normalized", "catalogVersion", "bundleVersion", "distinctiveness", "disclaimer",
            "famousEntities", "serials", "totalSerials", "capped", "page", "size", "sourceLinks", "dataVersions"})
    public record MarkLookupResult(
            @Schema(description = "Normalized mark text.", example = "zorvex") String normalized,
            @Schema(description = "Served catalog version.", nullable = true) String catalogVersion,
            @Schema(description = "Active data bundle version.", nullable = true) String bundleVersion,
            @Schema(description = "Offline distinctiveness stats for the normalized mark.", nullable = true) Distinctiveness distinctiveness,
            @Schema(description = "True when any matching serial has a USPTO disclaimer.") boolean disclaimer,
            @Schema(description = "Wikidata CC0 famous entities matching the normalized mark.") List<FamousEntityView> famousEntities,
            @Schema(description = "Live USPTO serial records for the normalized mark (capped and paged).") List<Serial> serials,
            @Schema(description = "Total matching serial records before capping/paging.") int totalSerials,
            @Schema(description = "True when totalSerials exceeds the server cap.") boolean capped,
            @Schema(description = "Zero-based page index.") int page,
            @Schema(description = "Requested page size.") int size,
            @Schema(description = "Public USPTO TSDR look-up links built from the active ruleset.") List<SourceLinkView> sourceLinks,
            @Schema(description = "Active catalog, bundle and scorer versions.", nullable = true) DataVersionsView dataVersions) {
    }

    @Schema(name = "MarkLookupDistinctiveness", description = "Offline per-mark distinctiveness statistics from tm_text_stats.")
    @JsonPropertyOrder({"liveSerialCount", "distinctOwnerCount", "niceClassCount", "dictionaryWord", "wordZipf",
            "charLength", "wordCount", "tier", "reason"})
    public record Distinctiveness(
            Integer liveSerialCount,
            @Schema(nullable = true) Integer distinctOwnerCount,
            Integer niceClassCount,
            @Schema(nullable = true) Boolean dictionaryWord,
            @Schema(nullable = true) Double wordZipf,
            Integer charLength,
            Integer wordCount,
            String tier,
            String reason) {
    }

    @Schema(name = "MarkFamousEntity", description = "A famous entity from Wikidata (CC0).")
    @JsonPropertyOrder({"wikidataId", "label", "kind", "aliases"})
    public record FamousEntityView(
            @Schema(example = "Q42") String wikidataId,
            @Schema(example = "Zorvex Studios") String label,
            @Schema(allowableValues = {"BRAND", "CHARACTER", "FRANCHISE", "SPORTS_TEAM", "CELEBRITY"}) String kind,
            List<String> aliases) {
    }

    @Schema(name = "MarkLookupSerial", description = "One live serial record from tm_serial_meta, tm_owner and tm_goods.")
    @JsonPropertyOrder({"serialNo", "drawingCode", "register", "owners", "classes", "hasDisclaimer",
            "oppositionCount", "cancellationCount"})
    public record Serial(
            @Schema(example = "90010001") String serialNo,
            @Schema(nullable = true) Integer drawingCode,
            @Schema(nullable = true, allowableValues = {"PRINCIPAL", "SUPPLEMENTAL", "UNKNOWN"}) String register,
            List<String> owners,
            List<Integer> classes,
            boolean hasDisclaimer,
            int oppositionCount,
            int cancellationCount) {
    }

    @Schema(name = "MarkScreenRequest", description = "POST /api/v1/marks/screen: short phrases to screen against the served catalog and risk scorer.")
    public record MarkScreenRequest(
            @NotNull @Size(min = 1, message = "Send at least one phrase to screen.")
            @Schema(description = "Short phrases to screen (up to the deployment limit, default 25).", requiredMode = Schema.RequiredMode.REQUIRED)
            List<@NotNull String> phrases,
            @Size(max = 32) @Schema(defaultValue = "ETSY", description = "Optional case-insensitive marketplace code (ETSY or AMAZON).", nullable = true)
            String marketplace,
            @JsonProperty("product_type") @Size(max = 64)
            @Schema(description = "Optional product_type declared in the active trademark ruleset.", nullable = true)
            String productType) {
    }

    @Schema(name = "MarkScreenResult", description = "Result of screening short phrases for trademark references.")
    @JsonPropertyOrder({"marketplace", "rulesetVersion", "catalogVersion", "catalogStatus", "completeness",
            "disclaimer", "dataVersions", "phrases", "totalPhrases"})
    public record MarkScreenResult(
            @Schema(example = "ETSY") String marketplace,
            @Schema(example = "trademark-risk-2026-12d") String rulesetVersion,
            @Schema(nullable = true) String catalogVersion,
            CatalogStatus catalogStatus,
            Completeness completeness,
            String disclaimer,
            @JsonInclude(JsonInclude.Include.NON_NULL)
            @Schema(requiredMode = Schema.RequiredMode.NOT_REQUIRED, nullable = true)
            DataVersionsView dataVersions,
            List<PhraseScreen> phrases,
            int totalPhrases) {
    }

    @Schema(name = "MarkScreenPhrase", description = "Screening outcome for one submitted phrase.")
    @JsonPropertyOrder({"text", "verdict", "completeness", "fuzzySkipped", "candidates"})
    public record PhraseScreen(
            String text,
            Verdict verdict,
            Completeness completeness,
            boolean fuzzySkipped,
            List<Candidate> candidates) {
    }

    @Schema(name = "MarkScreenCandidate", description = "One candidate match and shadow risk score for a screened phrase.")
    @JsonPropertyOrder({"ruleId", "risk", "mark", "matchType", "sourceIds", "sourceLinks",
            "riskScore", "proposedRiskLevel", "reasons", "floorReason"})
    public record Candidate(
            String ruleId,
            RiskLevel risk,
            @Schema(nullable = true) String mark,
            MatchType matchType,
            List<String> sourceIds,
            List<SourceLinkView> sourceLinks,
            @JsonInclude(JsonInclude.Include.NON_NULL)
            @Schema(requiredMode = Schema.RequiredMode.NOT_REQUIRED, nullable = true)
            Integer riskScore,
            @JsonInclude(JsonInclude.Include.NON_NULL)
            @Schema(requiredMode = Schema.RequiredMode.NOT_REQUIRED, nullable = true)
            ProposedRiskLevel proposedRiskLevel,
            @JsonInclude(JsonInclude.Include.NON_NULL)
            @Schema(requiredMode = Schema.RequiredMode.NOT_REQUIRED, nullable = true)
            List<RiskReasonView> reasons,
            @JsonInclude(JsonInclude.Include.NON_NULL)
            @Schema(requiredMode = Schema.RequiredMode.NOT_REQUIRED, nullable = true)
            String floorReason) {
    }

    @Schema(name = "DataVersionsResult", description = "Active catalog, data bundle and risk scorer versions with dates and sources.")
    @JsonPropertyOrder({"catalog", "bundle", "scorer"})
    public record DataVersionsResult(
            @Schema(nullable = true) CatalogInfo catalog,
            @Schema(nullable = true) BundleInfo bundle,
            ScorerInfo scorer) {
    }

    @Schema(name = "DataVersionCatalog", description = "Active served trademark catalog metadata.")
    @JsonPropertyOrder({"version", "sourceName", "sourceReference", "sourceLicense", "sourceDate", "importedAt"})
    public record CatalogInfo(
            String version,
            String sourceName,
            String sourceReference,
            String sourceLicense,
            LocalDate sourceDate,
            Instant importedAt) {
    }

    @Schema(name = "DataVersionBundle", description = "Active enriched USPTO/Wikidata data bundle metadata.")
    @JsonPropertyOrder({"version", "catalogVersion", "createdAt", "importedAt", "manifestSha256", "sources"})
    public record BundleInfo(
            String version,
            String catalogVersion,
            Instant createdAt,
            Instant importedAt,
            String manifestSha256,
            List<BundleSourceInfo> sources) {
    }

    @Schema(name = "DataVersionBundleSource", description = "Provenance of one upstream source inside the data bundle.")
    @JsonPropertyOrder({"sourceKey", "name", "url", "revision", "license", "retrievedAt", "sha256"})
    public record BundleSourceInfo(
            String sourceKey,
            String name,
            String url,
            String revision,
            String license,
            LocalDate retrievedAt,
            String sha256) {
    }

    @Schema(name = "DataVersionScorer", description = "Risk scorer state and version.")
    @JsonPropertyOrder({"enabled", "version", "rulesetVersion"})
    public record ScorerInfo(
            boolean enabled,
            @Schema(nullable = true) String version,
            String rulesetVersion) {
    }
}
