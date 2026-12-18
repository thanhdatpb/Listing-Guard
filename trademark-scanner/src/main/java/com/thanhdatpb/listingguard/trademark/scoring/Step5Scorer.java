package com.thanhdatpb.listingguard.trademark.scoring;

import com.thanhdatpb.listingguard.trademark.MatchType;
import com.thanhdatpb.listingguard.trademark.catalog.FamousEntity;
import com.thanhdatpb.listingguard.trademark.catalog.FamousEntityLookup;
import com.thanhdatpb.listingguard.trademark.match.CommonWordFilter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Package-B step-5 scorer. It is intentionally a standalone component so callers can run it in
 * shadow mode beside the old {@code TrademarkScanner} without changing the default scorer.
 */
public final class Step5Scorer {

    public static final double FIX_NOW_MIN = 0.85;
    public static final double REVIEW_MIN = 0.40;
    public static final String VERSION = "matching-core-v1-step5";

    private final FuzzyIndexMatcher matcher;
    private final GoodsRelatedness goodsRelatedness;
    private final UsptoStatusCodes statusCodes;
    private final List<Step5Extension> extensions;
    private final FamousEntityLookup famousEntityLookup;

    public Step5Scorer(FuzzyIndexMatcher matcher) {
        this(matcher, new GoodsRelatedness(), new UsptoStatusCodes(), List.of());
    }

    public Step5Scorer(FuzzyIndexMatcher matcher, GoodsRelatedness goodsRelatedness,
                       UsptoStatusCodes statusCodes) {
        this(matcher, goodsRelatedness, statusCodes, List.of());
    }

    public Step5Scorer(FuzzyIndexMatcher matcher, GoodsRelatedness goodsRelatedness,
                       UsptoStatusCodes statusCodes, Collection<Step5Extension> extensions) {
        this(matcher, goodsRelatedness, statusCodes, extensions, FamousEntityLookup.EMPTY);
    }

    public Step5Scorer(FuzzyIndexMatcher matcher, GoodsRelatedness goodsRelatedness,
                       UsptoStatusCodes statusCodes, FamousEntityLookup famousEntityLookup) {
        this(matcher, goodsRelatedness, statusCodes, List.of(), famousEntityLookup);
    }

    public Step5Scorer(FuzzyIndexMatcher matcher, GoodsRelatedness goodsRelatedness,
                       UsptoStatusCodes statusCodes, FamousEntityLookup famousEntityLookup,
                       Collection<Step5Extension> extensions) {
        this(matcher, goodsRelatedness, statusCodes, extensions, famousEntityLookup);
    }

    /**
     * Creates a scorer with the active famous-entity source. Production callers pass the V87
     * {@link FamousEntityLookup}; tests may pass a fake implementation of the same port.
     * {@link TrademarkRecord#famous()} is deliberately not consulted here.
     */
    public Step5Scorer(FuzzyIndexMatcher matcher, GoodsRelatedness goodsRelatedness,
                       UsptoStatusCodes statusCodes, Collection<Step5Extension> extensions,
                       FamousEntityLookup famousEntityLookup) {
        this.matcher = Objects.requireNonNull(matcher, "matcher");
        this.goodsRelatedness = Objects.requireNonNull(goodsRelatedness, "goodsRelatedness");
        this.statusCodes = Objects.requireNonNull(statusCodes, "statusCodes");
        this.extensions = List.copyOf(extensions == null ? List.of() : extensions);
        this.famousEntityLookup = Objects.requireNonNull(famousEntityLookup, "famousEntityLookup");
    }

    public List<Step5Finding> score(String listingText, String productType) {
        return scoreTokens(matcher.tokens(listingText), productType);
    }

    public List<Step5Finding> scoreTokens(List<String> listingTokens, String productType) {
        List<String> tokens = List.copyOf(listingTokens == null ? List.of() : listingTokens);
        List<Step5Finding> findings = new ArrayList<>();
        for (IndexedMatch match : matcher.findTokens(tokens)) {
            findings.add(finding(match, tokens, productType));
        }
        for (Step5Extension extension : extensions) {
            List<Step5Finding> extra = extension.additionalFindings(tokens, productType);
            if (extra != null && !extra.isEmpty()) {
                findings.addAll(extra);
            }
        }
        return List.copyOf(findings);
    }

    public Step5Level levelFor(double score, UsptoStatusCodes.Status status) {
        if (status == UsptoStatusCodes.Status.DEAD) {
            return Step5Level.OK;
        }
        if (score >= FIX_NOW_MIN) {
            return Step5Level.FIX_NOW;
        }
        if (score >= REVIEW_MIN) {
            return Step5Level.REVIEW;
        }
        return Step5Level.OK;
    }

    public Step5Level overallLevel(List<Step5Finding> findings) {
        Step5Level level = findings.stream()
                .map(finding -> Step5Level.valueOf(codeFor(finding.level())))
                .min(Comparator.comparingInt(Enum::ordinal))
                .orElse(Step5Level.OK);
        Map<Integer, Long> phraseCounts = findings.stream()
                .filter(finding -> finding.recordId() > 0 && !"DEAD".equals(finding.status())
                        && (finding.matchType() == MatchType.PHRASE
                            || (finding.matchType() == MatchType.EXACT
                                && !CommonWordFilter.shipped().isScowlWord(finding.mark()))))
                .collect(java.util.stream.Collectors.groupingBy(Step5Finding::recordId,
                        java.util.stream.Collectors.counting()));
        return phraseCounts.values().stream().anyMatch(count -> count >= 3)
                ? Step5Level.FIX_NOW : level;
    }

    private Step5Finding finding(IndexedMatch match, List<String> listingTokens, String productType) {
        TrademarkRecord record = match.record();
        boolean famous = famous(record);
        GoodsRelatedness.Result relatedness = goodsRelatedness.evaluate(productType, record.niceClasses(),
                record.goodsText(), famous);
        double total = match.score().total(relatedness.value());
        UsptoStatusCodes.Status status = statusCodes.status(record.statusCode());
        Step5Level coreLevel = levelFor(total, status);
        Step5Level level = coreLevel;
        boolean needsLookup = false;
        StringBuilder extensionNote = new StringBuilder();

        if (status != UsptoStatusCodes.Status.DEAD) {
            Step5MatchContext context = new Step5MatchContext(record, listingTokens, match.start(),
                    match.endExclusive(), productType, match.score(), relatedness.value(),
                    relatedness.rule(), status, famous, coreLevel);
            for (Step5Extension extension : extensions) {
                Step5Decision decision = Objects.requireNonNull(extension.decide(context),
                        "step-5 extension returned null decision");
                level = Objects.requireNonNull(decision.level(), "step-5 extension returned null level");
                needsLookup |= decision.needsLookup();
                append(extensionNote, decision.note());
            }
            for (Step5Extension extension : extensions) {
                level = Objects.requireNonNull(extension.adjustLevel(record, productType, total, level),
                        "step-5 extension returned null level");
            }
        }

        String reason = reason(record, match.score(), relatedness, status, productType, total);
        for (Step5Extension extension : extensions) {
            append(extensionNote, extension.reasonNote(record, productType, total));
        }
        if (!extensionNote.isEmpty()) {
            reason = reason + " " + extensionNote;
        }
        return new Step5Finding(record.recordId(), match.score().matchType(), record.mark(), record.serial(), record.owner(),
                record.niceClasses(), status.name(), record.dataDate(), match.score().markSimilarity(),
                relatedness.value(), total, level.vietnamese(), reason, needsLookup);
    }

    private boolean famous(TrademarkRecord record) {
        String normalized = matcher.normalizeMark(record.mark());
        if (normalized.isBlank()) {
            return false;
        }
        Map<String, List<FamousEntity>> found = famousEntityLookup.findByNormalizedForms(List.of(normalized));
        if (found == null) {
            return false;
        }
        return found.getOrDefault(normalized, List.of()).stream()
                .anyMatch(entity -> entity != null && entity.matchesNormalized(normalized));
    }

    private static void append(StringBuilder target, String note) {
        if (note == null || note.isBlank()) {
            return;
        }
        if (!target.isEmpty()) {
            target.append(' ');
        }
        target.append(note.strip());
    }

    private String reason(TrademarkRecord record, MatchScore markScore, GoodsRelatedness.Result relatedness,
                          UsptoStatusCodes.Status status, String productType, double total) {
        String base = switch (relatedness.rule()) {
            case R1_SAME_CLASS -> String.format("Nhãn hiệu '%s' trùng nhóm hàng của sản phẩm %s; điểm %.2f.",
                    record.mark(), safe(productType), total);
            case R2_GOODS_TEXT -> String.format("Mô tả hàng hóa của '%s' nêu sản phẩm %s; điểm %.2f.",
                    record.mark(), safe(productType), total);
            case R3_FAMOUS_MARK -> String.format("'%s' thuộc danh sách nhãn hiệu nổi bật; điểm %.2f.",
                    record.mark(), total);
            case R4_MERCH_GROUP -> String.format("'%s' nằm trong nhóm hàng POD liên quan; điểm %.2f.",
                    record.mark(), total);
            case R5_CLASS_35_FEATURING -> String.format("Dịch vụ nhóm 35 của '%s' nêu việc bán sản phẩm %s; điểm %.2f.",
                    record.mark(), safe(productType), total);
            case R6_DEFAULT -> String.format("'%s' không trùng nhóm hàng và không nêu sản phẩm trong mô tả; điểm %.2f.",
                    record.mark(), total);
        };
        String match = switch (markScore.matchType()) {
            case EXACT -> "Trùng chữ";
            case PHRASE -> "Trùng cả cụm từ";
            case PLURAL -> "Dạng số nhiều của nhãn hiệu";
            case FUZZY -> "Gần giống theo khoảng cách ký tự";
            case SOUND_ALIKE -> "Âm gần giống";
            case WORD_ORDER_VARIANT -> "Đủ các từ nhưng khác thứ tự";
            default -> "Tín hiệu khớp";
        };
        if (status == UsptoStatusCodes.Status.DEAD) {
            return String.format("%s %s. Bản ghi DEAD chỉ ghi chú và không nâng mức.", match, base);
        }
        return match + ". " + base;
    }

    private static String safe(String productType) {
        return productType == null || productType.isBlank() ? "chưa xác định" : productType;
    }

    private static String codeFor(String level) {
        return switch (level) {
            case "Cần sửa ngay" -> "FIX_NOW";
            case "Nên xem" -> "REVIEW";
            case "Ổn" -> "OK";
            default -> throw new IllegalArgumentException("unknown step-5 level: " + level);
        };
    }
}
