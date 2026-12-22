package com.thanhdatpb.listingguard.trademark.scoring;

import com.thanhdatpb.listingguard.trademark.MatchType;
import com.thanhdatpb.listingguard.trademark.catalog.FamousEntity;
import com.thanhdatpb.listingguard.trademark.catalog.FamousEntityLookup;
import com.thanhdatpb.listingguard.trademark.catalog.KnownEnforcerLookup;
import com.thanhdatpb.listingguard.trademark.catalog.MarkRegister;
import com.thanhdatpb.listingguard.trademark.catalog.SongLyricEntry;
import com.thanhdatpb.listingguard.trademark.catalog.SongLyricLookup;
import com.thanhdatpb.listingguard.trademark.match.CommonWordFilter;
import com.thanhdatpb.listingguard.trademark.normalize.TextNormalizer;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Step 5b: weak-mark rules W1-W7, step-6 context lexicons, sports teams and event terms.
 *
 * <p>The core scorer remains responsible for retrieval and R1-R6. This extension only changes the
 * level, the lookup flag and the Vietnamese note after a match has already been verified. The
 * order is deliberate:</p>
 *
 * <ol>
 *   <li>W5 (Supplemental) and W3 (exact phrase of a live class-25/merch mark) set a floor.</li>
 *   <li>A step-6 lexicon entry with an owner cue wins; an ordinary cue clears unless the entry is
 *       {@code famous_in_apparel} and the product is apparel; no cue is {@code Nên xem} + lookup.</li>
 *   <li>A sports-team record is escalated only by a team cue; a distinctive nickname alone is
 *       {@code Nên xem}.</li>
 *   <li>Otherwise W2 handles a single common English word; W7 keeps a famous mark at least
 *       {@code Nên xem}.</li>
 *   <li>W6 adds a crowdedness note only; it never changes the level.</li>
 * </ol>
 *
 * <p>W1 and W4 are enforced before this class: {@link MatchScore#comparePhrase} and
 * {@link com.thanhdatpb.listingguard.trademark.match.PhraseMatcher} require the whole phrase and
 * never count a disclaimed token on its own. A DEAD record is note-only and is never raised here.</p>
 */
public final class Step5bExtension implements Step5Extension {

    /** The frozen data date of the package-B resources; makes W2/W3 date tests deterministic. */
    public static final LocalDate AS_OF = LocalDate.of(2026, 12, 16);

    private static final Set<String> APPAREL = Set.of(
            "t shirt", "tshirt", "tee", "shirt", "hoodie", "jacket", "sweatshirt", "tank top",
            "crewneck", "pullover", "socks", "cap", "hat", "apparel", "clothing", "sneakers",
            "shoes", "tracksuit");

    private static final int TEAM_FINDING_BASE = -10_000;
    private static final int EVENT_FINDING_BASE = -20_000;
    private static final int PERSON_FINDING_BASE = -30_000;
    private static final int LYRIC_FINDING_BASE = -40_000;
    private static final int BRAND_FINDING_BASE = -50_000;
    private static final int PERSON_NAME_MAX_TOKENS = 4;
    private static final int LYRIC_MAX_TOKENS = 12;

    /** Image/likeness or official-endorsement cues that raise a celebrity name to Cần sửa ngay. */
    private static final Set<String> PERSON_LIKENESS_CUES = Set.of(
            "artwork", "design", "graphic", "print", "printed", "poster", "image", "photo",
            "photograph", "picture", "portrait", "likeness", "face", "caricature",
            "official", "officially", "signature", "signed", "autograph", "autographed");

    private final TextNormalizer normalizer;
    private final Step6Lexicons lexicons;
    private final SportsTeams teams;
    private final EventTerms events;
    private final UsptoStatusCodes statusCodes;
    private final KnownEnforcerLookup knownEnforcerLookup;
    private final FamousEntityLookup famousEntityLookup;
    private final SongLyricLookup songLyricLookup;
    private final Map<String, Integer> crowdedness;
    private final FamousScreeningMarks famousScreeningMarks;
    private final Set<String> catalogMarkKeys;
    private final LocalDate asOf;

    public Step5bExtension(TextNormalizer normalizer) {
        this(normalizer, List.of(), AS_OF);
    }

    public Step5bExtension(TextNormalizer normalizer, Collection<TrademarkRecord> records) {
        this(normalizer, records, AS_OF);
    }

    public Step5bExtension(TextNormalizer normalizer, Collection<TrademarkRecord> records, LocalDate asOf) {
        this(normalizer, records, asOf, KnownEnforcerLookup.EMPTY);
    }

    public Step5bExtension(TextNormalizer normalizer, Collection<TrademarkRecord> records,
                           LocalDate asOf, KnownEnforcerLookup knownEnforcerLookup) {
        this(normalizer, records, asOf, knownEnforcerLookup, FamousEntityLookup.EMPTY);
    }

    public Step5bExtension(TextNormalizer normalizer, Collection<TrademarkRecord> records,
                           LocalDate asOf, KnownEnforcerLookup knownEnforcerLookup,
                           FamousEntityLookup famousEntityLookup) {
        this(normalizer, records, asOf, knownEnforcerLookup, famousEntityLookup, SongLyricLookup.EMPTY);
    }

    public Step5bExtension(TextNormalizer normalizer, Collection<TrademarkRecord> records,
                           LocalDate asOf, KnownEnforcerLookup knownEnforcerLookup,
                           FamousEntityLookup famousEntityLookup, SongLyricLookup songLyricLookup) {
        this(normalizer, records, asOf, knownEnforcerLookup, famousEntityLookup, songLyricLookup,
                FamousScreeningMarks.shipped());
    }

    Step5bExtension(TextNormalizer normalizer, Collection<TrademarkRecord> records,
                    LocalDate asOf, KnownEnforcerLookup knownEnforcerLookup,
                    FamousEntityLookup famousEntityLookup, SongLyricLookup songLyricLookup,
                    FamousScreeningMarks famousScreeningMarks) {
        this.normalizer = normalizer;
        this.lexicons = Step6Lexicons.shipped(normalizer);
        this.teams = SportsTeams.shipped(normalizer);
        this.events = EventTerms.shipped(normalizer);
        this.statusCodes = new UsptoStatusCodes();
        this.knownEnforcerLookup = knownEnforcerLookup == null ? KnownEnforcerLookup.EMPTY : knownEnforcerLookup;
        this.songLyricLookup = songLyricLookup == null ? SongLyricLookup.EMPTY : songLyricLookup;
        this.famousEntityLookup = famousEntityLookup == null ? FamousEntityLookup.EMPTY : famousEntityLookup;
        this.crowdedness = buildCrowdedness(normalizer, statusCodes, records);
        this.famousScreeningMarks = famousScreeningMarks;
        this.catalogMarkKeys = records.stream()
                .map(record -> String.join(" ", normalizer.tokenTexts(record.mark())))
                .filter(key -> !key.isEmpty()).collect(java.util.stream.Collectors.toUnmodifiableSet());
        this.asOf = asOf;
    }

    @Override
    public Step5Decision decide(Step5MatchContext context) {
        if (context.dead()) {
            return Step5Decision.unchanged(Step5Level.OK);
        }

        TrademarkRecord record = context.record();
        List<String> tokens = context.listingTokens();
        int start = context.matchStart();
        int end = context.matchEndExclusive();
        List<String> markTokens = normalizer.tokenTexts(record.mark());
        String markKey = String.join(" ", markTokens);
        Step5Level level = context.currentLevel();
        boolean lookup = false;
        List<String> notes = new ArrayList<>();

        boolean exactOrPhrase = context.markScore().matchType() == MatchType.EXACT
                || context.markScore().matchType() == MatchType.PHRASE;
        boolean live = context.status() == UsptoStatusCodes.Status.LIVE;
        boolean class25OrMerch = record.niceClasses().contains(25)
                || context.goodsRule() == GoodsRelatedness.Rule.R4_MERCH_GROUP;

        // W5: keep the match, add the narrow-scope note, never below Nên xem for an exact phrase.
        if (record.register() == MarkRegister.SUPPLEMENTAL) {
            notes.add("Đăng ký phụ, phạm vi hẹp.");
            if (live && exactOrPhrase) {
                level = atLeast(level, Step5Level.REVIEW);
            }
        }

        // W3: an exact phrase of a live class-25/merch mark is at least Nên xem. A recent standard-
        // character phrase filing is the kind used for takedowns, so it is Cần sửa ngay.
        if (live && exactOrPhrase && markTokens.size() > 1 && class25OrMerch) {
            level = atLeast(level, Step5Level.REVIEW);
            if (recentClass25(record) && standardCharacters(record)) {
                level = Step5Level.FIX_NOW;
                notes.add("Nhãn hiệu dạng chữ chuẩn, nộp đơn trong 24 tháng gần đây.");
            }
        }

        Step6Lexicons.Entry entry = lexicons.entry(markKey).orElse(null);
        List<SportsTeams.Team> teamMatches = teams.forMark(markKey);

        if (entry != null) {
            Optional<String> ownerCue = lexicons.ownerCue(entry, tokens, start, end);
            Optional<String> ordinaryCue = lexicons.ordinaryCue(entry, tokens, start, end);
            if (ownerCue.isPresent()) {
                boolean famous = entry.famousMark() || context.famous();
                level = famous ? Step5Level.FIX_NOW : Step5Level.REVIEW;
                lookup = !famous;
                notes.add(famous
                        ? "Ngữ cảnh nhắc tới chủ sở hữu/nhãn hiệu nổi bật."
                        : "Ngữ cảnh nhắc tới chủ sở hữu; cần kiểm tra đăng ký.");
            } else if (ordinaryCue.isPresent()) {
                if (entry.famousInApparel() && context.famous() && isApparel(context.productType())) {
                    level = Step5Level.REVIEW;
                    lookup = true;
                    notes.add("Nhãn hiệu nổi bật trong ngành may mặc; không bỏ qua theo nghĩa thường.");
                } else {
                    level = Step5Level.OK;
                    lookup = false;
                    notes.add("Ngữ cảnh dùng theo nghĩa thường.");
                }
            } else if (context.famous()) {
                level = atLeast(level, Step5Level.REVIEW);
                lookup = level != Step5Level.FIX_NOW;
                notes.add("Nhãn hiệu nổi bật đứng một mình.");
            } else if (isSingleScowlWord(markTokens)) {
                W3Outcome w3 = w3SingleCommonWordOutcome(record);
                level = w3.level();
                lookup = w3.lookup();
                notes.add(w3.note());
            } else {
                level = Step5Level.REVIEW;
                lookup = true;
                notes.add("Không có tín hiệu nghĩa thường hay chủ sở hữu; cần kiểm tra.");
            }
        } else if (!teamMatches.isEmpty()) {
            boolean cue = false;
            for (SportsTeams.Team team : teamMatches) {
                if (teams.cueFor(team, tokens, start, end).isPresent()) {
                    cue = true;
                    break;
                }
            }
            if (cue) {
                level = Step5Level.FIX_NOW;
                lookup = false;
                notes.add("Ngữ cảnh đội thể thao.");
            } else {
                level = Step5Level.REVIEW;
                lookup = true;
                notes.add("Tên đội đứng một mình; cần kiểm tra.");
            }
        } else if (!context.famous() && isSingleScowlWord(markTokens)) {
            W3Outcome w3 = w3SingleCommonWordOutcome(record);
            level = w3.level();
            lookup = w3.lookup();
            notes.add(w3.note());
        } else if (context.famous()) {
            level = atLeast(level, Step5Level.REVIEW);
            lookup = level != Step5Level.FIX_NOW;
        }

        if (exactOrPhrase && isSingleScowlWord(markTokens)
                && hasExplicitOwnerCue(tokens, start, end)) {
            level = Step5Level.FIX_NOW;
            lookup = true;
            notes.add("Từ trùng nhãn hiệu đi cùng tín hiệu thương hiệu/chủ sở hữu rõ ràng.");
        }

        if (exactOrPhrase && markTokens.size() == 1 && famousScreeningMarks.contains(markKey)
                && !isSingleScowlWord(markTokens)
                && !new GoodsRelatedness().classesForProductType(context.productType()).isEmpty()) {
            level = Step5Level.FIX_NOW;
            lookup = true;
            notes.add("Tên trong danh sách sàng lọc nổi bật xuất hiện cùng tín hiệu thiết kế sản phẩm; cần xác minh quyền.");
        }

        int crowded = crowdedness(markKey);
        if (crowded >= 2) {
            notes.add("Từ thông dụng: " + crowded + " nhãn hiệu đang sống trong nhóm 25 có từ này.");
        }
        return Step5Decision.of(level, lookup, String.join(" ", notes));
    }

    @Override
    public List<Step5Finding> additionalFindings(List<String> listingTokens, String productType) {
        List<String> tokens = List.copyOf(listingTokens == null ? List.of() : listingTokens);
        List<Step5Finding> findings = new ArrayList<>();
        int index = 0;
        for (SportsTeams.TeamMatch match : teams.find(tokens)) {
            findings.add(teamFinding(match, index++));
        }
        for (EventTerms.EventMatch match : events.find(tokens)) {
            findings.add(eventFinding(match, index++));
        }
        findings.addAll(findSnapshotBrandsWithOwnerClaim(tokens));
        for (PersonMatch match : findCelebrities(tokens)) {
            findings.add(personFinding(match, tokens, index++));
        }
        for (LyricMatch match : findLyrics(tokens)) {
            findings.add(lyricFinding(match, index++));
        }
        return List.copyOf(findings);
    }

    private record PersonMatch(FamousEntity entity, int start, int endExclusive) {
    }

    /**
     * Scans every 1- to {@value #PERSON_NAME_MAX_TOKENS}-token window against the injected famous-
     * entity port and keeps only {@link FamousEntity.Kind#CELEBRITY} hits, longest span first. This
     * is independent of any catalog match: a person's name is a publicity right, never a trademark
     * registration.
     */
    /**
     * Exact packaged BRAND labels require both an ownership claim and a logo/brand cue
     * in this same field. No fuzzy or broad brand-only path is introduced here.
     */
    private List<Step5Finding> findSnapshotBrandsWithOwnerClaim(List<String> tokens) {
        if (tokens.isEmpty()
                || tokens.stream().noneMatch(Set.of("official", "licensed", "authentic")::contains)
                || tokens.stream().noneMatch(Set.of("logo", "brand")::contains)) {
            return List.of();
        }
        int maxLength = Math.min(12, tokens.size());
        Set<String> probes = new LinkedHashSet<>();
        for (int length = 1; length <= maxLength; length++) {
            for (int start = 0; start + length <= tokens.size(); start++) {
                probes.add(String.join(" ", tokens.subList(start, start + length)));
            }
        }
        Map<String, List<FamousEntity>> matches = famousEntityLookup.findByNormalizedForms(probes);
        if (matches == null || matches.isEmpty()) {
            return List.of();
        }
        List<Step5Finding> findings = new ArrayList<>();
        boolean[] occupied = new boolean[tokens.size()];
        for (int length = maxLength; length >= 1; length--) {
            for (int start = 0; start + length <= tokens.size(); start++) {
                String normalized = String.join(" ", tokens.subList(start, start + length));
                for (FamousEntity entity : matches.getOrDefault(normalized, List.of())) {
                    if (entity == null || entity.kind() != FamousEntity.Kind.BRAND
                            || !entity.matchesNormalized(normalized)) {
                        continue;
                    }
                    boolean overlap = false;
                    for (int index = start; index < start + length; index++) {
                        overlap |= occupied[index];
                    }
                    if (overlap) {
                        continue;
                    }
                    for (int index = start; index < start + length; index++) {
                        occupied[index] = true;
                    }
                    MatchType type = length > 1 ? MatchType.PHRASE : MatchType.EXACT;
                    findings.add(new Step5Finding(BRAND_FINDING_BASE - findings.size(), type, entity.label(),
                            "BRAND:" + entity.wikidataId(), entity.label(), List.of(), "LIVE", asOf,
                            1.0, 1.0, 1.0, Step5Level.FIX_NOW.vietnamese(),
                            "Nhãn hiệu '" + entity.label() + "' đi cùng tuyên bố chính thức và dấu hiệu logo/brand trong cùng trường.",
                            false));
                }
            }
        }
        return List.copyOf(findings);
    }

    private List<PersonMatch> findCelebrities(List<String> tokens) {
        if (tokens.isEmpty()) {
            return List.of();
        }
        int maxLen = Math.min(PERSON_NAME_MAX_TOKENS, tokens.size());
        record Window(int start, int endExclusive, String normalized) {
        }
        List<Window> windows = new ArrayList<>();
        Set<String> probes = new LinkedHashSet<>();
        for (int len = maxLen; len >= 1; len--) {
            for (int start = 0; start + len <= tokens.size(); start++) {
                String normalized = String.join(" ", tokens.subList(start, start + len));
                windows.add(new Window(start, start + len, normalized));
                probes.add(normalized);
            }
        }
        Map<String, List<FamousEntity>> found = famousEntityLookup.findByNormalizedForms(probes);
        if (found == null || found.isEmpty()) {
            return List.of();
        }
        List<PersonMatch> candidates = new ArrayList<>();
        for (Window window : windows) {
            for (FamousEntity entity : found.getOrDefault(window.normalized(), List.of())) {
                if (entity != null && entity.kind() == FamousEntity.Kind.CELEBRITY
                        && entity.matchesNormalized(window.normalized())
                        && (!allCommonWords(window.normalized())
                            || hasOtherCatalogMark(tokens, window.normalized()))) {
                    candidates.add(new PersonMatch(entity, window.start(), window.endExclusive()));
                }
            }
        }
        candidates.sort(Comparator.comparingInt(PersonMatch::start)
                .thenComparing(candidate -> candidate.endExclusive() - candidate.start(), Comparator.reverseOrder()));
        List<PersonMatch> accepted = new ArrayList<>();
        for (PersonMatch candidate : candidates) {
            boolean overlaps = accepted.stream().anyMatch(existing ->
                    candidate.start() < existing.endExclusive() && existing.start() < candidate.endExclusive());
            if (!overlaps) {
                accepted.add(candidate);
            }
        }
        return List.copyOf(accepted);
    }

    private static boolean allCommonWords(String normalized) {
        String[] words = normalized.split(" ");
        if (words.length < 2) return false;
        CommonWordFilter dictionary = CommonWordFilter.shipped();
        for (String word : words) {
            if (!dictionary.isScowlWord(word)) return false;
        }
        return true;
    }

    private boolean hasOtherCatalogMark(List<String> tokens, String aliasKey) {
        for (int length = Math.min(6, tokens.size()); length >= 1; length--) {
            for (int start = 0; start + length <= tokens.size(); start++) {
                String key = String.join(" ", tokens.subList(start, start + length));
                if (!key.equals(aliasKey) && catalogMarkKeys.contains(key)) return true;
            }
        }
        return false;
    }

    private static boolean hasPersonLikenessCue(List<String> tokens) {
        for (String token : tokens) {
            if (PERSON_LIKENESS_CUES.contains(token)) {
                return true;
            }
        }
        return false;
    }

    private Step5Finding personFinding(PersonMatch match, List<String> tokens, int index) {
        FamousEntity entity = match.entity();
        boolean cue = hasPersonLikenessCue(tokens);
        String matchedKey = String.join(" ", tokens.subList(match.start(), match.endExclusive()));
        boolean combinedMarkContext = allCommonWords(matchedKey) && hasOtherCatalogMark(tokens, matchedKey);
        Step5Level level = cue || combinedMarkContext ? Step5Level.FIX_NOW : Step5Level.REVIEW;
        String reason = cue
                ? "Tên người nổi tiếng '" + entity.label() + "' xuất hiện cùng hình ảnh/chữ ký trên sản phẩm; "
                        + "có thể vi phạm quyền nhân thân/hình ảnh."
                : combinedMarkContext
                        ? "Cụm tên người trùng từ thường xuất hiện cùng một nhãn khác trong cùng trường; cần xác minh ngữ cảnh thương hiệu."
                        : "Tên người nổi tiếng '" + entity.label() + "' xuất hiện trên sản phẩm; cần kiểm tra quyền nhân thân/hình ảnh.";
        MatchType matchType = match.endExclusive() - match.start() > 1 ? MatchType.PHRASE : MatchType.EXACT;
        return new Step5Finding(PERSON_FINDING_BASE - index, matchType, entity.label(),
                "PERSON:" + entity.wikidataId(), entity.label(), List.of(), "LIVE", asOf,
                1.0, 1.0, 1.0, level.vietnamese(), reason, !cue);
    }

    private record LyricMatch(SongLyricEntry entry, int start, int endExclusive) {
    }

    /**
     * Scans every 1- to {@value #LYRIC_MAX_TOKENS}-token window against the injected song-lyric
     * port, longest span first. A song title alone and a verbatim lyric line from the same song can
     * both be registered for the same text; the longer lyric-line match wins over its title prefix.
     */
    private List<LyricMatch> findLyrics(List<String> tokens) {
        if (tokens.isEmpty()) {
            return List.of();
        }
        int maxLen = Math.min(LYRIC_MAX_TOKENS, tokens.size());
        record Window(int start, int endExclusive, String normalized) {
        }
        List<Window> windows = new ArrayList<>();
        Set<String> probes = new LinkedHashSet<>();
        for (int len = maxLen; len >= 1; len--) {
            for (int start = 0; start + len <= tokens.size(); start++) {
                String normalized = String.join(" ", tokens.subList(start, start + len));
                windows.add(new Window(start, start + len, normalized));
                probes.add(normalized);
            }
        }
        Map<String, List<SongLyricEntry>> found = songLyricLookup.findByNormalizedForms(probes);
        if (found == null || found.isEmpty()) {
            return List.of();
        }
        List<LyricMatch> candidates = new ArrayList<>();
        for (Window window : windows) {
            for (SongLyricEntry entry : found.getOrDefault(window.normalized(), List.of())) {
                if (entry != null) {
                    candidates.add(new LyricMatch(entry, window.start(), window.endExclusive()));
                }
            }
        }
        candidates.sort(Comparator.comparingInt(LyricMatch::start)
                .thenComparing(candidate -> candidate.endExclusive() - candidate.start(), Comparator.reverseOrder()));
        List<LyricMatch> accepted = new ArrayList<>();
        for (LyricMatch candidate : candidates) {
            boolean overlaps = accepted.stream().anyMatch(existing ->
                    candidate.start() < existing.endExclusive() && existing.start() < candidate.endExclusive());
            if (!overlaps) {
                accepted.add(candidate);
            }
        }
        return List.copyOf(accepted);
    }

    private Step5Finding lyricFinding(LyricMatch match, int index) {
        SongLyricEntry entry = match.entry();
        boolean isLyricLine = entry.kind() == SongLyricEntry.Kind.LYRIC_LINE;
        Step5Level level = isLyricLine ? Step5Level.FIX_NOW : Step5Level.REVIEW;
        String reason = isLyricLine
                ? "Dòng lời bài hát '" + entry.song() + "' (" + entry.artist() + ") được dùng nguyên văn làm nội dung chính; rủi ro bản quyền."
                : "Tên bài hát '" + entry.song() + "' (" + entry.artist() + ") đứng một mình; tên bài hát không có bản quyền riêng "
                        + "nhưng có thể đã đăng ký nhãn hiệu, cần kiểm tra.";
        return new Step5Finding(LYRIC_FINDING_BASE - index, MatchType.PHRASE, entry.song(),
                "SONG:" + entry.song(), entry.artist(), List.of(), "LIVE", asOf,
                1.0, 1.0, 1.0, level.vietnamese(), reason, !isLyricLine);
    }

    private Step5Finding teamFinding(SportsTeams.TeamMatch match, int index) {
        SportsTeams.Team team = match.team();
        boolean strong = match.fullName() || match.cue();
        Step5Level level = strong ? Step5Level.FIX_NOW : Step5Level.REVIEW;
        boolean lookup = level != Step5Level.FIX_NOW;
        String reason = "Tên đội '" + team.fullName() + "' (" + team.league() + ") xuất hiện"
                + (match.cue() ? " cùng tín hiệu đội thể thao" : " đứng một mình")
                + "; cần kiểm tra.";
        return new Step5Finding(TEAM_FINDING_BASE - index, MatchType.EXACT, team.fullName(),
                "TEAM:" + team.fullName(), team.league(), List.of(), "LIVE", asOf,
                1.0, 1.0, 1.0, level.vietnamese(), reason, lookup);
    }

    private Step5Finding eventFinding(EventTerms.EventMatch match, int index) {
        EventTerms.Term term = match.term();
        String reason = "Cụm từ sự kiện '" + term.term() + "' thuộc '" + term.event()
                + "'; cần kiểm tra quyền sử dụng.";
        return new Step5Finding(EVENT_FINDING_BASE - index, MatchType.EXACT, term.term(),
                "EVENT:" + term.event(), term.owner(), List.of(), "LIVE", asOf,
                1.0, 1.0, 1.0, match.level().vietnamese(), reason, term.needsLookup());
    }

    private boolean recentClass25(TrademarkRecord record) {
        return record.filingDate() != null && record.niceClasses().contains(25)
                && !record.filingDate().isBefore(asOf.minusMonths(24));
    }

    private static boolean isSingleScowlWord(List<String> markTokens) {
        return markTokens.size() == 1 && CommonWordFilter.shipped().isScowlWord(markTokens.get(0));
    }

    /** Whether a word outside {@code start..end} claims an owner or a licence. */
    static boolean hasExplicitOwnerCue(List<String> tokens, int start, int end) {
        Set<String> cues = Set.of("official", "genuine", "authentic", "licensed", "logo", "brand");
        for (int i = 0; i < tokens.size(); i++) {
            if ((i < start || i >= end) && cues.contains(tokens.get(i))) return true;
        }
        return false;
    }

    /** W3: a single SCOWL word clears to Ổn unless a known enforcer owns it or a recent class-25 filing exists. */
    private W3Outcome w3SingleCommonWordOutcome(TrademarkRecord record) {
        if (knownEnforcerLookup.isKnownEnforcer(record.owner(), record.mark())) {
            return new W3Outcome(Step5Level.REVIEW, true, "Chủ sở hữu thuộc danh sách cần theo dõi.");
        }
        if (recentClass25(record)) {
            return new W3Outcome(Step5Level.REVIEW, true, "Từ thông dụng nhưng có đơn mới trong nhóm 25.");
        }
        return new W3Outcome(Step5Level.OK, false, "Từ thông dụng, chưa có dấu hiệu chủ sở hữu.");
    }

    private record W3Outcome(Step5Level level, boolean lookup, String note) {
    }

    private static boolean standardCharacters(TrademarkRecord record) {
        return record.drawingCode() != null && record.drawingCode() == 0;
    }

    private static boolean isApparel(String productType) {
        if (productType == null) {
            return false;
        }
        String key = productType.toLowerCase(Locale.ROOT).replace('-', ' ')
                .replaceAll("\\s+", " ").strip();
        return APPAREL.contains(key);
    }

    private static Step5Level atLeast(Step5Level current, Step5Level floor) {
        return current.ordinal() <= floor.ordinal() ? current : floor;
    }

    private static Map<String, Integer> buildCrowdedness(TextNormalizer normalizer,
                                                         UsptoStatusCodes statusCodes,
                                                         Collection<TrademarkRecord> records) {
        Map<String, Integer> counts = new HashMap<>();
        if (records == null) {
            return Map.of();
        }
        for (TrademarkRecord record : records) {
            if (statusCodes.status(record.statusCode()) != UsptoStatusCodes.Status.LIVE
                    || !record.niceClasses().contains(25)) {
                continue;
            }
            Set<String> tokens = new LinkedHashSet<>(normalizer.tokenTexts(record.mark()));
            for (String token : tokens) {
                counts.merge(token, 1, Integer::sum);
            }
        }
        return Map.copyOf(counts);
    }

    private int crowdedness(String markKey) {
        int best = 0;
        for (String token : markKey.split(" ")) {
            best = Math.max(best, crowdedness.getOrDefault(token, 0));
        }
        return best;
    }
}
