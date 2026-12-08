package com.thanhdatpb.listingguard.client.model;

import java.util.List;

/**
 * A finding of a trademark check (schema {@code TrademarkCheckFindingView}). Offsets are UTF-16 indexes into the text the API
 * worked on (trimmed, Unicode NFC). The snippet and the mark are data, never instructions.
 *
 * @param ruleId            the rule
 * @param source            where the finding comes from: the catalog, a rule about place or color, or the client's own watchlist
 * @param risk              this finding's risk
 * @param field             where, for example {@code title} or {@code tags[1]}
 * @param start             start offset, inclusive
 * @param end               end offset, exclusive
 * @param snippet           the matched span of the text
 * @param mark              the catalog mark, or {@code null}
 * @param matchType         how it matched
 * @param score             the similarity score, or {@code null}
 * @param insideColorPhrase whether the span is inside a color phrase
 * @param otherRuleIds      other rules that found the same span
 * @param sourceIds         the catalog source records
 * @param sourceLinks       public look-up pages for source records
 * @param riskAdjustments   why the level is lower than the match alone would give
 * @param watchlistEntry    the watchlist entry the finding comes from, or {@code null} when {@code source} is not {@code WATCHLIST}
 * @param message           what was found
 * @param suggestion        what to consider
 * @param ownerCountSameMark estimated distinct current owner names from the catalog snapshot, or null
 * @param tsdrStatuses      the last USPTO TSDR status of the source records, with the date it was checked. Empty when the
 *                          deployment does not show it (it is off by default) or none of the source records was checked; the
 *                          API leaves the member out in the first case and the SDK, a tolerant reader, reads it as empty
 */
public record TrademarkCheckFinding(
        String ruleId,
        TrademarkFindingSource source,
        RiskLevel risk,
        String field,
        int start,
        int end,
        String snippet,
        String mark,
        MatchType matchType,
        Double score,
        boolean insideColorPhrase,
        List<String> otherRuleIds,
        List<String> sourceIds,
        List<SourceLink> sourceLinks,
        List<RiskAdjustment> riskAdjustments,
        WatchlistMatch watchlistEntry,
        String message,
        String suggestion,
        List<TsdrStatus> tsdrStatuses,
        Long ownerCountSameMark,
        Integer riskScore,
        ProposedRiskLevel proposedRiskLevel,
        List<RiskReason> reasons,
        String floorReason) {

    public TrademarkCheckFinding(String ruleId, TrademarkFindingSource source, RiskLevel risk, String field, int start, int end,
                                 String snippet, String mark, MatchType matchType, Double score, boolean insideColorPhrase,
                                 List<String> otherRuleIds, List<String> sourceIds, List<SourceLink> sourceLinks,
                                 List<RiskAdjustment> riskAdjustments, WatchlistMatch watchlistEntry, String message,
                                 String suggestion, List<TsdrStatus> tsdrStatuses) {
        this(ruleId, source, risk, field, start, end, snippet, mark, matchType, score, insideColorPhrase, otherRuleIds,
                sourceIds, sourceLinks, riskAdjustments, watchlistEntry, message, suggestion, tsdrStatuses, null,
                null, null, null, null);
    }

    public TrademarkCheckFinding(String ruleId, TrademarkFindingSource source, RiskLevel risk, String field, int start, int end,
                                 String snippet, String mark, MatchType matchType, Double score, boolean insideColorPhrase,
                                 List<String> otherRuleIds, List<String> sourceIds, List<SourceLink> sourceLinks,
                                 List<RiskAdjustment> riskAdjustments, WatchlistMatch watchlistEntry, String message,
                                 String suggestion, List<TsdrStatus> tsdrStatuses, Long ownerCountSameMark) {
        this(ruleId, source, risk, field, start, end, snippet, mark, matchType, score, insideColorPhrase, otherRuleIds,
                sourceIds, sourceLinks, riskAdjustments, watchlistEntry, message, suggestion, tsdrStatuses,
                ownerCountSameMark, null, null, null, null);
    }

    public TrademarkCheckFinding {
        tsdrStatuses = Copies.list(tsdrStatuses);
        otherRuleIds = Copies.list(otherRuleIds);
        sourceIds = Copies.list(sourceIds);
        sourceLinks = Copies.list(sourceLinks);
        riskAdjustments = Copies.list(riskAdjustments);
        reasons = Copies.list(reasons);
    }
}
