package com.thanhdatpb.listingguard.trademark.config;

import com.thanhdatpb.listingguard.trademark.RiskLevel;
import com.thanhdatpb.listingguard.trademark.scoring.FamousNames;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The optional rule {@code famous_name} of a ruleset (ADR-115): names of the lists in the scanner's own jar, found without any catalog. A finding says that the
 * name is on a list of well-known names; it never claims a registration. The list of slogans, product names, fan names and catchphrases is optional (ADR-122): a
 * ruleset that does not name it finds what it found.
 *
 * @param groups        what a finding of each group says and its level
 * @param ownerCueWords how many words away from a name that needs a cue a word such as "official" counts
 * @param minLetters    the shortest one-word label of the Wikidata list that counts
 * @param ordinary      labels of the Wikidata list that are mostly read as something else (a first name, a place, a holiday, a common phrase), in match form
 * @param cueOnly       distinctive names of the character list that also have an ordinary sense: alone they are "Nên xem"
 */
public record FamousNameSettings(Map<FamousNames.Group, Text> groups, int ownerCueWords, int minLetters, Set<String> ordinary, Set<String> cueOnly) {

    /** @param risk the level of the group; for an event the highest one, the list suggests the level of each term */
    public record Text(RiskLevel risk, String message, String suggestion) {
    }

    /** The lists a ruleset must name, with the SHA-256 of their content. */
    static final List<String> LISTS = List.of("characters.v1.json", "us-sports-teams.v1.json", "event-terms.v1.json", "famous-entities.v2.jsonl.gz");
    /** The list a ruleset may name, together with the groups {@link FamousNames.Group#OF_PHRASES}. */
    public static final String PHRASES = "slogans-and-nicknames.v1.json";

    public FamousNameSettings {
        groups = Map.copyOf(new EnumMap<>(groups));
        ordinary = Set.copyOf(ordinary);
        cueOnly = Set.copyOf(cueOnly);
    }

    public Text of(FamousNames.Group group) {
        return groups.get(group);
    }

    /** Whether the ruleset reads the list {@link #PHRASES}. */
    public boolean phrases() {
        return groups.keySet().containsAll(FamousNames.Group.OF_PHRASES);
    }

    /** The highest level a finding of the rule can have. */
    public RiskLevel highest() {
        return RiskLevel.highest(groups.values().stream().map(Text::risk).toList());
    }
}
