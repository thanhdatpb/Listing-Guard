package com.thanhdatpb.listingguard.trademark.config;

import com.thanhdatpb.listingguard.trademark.RiskLevel;
import com.thanhdatpb.listingguard.trademark.scoring.FamousNames;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * The optional rule {@code famous_name} of a ruleset (ADR-115): names of the lists in the scanner's own jar, found without any catalog. A finding says that the
 * name is on a list of well-known names; it never claims a registration. The list of slogans, product names, fan names and catchphrases is optional (ADR-122): a
 * ruleset that does not name it finds what it found. The list of characters and that of phrases have versions; a ruleset names the one it was written for (ADR-129).
 *
 * @param groups        what a finding of each group says and its level
 * @param ownerCueWords how many words away from a name that needs a cue a word such as "official" counts
 * @param minLetters    the shortest one-word label of the Wikidata list that counts
 * @param ordinary      labels of the Wikidata list that are mostly read as something else (a first name, a place, a holiday, a common phrase), in match form
 * @param cueOnly       distinctive names of the character list that also have an ordinary sense: alone they are "Nên xem"
 * @param characters    the list of characters
 * @param phrases       the list of phrases, null when the ruleset names none
 * @param allTexts      the words that say whose name a character's or a team's is count anywhere in the listing or design, not only in the texts scanned together
 * @param instead       the sentence behind the suggestion of an entry that says what to write instead, null when the ruleset has none
 * @param guards        names of the list of characters that are mostly ordinary English, by their match form (ADR-134); empty when the ruleset has none
 * @param namedLists    the lists of college sports, organisations and people the ruleset names (ADR-135); empty when it names none
 * @param fullNameFields the fields of a listing where the full name of a person is {@code FULL_NAME} and not {@code PERSON}; printed text always is
 * @param entities      the Wikidata list of well-known names
 * @param fame          what the list of ADR-138 decides, null when the ruleset names none
 * @param places        how the place of the words is read (ADR-144), null when the ruleset names no list of title readings
 */
public record FamousNameSettings(Map<FamousNames.Group, Text> groups, int ownerCueWords, int minLetters, Set<String> ordinary, Set<String> cueOnly, String characters,
                                 String phrases, boolean allTexts, String instead, Map<String, Guard> guards, List<String> namedLists, Set<String> fullNameFields,
                                 String entities, Fame fame, Variants variants, Places places) {

    /**
     * @param titleReadings the titles of ordinary words, each read as everyday words or as the work, {@code title-readings.vN.json}
     * @param proseCueWords how many words from a name in a description or a bullet point a general cue may stand
     * @param acrossNote    why words read across punctuation are "Nên xem" at most, with {@code {mark}}
     */
    public record Places(String titleReadings, int proseCueWords, String acrossNote, Supply supply) {
    }

    /**
     * The names of makers of blanks, carriers, payments, marketplaces and devices, {@code supply-names.vN.json}, and why such a name is lower; each note has
     * {@code {mark}} and {@code {word}}, the words beside the name that say how it was read. Null when the ruleset names no such list.
     */
    public record Supply(String list, String makerNote, String makerTitleNote, String carrierNote, String placeNote, String fitsNote) {
    }

    public record Variants(int joined, int split, int typo, Set<String> excluded, int titleClasses, Set<Integer> podClasses) {
    }

    /**
     * The list of ADR-138 and what comes with it: a famous name is "Cần sửa ngay" where buyers and marketplaces read it, whatever its words and its class.
     *
     * @param list        the file, {@code fame.vN.json}
     * @param fields      the fields of a listing where a name of the lists keeps its level; printed text always does, another field is "Nên xem" at most
     * @param minMarks    how many marks of several words of the served catalog make a one-word name an everyday word
     * @param kinds       the words a finding uses for each of {@link #KINDS}
     * @param catalogNote put behind the message when the catalog holds the same mark, with {@code {mark}}
     * @param senseNote   why a name beside a word of another sense is lower, with {@code {mark}} and {@code {word}}
     * @param historicList the historic names of ADR-139, {@code historic-names.vN.jsonl.gz}
     * @param plainList    the words of goods and the plain senses of ADR-139, {@code plain-uses.vN.json}
     * @param plainNote    why words read as goods or in their plain sense are information, with {@code {mark}} and {@code {word}}
     * @param historicNote why a word of a historic name is information, with {@code {mark}} and {@code {name}}
     * @param estateNote   why a name whose estate enforces it is "Nên xem" at most, with {@code {mark}} and {@code {name}}
     */
    public record Fame(String list, Set<String> fields, int minMarks, Map<String, String> kinds, String catalogNote, String senseNote,
                       String historicList, String plainList, String plainNote, String historicNote, String estateNote) {

        public Fame {
            fields = Set.copyOf(fields);
            kinds = Map.copyOf(kinds);
        }
    }

    /** What kind of name a finding can name. */
    public static final List<String> KINDS = List.of("brand", "character", "franchise", "team", "person", "film", "series", "game", "toy", "shop", "restaurant",
            "food", "drink", "car", "fashion", "company", "band", "league", "event");

    /**
     * A name of the list of characters that is mostly ordinary English (ADR-134). It is the character only with a cue of the list or of these; without one it is
     * "Nên xem" where it is written exactly like this in one of these fields or in printed text, and otherwise nothing; beside one of these words it is nothing.
     *
     * @param cues           words that say the name is meant as the character, beside those of the list; each as match tokens
     * @param exactSpellings the ways it is written as a name, such as with capitals
     * @param fields         the fields of a listing where such a spelling counts; printed text always does
     * @param notAfter       words right before it that make it ordinary English, in match form
     * @param notBefore      words right after it that make it ordinary English, in match form
     */
    public record Guard(Set<List<String>> cues, Set<String> exactSpellings, Set<String> fields, Set<String> notAfter, Set<String> notBefore) {

        public Guard {
            cues = Set.copyOf(cues);
            exactSpellings = Set.copyOf(exactSpellings);
            fields = Set.copyOf(fields);
            notAfter = Set.copyOf(notAfter);
            notBefore = Set.copyOf(notBefore);
        }

        /** Whether the words around the name, the tokens of its text from {@code start} up to {@code end}, make it ordinary English. */
        public boolean ordinaryNeighbour(List<String> tokens, int start, int end) {
            return start > 0 && notAfter.contains(tokens.get(start - 1)) || end < tokens.size() && notBefore.contains(tokens.get(end));
        }

        /**
         * Whether the text is written as a name: exactly one of the spellings, in a field that counts.
         *
         * @param field   a field path such as {@code title} or {@code tags[2]}
         * @param written the name as the text writes it
         * @param printed the text is printed on the product
         */
        public boolean writtenAsName(String field, String written, boolean printed) {
            int bracket = field.indexOf('[');
            return (printed || fields.contains(bracket < 0 ? field : field.substring(0, bracket))) && exactSpellings.contains(written);
        }
    }

    /** @param risk the level of the group; for an event the highest one, the list suggests the level of each term */
    public record Text(RiskLevel risk, String message, String suggestion) {
    }

    /** The lists a ruleset must name beside one of the {@link #CHARACTERS} and one of the {@link #ENTITIES}, with the SHA-256 of their content. */
    static final List<String> LISTS = List.of("us-sports-teams.v1.json", "event-terms.v1.json");
    /** The versions of the Wikidata list. */
    static final Pattern ENTITIES = Pattern.compile("famous-entities\\.v[0-9]+\\.jsonl\\.gz");
    /** The versions of the list of ADR-138, named together with the key {@code famous_fields} and the group {@link FamousNames.Group#OF_FAME}. */
    static final Pattern FAME = Pattern.compile("fame\\.v[0-9]+\\.json");
    /** The versions of the lists of ADR-139, which a ruleset names together with the list of ADR-138. */
    static final Pattern HISTORIC = Pattern.compile("historic-names\\.v[0-9]+\\.jsonl\\.gz");
    static final Pattern PLAIN = Pattern.compile("plain-uses\\.v[0-9]+\\.json");
    /** The versions of the list of characters. */
    static final Pattern CHARACTERS = Pattern.compile("characters\\.v[0-9]+\\.json");
    /** The versions of the list a ruleset may name, together with the groups {@link FamousNames.Group#OF_PHRASES}. */
    static final Pattern PHRASES = Pattern.compile("slogans-and-nicknames\\.v[0-9]+\\.json");
    /** The versions of the lists of ADR-135, each named together with its groups. */
    static final Pattern COLLEGES = Pattern.compile("college-teams\\.v[0-9]+\\.json");
    static final Pattern ORGANISATIONS = Pattern.compile("organisations\\.v[0-9]+\\.json");
    static final Pattern PEOPLE = Pattern.compile("famous-people\\.v[0-9]+\\.jsonl\\.gz");
    /** The versions of the list of ADR-144, named together with the list of ADR-138 and the keys {@code prose_cue_words} and {@code across_punctuation_note}. */
    static final Pattern TITLE_READINGS = Pattern.compile("title-readings\\.v[0-9]+\\.json");

    static final Pattern SUPPLY_NAMES = Pattern.compile("supply-names\\.v[0-9]+\\.json");

    public FamousNameSettings {
        groups = Map.copyOf(new EnumMap<>(groups));
        ordinary = Set.copyOf(ordinary);
        cueOnly = Set.copyOf(cueOnly);
        guards = Map.copyOf(guards);
        namedLists = List.copyOf(namedLists);
        fullNameFields = Set.copyOf(fullNameFields);
    }

    public Text of(FamousNames.Group group) {
        return groups.get(group);
    }

    /** Whether the ruleset reads a list of slogans, product names, fan names and catchphrases. */
    public boolean hasPhrases() {
        return phrases != null;
    }

    /** The highest level a finding of the rule can have. */
    public RiskLevel highest() {
        return RiskLevel.highest(groups.values().stream().map(Text::risk).toList());
    }
}
