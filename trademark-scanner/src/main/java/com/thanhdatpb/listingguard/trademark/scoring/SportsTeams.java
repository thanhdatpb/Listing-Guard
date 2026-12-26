package com.thanhdatpb.listingguard.trademark.scoring;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.thanhdatpb.listingguard.trademark.normalize.TextNormalizer;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * US professional teams from {@code us-sports-teams.v1.json}.
 *
 * <p>A full team name contains its city, so it is already team context and escalates. A nickname
 * alone is only a weak signal: a distinctive nickname is {@code Nên xem}, while a nickname that is
 * an ordinary English word is left to the ordinary-word rules unless the same field also contains
 * a team cue (city, league/sport, cheer slogan, or a colour near the nickname). This keeps "Wild"
 * in "stay wild" and "City" in "New York City" from becoming sports findings.</p>
 */
public final class SportsTeams {

    public static final String RESOURCE = "/matching/us-sports-teams.v1.json";
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final int COLOUR_WINDOW = 4;

    private static final List<String> CHEER_CUES = List.of(
            "nation", "who dey", "gameday", "game day", "lets go", "let s go", "go team",
            "superfan", "super fan", "dynasty", "champions", "championship", "playoffs", "playoff");

    private static final Set<String> COLOURS = Set.of(
            "red", "blue", "green", "black", "gold", "purple", "orange", "silver", "white",
            "teal", "navy", "yellow", "crimson", "maroon", "aqua", "turquoise", "pink",
            "brown", "gray", "grey", "burgundy", "scarlet", "royal");

    private final TextNormalizer normalizer;
    private final List<Team> teams;
    private final Map<String, List<Team>> byMark;
    private final Map<String, List<List<String>>> sportCues;

    public record Team(String league, String fullName, String city, String nickname,
                       boolean nicknameIsCommonWord, List<String> fullNameTokens,
                       List<String> nicknameTokens, List<String> cityTokens) {
        public Team {
            fullNameTokens = List.copyOf(fullNameTokens);
            nicknameTokens = List.copyOf(nicknameTokens);
            cityTokens = List.copyOf(cityTokens);
        }
    }

    /** One team occurrence in a field; {@code cue} is true when the field also has team context. */
    public record TeamMatch(Team team, int start, int endExclusive, boolean fullName,
                            boolean cue, String cueText) {
    }

    private SportsTeams(TextNormalizer normalizer, List<Team> teams,
                        Map<String, List<Team>> byMark, Map<String, List<List<String>>> sportCues) {
        this.normalizer = normalizer;
        this.teams = List.copyOf(teams);
        this.byMark = Map.copyOf(byMark);
        this.sportCues = Map.copyOf(sportCues);
    }

    public static SportsTeams shipped(TextNormalizer normalizer) {
        try (InputStream in = SportsTeams.class.getResourceAsStream(RESOURCE)) {
            if (in == null) {
                throw new IllegalStateException("Missing sports-team resource: " + RESOURCE);
            }
            return parse(new String(in.readAllBytes(), StandardCharsets.UTF_8), normalizer);
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot read " + RESOURCE, e);
        }
    }

    public static SportsTeams parse(String jsonText, TextNormalizer normalizer) {
        try {
            JsonNode root = JSON.readTree(jsonText);
            List<Team> teams = new ArrayList<>();
            Map<String, List<Team>> byMark = new LinkedHashMap<>();
            for (JsonNode node : root.path("teams")) {
                String league = node.path("league").asText("");
                String fullName = node.path("full_name").asText("");
                String city = node.path("city").isNull() ? "" : node.path("city").asText("");
                String nickname = node.path("nickname").asText("");
                if (fullName.isBlank() || nickname.isBlank()) {
                    continue;
                }
                Team team = new Team(league, fullName, city, nickname,
                        node.path("nickname_is_common_word").asBoolean(false),
                        normalizer.tokenTexts(fullName), normalizer.tokenTexts(nickname),
                        normalizer.tokenTexts(city));
                teams.add(team);
                index(byMark, normalizer.normalizeMark(fullName), team);
                index(byMark, normalizer.normalizeMark(nickname), team);
                String singularNickname = team.nicknameTokens().stream()
                        .map(Step6Lexicons::singular)
                        .reduce((left, right) -> left + " " + right)
                        .orElse("");
                if (!singularNickname.isBlank()
                        && !singularNickname.equals(normalizer.normalizeMark(nickname))) {
                    index(byMark, singularNickname, team);
                }
            }
            if (teams.isEmpty()) {
                throw new IllegalArgumentException("sports-team resource has no teams");
            }
            teams.sort(Comparator.comparing(Team::fullName));
            return new SportsTeams(normalizer, teams, byMark, parseSportCues(normalizer));
        } catch (IOException | RuntimeException e) {
            throw new IllegalArgumentException("Invalid sports-team resource", e);
        }
    }

    /** The names of one word: a full name or a nickname (ADR-134). */
    Set<String> singleWordNames() {
        return byMark.keySet().stream().filter(mark -> mark.indexOf(' ') < 0).collect(Collectors.toUnmodifiableSet());
    }

    /** Teams whose full name or nickname is exactly the normalized mark. */
    public List<Team> forMark(String normalizedMark) {
        return byMark.getOrDefault(normalizedMark, List.of());
    }

    /** All team occurrences in one field, at most one per team, sorted by position. */
    public List<TeamMatch> find(List<String> tokens) {
        return find(tokens, team -> Optional.empty(), false);
    }

    /**
     * {@link #find(List)} where the league or the sport may also be named in {@code others}, the other texts of the same
     * listing (ADR-115). The weaker cues (city, cheer slogan, colours) count in the field itself only. A name that is an
     * ordinary word counts only as the list writes it ("Eagles", not "eagle"), and a full name that is one ordinary word
     * ("Athletics") needs a cue like a nickname.
     */
    public List<TeamMatch> find(List<String> tokens, List<List<String>> others) {
        return find(tokens, team -> others.stream().anyMatch(other -> sportCue(team, other, -1, -1)) ? Optional.of("sport") : Optional.empty(), true);
    }

    /**
     * {@link #find(List, List)} where another text of the same listing or design may also name the team in full, or the city of a nickname that is no ordinary
     * word (ADR-129): "Steelers" with "Pittsburgh", but not "Wild" with "Minnesota". A cheer slogan and colours count in the field itself only.
     *
     * @param others asked for only when a nickname has no cue in its own field
     */
    List<TeamMatch> findNamed(List<String> tokens, Supplier<List<List<String>>> others) {
        return find(tokens, team -> others.get().stream().map(other -> cueElsewhere(team, other)).flatMap(Optional::stream).findFirst(), true);
    }

    /** A name in prose has a team cue only {@code within} that many words of it, in its own text (ADR-144). */
    List<TeamMatch> findNear(List<String> tokens, int within) {
        return find(tokens, team -> Optional.empty(), true, within);
    }

    private Optional<String> cueElsewhere(Team team, List<String> other) {
        if (sportCue(team, other, -1, -1)) {
            return Optional.of("sport");
        }
        return elsewhere(team).stream().anyMatch(cue -> Step6Lexicons.findPhrase(other, cue, -1, -1).isPresent()) ? Optional.of("city") : Optional.empty();
    }

    /** What names a team in another text beside its league and sport: its full name when that is more than the nickname, and the city as {@link #findNamed} says. */
    private static List<List<String>> elsewhere(Team team) {
        List<List<String>> cues = new ArrayList<>();
        if (team.fullNameTokens().size() > team.nicknameTokens().size()) {
            cues.add(team.fullNameTokens());
        }
        if (!team.nicknameIsCommonWord() && !team.cityTokens().isEmpty()) {
            cues.add(team.cityTokens());
        }
        return cues;
    }

    /** Every cue of {@link #findNamed} that stands in a text, as the lists write it. */
    Set<List<String>> cuesIn(List<String> tokens) {
        Set<List<String>> cues = new HashSet<>();
        Set<String> known = new HashSet<>(tokens);
        tokens.forEach(token -> known.add(Step6Lexicons.singular(token)));
        Stream.concat(sportCues.values().stream().flatMap(List::stream), teams.stream().flatMap(team -> elsewhere(team).stream()))
                .filter(cue -> mayHold(known, cue) && Step6Lexicons.findPhrase(tokens, cue, -1, -1).isPresent()).forEach(cues::add);
        return cues;
    }

    private List<TeamMatch> find(List<String> tokens, Function<Team, Optional<String>> elsewhere, boolean ordinaryWordsAsWritten) {
        return find(tokens, elsewhere, ordinaryWordsAsWritten, 0);
    }

    /** @param within how many words from a name its cues may stand; 0: anywhere in the text */
    private List<TeamMatch> find(List<String> tokens, Function<Team, Optional<String>> elsewhere, boolean ordinaryWordsAsWritten, int within) {
        List<TeamMatch> matches = new ArrayList<>();
        Set<String> known = new HashSet<>(tokens);
        tokens.forEach(token -> known.add(Step6Lexicons.singular(token)));
        for (Team team : teams) {
            if (!mayHold(known, team.nicknameTokens()) && !mayHold(known, team.fullNameTokens())) {
                continue;
            }
            boolean asWritten = ordinaryWordsAsWritten && team.nicknameIsCommonWord();
            Optional<Step6Lexicons.Span> full = asWritten && team.fullNameTokens().size() == 1
                    ? Optional.empty() : Step6Lexicons.findPhrase(tokens, team.fullNameTokens(), -1, -1);
            if (full.isPresent()) {
                matches.add(new TeamMatch(team, full.get().start(), full.get().endExclusive(),
                        true, true, "city"));
                continue;
            }
            Optional<Step6Lexicons.Span> nickname = asWritten
                    ? written(tokens, team.nicknameTokens()) : Step6Lexicons.findPhrase(tokens, team.nicknameTokens(), -1, -1);
            if (nickname.isEmpty()) {
                continue;
            }
            Step6Lexicons.Span span = nickname.get();
            int from = within == 0 ? 0 : Math.max(0, span.start() - within);
            int to = within == 0 ? tokens.size() : Math.min(tokens.size(), span.endExclusive() + within);
            Optional<String> cue = cue(team, tokens.subList(from, to), span.start() - from, span.endExclusive() - from)
                    .or(() -> elsewhere.apply(team));
            if (cue.isPresent()) {
                matches.add(new TeamMatch(team, span.start(), span.endExclusive(), false, true, cue.get()));
            } else if (!team.nicknameIsCommonWord()) {
                matches.add(new TeamMatch(team, span.start(), span.endExclusive(), false, false, ""));
            }
        }
        matches.sort(Comparator.comparingInt(TeamMatch::start)
                .thenComparing(match -> !match.fullName()));
        return matches;
    }

    /** The team cue in the same field, if any: city, sport, cheer slogan or a nearby colour. */
    public Optional<String> cueFor(Team team, List<String> tokens, int start, int endExclusive) {
        return cue(team, tokens, start, endExclusive);
    }

    private Optional<String> cue(Team team, List<String> tokens, int start, int endExclusive) {
        if (!team.cityTokens().isEmpty()
                && Step6Lexicons.findPhrase(tokens, team.cityTokens(), start, endExclusive).isPresent()) {
            return Optional.of("city");
        }
        if (sportCue(team, tokens, start, endExclusive)) {
            return Optional.of("sport");
        }
        for (String cheer : CHEER_CUES) {
            List<String> cue = normalizer.tokenTexts(cheer);
            if (!cue.isEmpty() && Step6Lexicons.findPhrase(tokens, cue, start, endExclusive).isPresent()) {
                return Optional.of("cheer");
            }
        }
        int from = Math.max(0, start - COLOUR_WINDOW);
        int to = Math.min(tokens.size(), endExclusive + COLOUR_WINDOW);
        Set<String> nearbyColours = new java.util.LinkedHashSet<>();
        for (int i = from; i < to; i++) {
            if (i >= start && i < endExclusive) {
                continue;
            }
            if (COLOURS.contains(tokens.get(i))) {
                nearbyColours.add(tokens.get(i));
            }
        }
        // A single colour is too weak ("Black Panthers" is not the Carolina Panthers). Team
        // colours are normally named in pairs ("black and gold", "purple and gold").
        if (nearbyColours.size() >= 2) {
            return Optional.of("colour");
        }
        return Optional.empty();
    }

    private boolean sportCue(Team team, List<String> tokens, int start, int endExclusive) {
        return sportCues.getOrDefault(team.league(), List.of()).stream()
                .anyMatch(sport -> Step6Lexicons.findPhrase(tokens, sport, start, endExclusive).isPresent());
    }

    private static Optional<Step6Lexicons.Span> written(List<String> tokens, List<String> phrase) {
        int start = Collections.indexOfSubList(tokens, phrase);
        return start < 0 ? Optional.empty() : Optional.of(new Step6Lexicons.Span(start, start + phrase.size()));
    }

    /** False only when no occurrence of the phrase is possible: {@code known} holds every token and its singular. */
    private static boolean mayHold(Set<String> known, List<String> phrase) {
        return phrase.stream().allMatch(word -> known.contains(word) || known.contains(Step6Lexicons.singular(word)));
    }

    private static void index(Map<String, List<Team>> byMark, String mark, Team team) {
        if (mark.isBlank()) {
            return;
        }
        byMark.computeIfAbsent(mark, key -> new ArrayList<>()).add(team);
    }

    private static Map<String, List<List<String>>> parseSportCues(TextNormalizer normalizer) {
        Map<String, List<List<String>>> cues = new LinkedHashMap<>();
        cues.put("NFL", cueLists(normalizer, "football", "nfl", "gridiron"));
        cues.put("NBA", cueLists(normalizer, "basketball", "nba", "hoops"));
        cues.put("WNBA", cueLists(normalizer, "basketball", "wnba", "hoops"));
        cues.put("MLB", cueLists(normalizer, "baseball", "mlb"));
        cues.put("NHL", cueLists(normalizer, "hockey", "nhl", "ice hockey"));
        cues.put("MLS", cueLists(normalizer, "soccer", "mls"));
        cues.put("NWSL", cueLists(normalizer, "soccer", "nwsl"));
        return cues;
    }

    private static List<List<String>> cueLists(TextNormalizer normalizer, String... values) {
        List<List<String>> cues = new ArrayList<>();
        for (String value : values) {
            List<String> tokens = normalizer.tokenTexts(value);
            if (!tokens.isEmpty()) {
                cues.add(List.copyOf(tokens));
            }
        }
        return List.copyOf(cues);
    }

}
