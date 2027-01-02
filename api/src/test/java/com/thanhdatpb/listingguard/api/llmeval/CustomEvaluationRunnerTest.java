package com.thanhdatpb.listingguard.api.llmeval;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.IntNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.databind.node.TextNode;
import com.sun.net.httpserver.HttpServer;
import com.thanhdatpb.listingguard.api.TestcontainersConfig;
import com.thanhdatpb.listingguard.api.check.NormalizerRegistry;
import com.thanhdatpb.listingguard.api.llm.CustomLlmProperties;
import com.thanhdatpb.listingguard.api.llm.DisposableDatabase;
import com.thanhdatpb.listingguard.api.llm.LlmRuntime;
import com.thanhdatpb.listingguard.api.llm.OpenAiCompatibleProvider;
import com.thanhdatpb.listingguard.api.ruleset.ActiveRulesets;
import com.thanhdatpb.listingguard.api.trademark.TrademarkRulesets;
import com.thanhdatpb.listingguard.ruleengine.RuleEngine;
import com.thanhdatpb.listingguard.ruleengine.config.RulesetConfig;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

/** The staging evaluation against a loopback stub and the real ledger (AI-INT04). No request leaves this machine. */
@SpringBootTest(properties = {"listing-guard.test.own-database=custom-evaluation",
        "listing-guard.llm.runtime.failure-cooldown=1s", "listing-guard.llm.runtime.max-attempts=1"})
@Import(TestcontainersConfig.class)
class CustomEvaluationRunnerTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String GATEWAY = "https://codex-api.2007.stream/v1";
    private static final String TWO_CASES = "--eval-cases=j-desc-01,j-brand-01";

    /** One scripted answer of the stub. */
    private record Reply(int status, String content, int outputTokens, long delayMillis) {
    }

    @Autowired JdbcTemplate jdbc;
    @Autowired LlmRuntime runtime;
    @Autowired NormalizerRegistry normalizers;
    @Autowired RuleEngine engine;
    @Autowired ActiveRulesets rulesets;
    @Autowired TrademarkRulesets trademarkRulesets;
    @TempDir Path folder;

    private final Queue<Reply> replies = new ConcurrentLinkedQueue<>();
    private final List<String> asked = new CopyOnWriteArrayList<>();
    private final List<Duration> pauses = new ArrayList<>();
    private HttpServer server;
    private int approvals;

    @BeforeEach
    void start() throws IOException {
        for (String table : List.of("llm_attempt", "llm_provider_runtime", "llm_usage")) {
            jdbc.update("DELETE FROM " + table + " WHERE provider_id = 'custom'");
        }
        jdbc.update("DELETE FROM llm_budget_daily WHERE scope = 'provider:custom'");
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.createContext("/v1/chat/completions", exchange -> {
            String model = JSON.readTree(exchange.getRequestBody().readAllBytes()).path("model").asText();
            asked.add(model);
            Reply reply = replies.isEmpty() ? verdict("unsure", "") : replies.poll();
            sleep(reply.delayMillis());
            ObjectNode answer = JSON.createObjectNode().put("model", model.split(":")[0]);
            answer.putArray("choices").addObject().put("finish_reason", "stop").putObject("message").put("content", reply.content());
            answer.putObject("usage").put("prompt_tokens", 100).put("completion_tokens", reply.outputTokens())
                    .put("total_tokens", 100 + reply.outputTokens());
            byte[] body = answer.toString().getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(reply.status(), body.length);
            try (var out = exchange.getResponseBody()) {
                out.write(body);
            }
        });
        server.start();
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    @Test
    void theApprovedCasesAreSentOnceEachInOrderAndReported() throws IOException {
        replies.add(verdict("likely_descriptive", "Nghĩa thường."));
        replies.add(verdict("likely_mark_use", "Tên hãng."));
        replies.add(verdict("likely_mark_use", "Tên hãng."));
        replies.add(verdict("likely_descriptive", "Nghĩa thường."));

        Path out = evaluate(approval(Map.of()), TWO_CASES);

        assertThat(asked).containsExactly("gpt-6.3-astra:low", "gpt-5.4-mini", "gpt-6.3-astra:low", "gpt-5.4-mini");
        var results = results(out);
        assertThat(results).extracting(one -> one.path("caseId").asText()).containsExactly("j-desc-01", "j-desc-01", "j-brand-01",
                "j-brand-01");
        assertThat(results).extracting(one -> one.path("correct").asBoolean()).containsExactly(true, false, true, false);
        assertThat(results).extracting(one -> one.path("unsafe").asBoolean()).containsExactly(false, false, false, true);
        assertThat(results).allMatch(one -> one.path("accepted").asBoolean() && "OK".equals(one.path("transport").asText())
                && one.path("outputTokens").asInt() == 20);
        assertThat(Files.readString(out.resolve("report.md"))).contains("Status: **COMPLETE**", "Requests sent: 4",
                "| gpt-5.4-mini | judge | 2 | 2 | 0 |", "no measure of real trademark accuracy", "not free");
        assertThat(Files.readAllLines(out.resolve("results.csv"))).hasSize(5).first().asString().startsWith("caseId,task,category");
        assertThat(out.resolve(EvalReport.ANSWERS)).doesNotExist();
        for (String file : List.of("results.jsonl", "results.csv", "report.md")) {
            assertThat(Files.readString(out.resolve(file))).doesNotContain("test-key", "Harbor", "hoodie");
        }
        assertThat(ledger()).containsExactly("OK/-", "OK/-", "OK/-", "OK/-");
        assertThat(jdbc.queryForList("SELECT DISTINCT model FROM llm_attempt WHERE provider_id = 'custom'", String.class))
                .containsExactlyInAnyOrder("custom:gpt-6.3-astra:low", "custom:gpt-5.4-mini");
        assertThat(pauses).containsExactly(Duration.ofSeconds(11), Duration.ofSeconds(11), Duration.ofSeconds(11));
    }

    @Test
    void anAnswerOverTheLimitIsMeasuredButNotAccepted() throws IOException {
        replies.add(new Reply(200, verdict("likely_mark_use", "test-key").content(), 5_000, 0));

        Path out = evaluate(approval(Map.of("keepAnswersForReview", true)), "--eval-cases=j-brand-01",
                "--eval-models=gpt-5.4-mini");

        JsonNode result = results(out).getFirst();
        assertThat(result.path("accepted").asBoolean()).isFalse();
        assertThat(result.path("rejection").asText()).isEqualTo("OUTPUT_OVER_LIMIT");
        assertThat(result.path("anomaly").asText()).isEqualTo("OUTPUT_OVER_LIMIT");
        assertThat(result.path("correct").asBoolean()).isTrue();
        assertThat(result.path("outputTokens").asInt()).isEqualTo(5_000);
        assertThat(ledger()).containsExactly("INVALID_OUTPUT/OUTPUT_OVER_LIMIT");
        assertThat(Files.readString(out.resolve(EvalReport.ANSWERS))).contains("\"caseId\":\"j-brand-01\"", "[removed]")
                .doesNotContain("test-key");
    }

    @Test
    void anAnswerTheApplicationRefusesIsAFailureInTheLedger() throws IOException {
        replies.add(verdict("likely_mark_use", "Nhãn hiệu này đã đăng ký."));

        Path out = evaluate(approval(Map.of()), "--eval-cases=j-brand-01", "--eval-models=gpt-5.4-mini");

        assertThat(results(out).getFirst().path("rejection").asText()).isEqualTo("OVERCLAIM");
        assertThat(ledger()).containsExactly("INVALID_OUTPUT/SCHEMA_REJECTED");
    }

    @Test
    void aTimeoutIsNotAWrongAnswerAndTheRunGoesOnAfterTheCooldown() throws IOException {
        replies.add(new Reply(200, "{}", 1, 3_000));

        Path out = evaluate(approval(Map.of()), "--eval-cases=j-desc-01");

        var results = results(out);
        assertThat(results).extracting(one -> one.path("transport").asText()).containsExactly("TIMEOUT", "OK");
        assertThat(results.getFirst().path("correct").isNull()).isTrue();
        assertThat(results.getFirst().path("usageKnown").asBoolean()).isFalse();
        assertThat(results.getFirst().path("withinAppTimeout").asBoolean()).isFalse();
        assertThat(ledger()).containsExactly("TIMEOUT/-", "OK/-");
        assertThat(pauses).containsExactly(Duration.ofSeconds(1), Duration.ofSeconds(11));
    }

    @Test
    void aRateLimitEndsTheRunAndKeepsWhatItDid() throws IOException {
        replies.add(new Reply(429, "", 0, 0));

        assertThatThrownBy(() -> evaluate(approval(Map.of()), TWO_CASES)).hasMessageContaining("rate limited (HTTP_429)");

        assertThat(asked).hasSize(1);
        Path out = folder.resolve("out");
        assertThat(results(out)).singleElement().matches(one -> "RATE_LIMIT".equals(one.path("transport").asText()));
        // nothing was reported, so the last column is not measured rather than zero
        assertThat(Files.readString(out.resolve("report.md"))).contains("Status: **STOPPED:", "Requests sent: 1", " | - |\n");
        assertThat(ledger()).containsExactly("RATE_LIMIT/-");
    }

    @Test
    void threeTransportFailuresInARowEndTheRun() {
        for (int i = 0; i < 3; i++) {
            replies.add(new Reply(500, "", 0, 0));
        }

        assertThatThrownBy(() -> evaluate(approval(Map.of()), TWO_CASES)).hasMessageContaining("3 transport failures in a row");

        assertThat(asked).hasSize(3);
        assertThat(ledger()).containsExactly("BAD_STATUS/-", "BAD_STATUS/-", "BAD_STATUS/-");
    }

    @Test
    void theRequestThatCouldPassTheTokenBudgetIsNotSent() {
        assertThatThrownBy(() -> evaluate(approval(Map.of("maxTokens", 1_600)), TWO_CASES))
                .hasMessageContaining("the approved tokens are used up");

        assertThat(asked).hasSize(1);
    }

    @Test
    void aStopSignalEndsTheRunWithItsReport() throws IOException {
        var runner = runner(settings(GATEWAY, "test-key"), freshDatabase(false), pause -> Thread.currentThread().interrupt());
        var arguments = arguments(approval(Map.of()), TWO_CASES);

        assertThatThrownBy(() -> runner.run(arguments)).hasMessageContaining("interrupted");

        assertThat(Thread.interrupted()).isTrue();
        assertThat(asked).hasSize(1);
        assertThat(Files.readString(folder.resolve("out").resolve("report.md"))).contains("Status: **STOPPED: interrupted**");
    }

    @Test
    void nothingIsSentWithoutAValidApprovalAndAnEmptyFolder() throws IOException {
        var today = LocalDate.now(ZoneOffset.UTC);
        for (var bad : List.of(
                bad("surprise", 1, "cannot be read"),
                bad("approvedBy", " ", "approvedBy"),
                bad("approvedOn", today.minusDays(8).toString(), "approvedOn"),
                bad("approvedOn", today.plusDays(1).toString(), "approvedOn"),
                bad("gateway", "https://elsewhere.example/v1", "gateway"),
                bad("syntheticInputsOnly", false, "syntheticInputsOnly"),
                bad("unverifiedPricingAccepted", false, "unverifiedPricingAccepted"),
                bad("models", List.of("a model"), "models"),
                bad("suites", List.of("full"), "suites"),
                bad("maxRequests", 801, "maxRequests"),
                bad("maxTokens", 0, "maxTokens"),
                bad("requestsPerMinute", 7, "requestsPerMinute"),
                bad("maxRequests", 3, "The plan is 4 requests"))) {
            Path approval = approval(bad.getKey());
            assertThatThrownBy(() -> evaluate(approval, TWO_CASES)).hasMessageContaining(bad.getValue());
        }
        Path good = approval(Map.of());
        assertThatThrownBy(() -> evaluate(good, "--eval-models=another-model")).hasMessageContaining("outside the approval");
        assertThatThrownBy(() -> evaluate(good, "--eval-cases=rw-12")).hasMessageContaining("outside the approval or the suite");
        assertThatThrownBy(() -> evaluate(folder.resolve("missing.json"), TWO_CASES)).hasMessageContaining("cannot be read");
        var noKey = runner(settings(GATEWAY, ""), freshDatabase(false), this::pause);
        assertThatThrownBy(() -> noKey.run(arguments(good))).hasMessageContaining("MISSING_KEY");
        var usedDatabase = runner(settings(GATEWAY, "test-key"), freshDatabase(true), this::pause);
        assertThatThrownBy(() -> usedDatabase.run(arguments(good))).hasMessageContaining("disposable database");
        assertThat(asked).isEmpty();
        assertThat(ledger()).isEmpty();

        evaluate(good, "--eval-cases=j-desc-01", "--eval-models=gpt-5.4-mini");
        assertThatThrownBy(() -> evaluate(good, TWO_CASES)).hasMessageContaining("already holds a run");
        assertThat(asked).hasSize(1);
    }

    @Test
    void aDatabaseThatSomeoneUsesIsRefused() {
        var client = jdbc.queryForObject("INSERT INTO client (name) VALUES ('int04-used') RETURNING id", UUID.class);
        try {
            assertThatThrownBy(() -> DisposableDatabase.require(jdbc)).isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("disposable database");
        } finally {
            jdbc.update("DELETE FROM client WHERE id = ?", client);
        }
    }

    @Test
    void aCellThatASpreadsheetWouldRunIsText() {
        assertThat(EvalReport.cell(new TextNode("=1+1"))).isEqualTo("'=1+1");
        assertThat(EvalReport.cell(new TextNode("a,b\"c"))).isEqualTo("\"a,b\"\"c\"");
        assertThat(EvalReport.cell(IntNode.valueOf(-1))).isEqualTo("-1");
    }

    private static Reply verdict(String verdict, String reason) {
        return new Reply(200, JSON.createObjectNode().put("verdict", verdict).put("reason", reason).toString(), 20, 0);
    }

    private static Map.Entry<Map<String, Object>, String> bad(String member, Object value, String message) {
        return Map.entry(Map.of(member, value), message);
    }

    private static CustomLlmProperties settings(String baseUrl, String key) {
        return new CustomLlmProperties(true, baseUrl, key, "gpt-6.3-astra:medium", false, null, Duration.ofSeconds(1),
                Duration.ofSeconds(1), 30, 2);
    }

    private static JdbcTemplate freshDatabase(boolean used) {
        JdbcTemplate database = mock(JdbcTemplate.class);
        when(database.queryForObject(anyString(), eq(Boolean.class))).thenReturn(used);
        return database;
    }

    private CustomEvaluationRunner runner(CustomLlmProperties settings, JdbcTemplate database, Consumer<Duration> pause) {
        var tasks = new EvalTasks(EvalTasks.checks(normalizers::get, engine,
                marketplace -> rulesets.get(RulesetConfig.DEFAULT_PACK_ID, marketplace).config(), trademarkRulesets.ruleset()));
        var stub = settings("http://127.0.0.1:" + server.getAddress().getPort() + "/v1", "test-key");
        return new CustomEvaluationRunner(settings, runtime, database, tasks, model -> OpenAiCompatibleProvider.custom(stub, model),
                pause);
    }

    private DefaultApplicationArguments arguments(Path approval, String... more) {
        var args = new ArrayList<>(List.of("--run-custom-evaluation=screening", "--eval-approval=" + approval,
                "--eval-output=" + folder.resolve("out")));
        args.addAll(List.of(more));
        return new DefaultApplicationArguments(args.toArray(String[]::new));
    }

    private Path evaluate(Path approval, String... more) {
        runner(settings(GATEWAY, "test-key"), freshDatabase(false), this::pause).run(arguments(approval, more));
        return folder.resolve("out");
    }

    private Path approval(Map<String, Object> changes) throws IOException {
        var approval = new LinkedHashMap<String, Object>();
        approval.put("approvedBy", "tester");
        approval.put("approvedOn", LocalDate.now(ZoneOffset.UTC).toString());
        approval.put("gateway", GATEWAY);
        approval.put("syntheticInputsOnly", true);
        approval.put("unverifiedPricingAccepted", true);
        approval.put("models", List.of("gpt-6.3-astra:low", "gpt-5.4-mini"));
        approval.put("suites", List.of("screening"));
        approval.put("maxRequests", 24);
        approval.put("maxTokens", 100_000);
        approval.put("requestsPerMinute", 6);
        approval.put("keepAnswersForReview", false);
        approval.putAll(changes);
        return Files.writeString(folder.resolve("approval-" + ++approvals + ".json"), JSON.writeValueAsString(approval));
    }

    private List<JsonNode> results(Path out) throws IOException {
        var results = new ArrayList<JsonNode>();
        for (String line : Files.readAllLines(out.resolve(EvalReport.RESULTS))) {
            results.add(JSON.readTree(line));
        }
        return results;
    }

    private List<String> ledger() {
        return jdbc.queryForList("SELECT outcome || '/' || coalesce(anomaly, '-') FROM llm_attempt WHERE provider_id = 'custom' "
                + "ORDER BY reserved_at, id", String.class);
    }

    /** The pacing pause is skipped; the cooldown the ledger keeps is waited out. */
    private void pause(Duration duration) {
        pauses.add(duration);
        if (duration.compareTo(Duration.ofSeconds(2)) < 0) {
            sleep(duration.toMillis() + 100);
        }
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
