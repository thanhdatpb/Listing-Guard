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
import java.util.Comparator;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.SortedSet;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;
import java.util.stream.Stream;

/**
 * The names of the well-known lists in one listing or one picture (ADR-115): characters, US teams, protected event terms and the Wikidata snapshot. Being on a list
 * says that a name is well known, nothing about a registration. Teams and events are found by {@link SportsTeams} and {@link EventTerms}, and the words that claim an
 * owner are those of {@link Step5bExtension}: this class only joins them.
 *
 * <p>The texts of one call belong together: a name that needs a cue (a character called Belle, a team called Giants) is reported only when its franchise, its owner,
 * another name of the franchise or its sport is named somewhere in them. A ruleset may have the other texts of the listing or design count for that too (ADR-129).
 *
 * <p>A ruleset may also name the list of slogans, product names, fan names and catchphrases (ADR-122). A phrase of it that people also say in ordinary English is
 * reported without a cue too, in a group of its own ({@link Group#PHRASE_ORDINARY_SENSE}), and here only the names of its owner and the cues of its entry count.
 */
public final class FamousNames {

    /** What a name is; the ruleset gives each group its level and its sentence. */
    public enum Group {
        CHARACTER, CHARACTER_ORDINARY_SENSE, TEAM, TEAM_NICKNAME, EVENT, ENTITY, PERSON,
        SLOGAN, PRODUCT, FAN_NAME, CATCHPHRASE, PHRASE_ORDINARY_SENSE,
        /** A word written almost like a famous brand (ADR-131, {@link MisspelledBrands}). */
        BRAND_MISSPELLED,
        /** A college, its sports programme, nickname or cheer, and one that is only to look at (ADR-135). */
        COLLEGE, COLLEGE_REVIEW,
        /** A US armed force and the phrases of its families (ADR-135). */
        SERVICE,
        /** A Scout organisation, the Red Cross or a Greek letter society, and one that is only to look at (ADR-135). */
        ORGANISATION, ORGANISATION_REVIEW,
        /** The full name of a well-known person, and a single name beside a word of their work (ADR-135). */
        FULL_NAME, SINGLE_NAME,
        /** An everyday word that is also a famous name, without a word of its field (ADR-138). */
        EVERYDAY_NAME;

        /** The groups of the list of phrases (ADR-122): a ruleset has them together with that list, or not at all. */
        public static final Set<Group> OF_PHRASES = Collections.unmodifiableSet(EnumSet.range(SLOGAN, PHRASE_ORDINARY_SENSE));
        /** The groups of the list of college sports, of organisations and of people (ADR-135), each with its list. */
        public static final Set<Group> OF_COLLEGES = Collections.unmodifiableSet(EnumSet.of(COLLEGE, COLLEGE_REVIEW));
        public static final Set<Group> OF_ORGANISATIONS = Collections.unmodifiableSet(EnumSet.of(SERVICE, ORGANISATION, ORGANISATION_REVIEW));
        public static final Set<Group> OF_PEOPLE = Collections.unmodifiableSet(EnumSet.of(FULL_NAME, SINGLE_NAME));
        /** The group of the list of ADR-138, which a ruleset has together with that list. */
        public static final Set<Group> OF_FAME = Collections.unmodifiableSet(EnumSet.of(EVERYDAY_NAME));
    }

    /**
     * @param text         index of the text in the call
     * @param start        first token of the name in that text
     * @param endExclusive the token after the last one
     * @param name         the name as the list writes it
     * @param detail       the franchise, the league, the event or whose phrase it is; empty for the other groups
     * @param review       the list suggests to look at it, not to fix it
     * @param instead      how to write the kind of product without the name; empty when the list does not say
     * @param kind         what kind of name it is, one of {@link FamousNameSettings#KINDS}; empty where the group says it
     */
    public record Match(Group group, int text, int start, int endExclusive, String name, String detail, boolean review, String instead, String kind) {

        Match(Group group, int text, int start, int endExclusive, String name, String detail, boolean review) {
            this(group, text, start, endExclusive, name, detail, review, "", "");
        }
    }

    private static final String DIRECTORY = "matching/";
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Set<String> ARTICLES = Set.of("the", "a", "an");
    private static final int MAX_LABEL_WORDS = 8;
    /** The snapshot is large and never changes, and a process builds several scanners: one a file and normalization. */
    private static final Map<Map.Entry<String, NormalizationSettings>, FamousEntitySnapshot> SNAPSHOTS = new ConcurrentHashMap<>();
    /** The lists of ADR-135 and ADR-138 by their file and the normalization, for the same reason. */
    private static final Map<Map.Entry<String, NormalizationSettings>, NamedEntries> ENTRIES = new ConcurrentHashMap<>();
    private static final Map<Map.Entry<String, NormalizationSettings>, FameList> FAME = new ConcurrentHashMap<>();
    private static final Map<Map.Entry<String, NormalizationSettings>, HistoricNames> HISTORIC = new ConcurrentHashMap<>();
    private static final Map<Map.Entry<String, NormalizationSettings>, PlainUses> PLAIN = new ConcurrentHashMap<>();
    /** Of several entries of one label the finding takes the first of these kinds. */
    private static final List<FamousEntity.Kind> KIND_ORDER = List.of(FamousEntity.Kind.CHARACTER, FamousEntity.Kind.BRAND, FamousEntity.Kind.FRANCHISE,
            FamousEntity.Kind.CELEBRITY, FamousEntity.Kind.SPORTS_TEAM);

    private record Name(String name, String franchise, boolean needsCue, boolean ordinarySense, Set<List<String>> cues) {
    }

    /** One way to write an entry of the list of phrases; {@code cueOnly}: without one of its cues nothing is reported (ADR-135). */
    private record Phrase(String text, String owner, Group group, boolean needsCue, List<String> tokens, Set<List<String>> cues, String instead, boolean cueOnly) {
    }

    private final TextNormalizer spelling;
    private final NameVariants variants;
    private static final Map<Map.Entry<FamousNameSettings, NormalizationSettings>, NameVariants> INDEX = new ConcurrentHashMap<>();

    private NameVariants index(TextNormalizer normalizer) {
        NameVariants index = new NameVariants(settings.variants());
        characters.keySet().forEach(index::add);
        entities.forEachLabel(index::add);
        named.forEach(list -> list.indexNames(index));
        if (fame != null) {
            fame.indexNames(index);
        }
        phrases.values().forEach(list -> list.forEach(phrase -> index.add(String.join(" ", phrase.tokens()))));
        document("us-sports-teams.v1.json").path("teams").forEach(team -> index.add(normalizer.normalizeMark(team.path("full_name").asText())));
        items("event-terms.v1.json").forEach(event -> event.path("terms").forEach(term -> index.add(normalizer.normalizeMark(term.asText()))));
        return index;
    }

    /** The canonical spelling also identifies a title written without spaces. */
    public String canonical(Match match) {
        return spelling.normalizeMark(match.name());
    }

    private static Set<String> everyday(String list, TextNormalizer normalizer) {
        Set<String> forms = new HashSet<>();
        document(list).path("everyday").forEach(name -> forms.add(normalizer.normalizeMark(name.asText())));
        return Set.copyOf(forms);
    }

    /**
     * Whether this is a title, a character or a shop of ordinary words with no word of its work: every such title before the list of ADR-144, and with that list
     * only one it reads as words people say without thinking of the work.
     */
    public boolean uncuedTitle(Match match, List<List<String>> texts, Supplier<List<List<String>>> beside, Layout layout) {
        if (match.group() != Group.ENTITY && match.group() != Group.CHARACTER && match.group() != Group.CHARACTER_ORDINARY_SENSE) {
            return false;
        }
        String form = canonical(match);
        if (everyday != null ? !everyday.contains(form) : !fame.phrase(form) && (!Set.of("film", "series", "game", "character", "franchise").contains(match.kind())
                || !form.contains(" ") || !spelling.tokenTexts(form).stream().allMatch(CommonWordFilter.shipped()::isScowlWord))) {
            return false;
        }
        Set<List<String>> cues = new HashSet<>(fame.kindCues(match.kind()));
        fame.addCues(form, cues);
        Name character = characters.get(form);
        if (character != null) {
            cues.addAll(character.cues());
        }
        return !cued(cues, fame.generalCues(), texts, beside, match.text(), match.start(), match.endExclusive(), layout);
    }

    /**
     * Whether one of the cues stands: anywhere in the texts and beside them, and for a name in prose a general cue, such as "season", only near it (ADR-144).
     */
    static boolean cued(Set<List<String>> cues, Set<List<String>> general, List<List<String>> texts, Supplier<List<List<String>>> beside, int text, int start,
                        int end, Layout layout) {
        if (!layout.inProse(text)) {
            return anyStands(cues, texts, text, start, end, false) || anyStands(cues, beside.get(), -1, -1, -1, false);
        }
        Set<List<String>> specific = new HashSet<>(cues);
        specific.removeAll(general);
        if (anyStands(specific, texts, text, start, end, false) || anyStands(specific, beside.get(), -1, -1, -1, false)) {
            return true;
        }
        Set<List<String>> near = new HashSet<>(cues);
        near.retainAll(general);
        int from = layout.from(start);
        return anyStands(near, List.of(layout.near(texts.get(text), start, end)), 0, start - from, end - from, false);
    }

    public long variantMapBytes() {
        return variants == null ? 0 : variants.mapBytes();
    }

    private final SportsTeams teams;
    private final EventTerms events;
    private final FamousEntitySnapshot entities;
    private final FamousNameSettings settings;
    /** Match form to the name; a name with a hyphen also has the form written as one word. */
    private final Map<String, Name> characters = new LinkedHashMap<>();
    private int longestCharacter;
    /** The first word of a phrase to the phrases that begin with it; empty when the ruleset does not name their list. */
    private final Map<String, List<Phrase>> phrases = new HashMap<>();
    /** The cues of every character and phrase that needs one. */
    private final Set<List<String>> everyCue = new LinkedHashSet<>();
    /** The words of the names of the list of characters, of their franchises and of their owners. */
    private final Set<String> characterWords = new HashSet<>();
    /** The lists of college sports, organisations and people the ruleset names (ADR-135); empty when it names none. */
    private final List<NamedEntries> named = new ArrayList<>();
    /** The list of ADR-138, null when the ruleset names none: then every name is read as before. */
    private final FameList fame;
    /** The match forms of the titles the list of ADR-144 reads as everyday words; null when the ruleset names none, and then SCOWL decides as before. */
    private final Set<String> everyday;
    /** The lists of ADR-139, named with that list: historic names and plain uses of words. Null without it. */
    private final HistoricNames historic;
    private final PlainUses plain;

    /** A person who died before 1930, a place, or a name whose estate still enforces it, at these tokens of one text (ADR-139). */
    public record Historic(String name, boolean estate, int start, int endExclusive) {
    }

    public FamousNames(FamousNameSettings settings, NormalizationSettings normalization) {
        TextNormalizer normalizer = new TextNormalizer(normalization);
        this.settings = settings;
        this.spelling = normalizer;
        this.teams = SportsTeams.shipped(normalizer);
        this.events = EventTerms.shipped(normalizer);
        this.entities = SNAPSHOTS.computeIfAbsent(Map.entry("matching/" + settings.entities(), normalization),
                key -> FamousEntitySnapshot.loadClasspath(key.getKey(), normalizer));
        this.fame = settings.fame() == null ? null
                : FAME.computeIfAbsent(Map.entry(settings.fame().list(), normalization), key -> FameList.load(key.getKey(), normalizer));
        this.historic = settings.fame() == null ? null
                : HISTORIC.computeIfAbsent(Map.entry(settings.fame().historicList(), normalization), key -> HistoricNames.load(key.getKey(), normalizer));
        this.plain = settings.fame() == null ? null
                : PLAIN.computeIfAbsent(Map.entry(settings.fame().plainList(), normalization), key -> PlainUses.load(key.getKey(), normalizer));
        this.everyday = settings.places() == null ? null : everyday(settings.places().titleReadings(), normalizer);
        readCharacters(normalizer);
        if (settings.hasPhrases()) {
            readPhrases(normalizer);
        }
        for (String list : settings.namedLists()) {
            named.add(ENTRIES.computeIfAbsent(Map.entry(list, normalization), key -> NamedEntries.load(list, normalizer)));
        }
        characters.values().stream().filter(name -> name.needsCue() || name.ordinarySense()).forEach(name -> everyCue.addAll(name.cues()));
        phrases.values().stream().flatMap(List::stream).filter(Phrase::needsCue).forEach(phrase -> everyCue.addAll(phrase.cues()));
        named.forEach(list -> everyCue.addAll(list.everyCue()));
        if (fame != null) {
            everyCue.addAll(fame.everyCue());
        }
        variants = settings.variants() == null ? null : INDEX.computeIfAbsent(Map.entry(settings, normalization), key -> index(normalizer));
        settings.guards().keySet().stream().filter(form -> !characters.containsKey(form)).findFirst().ifPresent(form -> {
            throw new TrademarkRulesetException("famous_name.guarded_characters names '" + form + "', which is not in " + settings.characters());
        });
    }

    /**
     * The words of the lists that name something on their own (ADR-134), so that a catalog holding one often does not make it ordinary: every word of a character,
     * of its franchise and of its owner, every word of an event and of its owner, and of a team, a slogan, a product name, a catchphrase or a Wikidata label only
     * an entry of one word, since a longer one holds cities, nationalities and other words of English.
     */
    public Set<String> listWords() {
        Set<String> words = new HashSet<>(characterWords);
        words.addAll(events.words());
        words.addAll(teams.singleWordNames());
        phrases.values().stream().flatMap(List::stream).forEach(phrase -> {
            if (phrase.tokens().size() == 1) {
                words.add(phrase.tokens().get(0));
            }
        });
        // with the list of ADR-138 a label of the snapshot that many marks hold is an everyday word, not a name: only the words the list calls names count
        words.addAll(fame == null ? entities.singleWordLabels(ARTICLES) : fame.ownWords());
        named.forEach(list -> words.addAll(list.ownWords()));
        return Set.copyOf(words);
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

    private static JsonNode items(String list) {
        return document(list).path("items");
    }

    private static JsonNode document(String list) {
        try (InputStream in = FamousNames.class.getResourceAsStream("/" + DIRECTORY + list)) {
            return JSON.readTree(in.readAllBytes());
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot read " + list, e);
        }
    }

    private void readCharacters(TextNormalizer normalizer) {
        JsonNode items = items(settings.characters());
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
            // the name itself is no cue, however it is written: "Sonic" of the franchise "Sonic"
            cues.removeAll(spellings(name, normalizer));
            cues.remove(tokens);
            cues.remove(List.<String>of());
            FamousNameSettings.Guard guard = settings.guards().get(form);
            if (guard != null) {
                cues.addAll(guard.cues());
            }
            characterWords.addAll(tokens);
            characterWords.addAll(normalizer.tokenTexts(franchise));
            owners(item.path("owner").asText()).forEach(owner -> characterWords.addAll(normalizer.tokenTexts(owner)));
            Name entry = new Name(name, franchise, item.path("ambiguous_common_word").asBoolean(), settings.cueOnly().contains(form) || guard != null,
                    Set.copyOf(cues));
            characters.put(form, entry);
            characters.putIfAbsent(String.join(" ", normalizer.tokenTexts(name.replace("-", ""))), entry);
            longestCharacter = Math.max(longestCharacter, tokens.size());
        }
    }

    private void readPhrases(TextNormalizer normalizer) {
        for (JsonNode item : items(settings.phrases())) {
            String text = item.path("text").asText();
            String owner = item.path("owner").asText();
            Group group = Group.valueOf(item.path("group").asText().toUpperCase(Locale.ROOT));
            Set<List<String>> cues = new LinkedHashSet<>(spellings(owner, normalizer));
            item.path("cues").forEach(cue -> cues.addAll(spellings(cue.asText(), normalizer)));
            for (List<String> tokens : spellings(text, normalizer)) {
                phrases.computeIfAbsent(tokens.get(0), word -> new ArrayList<>())
                        .add(new Phrase(text, owner, group, item.path("needs_cue").asBoolean(), tokens, Set.copyOf(cues), item.path("instead").asText(""),
                                item.path("cue_only").asBoolean()));
            }
        }
    }

    /** "The Lion King" as "lion king", "Coca-Cola" as "coca cola" and "cocacola": a text leaves out the article and the hyphen. */
    private static Set<List<String>> spellings(String text, TextNormalizer normalizer) {
        Set<List<String>> spellings = new LinkedHashSet<>();
        for (String written : List.of(text, text.replace("-", ""))) {
            List<String> tokens = normalizer.tokenTexts(written);
            spellings.add(tokens.size() > 1 && ARTICLES.contains(tokens.get(0)) ? List.copyOf(tokens.subList(1, tokens.size())) : List.copyOf(tokens));
        }
        return spellings;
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
     * @param texts  the normalized tokens of each field
     * @param beside the tokens of other texts of the same listing or design, asked for only when a name needs a cue the texts do not hold; no name is looked for in them.
     *               They count for a phrase, and for a character and a team when the ruleset says so ({@link FamousNameSettings#allTexts})
     */
    public List<Match> find(List<List<String>> texts, Supplier<List<List<String>>> beside) {
        return find(texts, beside, false, null);
    }

    /**
     * @param printed   the texts are printed on the product, so that a whole text is a whole printed text (ADR-138)
     * @param manyMarks the words that many marks of several words of the served catalog hold; null while nobody counted them
     */
    public List<Match> find(List<List<String>> texts, Supplier<List<List<String>>> beside, boolean printed, Set<String> manyMarks) {
        return find(texts, beside, printed, manyMarks, Layout.NONE);
    }

    /** @param layout where the prose and the punctuation of the texts are (ADR-144) */
    public List<Match> find(List<List<String>> texts, Supplier<List<List<String>>> beside, boolean printed, Set<String> manyMarks, Layout layout) {
        List<Match> found = exact(texts, beside, printed, manyMarks, layout);
        if (variants != null) {
            variants.find(texts, expanded -> exact(expanded, beside, printed, manyMarks, layout), layout, found);
        }
        return found;
    }

    private List<Match> exact(List<List<String>> texts, Supplier<List<List<String>>> beside, boolean printed, Set<String> manyMarks, Layout layout) {
        List<Match> found = new ArrayList<>();
        for (int text = 0; text < texts.size(); text++) {
            List<String> tokens = texts.get(text);
            if (tokens.isEmpty()) {
                continue;
            }
            List<List<String>> others = new ArrayList<>(texts);
            others.remove(text);
            List<NamedEntries.Found> entries = new ArrayList<>();
            for (int start = 0; start < tokens.size(); start++) {
                character(texts, settings.allTexts() ? beside : List::of, printed, manyMarks, text, start, found);
                phrase(texts, beside, text, start, found);
                for (NamedEntries list : named) {
                    list.find(texts, beside, text, start, layout, entries);
                }
                if (fame != null) {
                    fame.find(texts, beside, printed, variants != null, text, start, layout, found);
                }
            }
            for (NamedEntries.Found entry : entries) {
                found.add(new Match(entry.group(), text, entry.start(), entry.endExclusive(), entry.name(), entry.detail(), false));
            }
            List<SportsTeams.TeamMatch> named = layout.inProse(text) ? teams.findNear(tokens, layout.cueWords()) : settings.allTexts()
                    ? teams.findNamed(tokens, () -> Stream.concat(others.stream(), beside.get().stream()).toList()) : teams.find(tokens, others);
            for (SportsTeams.TeamMatch match : named) {
                found.add(new Match(match.cue() ? Group.TEAM : Group.TEAM_NICKNAME, text, match.start(), match.endExclusive(), match.team().fullName(),
                        match.team().league(), false, "", "team"));
            }
            // ADR-138: a nickname the team list calls ordinary, such as "Lakers", is one of its written exceptions: it needs no team cue
            for (int start = 0; fame != null && start < tokens.size(); start++) {
                int at = start;
                if (fame.listedFamous(tokens.get(start)) && named.stream().noneMatch(match -> match.start() <= at && at < match.endExclusive())) {
                    for (SportsTeams.Team team : teams.forMark(tokens.get(start))) {
                        found.add(new Match(Group.TEAM_NICKNAME, text, at, at + 1, team.fullName(), team.league(), false, "", "team"));
                        break;
                    }
                }
            }
            for (EventTerms.EventMatch match : events.find(tokens, others)) {
                if (match.level() != Step5Level.OK) {
                    found.add(new Match(Group.EVENT, text, match.start(), match.endExclusive(), match.term().term(), match.term().event(),
                            match.level() != Step5Level.FIX_NOW, "", "event"));
                }
            }
            entities(texts, beside, printed, manyMarks, text, layout, found);
        }
        return found;
    }

    /** The word beside these tokens, outside them, that gives their words another sense (ADR-138); null without one, and without the list. */
    public String otherSense(String form, List<List<String>> texts, Supplier<List<List<String>>> beside, int text, int start, int end) {
        return fame == null ? null : fame.otherSense(form, texts, beside, text, start, end);
    }

    /** The word beside these tokens that reads them as goods or in their plain sense (ADR-139); null without one, and without the list. */
    public String plainWord(List<String> tokens, int start, int end) {
        return plain == null ? null : plain.word(tokens, start, end);
    }

    /** The names of the list of historic names in one text (ADR-139); empty without the list. */
    public List<Historic> historic(List<String> tokens) {
        return historic == null ? List.of() : historic.find(tokens);
    }

    /**
     * The words of these texts that can say whose name one in another text of the same listing is, each as the lists write it, sorted (ADR-129). Given back to
     * {@link #find} as the texts beside, they decide what the texts themselves would decide. Empty when the ruleset does not read cues from all texts.
     */
    public SortedSet<String> cuesIn(List<List<String>> texts) {
        SortedSet<String> found = new TreeSet<>();
        if (settings.allTexts()) {
            for (List<String> tokens : texts) {
                everyCue.stream().filter(cue -> holds(tokens, cue, -1, -1, false)).forEach(cue -> found.add(String.join(" ", cue)));
                teams.cuesIn(tokens).forEach(cue -> found.add(String.join(" ", cue)));
            }
        }
        return found;
    }

    private void character(List<List<String>> texts, Supplier<List<List<String>>> beside, boolean printed, Set<String> manyMarks, int text, int start,
                           List<Match> found) {
        List<String> tokens = texts.get(text);
        StringBuilder form = new StringBuilder();
        for (int end = start + 1; end <= tokens.size() && end - start <= longestCharacter; end++) {
            form.append(form.isEmpty() ? "" : " ").append(tokens.get(end - 1));
            Name name = characters.get(form.toString());
            if (name == null || fame != null && fame.lists(form.toString())) {
                continue;
            }
            FamousNameSettings.Guard guard = settings.guards().get(form.toString());
            if (guard != null && guard.ordinaryNeighbour(tokens, start, end)) {
                continue;
            }
            // ADR-138: a one-word name that is no everyday word is the name on its own, and so is one with an everyday sense printed alone on the product
            boolean famous = fame != null && (end - start == 1 && !fame.everyday(form.toString(), manyMarks)
                    || name.ordinarySense() && printed && start == 0 && end == tokens.size());
            boolean cue = famous || !name.needsCue() && !name.ordinarySense() || hasCue(name, texts, text, start, end)
                    || anyStands(name.cues(), beside.get(), -1, -1, -1, false);
            if (cue || name.ordinarySense()) {
                found.add(new Match(cue ? Group.CHARACTER : Group.CHARACTER_ORDINARY_SENSE, text, start, end, name.name(), name.franchise(), false, "",
                        "character"));
            }
        }
    }

    private void phrase(List<List<String>> texts, Supplier<List<List<String>>> beside, int text, int start, List<Match> found) {
        List<String> tokens = texts.get(text);
        for (Phrase phrase : phrases.getOrDefault(tokens.get(start), List.of())) {
            int end = start + phrase.tokens().size();
            if (end <= tokens.size() && tokens.subList(start, end).equals(phrase.tokens())) {
                boolean cued = !phrase.needsCue() || anyStands(phrase.cues(), texts, text, start, end, true)
                        || anyStands(phrase.cues(), beside.get(), -1, -1, -1, true);
                if (cued || !phrase.cueOnly()) {
                    found.add(new Match(cued ? phrase.group() : Group.PHRASE_ORDINARY_SENSE, text, start, end, phrase.text(), phrase.owner(), false,
                            phrase.instead(), ""));
                }
            }
        }
    }

    /** Whether one of the cues stands in any of the texts, outside the name itself; {@code around}: a longer cue may hold the name, as "Cleveland Cavs" does. */
    static boolean anyStands(Set<List<String>> cues, List<List<String>> texts, int text, int start, int end, boolean around) {
        for (int i = 0; i < texts.size(); i++) {
            List<String> tokens = texts.get(i);
            for (List<String> cue : cues) {
                if (holds(tokens, cue, i == text ? start : -1, i == text ? end : -1, around)) {
                    return true;
                }
            }
        }
        return false;
    }

    private boolean hasCue(Name name, List<List<String>> texts, int text, int start, int end) {
        if (anyStands(name.cues(), texts, text, start, end, false)) {
            return true;
        }
        // "official Belle shirt": the words that claim an owner count next to the name only, they are common in a long description
        List<String> tokens = texts.get(text);
        int from = Math.max(0, start - settings.ownerCueWords());
        List<String> near = tokens.subList(from, Math.min(tokens.size(), end + settings.ownerCueWords()));
        return Step5bExtension.hasExplicitOwnerCue(near, start - from, end - from);
    }

    /** Whether the phrase stands in the tokens, word for word, outside {@code start..end}, or {@code around} it. */
    private static boolean holds(List<String> tokens, List<String> phrase, int start, int end, boolean around) {
        for (int i = 0; i + phrase.size() <= tokens.size(); i++) {
            boolean outside = i + phrase.size() <= start || i >= end;
            boolean longer = around && i <= start && i + phrase.size() >= end && phrase.size() > end - start;
            if ((outside || longer) && tokens.subList(i, i + phrase.size()).equals(phrase)) {
                return true;
            }
        }
        return false;
    }

    private void entities(List<List<String>> texts, Supplier<List<List<String>>> beside, boolean printed, Set<String> manyMarks, int text, Layout layout,
                          List<Match> found) {
        List<String> tokens = texts.get(text);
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
            List<FamousEntity> labelled = Stream.of(window.form(), "the " + window.form())
                    // the label only: an alias of the snapshot may be an abbreviation or a first name
                    .flatMap(form -> known.getOrDefault(form, List.of()).stream().filter(entity -> entity.normalizedLabel().equals(form)))
                    .toList();
            if (fame == null) {
                labelled.stream().filter(entity -> entity.kind() != FamousEntity.Kind.SPORTS_TEAM && !ordinary(entity.normalizedLabel()))
                        .forEach(entity -> found.add(new Match(entity.kind() == FamousEntity.Kind.CELEBRITY ? Group.PERSON : Group.ENTITY, text, window.start(),
                                window.endExclusive(), entity.label(), "", true)));
                continue;
            }
            boolean oneWord = window.endExclusive() - window.start() == 1;
            if (labelled.isEmpty() || characters.containsKey(window.form()) || fame.lists(window.form()) || settings.ordinary().contains(window.form())
                    || oneWord && (window.form().length() < settings.minLetters() || fame.everyday(window.form(), manyMarks))) {
                continue;
            }
            labelled.stream().filter(entity -> !decidedElsewhere(entity.normalizedLabel()))
                    .min(Comparator.comparingInt(entity -> KIND_ORDER.indexOf(entity.kind())))
                    .ifPresent(entity -> {
                        String kind = kind(entity);
                        String core = core(entity.normalizedLabel());
                        // "the crown", "the voice": an article before one everyday word is the name only with a word of its field, or printed alone
                        if (!core.equals(entity.normalizedLabel()) && core.indexOf(' ') < 0 && fame.everyday(core, manyMarks)
                                && !(printed && window.start() == 0 && window.endExclusive() == tokens.size())
                                && !cued(fame.kindCues(kind), fame.generalCues(), texts, beside, text, window.start(), window.endExclusive(), layout)) {
                            return;
                        }
                        found.add(new Match(entity.kind() == FamousEntity.Kind.CELEBRITY ? Group.PERSON : Group.ENTITY, text, window.start(),
                                window.endExclusive(), entity.label(), "", false, "", kind));
                    });
        }
    }

    /** A label the ruleset calls ordinary, one the list of ADR-138 decides, or a name of the list of characters, which is read there. */
    private boolean decidedElsewhere(String label) {
        String core = core(label);
        return settings.ordinary().contains(label) || settings.ordinary().contains(core) || fame.lists(label) || characters.containsKey(core);
    }

    /** The label without its leading article. */
    private static String core(String label) {
        int space = label.indexOf(' ');
        return space > 0 && ARTICLES.contains(label.substring(0, space)) ? label.substring(space + 1) : label;
    }

    /** What the list says the name is, or what its group says. */
    private static String kind(FamousEntity entity) {
        if (entity.type() != null) {
            return entity.type();
        }
        return switch (entity.kind()) {
            case CHARACTER -> "character";
            case BRAND -> "brand";
            case FRANCHISE -> "franchise";
            case SPORTS_TEAM -> "team";
            case CELEBRITY -> "person";
        };
    }

    /** One common word (with or without an article), a short one, a name the ruleset calls ordinary, or a character that needs a cue. */
    private boolean ordinary(String label) {
        String form = core(label);
        Name character = characters.get(form);
        return settings.ordinary().contains(form) || character != null && character.needsCue()
                || form.indexOf(' ') < 0 && (form.length() < settings.minLetters() || CommonWordFilter.shipped().isScowlWord(form));
    }
}
