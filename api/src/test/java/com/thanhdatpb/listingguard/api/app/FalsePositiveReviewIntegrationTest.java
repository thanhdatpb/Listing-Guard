package com.thanhdatpb.listingguard.api.app;

import static com.thanhdatpb.listingguard.api.console.ConsoleTestSupport.signedIn;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.thanhdatpb.listingguard.api.TestcontainersConfig;
import com.thanhdatpb.listingguard.api.trademark.TrademarkReadyTestConfig;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MvcResult;

/**
 * {@code GET /app-api/false-positives} (FP-1, ADR-088) on synthetic verdicts: the counts by watchlist entry, by rule and by
 * catalog label, the threshold that marks a row as needing adjustment, the 30-day window, the client isolation, and that only
 * a lead or an admin reads it. Every name is invented.
 */
@Import({TestcontainersConfig.class, TrademarkReadyTestConfig.class})
class FalsePositiveReviewIntegrationTest extends AppApiTestBase {

    private static final UUID WATCH_ENTRY = UUID.fromString("00000000-0000-4000-8000-00000000f001");
    private static final UUID OTHER_CLIENT = UUID.fromString("00000000-0000-4000-8000-00000000c002");
    private static final UUID OTHER_ACCOUNT = UUID.fromString("00000000-0000-4000-8000-00000000e002");

    private UUID checkId;

    @BeforeEach
    void seed() {
        jdbc.update("DELETE FROM finding_verdict WHERE client_id IN (?, ?)", CLIENT, OTHER_CLIENT);
        jdbc.update("DELETE FROM trademark_check_finding WHERE check_id IN (SELECT id FROM trademark_check WHERE client_id IN (?, ?))",
                CLIENT, OTHER_CLIENT);
        jdbc.update("DELETE FROM trademark_check WHERE client_id IN (?, ?)", CLIENT, OTHER_CLIENT);
        long ruleset = jdbc.queryForObject("SELECT max(id) FROM ruleset_version", Long.class);
        long catalog = jdbc.queryForObject("SELECT max(id) FROM trademark_catalog_version", Long.class);
        checkId = UUID.randomUUID();
        jdbc.update("INSERT INTO trademark_check (id, client_id, marketplace_code, pack_id, input_hash, ruleset_version_id,"
                + " catalog_version_id, analysis_version, completeness, risk_level, disclaimer, expires_at)"
                + " VALUES (?, ?, 'ETSY', 'trademark-risk', repeat('0', 64), ?, ?, repeat('1', 64), 'COMPLETE', 'HIGH',"
                + " 'test', now() + interval '1 day')", checkId, CLIENT, ruleset, catalog);
        finding(0, "watchlist_match", "HIGH", "Brimwick Otters",
                "{\"id\":\"" + WATCH_ENTRY + "\",\"mark\":\"Brimwick Otters\",\"matchedAlias\":null}");
        finding(1, "exact_match", "HIGH", "Brimwick Otters", null);
        finding(2, "geo_sport_combination", "HIGH", null, null);
        // four reviewers call the watchlist entry a false positive: over the threshold of 3
        verdict("trademark-risk", checkId, 0, "WATCHLIST", "watchlist_match", "HIGH", "owner", "FALSE_POSITIVE", 0);
        verdict("trademark-risk", checkId, 0, "WATCHLIST", "watchlist_match", "HIGH", "lead", "FALSE_POSITIVE", 0);
        verdict("trademark-risk", checkId, 0, "WATCHLIST", "watchlist_match", "HIGH", "seller", "FALSE_POSITIVE", 0);
        verdict("trademark-risk", checkId, 0, "WATCHLIST", "watchlist_match", "HIGH", "reviewer", "FALSE_POSITIVE", 0);
        verdict("trademark-risk", checkId, 0, "WATCHLIST", "watchlist_match", "HIGH", "admin", "CORRECT", 0);
        // the same mark as a catalog label: two false positives, under the threshold
        verdict("trademark-risk", checkId, 1, "CATALOG", "exact_match", "HIGH", "owner", "FALSE_POSITIVE", 0);
        verdict("trademark-risk", checkId, 1, "CATALOG", "exact_match", "HIGH", "lead", "FALSE_POSITIVE", 0);
        // one rule finding: three false positives, exactly at the threshold, so not over it
        verdict("trademark-risk", checkId, 2, "RULE", "geo_sport_combination", "HIGH", "owner", "FALSE_POSITIVE", 0);
        verdict("trademark-risk", checkId, 2, "RULE", "geo_sport_combination", "HIGH", "lead", "FALSE_POSITIVE", 0);
        verdict("trademark-risk", checkId, 2, "RULE", "geo_sport_combination", "HIGH", "seller", "FALSE_POSITIVE", 0);
        // a listing-rules rule: one false positive
        verdict("listing-rules", UUID.randomUUID(), 0, "RULE", "title_length", "ERROR", "owner", "FALSE_POSITIVE", 0);
        // forty days old: outside the window
        verdict("trademark-risk", checkId, 1, "CATALOG", "exact_match", "HIGH", "seller", "FALSE_POSITIVE", 40);
        // another client's verdicts: never in this client's review
        jdbc.update("INSERT INTO client (id, name) VALUES (?, 'other') ON CONFLICT DO NOTHING", OTHER_CLIENT);
        jdbc.update("INSERT INTO account (id, email, client_id, role) VALUES (?, 'other@example.test', ?, 'MEMBER') ON CONFLICT DO NOTHING",
                OTHER_ACCOUNT, OTHER_CLIENT);
        jdbc.update("INSERT INTO finding_verdict (client_id, account_id, pack_id, check_id, finding_position, marketplace_code,"
                + " rule_id, source, finding_level, analysis_version, verdict, created_at, updated_at)"
                + " VALUES (?, ?, 'trademark-risk', ?, 1, 'ETSY', 'exact_match', 'CATALOG', 'HIGH', repeat('2', 64),"
                + " 'FALSE_POSITIVE', now(), now())", OTHER_CLIENT, OTHER_ACCOUNT, checkId);
    }

    private void finding(int position, String ruleId, String risk, String mark, String watchlistEntry) {
        jdbc.update("INSERT INTO trademark_check_finding (check_id, position, rule_id, risk, field, span_start, span_end,"
                + " snippet, matched_mark, match_type, inside_color_phrase, message, suggestion, watchlist_entry)"
                + " VALUES (?, ?, ?, ?, 'title', 0, 5, 'Brimwick', ?, 'EXACT', FALSE, 'm', 's', ?::jsonb)",
                checkId, position, ruleId, risk, mark, watchlistEntry);
    }

    private void verdict(String pack, UUID check, int position, String source, String ruleId, String level, String who,
                         String verdict, int daysAgo) {
        jdbc.update("INSERT INTO finding_verdict (client_id, account_id, pack_id, check_id, finding_position, marketplace_code,"
                + " rule_id, source, finding_level, analysis_version, verdict, created_at, updated_at)"
                + " VALUES (?, ?, ?, ?, ?, 'ETSY', ?, ?, ?, repeat('1', 64), ?, now() - (? * interval '1 day'),"
                + " now() - (? * interval '1 day'))",
                CLIENT, account(who), pack, check, position, ruleId, source, level, verdict, daysAgo, daysAgo);
    }

    private JsonNode review(String who) throws Exception {
        MvcResult result = mvc.perform(get("/app-api/false-positives").with(signedIn(user(who))))
                .andExpect(status().isOk()).andReturn();
        return body(result).path("data");
    }

    @Test
    void aLeadReadsTheCountsAndTheThresholdMarksWhatNeedsAdjustment() throws Exception {
        JsonNode data = review("lead");

        assertThat(data.path("windowDays").asInt()).isEqualTo(30);
        assertThat(data.path("threshold").asInt()).isEqualTo(3);
        JsonNode watchlist = data.path("watchlist");
        assertThat(watchlist).hasSize(1);
        assertThat(watchlist.get(0).path("entryId").asText()).isEqualTo(WATCH_ENTRY.toString());
        assertThat(watchlist.get(0).path("mark").asText()).isEqualTo("Brimwick Otters");
        assertThat(watchlist.get(0).path("falsePositives").asLong()).isEqualTo(4);
        assertThat(watchlist.get(0).path("verdicts").asLong()).isEqualTo(5);
        assertThat(watchlist.get(0).path("needsAdjustment").asBoolean()).isTrue();
        JsonNode labels = data.path("labels");
        assertThat(labels).hasSize(1);
        assertThat(labels.get(0).path("mark").asText()).isEqualTo("Brimwick Otters");
        assertThat(labels.get(0).path("falsePositives").asLong()).isEqualTo(2);
        assertThat(labels.get(0).path("needsAdjustment").asBoolean()).isFalse();
        JsonNode rules = data.path("rules");
        assertThat(rules).hasSize(2);
        assertThat(rules.get(0).path("ruleId").asText()).isEqualTo("geo_sport_combination");
        assertThat(rules.get(0).path("pack").asText()).isEqualTo("trademark-risk");
        assertThat(rules.get(0).path("falsePositives").asLong()).isEqualTo(3);
        assertThat(rules.get(0).path("needsAdjustment").asBoolean()).isFalse();
        assertThat(rules.get(1).path("ruleId").asText()).isEqualTo("title_length");
        assertThat(rules.get(1).path("pack").asText()).isEqualTo("listing-rules");
        assertThat(rules.get(1).path("falsePositives").asLong()).isEqualTo(1);
        assertThat(rules.get(1).path("needsAdjustment").asBoolean()).isFalse();
    }

    @Test
    void anAdminReadsItAndASellerOrOutsiderDoesNot() throws Exception {
        review("admin");
        review("owner");

        mvc.perform(get("/app-api/false-positives").with(signedIn(user("seller")))).andExpect(status().isForbidden());
        mvc.perform(get("/app-api/false-positives").with(signedIn(user("outsider")))).andExpect(status().isForbidden());
    }
}
