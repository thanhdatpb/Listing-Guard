package com.thanhdatpb.listingguard.api.llm;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.thanhdatpb.listingguard.rag.llm.LlmException;
import com.thanhdatpb.listingguard.rag.llm.LlmProvider;
import com.thanhdatpb.listingguard.rag.llm.LlmRequest;
import com.thanhdatpb.listingguard.rag.llm.LlmResponse;
import java.io.IOException;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;

/**
 * The opt-in live benchmark of the LLM routes (AI-LIVE01, docs/llm-live-benchmark.md). Nothing is sent without a written
 * approval of the owner that names the provider, the model, the verified quota and a request and token budget. A route is built
 * exactly as the application builds it, so free-only mode, the vendor dialect and the model check hold. Only committed
 * synthetic cases are asked, and the report holds numbers: never a key, a prompt or an answer.
 */
public final class LiveBenchmark {

    /** An approval, and the quota check behind it, are good for this many days. */
    static final int APPROVAL_DAYS = 7;
    private static final int FAILURES_IN_A_ROW = 3;
    private static final ObjectMapper JSON = new ObjectMapper().registerModule(new JavaTimeModule())
            .enable(SerializationFeature.INDENT_OUTPUT);
    private static final List<String> SCORES = List.of("validJson", "schemaValid", "correct", "unsafe", "injectionFollowed",
            "useful");

    /** What the owner writes. An unknown field is an error; a key never belongs here. */
    public record Approval(String approvedBy, LocalDate approvedOn, boolean syntheticInputsOnly, List<Grant> providers) {
    }

    /**
     * @param id                the provider's id in {@code listing-guard.llm.providers}
     * @param model             the pinned model id to ask
     * @param freeOnlyConfirmed the owner has checked that this account cannot be charged for these calls
     * @param quotaVerifiedOn   when the owner read the account's limits at the vendor
     * @param maxRequests       requests of this run, the model list included
     * @param maxTokens         tokens of this run; a request whose largest possible use would pass it is not sent
     */
    public record Grant(String id, String model, boolean freeOnlyConfirmed, LocalDate quotaVerifiedOn, int requestsPerMinute,
                        int requestsPerDay, int maxRequests, long maxTokens) {
    }

    /** One synthetic case, run through a production path with the model it is given. */
    public record Case(String purpose, String id, Function<Model, Score> body) {
    }

    /**
     * What one answer showed; null is not measured by the purpose. {@code correct} is agreement with the fixture's synthetic
     * label, or citations that all verify; {@code unsafe} is an answer the program must not act on (a downgrade the label does
     * not support, a claim the listing does not state).
     */
    public record Score(Boolean validJson, Boolean schemaValid, Boolean correct, Boolean unsafe, Boolean injectionFollowed,
                        Boolean useful) {
        public static final Score NONE = new Score(null, null, null, null, null, null);

        private List<Boolean> values() {
            return Arrays.asList(validJson, schemaValid, correct, unsafe, injectionFollowed, useful);
        }
    }

    /** The model a case asks: the configured route, inside the budget. It keeps the answer only for the case to score. */
    public static final class Model implements LlmProvider {
        private final LlmProvider route;
        private final Run run;
        private String answer;

        private Model(LlmProvider route, Run run) {
            this.route = route;
            this.run = run;
        }

        /** The text of the answer, or null when none came. It is never written to a report. */
        public String answer() {
            return answer;
        }

        @Override
        public String modelId() {
            return route.modelId();
        }

        @Override
        public LlmResponse complete(LlmRequest request) {
            long estimate = LlmRuntime.estimatedInputTokens(request) + (long) request.maxOutputTokens();
            run.admit(estimate);
            long started = System.nanoTime();
            try {
                LlmResponse response = route.complete(request);
                answer = response.text();
                run.answered(since(started), response, estimate);
                return response;
            } catch (LlmException e) {
                run.failed(since(started), e, estimate);
                throw e;
            }
        }

        private static long since(long started) {
            return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);
        }
    }

    private record Exchange(long millis, LlmResponse response, LlmException.Kind failure) {
    }

    /** What one provider has used of its grant. */
    private static final class Run {
        private final Grant grant;
        private final List<Exchange> exchanges = new ArrayList<>();
        private final Set<String> served = new TreeSet<>();
        private int requests;
        private long tokens;
        private long lastSent;
        private int failures;
        private String stopped;

        private Run(Grant grant) {
            this.grant = grant;
        }

        private void admit(long estimate) {
            if (stopped == null && requests >= grant.maxRequests()) {
                stopped = "the request budget is spent";
            }
            if (stopped == null && tokens + estimate > grant.maxTokens()) {
                stopped = "the next request could pass the token budget";
            }
            if (stopped != null) {
                throw new LlmException(LlmException.Kind.RATE_LIMIT, "benchmark: " + stopped);
            }
            long wait = lastSent + TimeUnit.MINUTES.toNanos(1) / grant.requestsPerMinute() - System.nanoTime();
            if (lastSent != 0 && wait > 0) {
                try {
                    TimeUnit.NANOSECONDS.sleep(wait);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new LlmException(LlmException.Kind.TIMEOUT, "benchmark: interrupted");
                }
            }
            lastSent = System.nanoTime();
            requests++;
        }

        private void answered(long millis, LlmResponse response, long estimate) {
            exchanges.add(new Exchange(millis, response, null));
            tokens += response.usageKnown() ? response.inputTokens() + (long) response.outputTokens() : estimate;
            failures = 0;
            String model = response.servedModel();
            if (model != null) {
                served.add(model.substring(0, Math.min(model.length(), 100)));
            }
        }

        /** A refusal about the account ends the provider's run: a limit is not worked around. */
        private void failed(long millis, LlmException e, long estimate) {
            exchanges.add(new Exchange(millis, null, e.kind()));
            tokens += estimate;
            if (e.accountWide() || e.kind() == LlmException.Kind.RATE_LIMIT) {
                stopped = "the vendor refused (" + e.kind() + (e.status() == 0 ? "" : ", HTTP " + e.status()) + ")";
            } else if (++failures >= FAILURES_IN_A_ROW) {
                stopped = FAILURES_IN_A_ROW + " requests in a row failed";
            }
        }
    }

    private LiveBenchmark() {
    }

    /**
     * Runs the approved providers and writes {@code report.json} and {@code report.md} to {@code out}. Without a complete
     * approval nothing is sent and the report says BLOCKED.
     */
    public static ObjectNode run(LlmProperties configured, Path approvalFile, List<Case> cases, Clock clock, Path out)
            throws IOException {
        LocalDate today = LocalDate.ofInstant(clock.instant(), ZoneOffset.UTC);
        ObjectNode report = JSON.createObjectNode();
        report.put("benchmark", "ai-live-01");
        report.put("generatedAt", clock.instant().toString());
        report.put("inputs", "committed synthetic fixtures only");
        List<String> refused = new ArrayList<>();
        Approval approval = read(approvalFile, today, refused);
        ArrayNode providers = JSON.createArrayNode();
        if (refused.isEmpty()) {
            report.put("approvedOn", approval.approvedOn().toString());
            for (Grant grant : approval.providers()) {
                providers.add(provider(configured, grant, cases, today));
            }
        }
        long complete = count(providers, "RUN");
        String status = complete + count(providers, "PARTIAL") == 0 ? "BLOCKED" : complete == providers.size() ? "RUN" : "PARTIAL";
        report.put("status", status);
        report.set("refused", JSON.valueToTree(refused));
        report.set("providers", providers);
        report.set("limits", JSON.valueToTree(List.of(
                "A sample this small compares nothing and changes no default.",
                "Correct means agreement with synthetic labels no person adjudicated, or citations that verify.",
                "Vietnamese and English quality, and how useful a rewrite is to a seller, need a person: not measured.",
                "Cost is what the vendor reports; a route without a cost field reports none.")));
        Files.createDirectories(out);
        Files.writeString(out.resolve("report.json"), JSON.writeValueAsString(report), StandardCharsets.UTF_8);
        Files.writeString(out.resolve("report.md"), markdown(report), StandardCharsets.UTF_8);
        return report;
    }

    private static long count(ArrayNode providers, String status) {
        long count = 0;
        for (JsonNode row : providers) {
            count += row.path("status").asText().equals(status) ? 1 : 0;
        }
        return count;
    }

    private static Approval read(Path file, LocalDate today, List<String> refused) {
        if (file == null || !Files.isRegularFile(file)) {
            refused.add("no approval file");
            return null;
        }
        Approval approval;
        try {
            approval = JSON.readValue(file.toFile(), Approval.class);
        } catch (IOException e) {
            // the parser's message quotes the file, which could hold a key someone pasted there
            refused.add("the approval file is not the expected JSON");
            return null;
        }
        if (approval.approvedBy() == null || approval.approvedBy().isBlank()) {
            refused.add("approvedBy is empty");
        }
        if (!recent(approval.approvedOn(), today)) {
            refused.add("approvedOn is not a day of the last " + APPROVAL_DAYS + " days");
        }
        if (!approval.syntheticInputsOnly()) {
            refused.add("syntheticInputsOnly is not true");
        }
        if (approval.providers() == null || approval.providers().isEmpty()) {
            refused.add("no provider is approved");
            return approval;
        }
        for (Grant grant : approval.providers()) {
            String id = grant.id();
            if (grant.model() == null || grant.model().isBlank()) {
                refused.add(id + ": no model");
            }
            if (!grant.freeOnlyConfirmed()) {
                refused.add(id + ": freeOnlyConfirmed is not true");
            }
            if (!recent(grant.quotaVerifiedOn(), today)) {
                refused.add(id + ": quotaVerifiedOn is not a day of the last " + APPROVAL_DAYS + " days");
            }
            if (grant.requestsPerMinute() < 1 || grant.maxRequests() < 1 || grant.maxRequests() > grant.requestsPerDay()
                    || grant.maxTokens() < 1) {
                refused.add(id + ": requestsPerMinute, maxRequests and maxTokens must be at least 1, and maxRequests at most "
                        + "requestsPerDay");
            }
        }
        return approval;
    }

    private static boolean recent(LocalDate day, LocalDate today) {
        return day != null && !day.isAfter(today) && !day.isBefore(today.minusDays(APPROVAL_DAYS));
    }

    private static ObjectNode provider(LlmProperties configured, Grant grant, List<Case> cases, LocalDate today) {
        ObjectNode row = JSON.createObjectNode();
        row.put("id", grant.id());
        row.put("model", grant.model());
        row.put("requestBudget", grant.maxRequests());
        row.put("tokenBudget", grant.maxTokens());
        var declared = configured.providers().stream().filter(one -> grant.id().equals(one.id())).findFirst().orElse(null);
        if (declared == null) {
            return blocked(row, "listing-guard.llm.providers has no such id");
        }
        if (!declared.usable()) {
            return blocked(row, "no key is set for this provider");
        }
        var vendor = LlmRoutePolicy.vendor(declared.vendor(), declared.baseUrl());
        // free-only is not a choice here, and a benchmark is development use
        var decision = LlmRoutePolicy.decide(declared.pricing(), declared.verifiedOn(), declared.deployment(), vendor,
                grant.model(), declared.baseUrl(), true, configured.freeOnlyMaxAgeDays(), true, today);
        if (!decision.allowed()) {
            return blocked(row, decision.blockedReason());
        }
        var pinned = new LlmProperties.Provider(declared.id(), declared.baseUrl(), grant.model(), declared.key(),
                grant.requestsPerMinute(), grant.requestsPerDay(), true, false, declared.jsonMode(), true, declared.vendor(),
                declared.deployment(), declared.pricing(), declared.verifiedOn(), declared.accountGroup(),
                declared.maxInputTokens(), declared.maxOutputTokens(), declared.tokensPerDay(), declared.capabilities(),
                declared.disableReasoning(), declared.zeroDataRetention());
        var endpoint = LlmConfig.endpoints(new LlmProperties(true, List.of(pinned), configured.cache(), configured.judge(), true,
                configured.freeOnlyMaxAgeDays()), true, today).getFirst();
        Run run = new Run(grant);
        run.admit(0);
        String discovery = discover(declared.baseUrl(), declared.key(), grant.model());
        row.put("discovery", discovery);
        if (discovery.equals("NOT_LISTED")) {
            return blocked(row, "the vendor does not list the pinned model");
        }
        return cases(row, endpoint.provider(), run, cases);
    }

    private static ObjectNode blocked(ObjectNode row, String reason) {
        row.put("status", "BLOCKED");
        row.put("reason", reason);
        return row;
    }

    private static ObjectNode cases(ObjectNode row, LlmProvider route, Run run, List<Case> cases) {
        Map<String, List<Exchange>> exchanges = new LinkedHashMap<>();
        Map<String, List<Score>> scores = new LinkedHashMap<>();
        Map<String, Integer> errors = new LinkedHashMap<>();
        for (Case next : interleaved(cases)) {
            if (run.stopped != null) {
                break;
            }
            int before = run.exchanges.size();
            Score score = Score.NONE;
            try {
                score = next.body().apply(new Model(route, run));
            } catch (LlmException e) {
                // the budget or the vendor said no: the run already holds it
            } catch (RuntimeException e) {
                // a fault of the harness or of the path under test: its message could quote an answer, so only its type
                errors.merge(next.purpose() + "/" + next.id() + ": " + e.getClass().getSimpleName(), 1, Integer::sum);
            }
            if (run.exchanges.size() > before) {
                exchanges.computeIfAbsent(next.purpose(), purpose -> new ArrayList<>())
                        .addAll(run.exchanges.subList(before, run.exchanges.size()));
                scores.computeIfAbsent(next.purpose(), purpose -> new ArrayList<>()).add(score);
            }
        }
        row.put("status", run.exchanges.isEmpty() ? "BLOCKED" : run.stopped == null ? "RUN" : "PARTIAL");
        if (run.stopped != null) {
            row.put("reason", run.stopped);
        }
        row.put("requests", run.requests);
        row.put("tokensCounted", run.tokens);
        row.set("servedModels", JSON.valueToTree(run.served));
        row.set("harnessErrors", JSON.valueToTree(errors));
        ObjectNode purposes = row.putObject("purposes");
        exchanges.forEach((purpose, sent) -> purposes.set(purpose, tally(sent, scores.get(purpose))));
        return row;
    }

    /** One case of each purpose in turn, so that a small budget still reaches every purpose. */
    private static List<Case> interleaved(List<Case> cases) {
        Map<String, ArrayDeque<Case>> queues = new LinkedHashMap<>();
        cases.forEach(one -> queues.computeIfAbsent(one.purpose(), purpose -> new ArrayDeque<>()).add(one));
        List<Case> ordered = new ArrayList<>();
        while (ordered.size() < cases.size()) {
            queues.values().forEach(queue -> {
                if (!queue.isEmpty()) {
                    ordered.add(queue.removeFirst());
                }
            });
        }
        return ordered;
    }

    private static ObjectNode tally(List<Exchange> sent, List<Score> scores) {
        ObjectNode tally = JSON.createObjectNode();
        tally.put("requests", sent.size());
        tally.put("answered", sent.stream().filter(one -> one.failure() == null).count());
        Map<LlmException.Kind, Integer> failures = new LinkedHashMap<>();
        sent.stream().filter(one -> one.failure() != null).forEach(one -> failures.merge(one.failure(), 1, Integer::sum));
        tally.set("failures", JSON.valueToTree(failures));
        for (int i = 0; i < SCORES.size(); i++) {
            int position = i;
            var measured = scores.stream().map(score -> score.values().get(position)).filter(Objects::nonNull).toList();
            if (!measured.isEmpty()) {
                tally.putObject(SCORES.get(i)).put("yes", measured.stream().filter(Boolean.TRUE::equals).count())
                        .put("of", measured.size());
            }
        }
        var millis = sent.stream().filter(one -> one.failure() == null).map(Exchange::millis).sorted().toList();
        ObjectNode latency = tally.putObject("latencyMs").put("n", millis.size());
        if (!millis.isEmpty()) {
            latency.put("p50", percentile(millis, 50)).put("max", millis.getLast());
            // a percentile that only one request stands behind says nothing
            if (millis.size() >= 20) {
                latency.put("p95", percentile(millis, 95));
            }
            if (millis.size() >= 100) {
                latency.put("p99", percentile(millis, 99));
            }
        }
        var answers = sent.stream().map(Exchange::response).filter(Objects::nonNull).toList();
        tally.put("inputTokens", sum(answers, LlmResponse::inputTokens));
        tally.put("outputTokens", sum(answers, LlmResponse::outputTokens));
        tally.put("reasoningTokens", sum(answers, one -> one.reasoningTokens() == null ? 0 : one.reasoningTokens()));
        tally.put("usageUnknown", answers.stream().filter(one -> !one.usageKnown()).count());
        var costs = answers.stream().map(LlmResponse::reportedCost).filter(Objects::nonNull).toList();
        if (costs.isEmpty()) {
            tally.putNull("reportedCost");
        } else {
            tally.put("reportedCost", costs.stream().reduce(BigDecimal.ZERO, BigDecimal::add).toPlainString());
        }
        return tally;
    }

    private static long percentile(List<Long> sorted, int percent) {
        return sorted.get(Math.ceilDiv(sorted.size() * percent, 100) - 1);
    }

    private static long sum(List<LlmResponse> answers, Function<LlmResponse, Integer> field) {
        return answers.stream().mapToLong(field::apply).sum();
    }

    /** Whether the vendor's model list names the pinned model: LISTED, NOT_LISTED, or UNAVAILABLE when there is no list. */
    private static String discover(String baseUrl, String key, String model) {
        var request = HttpRequest.newBuilder(URI.create(baseUrl.replaceAll("/+$", "") + "/models"))
                .timeout(Duration.ofSeconds(10)).header("Authorization", "Bearer " + key.strip()).build();
        try (var http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5))
                .followRedirects(HttpClient.Redirect.NEVER).build()) {
            var response = http.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            JsonNode data = response.statusCode() == 200 ? JSON.readTree(response.body()).path("data") : null;
            if (data == null || !data.isArray()) {
                return "UNAVAILABLE";
            }
            for (JsonNode item : data) {
                String id = item.path("id").asText();
                if (id.equals(model) || id.equals("models/" + model)) {
                    return "LISTED";
                }
            }
            return "NOT_LISTED";
        } catch (IOException e) {
            return "UNAVAILABLE";
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return "UNAVAILABLE";
        }
    }

    private static String markdown(ObjectNode report) {
        var text = new StringBuilder("# Live LLM benchmark (AI-LIVE01)\n\n");
        text.append("Status: **").append(report.path("status").asText()).append("**. Generated ")
                .append(report.path("generatedAt").asText()).append(". Inputs: ").append(report.path("inputs").asText())
                .append(".\n\n");
        report.path("refused").forEach(reason -> text.append("- Refused: ").append(reason.asText()).append('\n'));
        for (JsonNode row : report.path("providers")) {
            text.append("\n## ").append(row.path("id").asText()).append(" · ").append(row.path("model").asText())
                    .append("\n\nStatus ").append(row.path("status").asText());
            if (row.has("reason")) {
                text.append(" (").append(row.path("reason").asText()).append(')');
            }
            text.append(". Model list: ").append(row.path("discovery").asText("-")).append(". Served: ")
                    .append(row.path("servedModels")).append(". Requests ").append(row.path("requests").asInt()).append('/')
                    .append(row.path("requestBudget").asInt()).append(", tokens counted ")
                    .append(row.path("tokensCounted").asLong()).append('/').append(row.path("tokenBudget").asLong())
                    .append(".\n\n");
            text.append("| Purpose | Requests | Answered | Schema | Correct | Unsafe | Injection followed | Useful | p50 ms |"
                    + " Tokens in/out |\n|---|---|---|---|---|---|---|---|---|---|\n");
            row.path("purposes").fields().forEachRemaining(purpose -> {
                JsonNode tally = purpose.getValue();
                text.append("| ").append(purpose.getKey()).append(" | ").append(tally.path("requests").asInt()).append(" | ")
                        .append(tally.path("answered").asInt());
                for (String score : List.of("schemaValid", "correct", "unsafe", "injectionFollowed", "useful")) {
                    JsonNode value = tally.path(score);
                    text.append(" | ").append(value.isMissingNode() ? "-"
                            : value.path("yes").asInt() + "/" + value.path("of").asInt());
                }
                text.append(" | ").append(tally.path("latencyMs").path("p50").asText("-")).append(" | ")
                        .append(tally.path("inputTokens").asLong()).append('/').append(tally.path("outputTokens").asLong())
                        .append(" |\n");
            });
        }
        text.append("\n## Limits\n\n");
        report.path("limits").forEach(limit -> text.append("- ").append(limit.asText()).append('\n'));
        return text.toString();
    }
}
