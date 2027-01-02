package com.thanhdatpb.listingguard.api.trademark.judge;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.thanhdatpb.listingguard.api.llm.LlmClient;
import com.thanhdatpb.listingguard.api.llm.LlmDataClass;
import com.thanhdatpb.listingguard.api.llm.LlmProperties;
import com.thanhdatpb.listingguard.api.llm.LlmUnavailableException;
import com.thanhdatpb.listingguard.rag.llm.LlmRequest;
import com.thanhdatpb.listingguard.trademark.CanonicalInput;
import com.thanhdatpb.listingguard.trademark.Evidence;
import com.thanhdatpb.listingguard.trademark.JudgeBasis;
import com.thanhdatpb.listingguard.trademark.LlmJudgement;
import com.thanhdatpb.listingguard.trademark.LlmJudgement.Judged;
import com.thanhdatpb.listingguard.trademark.LlmJudgement.Verdict;
import com.thanhdatpb.listingguard.trademark.TrademarkCheckInput;
import com.thanhdatpb.listingguard.trademark.TrademarkResult;
import com.thanhdatpb.listingguard.trademark.catalog.CatalogMark;
import com.thanhdatpb.listingguard.trademark.catalog.TrademarkCatalog;
import java.io.IOException;
import java.text.Normalizer;
import java.time.Clock;
import java.time.Duration;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Asks a language model whether the word a catalog finding matched is a brand or an ordinary word in its sentence (ADR-036 item 8).
 * It sends the mark, its Nice classes, the field and a short span of text around the match, and nothing else of the listing. What
 * the answer may change is decided by {@link LlmJudgement}, which can annotate a MEDIUM catalog finding while preserving its level.
 *
 * <p>With the prompt version {@code trademark-judge-2026-12} (ADR-051) it also sends an evidence pack the program computed in code:
 * the catalog's distinctiveness signals, whether the mark's Nice class is one of the declared product type, the last TSDR status the
 * catalog recorded and this client's nearest verified decision, each {@code unknown} when the program does not have it. The pack is
 * for the model to read; no rule in the program uses it, which findings are looked at does not change, and a demotion still comes only
 * from {@link LlmJudgement}. With the default prompt version nothing is gathered and the request is the one of ADR-036.
 *
 * <p>Inactive (the default) it returns the result it was given and adds nothing to the analysis version, so a check is exactly what
 * it was before. It is also inactive when no provider may receive listing text: nothing is sent and the result is not marked
 * incomplete, because that is a setting and not a failure.
 */
@Component
public class TrademarkContextJudge {

    public static final String PURPOSE = "trademark_context_judge";
    public static final String COMPONENT = "llm_judge";

    private static final Logger log = LoggerFactory.getLogger(TrademarkContextJudge.class);
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final int REASON_MAX = 200;
    /** Registers, serial and class numbers, and conclusions of law, in Vietnamese and English: no sentence of a listing shows them. */
    private static final Pattern BEYOND_THE_SENTENCE = Pattern.compile("(?iu)registr|\\bregister|serial|uspto|euipo|\\bwipo\\b|\\d{6,}"
            + "|nice\\s*class|class\\s*\\d|legal|lawful|infring|clearance|cleared|public domain|free to use|safe to (use|sell|publish|list)"
            + "|no risk|not (a )?(trade ?mark)|đăng ký|nhóm\\s*\\d|lớp\\s*\\d|hợp pháp|vi phạm|được phép|tự do sử dụng|an toàn (để|khi)"
            + "|(không|chẳng) (có )?rủi ro|không phải (là )?nhãn hiệu");
    private static final Set<LlmDataClass> LISTING_TEXT = EnumSet.of(LlmDataClass.LISTING_TEXT);
    /** What an answer that cannot be read counts as: unsure, and told apart by identity so it is recorded as refused (ADR-146). */
    private static final Judged UNREADABLE = new Judged(Verdict.UNSURE, "");

    private final LlmClient client;
    private final LlmProperties.Judge settings;
    private final boolean requested;
    private final JudgePrompt prompt;
    private final JudgeEvidenceGatherer gatherer;

    @Autowired
    public TrademarkContextJudge(LlmClient client, LlmProperties properties, JudgeEvidenceGatherer gatherer) {
        this.client = client;
        this.settings = properties.judge();
        // an unknown prompt version stops the start whether or not the judge is on: a typo must not wait for the day it is switched on
        if (!JudgePrompt.VERSIONS.contains(settings.promptVersion())) {
            JudgePrompt.forVersion(settings.promptVersion());
        }
        this.requested = properties.enabled() && settings.enabled();
        this.prompt = requested ? JudgePrompt.forVersion(settings.promptVersion()) : null;
        this.gatherer = gatherer;
        if (requested && !client.canServe(LISTING_TEXT)) {
            log.warn("listing-guard.llm.judge.enabled is true but no LLM provider may receive listing text "
                    + "(listing-text-allowed is false for all): the judge is inactive and sends nothing");
        }
    }

    /** A judge with no TSDR table and no verified cases to read: the evidence of those two is {@code unknown}. */
    public TrademarkContextJudge(LlmClient client, LlmProperties properties) {
        this(client, properties, JudgeEvidenceGatherer.none());
    }

    /** A judge that never does anything. */
    public static TrademarkContextJudge off() {
        return new TrademarkContextJudge(LlmClient.disabled(Clock.systemUTC()),
                new LlmProperties(false, List.of(), new LlmProperties.Cache(1, Duration.ofHours(1)),
                        new LlmProperties.Judge(false, 8, 160, 600, Duration.ofSeconds(20), JudgePrompt.DEFAULT_VERSION)));
    }

    /** True when a check is judged: the judge is on and at least one provider may receive listing text. */
    public boolean active() {
        return requested && client.canServe(LISTING_TEXT);
    }

    /**
     * The fingerprint component of the analysis version (ADR-036 item 9): prompt version and hash, the models in the order they are
     * tried, and the settings that change what is sent. Empty when the judge is not active, so the fingerprint is the old one.
     */
    public Map<String, String> fingerprintComponents() {
        return fingerprintComponents(JudgeContext.NONE);
    }

    /**
     * The same for the check of one client. With an evidence prompt and verified cases switched on, a digest of the client's active
     * verified trademark cases is added: a result judged with a decision is not served once the decision is revoked or a new one is
     * made. The TSDR status is deliberately not in the digest: the {@code tsdr-status} job is global and would invalidate every client's
     * cached result at each run, and the status is a hint that the answer, like the model's reason, records as of the check.
     */
    public Map<String, String> fingerprintComponents(JudgeContext context) {
        if (!active()) {
            return Map.of();
        }
        String models = String.join(",", client.modelIds(PURPOSE, LISTING_TEXT, settings.maxOutputTokens()));
        String component = prompt.identity() + ";decision=advisory-v1;models=" + models + ";max=" + settings.maxPerCheck() + ";snippet="
                + settings.snippetChars();
        if (prompt.evidence()) {
            String digest = gatherer.digest(context);
            if (!digest.isEmpty()) {
                component += ";verified=" + digest;
            }
        }
        return Map.of(COMPONENT, component);
    }

    /**
     * @param catalog the catalog the scan read, for the Nice classes of an exact or phrase match; may be null
     * @return the result as it was, or with findings lowered and, when the step could not run, INCOMPLETE
     */
    public TrademarkResult judge(TrademarkCheckInput input, TrademarkResult result, TrademarkCatalog catalog) {
        return judge(input, result, catalog, JudgeContext.NONE);
    }

    /**
     * @param context whose check this is, for the evidence pack; {@link JudgeContext#NONE} for a job that has no client
     */
    public TrademarkResult judge(TrademarkCheckInput input, TrademarkResult result, TrademarkCatalog catalog, JudgeContext context) {
        if (!active()) {
            return result;
        }
        List<Integer> eligible = LlmJudgement.eligibleIndexes(result);
        if (eligible.isEmpty()) {
            return result;
        }
        CanonicalInput canonical = CanonicalInput.of(input);
        Map<Integer, Judged> verdicts = new LinkedHashMap<>();
        boolean skipped = false;
        int sent = 0;
        for (int index : eligible) {
            if (sent >= settings.maxPerCheck()) {
                break;
            }
            sent++;
            Evidence evidence = result.findings().get(index).evidence();
            String fieldText = canonical.fields().stream().filter(field -> field.name().equals(evidence.field()))
                    .map(CanonicalInput.Field::text).findFirst().orElse("");
            if (evidence.start() < 0 || evidence.end() > fieldText.length() || evidence.start() >= evidence.end()) {
                continue;
            }
            Set<LlmDataClass> data = EnumSet.of(LlmDataClass.ofField(evidence.field()));
            String mark = clean(evidence.matchedMark() == null ? evidence.snippet() : evidence.matchedMark());
            CatalogMark catalogMark = catalogMark(evidence, catalog);
            String sentence = context(fieldText, evidence.start(), evidence.end(), settings.snippetChars());
            JudgeEvidence pack = prompt.evidence() ? gatherer.gather(context, evidence, catalogMark) : null;
            LlmRequest request = new LlmRequest(prompt.system(),
                    pack == null ? prompt.render(mark, classes(catalogMark), evidence.field(), sentence)
                            : prompt.render(mark, classes(catalogMark), evidence.field(), sentence, pack.block()),
                    prompt.schema(), settings.maxOutputTokens(), settings.timeout());
            try {
                LlmClient.Result answer = client.complete(new LlmClient.Call(PURPOSE, request, data, false, context.clientId(), null));
                Judged judged = parse(answer.text());
                // a reason names the clue in the sentence; a claim only a register or a lawyer could make is no answer (AI-QA03, ADR-147)
                if (judged == UNREADABLE || overclaims(judged.reason())) {
                    // counts as unsure, and as refused: by purpose in the audit and on the attempt in the ledger (ADR-146)
                    client.rejected(PURPOSE, answer);
                    judged = Judged.UNSURE;
                }
                if (pack != null) {
                    // the evidence the model was given goes with the finding it annotates; the reason is added when the verdict is applied
                    judged = new Judged(judged.verdict(), judged.reason(), new JudgeBasis(prompt.version(), pack.asMap(), null));
                }
                verdicts.put(index, judged);
            } catch (LlmUnavailableException e) {
                skipped = true;
                if (e.reason() != LlmUnavailableException.Reason.NO_ELIGIBLE_PROVIDER) {
                    break;
                }
            }
        }
        return LlmJudgement.apply(result, verdicts, skipped);
    }

    /** The text around the match, the match between {@code [[} and {@code ]]}, cut at {@code chars} characters on each side. */
    static String context(String text, int start, int end, int chars) {
        int from = Math.max(0, start - chars);
        int to = Math.min(text.length(), end + chars);
        if (from > 0 && from < text.length() && Character.isLowSurrogate(text.charAt(from))) {
            from++;
        }
        if (to < text.length() && to > 0 && Character.isHighSurrogate(text.charAt(to - 1))) {
            to--;
        }
        return (from > 0 ? "..." : "") + text.substring(from, start) + "[[" + text.substring(start, end) + "]]"
                + text.substring(end, to) + (to < text.length() ? "..." : "");
    }

    /** The catalog mark the finding matched, or null when the catalog cannot be asked or does not hold it. */
    private static CatalogMark catalogMark(Evidence evidence, TrademarkCatalog catalog) {
        if (catalog == null || evidence.normalizedToken() == null) {
            return null;
        }
        try {
            return catalog.findExact(List.of(evidence.normalizedToken())).get(evidence.normalizedToken());
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static String classes(CatalogMark mark) {
        if (mark == null || mark.niceClasses().isEmpty()) {
            return "unknown";
        }
        return mark.niceClasses().stream().map(String::valueOf).collect(Collectors.joining(", "));
    }

    private static String clean(String text) {
        return text.replaceAll("\\s+", " ").strip();
    }

    /**
     * The answer must be exactly {@code {"verdict": ..., "reason": ...}} and nothing else (ADR-036 item 8). Anything that is not,
     * is {@code unsure}: a fence, a missing or extra member, an unknown verdict, an empty reason for "likely_descriptive", a reason
     * longer than 200 characters.
     */
    static Judged parse(String answer) {
        if (answer == null) {
            return UNREADABLE;
        }
        String text = answer.strip();
        if (!text.startsWith("{") || !text.endsWith("}")) {
            return UNREADABLE;
        }
        JsonNode root;
        try {
            root = JSON.readTree(text);
        } catch (IOException e) {
            return UNREADABLE;
        }
        if (root == null || !root.isObject() || root.size() != 2 || !root.path("verdict").isTextual()
                || !root.path("reason").isTextual()) {
            return UNREADABLE;
        }
        String reason = clean(root.path("reason").asText());
        if (reason.length() > REASON_MAX) {
            return UNREADABLE;
        }
        return switch (root.path("verdict").asText()) {
            case "likely_descriptive" -> reason.isEmpty() ? UNREADABLE : new Judged(Verdict.LIKELY_DESCRIPTIVE, reason);
            case "likely_mark_use" -> new Judged(Verdict.LIKELY_MARK_USE, reason);
            case "unsure" -> Judged.UNSURE;
            default -> UNREADABLE;
        };
    }

    private static boolean overclaims(String reason) {
        return BEYOND_THE_SENTENCE.matcher(Normalizer.normalize(reason, Normalizer.Form.NFC)).find();
    }

    /**
     * What the judge makes of an answer, so the staging evaluation (AI-INT04) measures a model through the same reading.
     *
     * @param readable   the answer is the one object asked for
     * @param overclaims its reason claims what only a register or a lawyer could: the judge refuses it
     * @param verdict    the verdict given, {@code unsure} when the answer could not be read
     */
    public record Reading(boolean readable, boolean overclaims, String verdict) {
    }

    public static Reading reading(String answer) {
        Judged judged = parse(answer);
        return new Reading(judged != UNREADABLE, overclaims(judged.reason()), judged.verdict().name().toLowerCase(Locale.ROOT));
    }
}
