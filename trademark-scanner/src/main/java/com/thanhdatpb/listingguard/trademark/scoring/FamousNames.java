package com.thanhdatpb.listingguard.trademark.scoring;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.thanhdatpb.listingguard.trademark.catalog.FamousEntity;
import com.thanhdatpb.listingguard.trademark.catalog.FamousEntitySnapshot;
import com.thanhdatpb.listingguard.trademark.config.FamousNameSettings;
import com.thanhdatpb.listingguard.trademark.config.TrademarkRulesetException;
import com.thanhdatpb.listingguard.trademark.match.CommonWordFilter;
import com.thanhdatpb.listingguard.trademark.normalize.NormalizationSettings;
import com.thanhdatpb.listingguard.trademark.normalize.TextNormalizer;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The names of the well-known lists in one listing or one picture (ADR-115): characters, US teams, protected event terms and the Wikidata snapshot. Being on a list
 * says that a name is well known, nothing about a registration. Teams and events are found by {@link SportsTeams} and {@link EventTerms}, and the words that claim an
 * owner are those of {@link Step5bExtension}: this class only joins them.
 *
 * <p>The texts of one call belong together: a name that needs a cue (a character called Belle, a team called Giants) is reported only when its franchise, its owner,
 * another name of the franchise or its sport is named somewhere in them.
 */
public final class FamousNames {

    /** What a name is; the ruleset gives each group its level and its sentence. */
    public enum Group { CHARACTER, CHARACTER_ORDINARY_SENSE, TEAM, TEAM_NICKNAME, EVENT, ENTITY, PERSON }

    /**
     * @param text         index of the text in the call
     * @param start        first token of the name in that text
     * @param endExclusive the token after the last one
     * @param name         the name as the list writes it
     * @param detail       the franchise, the league or the event; empty for the other groups
     * @param review       the list suggests to look at it, not to fix it
     */
    public record Match(Group group, int text, int start, int endExclusive, String name, String detail, boolean review) {
    }

    private static final String DIRECTORY = "matching/";
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Set<String> ARTICLES = Set.of("the", "a", "an");
    private static final int MAX_LABEL_WORDS = 8;
    /** The snapshot is large and never changes, and a process builds several scanners: one a normalization. */
    private static final Map<NormalizationSettings, FamousEntitySnapshot> SNAPSHOTS = new ConcurrentHashMap<>();

    private record Name(String name, String franchise, boolean needsCue, boolean ordinarySense, Set<List<String>> cues) {
    }

    private final SportsTeams teams;
    private final EventTerms events;
    private final FamousEntitySnapshot entities;
    private final FamousNameSettings settings;
    /** Match form to the name; a name with a hyphen also has the form written as one word. */
    private final Map<String, Name> characters = new LinkedHashMap<>();
    private int longestCharacter;

    public FamousNames(FamousNameSettings settings, NormalizationSettings normalization) {
        TextNormalizer normalizer = new TextNormalizer(normalization);
        this.settings = settings;
        this.teams = SportsTeams.shipped(normalizer);
        this.events = EventTerms.shipped(normalizer);
        this.entities = SNAPSHOTS.computeIfAbsent(normalization, key -> FamousEntitySnapshot.loadClasspath(FamousEntitySnapshot.DEFAULT_RESOURCE, normalizer));
        readCharacters(normalizer);
    }

    /** SHA-256 of a list in the jar; the line ends of a text list do not count, so a checkout on Windows gives the same value. */
    public static String sha256(String list) {
        try (InputStream in = FamousNames.class.getResourceAsStream("/" + DIRECTORY + list)) {
            if (in == null) {
                throw new TrademarkRulesetException("The list of well-known names '" + list + "' is not in this build");
            }
            byte[] bytes = in.readAllBytes();
            if (list.endsWith(".json")) {
                bytes = new String(bytes, StandardCharsets.UTF_8).replace("\r\n", "\n").getBytes(StandardCharsets.UTF_8);
            }
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot read " + list, e);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 not available", e);
        }
    }

    private void readCharacters(TextNormalizer normalizer) {
        JsonNode items;
        try (InputStream in = FamousNames.class.getResourceAsStream("/" + DIRECTORY + "characters.v1.json")) {
            items = JSON.readTree(in.readAllBytes()).path("items");
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot read the list of characters", e);
        }
        Map<String, Set<List<String>>> byFranchise = new LinkedHashMap<>();
        for (JsonNode item : items) {
            Set<List<String>> cues = byFranchise.computeIfAbsent(item.path("franchise").asText(), franchise -> new LinkedHashSet<>());
            cues.add(normalizer.tokenTexts(item.path("franchise").asText()));
            owners(item.path("owner").asText()).forEach(owner -> cues.add(normalizer.tokenTexts(owner)));
            // a distinctive character says which franchise the text is about; two ordinary words together ("rabbit", "owl") do not
            if (!item.path("ambiguous_common_word").asBoolean()) {
                cues.add(normalizer.tokenTexts(item.path("name").asText()));
            }
        }
        for (JsonNode item : items) {
            String name = item.path("name").asText();
            String franchise = item.path("franchise").asText();
            List<String> tokens = normalizer.tokenTexts(name);
            String form = String.join(" ", tokens);
            Set<List<String>> cues = new LinkedHashSet<>(byFranchise.get(franchise));
            cues.remove(tokens);
            cues.remove(List.<String>of());
            Name entry = new Name(name, franchise, item.path("ambiguous_common_word").asBoolean(), settings.cueOnly().contains(form), Set.copyOf(cues));
            characters.put(form, entry);
            characters.putIfAbsent(String.join(" ", normalizer.tokenTexts(name.replace("-", ""))), entry);
            longestCharacter = Math.max(longestCharacter, tokens.size());
        }
    }

    /** The owners of "Lucasfilm (Disney)" or "Toei/Shueisha", each a cue of its own; a longer remark in brackets is not a name. */
    private static List<String> owners(String owner) {
        List<String> names = new ArrayList<>();
        int bracket = owner.indexOf('(');
        names.addAll(List.of((bracket < 0 ? owner : owner.substring(0, bracket)).split("/")));
        if (bracket >= 0) {
            String inside = owner.substring(bracket + 1).replace(")", "").strip();
            if (!inside.contains(" ")) {
                names.add(inside);
            }
        }
        return names.stream().map(String::strip).filter(name -> !name.isEmpty()).toList();
    }

    /**
     * Every name in the texts of one listing or one picture, in the order of the texts. Names of one place are all returned: the caller keeps the highest.
     *
     * @param texts the normalized tokens of each field
     */
    public List<Match> find(List<List<String>> texts) {
        List<Match> found = new ArrayList<>();
        for (int text = 0; text < texts.size(); text++) {
            List<String> tokens = texts.get(text);
            if (tokens.isEmpty()) {
                continue;
            }
            List<List<String>> others = new ArrayList<>(texts);
            others.remove(text);
            for (int start = 0; start < tokens.size(); start++) {
                character(texts, text, start, found);
            }
            for (SportsTeams.TeamMatch match : teams.find(tokens, others)) {
                found.add(new Match(match.cue() ? Group.TEAM : Group.TEAM_NICKNAME, text, match.start(), match.endExclusive(), match.team().fullName(),
                        match.team().league(), false));
            }
            for (EventTerms.EventMatch match : events.find(tokens, others)) {
                if (match.level() != Step5Level.OK) {
                    found.add(new Match(Group.EVENT, text, match.start(), match.endExclusive(), match.term().term(), match.term().event(),
                            match.level() != Step5Level.FIX_NOW));
                }
            }
            entities(tokens, text, found);
        }
        return found;
    }

    private void character(List<List<String>> texts, int text, int start, List<Match> found) {
        List<String> tokens = texts.get(text);
        StringBuilder form = new StringBuilder();
        for (int end = start + 1; end <= tokens.size() && end - start <= longestCharacter; end++) {
            form.append(form.isEmpty() ? "" : " ").append(tokens.get(end - 1));
            Name name = characters.get(form.toString());
            if (name == null) {
                continue;
            }
            boolean cue = !name.needsCue() && !name.ordinarySense() || hasCue(name, texts, text, start, end);
            if (cue || name.ordinarySense()) {
                found.add(new Match(cue ? Group.CHARACTER : Group.CHARACTER_ORDINARY_SENSE, text, start, end, name.name(), name.franchise(), false));
            }
        }
    }

    private boolean hasCue(Name name, List<List<String>> texts, int text, int start, int end) {
        for (int i = 0; i < texts.size(); i++) {
            List<String> tokens = texts.get(i);
            for (List<String> cue : name.cues()) {
                if (holds(tokens, cue, i == text ? start : -1, i == text ? end : -1)) {
                    return true;
                }
            }
        }
        // "official Belle shirt": the words that claim an owner count next to the name only, they are common in a long description
        List<String> tokens = texts.get(text);
        int from = Math.max(0, start - settings.ownerCueWords());
        List<String> near = tokens.subList(from, Math.min(tokens.size(), end + settings.ownerCueWords()));
        return Step5bExtension.hasExplicitOwnerCue(near, start - from, end - from);
    }

    /** Whether the phrase stands in the tokens, word for word, outside {@code start..end}. */
    private static boolean holds(List<String> tokens, List<String> phrase, int start, int end) {
        for (int i = 0; i + phrase.size() <= tokens.size(); i++) {
            if ((i + phrase.size() <= start || i >= end) && tokens.subList(i, i + phrase.size()).equals(phrase)) {
                return true;
            }
        }
        return false;
    }

    private void entities(List<String> tokens, int text, List<Match> found) {
        record Window(int start, int endExclusive, String form) {
        }
        List<Window> windows = new ArrayList<>();
        Set<String> forms = new HashSet<>();
        for (int start = 0; start < tokens.size(); start++) {
            StringBuilder form = new StringBuilder();
            for (int end = start + 1; end <= tokens.size() && end - start <= MAX_LABEL_WORDS; end++) {
                form.append(form.isEmpty() ? "" : " ").append(tokens.get(end - 1));
                windows.add(new Window(start, end, form.toString()));
                forms.add(form.toString());
                forms.add("the " + form);
            }
        }
        Map<String, List<FamousEntity>> known = entities.findByNormalizedForms(forms);
        for (Window window : windows) {
            for (String form : List.of(window.form(), "the " + window.form())) {
                for (FamousEntity entity : known.getOrDefault(form, List.of())) {
                    // the label only: an alias of the snapshot may be an abbreviation or a first name
                    if (entity.normalizedLabel().equals(form) && entity.kind() != FamousEntity.Kind.SPORTS_TEAM && !ordinary(form)) {
                        found.add(new Match(entity.kind() == FamousEntity.Kind.CELEBRITY ? Group.PERSON : Group.ENTITY, text, window.start(),
                                window.endExclusive(), entity.label(), "", true));
                    }
                }
            }
        }
    }

    /** One common word (with or without an article), a short one, a name the ruleset calls ordinary, or a character that needs a cue. */
    private boolean ordinary(String label) {
        int space = label.indexOf(' ');
        String form = space > 0 && ARTICLES.contains(label.substring(0, space)) ? label.substring(space + 1) : label;
        Name character = characters.get(form);
        return settings.ordinary().contains(form) || character != null && character.needsCue()
                || form.indexOf(' ') < 0 && (form.length() < settings.minLetters() || CommonWordFilter.shipped().isScowlWord(form));
    }
}
