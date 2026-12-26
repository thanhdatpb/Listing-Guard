package com.thanhdatpb.listingguard.trademark.scoring;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.thanhdatpb.listingguard.trademark.config.FamousNameSettings;
import com.thanhdatpb.listingguard.trademark.config.TrademarkRulesetException;
import com.thanhdatpb.listingguard.trademark.match.CommonWordFilter;
import com.thanhdatpb.listingguard.trademark.normalize.TextNormalizer;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

/**
 * The list {@code fame.vN.json} of ADR-138: which one-word names are famous although many marks of the catalog hold them, which are everyday words although few do,
 * the names the other lists do not have, the everyday words and phrases that are also famous names with the words of their field, and the words that give a name
 * another sense. Every entry is unverified.
 */
final class FameList {

    /** How an entry of the list is reported. */
    private enum Type {
        /** A famous name the other lists do not have: reported wherever it stands. */
        NAME,
        /** An everyday word that is also a famous name: without a word of its field it is only an everyday name. */
        EVERYDAY,
        /** An everyday phrase that is also a famous name: only with a word of its field, or as the whole printed text. */
        PHRASE
    }

    /** @param fits a device or system that goods are made to fit: after "for" or before "case" the name says what fits, and is only "Nên xem" */
    private record Entry(List<String> tokens, String name, String kind, Type type, Set<List<String>> cues, boolean fits) {
    }

    private static final String DIRECTORY = "/matching/";
    /** A count with fewer words than this comes from a catalog too small to say which words are everyday ones. */
    private static final int WORDS_TO_JUDGE = 100;
    private static final ObjectMapper JSON = new ObjectMapper();

    void indexNames(NameVariants index) {
        byFirst.values().forEach(entries -> entries.forEach(entry -> index.add(String.join(" ", entry.tokens()))));
    }

    private final Map<String, List<Entry>> byFirst = new HashMap<>();
    /** The match forms of every entry: the other lists do not decide them. */
    private final Set<String> forms = new HashSet<>();
    private final Set<String> famousWords = new HashSet<>();
    private final Set<String> everydayWords = new HashSet<>();
    private final Map<String, Set<List<String>>> cueSets = new LinkedHashMap<>();
    private final Map<String, Set<List<String>>> senses = new HashMap<>();
    private final Set<List<String>> everyCue = new LinkedHashSet<>();
    /** The cues of the sets, such as "season" and "tour": words of a kind of work, not of one name (ADR-144). */
    private final Set<List<String>> generalCues = new LinkedHashSet<>();
    /** The words right before and soon after a name that say the goods fit it. */
    private final Set<String> fitsBefore = new HashSet<>();
    private final Set<String> fitsAfter = new HashSet<>();

    private FameList() {
    }

    static FameList load(String resource, TextNormalizer normalizer) {
        FameList list = new FameList();
        try (InputStream in = FameList.class.getResourceAsStream(DIRECTORY + resource)) {
            if (in == null) {
                throw new TrademarkRulesetException("The list of well-known names '" + resource + "' is not in this build");
            }
            list.read(resource, JSON.readTree(in.readAllBytes()), normalizer);
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot read " + resource, e);
        }
        return list;
    }

    private void read(String resource, JsonNode document, TextNormalizer normalizer) {
        document.path("cue_sets").properties().forEach(set -> cueSets.put(set.getKey(), cues(resource, set.getValue(), normalizer)));
        cueSets.values().forEach(everyCue::addAll);
        cueSets.values().forEach(generalCues::addAll);
        for (JsonNode item : document.path("famous_words")) {
            famousWords.add(word(resource, item.path("word").asText(), normalizer));
        }
        for (JsonNode group : document.path("everyday_words")) {
            group.path("words").forEach(word -> everydayWords.add(word(resource, word.asText(), normalizer)));
        }
        famousWords.stream().filter(everydayWords::contains).findFirst().ifPresent(word -> {
            throw new TrademarkRulesetException(resource + " calls '" + word + "' both famous and everyday");
        });
        document.path("fits").path("before").forEach(word -> fitsBefore.add(word(resource, word.asText(), normalizer)));
        document.path("fits").path("after").forEach(word -> fitsAfter.add(word(resource, word.asText(), normalizer)));
        add(resource, document.path("names"), Type.NAME, normalizer);
        add(resource, document.path("everyday_names"), Type.EVERYDAY, normalizer);
        add(resource, document.path("everyday_phrases"), Type.PHRASE, normalizer);
        for (JsonNode item : document.path("senses")) {
            Set<List<String>> words = cues(resource, item.path("words"), normalizer);
            senses.put(normalizer.normalizeMark(item.path("name").asText()), words);
            everyCue.addAll(words);
        }
    }

    private void add(String resource, JsonNode entries, Type type, TextNormalizer normalizer) {
        for (JsonNode item : entries) {
            String name = item.path("text").asText();
            String kind = item.path("kind").asText();
            if (!FamousNameSettings.KINDS.contains(kind)) {
                throw new TrademarkRulesetException(resource + " gives '" + name + "' the unknown kind '" + kind + "'");
            }
            Set<List<String>> cues = cues(resource, item.path("cues"), normalizer);
            everyCue.addAll(cues);
            for (String written : new LinkedHashSet<>(List.of(name, name.replace("-", "")))) {
                List<String> tokens = normalizer.tokenTexts(written);
                if (tokens.isEmpty()) {
                    throw new TrademarkRulesetException(resource + " has a name without a letter or digit");
                }
                forms.add(String.join(" ", tokens));
                List<Entry> known = byFirst.computeIfAbsent(tokens.get(0), first -> new ArrayList<>());
                if (known.stream().noneMatch(entry -> entry.tokens().equals(tokens))) {
                    known.add(new Entry(tokens, name, kind, type, cues, item.path("fits").asBoolean()));
                }
            }
        }
    }

    /** Cues as match tokens; {@code @set} is every cue of that set. */
    private Set<List<String>> cues(String resource, JsonNode written, TextNormalizer normalizer) {
        Set<List<String>> cues = new LinkedHashSet<>();
        for (JsonNode cue : written) {
            String text = cue.asText();
            if (text.startsWith("@")) {
                Set<List<String>> set = cueSets.get(text.substring(1));
                if (set == null) {
                    throw new TrademarkRulesetException(resource + " names the unknown set of cues '" + text + "'");
                }
                cues.addAll(set);
            } else {
                cues.add(normalizer.tokenTexts(text));
            }
        }
        cues.remove(List.<String>of());
        return cues;
    }

    private static String word(String resource, String written, TextNormalizer normalizer) {
        List<String> tokens = normalizer.tokenTexts(written);
        if (tokens.size() != 1) {
            throw new TrademarkRulesetException(resource + ": '" + written + "' is not one word");
        }
        return tokens.get(0);
    }

    void addCues(String form, Set<List<String>> result) {
        byFirst.getOrDefault(form.split(" ", 2)[0], List.of()).stream()
                .filter(entry -> String.join(" ", entry.tokens()).equals(form)).forEach(entry -> result.addAll(entry.cues()));
    }

    boolean phrase(String form) {
        return byFirst.getOrDefault(form.split(" ", 2)[0], List.of()).stream()
                .anyMatch(entry -> entry.type() == Type.PHRASE && String.join(" ", entry.tokens()).equals(form));
    }

    boolean lists(String form) {
        return forms.contains(form);
    }

    /** Whether the word is a written exception: famous although many marks or a dictionary hold it. */
    boolean listedFamous(String word) {
        return famousWords.contains(word);
    }

    /**
     * Whether a one-word name is an everyday word (ADR-138): a word of the list's exceptions decides it, else the number of marks of several words of the served
     * catalog that hold it, and without that count the English word list.
     *
     * @param manyMarks the words that stand in many marks of the served catalog; null while nobody counted them
     */
    boolean everyday(String word, Set<String> manyMarks) {
        if (everydayWords.contains(word)) {
            return true;
        }
        if (famousWords.contains(word)) {
            return false;
        }
        if (manyMarks != null && manyMarks.contains(word)) {
            return true;
        }
        // ADR-139: a demo or a partial catalog counts almost no word, so it cannot say a word is no everyday one, and the word list does
        return (manyMarks == null || manyMarks.size() < WORDS_TO_JUDGE) && CommonWordFilter.shipped().isScowlWord(word);
    }

    /** The words of a field, such as "tv show", that name an everyday phrase of this kind; none for most kinds. */
    Set<List<String>> kindCues(String kind) {
        return cueSets.getOrDefault(kind, Set.of());
    }

    Set<List<String>> generalCues() {
        return generalCues;
    }

    /** Every cue and sense word of the list, as match tokens. */
    Set<List<String>> everyCue() {
        return everyCue;
    }

    /** The words that are a name on their own, so that a catalog holding one often does not make it ordinary (ADR-134). */
    Set<String> ownWords() {
        Set<String> words = new HashSet<>(famousWords);
        byFirst.values().forEach(entries -> entries.stream().filter(entry -> entry.type() == Type.NAME && entry.tokens().size() == 1)
                .forEach(entry -> words.add(entry.tokens().get(0))));
        return words;
    }

    /** The word beside this name, outside it, that gives it another sense; null when none stands. */
    String otherSense(String form, List<List<String>> texts, Supplier<List<List<String>>> beside, int text, int start, int end) {
        for (List<String> word : senses.getOrDefault(form, Set.of())) {
            if (FamousNames.anyStands(Set.of(word), texts, text, start, end, false) || FamousNames.anyStands(Set.of(word), beside.get(), -1, -1, -1, false)) {
                return String.join(" ", word);
            }
        }
        return null;
    }

    /** The names of the list that start at {@code start} of the text {@code text}. */
    void find(List<List<String>> texts, Supplier<List<List<String>>> beside, boolean printed, boolean includeTitles, int text, int start, Layout layout,
              List<FamousNames.Match> found) {
        List<String> tokens = texts.get(text);
        for (Entry entry : byFirst.getOrDefault(tokens.get(start), List.of())) {
            int end = start + entry.tokens().size();
            if (end > tokens.size() || !tokens.subList(start, end).equals(entry.tokens())) {
                continue;
            }
            boolean cued = entry.type() != Type.NAME && FamousNames.cued(entry.cues(), generalCues, texts, beside, text, start, end, layout);
            if (!includeTitles && entry.type() == Type.PHRASE && !cued && !(printed && start == 0 && end == tokens.size())) {
                continue;
            }
            FamousNames.Group group = entry.type() == Type.EVERYDAY && !cued ? FamousNames.Group.EVERYDAY_NAME : FamousNames.Group.ENTITY;
            found.add(new FamousNames.Match(group, text, start, end, entry.name(), "", entry.fits() && saysFits(tokens, start, end), "", entry.kind()));
        }
    }

    /** "for iPhone", "compatible with Samsung", "AirPods case". */
    private boolean saysFits(List<String> tokens, int start, int end) {
        return start > 0 && fitsBefore.contains(tokens.get(start - 1))
                || tokens.subList(end, Math.min(tokens.size(), end + 4)).stream().anyMatch(fitsAfter::contains);
    }
}
