package com.thanhdatpb.listingguard.api.policy;

import com.thanhdatpb.listingguard.rag.policy.ParsedPolicy;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;

/** Metadata for a reviewed addition to the existing policy corpus. */
public final class PolicyKnowledge {
    private PolicyKnowledge() { }

    public enum Domain {
        MARKETPLACE_POLICY, IP_REFERENCE, INTERNAL_SOP, TAKEDOWN_CASE, REVIEW_DECISION, FALSE_POSITIVE_FEEDBACK,
        BRAND_GUIDANCE, PRODUCT_GUIDANCE, SELLER_TRAINING, REMEDIATION_EXAMPLE
    }

    /** Only the separately verified official policy corpus can supply marketplace requirements. */
    public enum Authority {
        OFFICIAL_SOURCE, APPROVED_INTERNAL_SOP, REVIEWED_HISTORICAL_CASE, EMPLOYEE_FEEDBACK, UNVERIFIED_NOTE, SYNTHETIC_FIXTURE
    }

    /** How eligible knowledge is ranked (AI-KB02). Eligibility, the candidate limit and conflicts are the same in every mode. */
    public enum Retrieval { LEXICAL, SEMANTIC, HYBRID }

    /**
     * A topic a reviewed document is filed under. Its {@code terms} are a {@code to_tsquery} of the {@code simple} configuration, written here and nowhere
     * else: English words by prefix, so that "descriptively" and "corrected" count (AI-KB03), and Vietnamese phrases, whose syllables have to be adjacent.
     */
    public enum Topic {
        ORDINARY_USAGE("ordinar:* | ambigu:* | descript:* | generic:* | thông<->thường | mô<->tả | mơ<->hồ | nghĩa<->đen",
                "Is this word used in its ordinary descriptive meaning rather than as a brand?"),
        BRAND_REFERENCE("brand:* | reference:* | confus:* | affiliat:* | nhãn<->hiệu | thương<->hiệu | nhầm<->lẫn",
                "Does this text refer to a brand, and could a buyer be confused about an affiliation?"),
        PRODUCT_RELEVANCE("product:* | categor:* | relevan:* | sản<->phẩm | danh<->mục | liên<->quan",
                "Is the mark relevant to this product category?"),
        PRINTED_TEXT("ocr | print:* | image:* | chữ<->in | hình<->in", "Text printed on the design or read from the image"),
        EVIDENCE_GAP("evidence:* | missing:* | verif:* | bằng<->chứng | xác<->minh | còn<->thiếu",
                "Which evidence is missing and must be verified before deciding?"),
        TAKEDOWN("takedown:* | take<->down | notice:* | remov:* | gỡ | khiếu<->nại", "A takedown notice or the removal of a listing"),
        REMEDIATION("remediat:* | correct:* | revis:* | sửa | khắc<->phục | chỉnh<->sửa", "How a listing was corrected or revised");

        /** Lexical search terms. */
        final String terms;
        /** What the semantic ranking compares with; written by the server, so no listing text is embedded. */
        final String question;

        Topic(String terms, String question) {
            this.terms = terms;
            this.question = question;
        }
    }

    public enum Approval { PENDING, APPROVED }

    public enum Disposition { CHECK, ACCEPTED_IN_CASE, REJECTED_IN_CASE }

    /** The caller resolves tenant and any authorized project independently of the document. */
    public record Scope(UUID tenant, UUID project, String marketplace) {
        public Scope {
            Objects.requireNonNull(tenant);
            if (!"ETSY".equals(marketplace) && !"AMAZON".equals(marketplace)) {
                throw new IllegalArgumentException("Unsupported knowledge marketplace");
            }
        }
    }

    public record Fixture(String id, int version, String title, Domain domain, Topic topic, String product,
                          Approval approval, String reviewer, LocalDate effectiveOn, LocalDate expiresOn,
                          Disposition disposition, String text, HistoricalCase historicalCase, String brand) {
        public Fixture(String id, int version, String title, Domain domain, Topic topic, String product, Approval approval,
                       String reviewer, LocalDate effectiveOn, LocalDate expiresOn, Disposition disposition, String text,
                       HistoricalCase historicalCase) {
            this(id, version, title, domain, topic, product, approval, reviewer, effectiveOn, expiresOn,
                    disposition, text, historicalCase, null);
        }
        Fixture normalized() {
            token(id);
            versionKey(version);
            if (product != null) {
                token(product);
            }
            if (reviewer != null) {
                token(reviewer);
            }
            if (domain == null || topic == null || approval == null || effectiveOn == null || disposition == null
                    || approval == Approval.APPROVED && reviewer == null
                    || expiresOn != null && !expiresOn.isAfter(effectiveOn)) {
                throw new IllegalArgumentException("Invalid knowledge metadata");
            }
            boolean caseDomain = switch (domain) {
                case TAKEDOWN_CASE, REVIEW_DECISION, FALSE_POSITIVE_FEEDBACK, REMEDIATION_EXAMPLE -> true;
                default -> false;
            };
            if (brand != null && (domain != Domain.BRAND_GUIDANCE || topic != Topic.BRAND_REFERENCE)) {
                throw new IllegalArgumentException("Brand targeting requires brand guidance");
            }
            if (caseDomain != (historicalCase != null) || (text == null) == (historicalCase == null)
                    || !caseDomain && disposition != Disposition.CHECK) {
                throw new IllegalArgumentException("Invalid knowledge body or disposition");
            }
            HistoricalCase reviewed = caseDomain ? historicalCase.normalized() : null;
            if (reviewed != null && LocalDate.ofInstant(reviewed.reviewedAt(), ZoneOffset.UTC).isAfter(effectiveOn)) {
                throw new IllegalArgumentException("Case review takes place after knowledge takes effect");
            }
            return new Fixture(id, version, clean(title, 160), domain, topic, product, approval, reviewer, effectiveOn, expiresOn,
                    disposition, text == null ? null : clean(text, 12_000), reviewed,
                    brand == null ? null : clean(brand, 160));
        }

        ParsedPolicy parsed() {
            var sections = historicalCase == null ? List.of(section("Guidance", text)) : historicalCase.sections();
            return new ParsedPolicy(sections, effectiveOn);
        }

        String sourceReference() {
            return "fixture:" + id;
        }
    }

    public record HistoricalCase(String originalFinding, String availableEvidence, String reviewerDecision,
                                 String rationale, String catalogVersion, String rulesetVersion, String resolution,
                                 Instant reviewedAt) {
        HistoricalCase normalized() {
            if (reviewedAt == null) {
                throw new IllegalArgumentException("Missing case review date");
            }
            return new HistoricalCase(clean(originalFinding, 1200), clean(availableEvidence, 1200),
                    clean(reviewerDecision, 1200), clean(rationale, 1200), token(catalogVersion), token(rulesetVersion),
                    clean(resolution, 1200), reviewedAt);
        }

        List<ParsedPolicy.Section> sections() {
            return List.of(section("Original finding", originalFinding), section("Evidence at review", availableEvidence),
                    section("Review decision", reviewerDecision), section("Decision rationale", rationale),
                    section("Versions", catalogVersion + " / " + rulesetVersion), section("Resolution", resolution),
                    section("Review timestamp", reviewedAt.toString()));
        }
    }

    static String brandKey(String brand) {
        if (brand == null) {
            return null;
        }
        String canonical = Normalizer.normalize(brand, Normalizer.Form.NFKC).replaceAll("(?U)\\s+", " ").strip().toLowerCase(Locale.ROOT);
        return canonical.isEmpty() ? null : PolicyIngestService.sha256(canonical.getBytes(StandardCharsets.UTF_8));
    }

    static boolean isToken(String value) {
        return value != null && value.matches("[a-zA-Z0-9][a-zA-Z0-9_-]{0,63}");
    }

    static String token(String value) {
        if (!isToken(value)) {
            throw new IllegalArgumentException("Invalid knowledge identifier");
        }
        return value;
    }

    static String versionKey(int version) {
        if (version < 1) {
            throw new IllegalArgumentException("Invalid knowledge revision");
        }
        return String.format(Locale.ROOT, "%010d", version);
    }

    private static ParsedPolicy.Section section(String label, String value) {
        return new ParsedPolicy.Section(List.of(label), null, List.of(value));
    }

    private static String clean(String value, int maxBytes) {
        if (value == null || value.length() > maxBytes
                || value.codePoints().anyMatch(c -> Character.getType(c) == Character.FORMAT
                        || Character.isISOControl(c) && c != '\n' && c != '\r' && c != '\t')) {
            throw new IllegalArgumentException("Invalid knowledge text");
        }
        String normalized = Normalizer.normalize(value, Normalizer.Form.NFC).replaceAll("(?U)\\s+", " ").strip();
        if (normalized.isEmpty() || normalized.getBytes(StandardCharsets.UTF_8).length > maxBytes) {
            throw new IllegalArgumentException("Invalid knowledge text size");
        }
        return normalized;
    }
}
