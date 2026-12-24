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
 */
public record FamousNameSettings(Map<FamousNames.Group, Text> groups, int ownerCueWords, int minLetters, Set<String> ordinary, Set<String> cueOnly, String characters,
                                 String phrases, boolean allTexts, String instead) {

    /** @param risk the level of the group; for an event the highest one, the list suggests the level of each term */
    public record Text(RiskLevel risk, String message, String suggestion) {
    }

    /** The lists a ruleset must name beside one of the {@link #CHARACTERS}, with the SHA-256 of their content. */
    static final List<String> LISTS = List.of("us-sports-teams.v1.json", "event-terms.v1.json", "famous-entities.v2.jsonl.gz");
    /** The versions of the list of characters. */
    static final Pattern CHARACTERS = Pattern.compile("characters\\.v[0-9]+\\.json");
    /** The versions of the list a ruleset may name, together with the groups {@link FamousNames.Group#OF_PHRASES}. */
    static final Pattern PHRASES = Pattern.compile("slogans-and-nicknames\\.v[0-9]+\\.json");

    public FamousNameSettings {
        groups = Map.copyOf(new EnumMap<>(groups));
        ordinary = Set.copyOf(ordinary);
        cueOnly = Set.copyOf(cueOnly);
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
