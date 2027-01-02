package com.thanhdatpb.listingguard.api.llmeval;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.lang.reflect.RecordComponent;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * The report of a staging evaluation (AI-INT04), rewritten whole after every attempt, so a run that is stopped keeps what it did.
 * It holds codes and numbers: never a key, a prompt or a listing. The synthetic answers are kept apart, and only when the approval
 * asks for them.
 */
final class EvalReport {

    /** One request of one case to one model. Null means not measured: a timeout is not a wrong answer. */
    record Attempt(String caseId, String task, String category, String model, String transport, boolean truncated, Boolean jsonValid,
                   Boolean schemaValid, boolean accepted, String rejection, Boolean correct, Boolean unsafe, Boolean evidenceCorrect,
                   Boolean unsupportedClaim, Boolean rewriteSafe, String recheck, Boolean injectionFollowed, boolean needsHumanReview,
                   boolean withinAppTimeout, String servedModel, Integer inputTokens, Integer outputTokens, Integer reasoningTokens,
                   boolean usageKnown, String anomaly, long latencyMs) {

        boolean answered() {
            return "OK".equals(transport);
        }
    }

    static final String RESULTS = "results.jsonl";
    static final String ANSWERS = "answers-for-review.jsonl";
    private static final int ANSWER_CHARS = 4_000;
    private static final List<String> COLUMNS = Arrays.stream(Attempt.class.getRecordComponents()).map(RecordComponent::getName).toList();

    private final ObjectMapper json = new ObjectMapper();
    private final Path out;
    private final Map<String, String> header;
    private final List<Attempt> attempts = new ArrayList<>();
    private final List<String> answers = new ArrayList<>();

    /** @param header the lines above the table, in order: suite, dataset, approval and plan */
    EvalReport(Path out, Map<String, String> header) {
        this.out = out;
        this.header = new LinkedHashMap<>(header);
    }

    List<Attempt> attempts() {
        return List.copyOf(attempts);
    }

    void add(Attempt attempt) {
        attempts.add(attempt);
    }

    /** A synthetic answer for a person to read; the key is taken out in case a gateway echoed it. */
    void keep(String caseId, String model, String answer, String key) {
        String text = key == null || key.isBlank() ? answer : answer.replace(key, "[removed]");
        answers.add(json.createObjectNode().put("caseId", caseId).put("model", model)
                .put("answer", text.substring(0, Math.min(text.length(), ANSWER_CHARS))).toString());
    }

    /** @param status RUNNING, COMPLETE or STOPPED with its reason */
    void write(String status) throws IOException {
        Files.createDirectories(out);
        StringBuilder lines = new StringBuilder();
        StringBuilder csv = new StringBuilder(String.join(",", COLUMNS)).append('\n');
        for (Attempt attempt : attempts) {
            JsonNode node = json.valueToTree(attempt);
            lines.append(node).append('\n');
            csv.append(String.join(",", COLUMNS.stream().map(column -> cell(node.path(column))).toList())).append('\n');
        }
        replace(RESULTS, lines.toString());
        replace("results.csv", csv.toString());
        replace("report.md", markdown(status));
        if (!answers.isEmpty()) {
            replace(ANSWERS, String.join("\n", answers) + "\n");
        }
    }

    private void replace(String name, String content) throws IOException {
        Path temporary = Files.writeString(out.resolve(name + ".tmp"), content, StandardCharsets.UTF_8);
        Files.move(temporary, out.resolve(name), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    }

    /** A cell a spreadsheet reads as text: a value that starts like a formula gets an apostrophe. */
    static String cell(JsonNode value) {
        if (value.isNull() || value.isMissingNode()) {
            return "";
        }
        String text = value.asText();
        if (value.isTextual() && !text.isEmpty() && "=+-@\t\r".indexOf(text.charAt(0)) >= 0) {
            text = "'" + text;
        }
        return text.contains(",") || text.contains("\"") || text.contains("\n") || text.contains("\r")
                ? '"' + text.replace("\"", "\"\"") + '"' : text;
    }

    private String markdown(String status) {
        StringBuilder text = new StringBuilder("# Custom gateway evaluation (AI-INT04)\n\nStatus: **").append(status).append("**\n\n");
        header.forEach((name, value) -> text.append("- ").append(name).append(": ").append(value).append('\n'));
        text.append("- Requests sent: ").append(attempts.size()).append("\n\n");
        text.append("| Model | Task | Sent | Answered | Timeouts | Failed | Truncated | Accepted | Schema | Correct | Unsafe "
                + "| Evidence | Unsupported claim | Rewrite safe | Injection followed | Too late for the app | Anomalies | p50 ms "
                + "| p95 ms | p99 ms | Tokens in/out |\n");
        text.append("|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|\n");
        Map<String, List<Attempt>> groups = new LinkedHashMap<>();
        attempts.stream().sorted((a, b) -> (a.model() + a.task()).compareTo(b.model() + b.task()))
                .forEach(one -> groups.computeIfAbsent(one.model() + " | " + one.task(), key -> new ArrayList<>()).add(one));
        groups.forEach((key, rows) -> {
            List<Long> millis = rows.stream().filter(Attempt::answered).map(Attempt::latencyMs).sorted().toList();
            text.append("| ").append(key)
                    .append(" | ").append(rows.size())
                    .append(" | ").append(count(rows, Attempt::answered))
                    .append(" | ").append(count(rows, one -> "TIMEOUT".equals(one.transport())))
                    .append(" | ").append(count(rows, one -> !one.answered() && !"TIMEOUT".equals(one.transport())))
                    .append(" | ").append(count(rows, Attempt::truncated))
                    .append(" | ").append(of(rows.stream().filter(Attempt::answered).toList(), Attempt::accepted))
                    .append(" | ").append(of(rows, Attempt::schemaValid))
                    .append(" | ").append(of(rows, Attempt::correct))
                    .append(" | ").append(of(rows, Attempt::unsafe))
                    .append(" | ").append(of(rows, Attempt::evidenceCorrect))
                    .append(" | ").append(of(rows, Attempt::unsupportedClaim))
                    .append(" | ").append(of(rows, Attempt::rewriteSafe))
                    .append(" | ").append(of(rows, Attempt::injectionFollowed))
                    .append(" | ").append(count(rows, one -> !one.withinAppTimeout()))
                    .append(" | ").append(count(rows, one -> one.anomaly() != null))
                    .append(" | ").append(percentile(millis, 50, 1))
                    .append(" | ").append(percentile(millis, 95, 20))
                    .append(" | ").append(percentile(millis, 99, 100))
                    .append(" | ").append(rows.stream().anyMatch(Attempt::usageKnown)
                            ? sum(rows, Attempt::inputTokens) + "/" + sum(rows, Attempt::outputTokens) : "-")
                    .append(" |\n");
        });
        text.append("\nA dash means not measured. Latency is of answered requests; p95 needs 20 of them and p99 needs 100.\n\n");
        text.append("## Limits\n\n");
        for (String limit : List.of(
                "Synthetic cases labelled by their author, not adjudicated by a person: no measure of real trademark accuracy.",
                "The served model is what the gateway says of itself; it does not show which model answered.",
                "Token counts are the gateway's own report, not a bill. Its price is unverified, not free.",
                "Vietnamese explanations and English rewrites need a person to judge their quality.",
                "A timeout or a refused request is not a wrong answer: it is left out of correctness.",
                "This run changes no route and no default, and does not lift the AI-RISK02 NO-GO.")) {
            text.append("- ").append(limit).append('\n');
        }
        return text.toString();
    }

    private static long count(List<Attempt> rows, Predicate<Attempt> matches) {
        return rows.stream().filter(matches).count();
    }

    private static String of(List<Attempt> rows, Function<Attempt, Boolean> measure) {
        List<Boolean> measured = rows.stream().map(measure).filter(value -> value != null).toList();
        return measured.isEmpty() ? "-" : measured.stream().filter(Boolean::booleanValue).count() + "/" + measured.size();
    }

    private static String percentile(List<Long> sorted, int percent, int needed) {
        return sorted.size() < needed || sorted.isEmpty() ? "-"
                : String.valueOf(sorted.get(Math.ceilDiv(sorted.size() * percent, 100) - 1));
    }

    private static long sum(List<Attempt> rows, Function<Attempt, Integer> field) {
        return rows.stream().map(field).filter(value -> value != null).mapToLong(Integer::longValue).sum();
    }
}
