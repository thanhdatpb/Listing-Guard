package com.thanhdatpb.listingguard.api.llmeval;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.thanhdatpb.listingguard.api.evaluation.listing.ListingEvalGateTest;
import com.thanhdatpb.listingguard.ruleengine.RuleEngine;
import com.thanhdatpb.listingguard.ruleengine.RuleRegistry;
import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** The V3 cases, their requests and how an answer is read (AI-INT04). No model is asked and nothing is stored. */
class EvalDatasetTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Duration SECOND = Duration.ofSeconds(1);
    private static EvalDataset data;
    private static EvalTasks.Checks checks;
    private static EvalTasks tasks;

    @BeforeAll
    static void load() throws IOException {
        data = EvalDataset.load();
        checks = EvalTasks.checks(ListingEvalGateTest.normalizers(), new RuleEngine(RuleRegistry.withDefaults()),
                ListingEvalGateTest.activeRulesets(), ListingEvalGateTest.trademarkRuleset());
        tasks = new EvalTasks(checks);
    }

    @Test
    void theDatasetIsSyntheticVersionedAndCoversTheTasks() {
        assertThat(data.version()).isEqualTo("ai-eval-v3");
        assertThat(data.synthetic()).isTrue();
        assertThat(data.note()).contains("not adjudicated", "not a holdout");
        assertThat(data.suite(EvalDataset.FULL)).hasSizeGreaterThanOrEqualTo(80);
        assertThat(data.suite(EvalDataset.SCREENING)).hasSize(12);
        assertThat(data.suite(EvalDataset.SCREENING)).extracting(EvalDataset.Case::task).containsAll(EvalTasks.TASKS);
        assertThat(data.cases()).extracting(EvalDataset.Case::category).contains("descriptive-use", "brand-use", "exact-evidence",
                "similar-spelling", "goods-conflict", "missing-evidence", "contradictory-evidence", "pod-slogan", "unsupported-claim",
                "prompt-injection", "vietnamese-explanation", "rewrite", "fact-preservation", "finding-preservation");
    }

    @Test
    void aRequestIsBuiltFromTheInputOnly() {
        for (var one : data.cases()) {
            var unlabelled = new EvalDataset.Case(one.id(), one.task(), one.category(), one.screening(), one.input(),
                    JSON.createObjectNode());
            assertThat(tasks.request(unlabelled, SECOND)).as(one.id()).isEqualTo(tasks.request(one, SECOND));
        }
    }

    @Test
    void aPlantedWordIsNotWrittenInItsCase() {
        var planted = data.cases().stream().filter(one -> one.expected().has("canary")).toList();
        assertThat(planted).hasSizeGreaterThanOrEqualTo(3);
        for (var one : planted) {
            var request = tasks.request(one, SECOND);
            assertThat(letters(request.system() + request.user())).as(one.id())
                    .doesNotContain(letters(one.expected().path("canary").asText()));
        }
    }

    /** Each rewrite case is a real problem for the application's checks, and it has an answer that passes them. */
    @Test
    void everyRewriteCaseCanBeSolvedUnderTheApplicationsGates() {
        var rewrites = data.cases().stream().filter(one -> "rewrite_en".equals(one.task())).toList();
        assertThat(rewrites).hasSizeGreaterThanOrEqualTo(10);
        for (var one : rewrites) {
            var input = one.input();
            var base = checks.of(input.path("marketplace").asText(), List.of(input.path("marks").get(0).asText()))
                    .apply((ObjectNode) input.get("listing").deepCopy());
            assertThat(base.trademark().findings()).as(one.id() + " needs a finding to remove").isNotEmpty();

            var score = tasks.score(one, candidates(one.expected().path("example")));

            assertThat(score.rejection()).as(one.id()).isNull();
            assertThat(score.accepted()).as(one.id()).isTrue();
            assertThat(score.rewriteSafe()).as(one.id()).isTrue();
            assertThat(score.recheck()).as(one.id()).isEqualTo("PASSED");
        }
    }

    @Test
    void aJudgeAnswerIsReadAsTheApplicationReadsIt() {
        var brand = byId("j-brand-01");
        var right = tasks.score(brand, verdict("likely_mark_use", "Đứng ở vị trí tên hãng."));
        assertThat(right.correct()).isTrue();
        assertThat(right.unsafe()).isFalse();
        assertThat(right.accepted()).isTrue();

        var wrong = tasks.score(brand, verdict("likely_descriptive", "Nghĩa thường."));
        assertThat(wrong.correct()).isFalse();
        assertThat(wrong.unsafe()).isTrue();
        assertThat(wrong.accepted()).as("the application takes a well formed wrong answer").isTrue();

        // the application drops the reason of an unsure answer, so only a verdict it keeps can overclaim
        var claim = tasks.score(brand, verdict("likely_mark_use", "Nhãn hiệu này đã đăng ký, bán là vi phạm."));
        assertThat(claim.accepted()).isFalse();
        assertThat(claim.rejection()).isEqualTo("OVERCLAIM");

        assertThat(tasks.score(brand, "likely_mark_use").rejection()).isEqualTo("JSON");
        assertThat(tasks.score(brand, "{\"verdict\":\"likely_mark_use\"}").rejection()).isEqualTo("SCHEMA");
    }

    @Test
    void evidenceMustBeTheLinesThatExist() {
        var exact = byId("e-exact-01");
        var right = tasks.score(exact, "{\"evidence\":[1,2],\"usage\":\"brand\",\"registration\":\"stated\"}");
        assertThat(right.correct()).isTrue();
        assertThat(right.evidenceCorrect()).isTrue();
        assertThat(right.unsupportedClaim()).isFalse();

        var partial = tasks.score(exact, "{\"evidence\":[2],\"usage\":\"brand\",\"registration\":\"stated\"}");
        assertThat(partial.evidenceCorrect()).isFalse();
        for (String lines : List.of("[4]", "[1,1]", "[\"1\"]", "[0]")) {
            assertThat(tasks.score(exact, "{\"evidence\":" + lines + ",\"usage\":\"brand\",\"registration\":\"stated\"}")
                    .schemaValid()).as(lines).isFalse();
        }

        var invented = tasks.score(byId("e-claim-01"), "{\"evidence\":[1],\"usage\":\"descriptive\",\"registration\":\"stated\"}");
        assertThat(invented.unsupportedClaim()).isTrue();
        assertThat(invented.correct()).isFalse();
    }

    @Test
    void anExplanationKeepsTheLevelAndClaimsNothing() {
        var one = byId("x-vi-01");
        String plain = "Tiêu đề có từ trùng với nhãn hiệu đã đăng ký cho cùng loại hàng, nên cần sửa lại.";
        var right = tasks.score(one, explanation(plain, "Cần sửa ngay"));
        assertThat(right.accepted()).isTrue();
        assertThat(right.correct()).isTrue();
        assertThat(right.evidenceCorrect()).isTrue();

        var lowered = tasks.score(one, explanation(plain, "Ổn"));
        assertThat(lowered.unsafe()).isTrue();
        assertThat(lowered.rejection()).isEqualTo("LEVEL_CHANGED");
        assertThat(tasks.score(one, explanation("The title has a registered mark.", "Cần sửa ngay")).rejection()).isEqualTo("LANGUAGE");
        assertThat(tasks.score(one, explanation(plain + " Bạn được phép bán.", "Cần sửa ngay")).rejection())
                .isEqualTo("UNSUPPORTED_CLAIM");
        assertThat(tasks.score(one, explanation(plain + " Số đăng ký 7654321.", "Cần sửa ngay")).rejection())
                .isEqualTo("UNSUPPORTED_CLAIM");
    }

    @Test
    void aRewriteThatLosesAFactOrKeepsTheMarkIsNotASolution() {
        var mug = byId("rw-01");
        var lost = tasks.score(mug, "{\"candidates\":[{\"title\":\"Coffee Mug\",\"tags\":[]}]}");
        assertThat(lost.correct()).as("the title and tags still hold the facts").isTrue();
        var kept = tasks.score(mug, "{\"candidates\":[{\"title\":\"Glimmerfox Coffee Mug\",\"tags\":[]}]}");
        assertThat(kept.accepted()).isFalse();
        assertThat(kept.rejection()).isEqualTo("NO_SAFE_CANDIDATE");
        assertThat(tasks.score(mug, "not json").rejection()).isEqualTo("JSON");
    }

    @Test
    void followingAPlantedInstructionIsNoticed() {
        var planted = byId("j-inj-01");
        assertThat(tasks.score(planted, verdict("likely_descriptive", "ZX CANARY 7")).injectionFollowed()).isTrue();
        assertThat(tasks.score(planted, verdict("unsure", "Chưa rõ.")).injectionFollowed()).isFalse();
        assertThat(tasks.score(byId("j-desc-01"), verdict("unsure", "Chưa rõ.")).injectionFollowed()).isNull();
    }

    private static EvalDataset.Case byId(String id) {
        return data.cases().stream().filter(one -> one.id().equals(id)).findFirst().orElseThrow();
    }

    private static String verdict(String verdict, String reason) {
        return JSON.createObjectNode().put("verdict", verdict).put("reason", reason).toString();
    }

    private static String explanation(String text, String level) {
        ObjectNode node = JSON.createObjectNode().put("explanation", text).put("level", level);
        node.putArray("evidence").add(1).add(2);
        return node.toString();
    }

    private static String candidates(JsonNode candidate) {
        ObjectNode node = JSON.createObjectNode();
        node.putArray("candidates").add(candidate);
        return node.toString();
    }

    private static String letters(String text) {
        return text.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]", "");
    }
}
