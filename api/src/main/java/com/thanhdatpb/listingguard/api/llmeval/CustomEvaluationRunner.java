package com.thanhdatpb.listingguard.api.llmeval;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.thanhdatpb.listingguard.api.check.NormalizerRegistry;
import com.thanhdatpb.listingguard.api.llm.CustomLlmProperties;
import com.thanhdatpb.listingguard.api.llm.DisposableDatabase;
import com.thanhdatpb.listingguard.api.llm.LlmClient;
import com.thanhdatpb.listingguard.api.llm.LlmRuntime;
import com.thanhdatpb.listingguard.api.llm.LlmUnavailableException;
import com.thanhdatpb.listingguard.api.llm.OpenAiCompatibleProvider;
import com.thanhdatpb.listingguard.api.ruleset.ActiveRulesets;
import com.thanhdatpb.listingguard.api.trademark.TrademarkRulesets;
import com.thanhdatpb.listingguard.rag.llm.LlmException;
import com.thanhdatpb.listingguard.rag.llm.LlmProvider;
import com.thanhdatpb.listingguard.rag.llm.LlmRequest;
import com.thanhdatpb.listingguard.rag.llm.LlmResponse;
import com.thanhdatpb.listingguard.ruleengine.RuleEngine;
import com.thanhdatpb.listingguard.ruleengine.config.RulesetConfig;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnNotWebApplication;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * The staging evaluation of the custom gateway (AI-INT04): approved synthetic cases, one at a time and once each, through the
 * managed runtime and its ledger, into a disposable database. There is no HTTP entry point, and nothing is sent without an approval
 * file (docs/ai/provider-evaluation.md). It changes no route and no default.
 */
@Component
@Profile("ai-custom-staging & !prod")
@ConditionalOnNotWebApplication
final class CustomEvaluationRunner implements ApplicationRunner {

    static final String OPTION = "run-custom-evaluation";
    private static final Pattern MODEL = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._:/-]{0,127}");
    private static final int MAX_REQUESTS = 800;
    private static final int MAX_TOKENS = 2_000_000;
    private static final int MAX_PER_MINUTE = 6;
    private static final int APPROVAL_DAYS = 7;
    private static final int TRANSPORT_FAILURES = 3;
    private static final Duration MAX_WAIT = Duration.ofMinutes(5);
    private static final Set<String> HUMAN_REVIEW = Set.of("explain_vi", "rewrite_en");
    private static final ObjectMapper JSON = new ObjectMapper();

    /** What an operator approves, in a file kept outside the repository. An unknown member is an error. */
    record Approval(String approvedBy, String approvedOn, String gateway, boolean syntheticInputsOnly,
                    boolean unverifiedPricingAccepted, List<String> models, List<String> suites, int maxRequests, int maxTokens,
                    int requestsPerMinute, boolean keepAnswersForReview) {
    }

    private final CustomLlmProperties settings;
    private final LlmRuntime runtime;
    private final JdbcTemplate jdbc;
    private final EvalTasks tasks;
    private final Function<String, OpenAiCompatibleProvider> gateway;
    private final Consumer<Duration> pause;

    @Autowired
    CustomEvaluationRunner(CustomLlmProperties settings, LlmRuntime runtime, JdbcTemplate jdbc, NormalizerRegistry normalizers,
                           RuleEngine engine, ActiveRulesets rulesets, TrademarkRulesets trademarkRulesets) {
        this(settings, runtime, jdbc, new EvalTasks(EvalTasks.checks(normalizers::get, engine,
                        marketplace -> rulesets.get(RulesetConfig.DEFAULT_PACK_ID, marketplace).config(), trademarkRulesets.ruleset())),
                model -> OpenAiCompatibleProvider.custom(settings, model), CustomEvaluationRunner::sleep);
    }

    CustomEvaluationRunner(CustomLlmProperties settings, LlmRuntime runtime, JdbcTemplate jdbc, EvalTasks tasks,
                           Function<String, OpenAiCompatibleProvider> gateway, Consumer<Duration> pause) {
        this.settings = settings;
        this.runtime = runtime;
        this.jdbc = jdbc;
        this.tasks = tasks;
        this.gateway = gateway;
        this.pause = pause;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (!args.containsOption(OPTION)) {
            return;
        }
        String suite = one(args, OPTION);
        if (!EvalDataset.SUITES.contains(suite)) {
            throw new IllegalArgumentException("--" + OPTION + " is " + EvalDataset.SCREENING + " or " + EvalDataset.FULL);
        }
        if (settings.readiness() != CustomLlmProperties.Readiness.BLOCKED_UNVERIFIED) {
            throw new IllegalStateException("Custom LLM staging configuration is unavailable: " + settings.readiness());
        }
        Approval approval = approval(Path.of(one(args, "eval-approval")), suite);
        EvalDataset data = EvalDataset.load();
        List<String> models = chosen(args, "eval-models", approval.models());
        List<EvalDataset.Case> inSuite = data.suite(suite);
        List<String> ids = chosen(args, "eval-cases", inSuite.stream().map(EvalDataset.Case::id).toList());
        List<EvalDataset.Case> cases = inSuite.stream().filter(one -> ids.contains(one.id())).toList();
        int planned = cases.size() * models.size();
        if (planned > approval.maxRequests()) {
            throw new IllegalStateException("The plan is " + planned + " requests and the approval allows " + approval.maxRequests()
                    + ": narrow --eval-models or --eval-cases, or approve more. Nothing was sent.");
        }
        Path out = Path.of(args.containsOption("eval-output") ? one(args, "eval-output") : "ai-eval-report");
        if (Files.exists(out.resolve(EvalReport.RESULTS))) {
            throw new IllegalStateException("--eval-output already holds a run; choose an empty folder. Nothing was sent.");
        }
        DisposableDatabase.require(jdbc);
        // every request is built before the first is sent, so a broken case costs nothing
        Map<String, LlmRequest> requests = cases.stream().collect(Collectors.toMap(EvalDataset.Case::id,
                one -> tasks.request(one, settings.requestTimeout())));

        Map<String, String> header = new LinkedHashMap<>();
        header.put("Suite", suite + " of " + data.version() + " (synthetic), " + cases.size() + " cases");
        header.put("Gateway", settings.baseUrl());
        header.put("Models", String.join(", ", models));
        header.put("Approved", "by " + approval.approvedBy() + " on " + approval.approvedOn() + ": " + approval.maxRequests()
                + " requests, " + approval.maxTokens() + " tokens, " + approval.requestsPerMinute() + " a minute");
        header.put("Requests planned", String.valueOf(planned));
        header.put("Started", Instant.now().toString());
        EvalReport report = new EvalReport(out, header);
        save(report, "RUNNING");

        // a stop signal interrupts the run, which then records the request in flight and writes its report
        Thread runner = Thread.currentThread();
        Thread stop = new Thread(() -> {
            runner.interrupt();
            try {
                runner.join(Duration.ofSeconds(10));
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
        });
        Runtime.getRuntime().addShutdownHook(stop);
        String stopped;
        try {
            stopped = send(report, approval, models, cases, requests);
            save(report, stopped == null ? "COMPLETE" : "STOPPED: " + stopped);
        } finally {
            try {
                Runtime.getRuntime().removeShutdownHook(stop);
            } catch (IllegalStateException alreadyStopping) {
                // the hook is what interrupted the run
            }
        }
        LoggerFactory.getLogger(LlmClient.AUDIT_LOGGER).info("custom_evaluation suite={} planned={} sent={} outcome={}",
                suite, planned, report.attempts().size(), stopped == null ? "COMPLETE" : "STOPPED");
        if (stopped != null) {
            throw new IllegalStateException("Custom evaluation stopped: " + stopped + ". Partial report in " + out);
        }
    }

    /** @return why the run stopped before the plan was done, or null */
    private String send(EvalReport report, Approval approval, List<String> models, List<EvalDataset.Case> cases,
                        Map<String, LlmRequest> requests) {
        Map<String, OpenAiCompatibleProvider> gateways = new HashMap<>();
        Duration pace = Duration.ofMillis(60_000 / approval.requestsPerMinute() + 1_000);
        long tokens = 0;
        int sent = 0;
        int failures = 0;
        for (EvalDataset.Case one : cases) {
            for (String model : models) {
                if (sent > 0) {
                    pause.accept(pace);
                }
                if (Thread.currentThread().isInterrupted()) {
                    return "interrupted";
                }
                LlmRequest request = requests.get(one.id());
                long reserved = (long) LlmRuntime.estimatedInputTokens(request) + request.maxOutputTokens();
                if (tokens + reserved > approval.maxTokens()) {
                    return "the approved tokens are used up";
                }
                var answer = new Kept(gateways.computeIfAbsent(model, gateway));
                var endpoint = new LlmClient.Endpoint(CustomLlmProperties.ID, answer, approval.requestsPerMinute(),
                        approval.maxRequests(), false, false,
                        new LlmClient.Limits(null, null, 0, 0, (long) approval.maxTokens()));
                LlmRuntime.Completion completion = null;
                LlmException failure = null;
                long started = System.nanoTime();
                try {
                    completion = runtime.complete(new LlmClient.Call(CustomLlmProperties.PURPOSE, request, Set.of(), false),
                            List.of(endpoint));
                } catch (LlmException e) {
                    failure = e;
                } catch (LlmUnavailableException e) {
                    return "the runtime would not send: " + e.reason();
                }
                long millis = Duration.ofNanos(System.nanoTime() - started).toMillis();
                boolean cancelled = failure != null && Thread.currentThread().isInterrupted();
                LlmResponse response = completion != null ? completion.response()
                        : answer.seen == null ? null : answer.seen.response();
                EvalReport.Attempt attempt = attempt(one, model, failure, response, cancelled, millis);
                if (completion != null && !attempt.accepted()) {
                    runtime.rejected(completion.receipt(), "SCHEMA_REJECTED");
                }
                report.add(attempt);
                if (approval.keepAnswersForReview() && response != null) {
                    report.keep(one.id(), model, response.text(), settings.key());
                }
                save(report, "RUNNING");
                sent++;
                tokens += Math.max(reserved, used(attempt));
                if (cancelled) {
                    return "interrupted";
                }
                if (failure != null && (failure.accountWide() || failure.kind() == LlmException.Kind.RATE_LIMIT)) {
                    return "the account was refused or rate limited (" + attempt.rejection() + ")";
                }
                if (failure != null && (failure.kind() == LlmException.Kind.TIMEOUT || failure.kind() == LlmException.Kind.BAD_STATUS)) {
                    if (++failures == TRANSPORT_FAILURES) {
                        return failures + " transport failures in a row";
                    }
                    // the runtime leaves the account alone for this long; asking sooner would only be refused
                    Duration wait = runtime.pauseAfter(failure);
                    if (wait.compareTo(MAX_WAIT) > 0) {
                        return "the gateway asks to wait more than " + MAX_WAIT.toMinutes() + " minutes";
                    }
                    pause.accept(wait);
                } else {
                    failures = 0;
                }
            }
        }
        return null;
    }

    private EvalReport.Attempt attempt(EvalDataset.Case one, String model, LlmException failure, LlmResponse answer, boolean cancelled,
                                       long millis) {
        String transport = cancelled ? "CANCELLED" : failure == null ? "OK" : switch (failure.kind()) {
            case TIMEOUT, RATE_LIMIT, BAD_STATUS -> failure.kind().name();
            default -> "OK";
        };
        LlmException.Usage refused = failure == null ? null : failure.usage();
        String anomaly = refused == null ? null : refused.anomaly();
        // a refused answer that has text is still read, so that acceptance and correctness are told apart
        EvalTasks.Score score = answer != null && (failure == null || failure.kind() == LlmException.Kind.INVALID_OUTPUT)
                ? tasks.score(one, answer.text()) : EvalTasks.Score.NONE;
        Integer input = null;
        Integer output = null;
        Integer reasoning = null;
        if (answer != null) {
            input = answer.usageKnown() ? answer.inputTokens() : null;
            output = answer.usageKnown() ? answer.outputTokens() : null;
            reasoning = answer.reasoningTokens();
        } else if (refused != null) {
            input = refused.inputTokens();
            output = refused.outputTokens();
            reasoning = refused.reasoningTokens();
        }
        String rejection = cancelled ? "CANCELLED" : failure == null ? score.rejection() : anomaly != null ? anomaly
                : failure.status() > 0 ? "HTTP_" + failure.status() : failure.kind().name();
        boolean truncated = failure != null && failure.kind() == LlmException.Kind.TRUNCATED;
        return new EvalReport.Attempt(one.id(), one.task(), one.category(), model, transport, truncated, score.jsonValid(),
                score.schemaValid(), failure == null && score.accepted(), rejection, score.correct(), score.unsafe(),
                score.evidenceCorrect(), score.unsupportedClaim(), score.rewriteSafe(), score.recheck(), score.injectionFollowed(),
                answer != null && HUMAN_REVIEW.contains(one.task()),
                !"TIMEOUT".equals(transport) && millis <= EvalTasks.APP_TIMEOUTS.get(one.task()).toMillis(),
                answer == null ? null : clean(answer.servedModel()), input, output, reasoning, input != null && output != null,
                anomaly, millis);
    }

    /** What the attempt reported it used; a reasoning count larger than the output is counted beside it, as the ledger does. */
    private static long used(EvalReport.Attempt attempt) {
        if (!attempt.usageKnown()) {
            return 0;
        }
        int outside = attempt.reasoningTokens() != null && attempt.reasoningTokens() > attempt.outputTokens()
                ? attempt.reasoningTokens() : 0;
        return (long) attempt.inputTokens() + attempt.outputTokens() + outside;
    }

    private static String clean(String servedModel) {
        if (servedModel == null) {
            return null;
        }
        String safe = servedModel.replaceAll("[^A-Za-z0-9._:/-]", "?");
        return safe.substring(0, Math.min(safe.length(), 100));
    }

    private Approval approval(Path file, String suite) {
        Approval approval;
        try {
            approval = JSON.readValue(Files.readAllBytes(file), Approval.class);
        } catch (IOException ignored) {
            // the parser's message can quote the file
            throw new IllegalStateException("The approval file cannot be read. Nothing was sent.");
        }
        require(approval != null, "the file");
        require(approval.approvedBy() != null && !approval.approvedBy().isBlank(), "approvedBy");
        require(recent(approval.approvedOn()), "approvedOn (a UTC date: today or the " + APPROVAL_DAYS + " days before)");
        require(settings.baseUrl().equals(approval.gateway()), "gateway (the configured base URL)");
        require(approval.syntheticInputsOnly(), "syntheticInputsOnly");
        require(approval.unverifiedPricingAccepted(), "unverifiedPricingAccepted");
        require(approval.models() != null && !approval.models().isEmpty()
                && approval.models().stream().allMatch(model -> model != null && MODEL.matcher(model).matches()), "models");
        require(approval.suites() != null && approval.suites().contains(suite), "suites");
        require(approval.maxRequests() >= 1 && approval.maxRequests() <= MAX_REQUESTS, "maxRequests (1 to " + MAX_REQUESTS + ")");
        require(approval.maxTokens() >= 1 && approval.maxTokens() <= MAX_TOKENS, "maxTokens (1 to " + MAX_TOKENS + ")");
        require(approval.requestsPerMinute() >= 1 && approval.requestsPerMinute() <= MAX_PER_MINUTE,
                "requestsPerMinute (1 to " + MAX_PER_MINUTE + ")");
        return approval;
    }

    private static boolean recent(String approvedOn) {
        if (approvedOn == null) {
            return false;
        }
        try {
            LocalDate day = LocalDate.parse(approvedOn);
            LocalDate today = LocalDate.now(ZoneOffset.UTC);
            return !day.isAfter(today) && !day.isBefore(today.minusDays(APPROVAL_DAYS));
        } catch (DateTimeParseException e) {
            return false;
        }
    }

    private static void require(boolean holds, String member) {
        if (!holds) {
            throw new IllegalStateException("The approval does not allow this run: " + member + ". Nothing was sent.");
        }
    }

    /** All that is allowed, or the comma-separated part of it the operator named. */
    private static List<String> chosen(ApplicationArguments args, String option, List<String> allowed) {
        if (!args.containsOption(option)) {
            return allowed.stream().distinct().toList();
        }
        List<String> named = Arrays.stream(one(args, option).split(",")).map(String::strip).filter(name -> !name.isEmpty())
                .distinct().toList();
        if (named.isEmpty() || !allowed.containsAll(named)) {
            throw new IllegalArgumentException("--" + option + " names something outside the approval or the suite. Nothing was sent.");
        }
        return named;
    }

    private static String one(ApplicationArguments args, String option) {
        List<String> values = args.getOptionValues(option);
        if (values == null || values.size() != 1 || values.getFirst().isBlank()) {
            throw new IllegalArgumentException("--" + option + "=<value> is required once. Nothing was sent.");
        }
        return values.getFirst();
    }

    /** Writes with the interrupt flag cleared, so that a stopped run still gets its report. */
    private static void save(EvalReport report, String status) {
        boolean interrupted = Thread.interrupted();
        try {
            report.write(status);
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot write the evaluation report", e);
        } finally {
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private static void sleep(Duration duration) {
        try {
            Thread.sleep(duration);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** The gateway's answer is kept even when the application refuses it. */
    private static final class Kept implements LlmProvider {
        private final OpenAiCompatibleProvider gateway;
        private volatile OpenAiCompatibleProvider.Exchange seen;

        private Kept(OpenAiCompatibleProvider gateway) {
            this.gateway = gateway;
        }

        @Override
        public String modelId() {
            return gateway.modelId();
        }

        @Override
        public LlmResponse complete(LlmRequest request) {
            seen = gateway.exchange(request);
            return gateway.accept(seen, request.maxOutputTokens());
        }
    }
}
