package com.thanhdatpb.listingguard.trademark.config;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import com.thanhdatpb.listingguard.trademark.AlgorithmVersions;
import com.thanhdatpb.listingguard.trademark.RiskLevel;
import com.thanhdatpb.listingguard.trademark.catalog.TrademarkCatalog;
import com.thanhdatpb.listingguard.trademark.normalize.NormalizationSettings;
import com.thanhdatpb.listingguard.trademark.normalize.TextNormalizer;
import com.thanhdatpb.listingguard.trademark.scoring.FamousNames;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * Parses a trademark ruleset YAML into a {@link TrademarkRuleset}. Strict on purpose, like the rule-engine loader:
 * an unknown or missing key, a duplicate key, a bad risk level, a message with an unknown placeholder, a rule
 * declared out of order and any {@code source.status} other than {@code unverified} fail here, at load time.
 *
 * <p>The content hash is computed over the text after line endings are normalized to LF and a leading BOM is
 * dropped, so the same file hashes the same on Windows and on Linux CI (ADR-002).
 */
public final class TrademarkRulesetLoader {

    private static final ObjectMapper YAML = new ObjectMapper(new YAMLFactory())
            .enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION);

    private static final Set<String> CATALOG_PLACEHOLDERS = Set.of("mark", "token", "field");
    private static final Set<String> FUZZY_PLACEHOLDERS = Set.of("mark", "token", "field", "score");
    private static final Set<String> GEO_PLACEHOLDERS = Set.of("place", "sport", "field", "distance", "max_distance");
    private static final Set<String> FAMOUS_PLACEHOLDERS = Set.of("token", "field", "name", "detail");
    /** With the list of ADR-138 a sentence may also name the kind and the mark the catalog holds. */
    private static final Set<String> FAME_PLACEHOLDERS = Set.of("token", "field", "name", "detail", "kind", "catalog");
    private static final Set<String> PURE_COLOR_PLACEHOLDERS = Set.of("phrase", "field", "tokens");
    private static final Set<String> PRODUCT_NOTE_PLACEHOLDERS =
            Set.of("mark", "mark_classes", "product_type", "product_classes", "from", "to");
    private static final Set<String> GENERIC_NOTE_PLACEHOLDERS = Set.of("mark", "context_fields", "from", "to");

    /** A product type key: what a client sends as {@code product_type}. */
    private static final Pattern PRODUCT_TYPE_KEY = Pattern.compile("[a-z][a-z0-9_]{0,31}");
    /** The same shape as a {@code source_key} of the catalog manifest. */
    private static final Pattern SOURCE_KEY = Pattern.compile("[a-z0-9][a-z0-9._-]{0,31}");
    private static final int MAX_URL_TEMPLATE_CHARS = 300;

    private TrademarkRulesetLoader() {
    }

    public static TrademarkRuleset loadClasspath(String path) {
        String resource = path.startsWith("/") ? path : "/" + path;
        try (InputStream in = TrademarkRulesetLoader.class.getResourceAsStream(resource)) {
            if (in == null) {
                throw new TrademarkRulesetException("Ruleset not found on classpath: " + path);
            }
            return parse(new String(in.readAllBytes(), StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new TrademarkRulesetException("Cannot read ruleset " + path, e);
        }
    }

    public static TrademarkRuleset parse(String yamlText) {
        String text = normalize(yamlText);
        JsonNode tree;
        try {
            tree = YAML.readTree(text);
        } catch (JsonProcessingException e) {
            throw new TrademarkRulesetException("Invalid ruleset YAML: " + e.getOriginalMessage(), e);
        }
        Section root = Section.root(tree);

        String packId = root.text("pack_id");
        if (!TrademarkRuleset.PACK_ID.equals(packId)) {
            throw new TrademarkRulesetException("pack_id must be '" + TrademarkRuleset.PACK_ID + "', got '" + packId + "'");
        }
        String version = root.text("version");
        if (!version.matches("[a-z0-9][a-z0-9._-]{0,63}")) {
            throw new TrademarkRulesetException("version must match [a-z0-9][a-z0-9._-]{0,63}, got '" + version + "'");
        }
        LocalDate checkedAt = parseDate(root.text("checked_at"));
        String disclaimer = root.text("disclaimer");

        NormalizationSettings normalization = parseNormalization(root.section("normalization"));
        TextNormalizer normalizer = new TextNormalizer(normalization);
        TrademarkRuleset.Matching matching = parseMatching(root.section("matching"));
        TrademarkRuleset.Lexicon lexicon = parseLexicon(root.section("lexicon"), normalizer);
        // three optional sections: a ruleset published before they existed has none and keeps its behavior
        TrademarkRuleset.ProductClasses productClasses = parseProductClasses(root.optionalSection("product_classes"));
        TrademarkRuleset.GenericWords genericWords =
                parseGenericWords(root.optionalSection("generic_words"), normalizer);
        TrademarkRuleset.SourceLinks sourceLinks = parseSourceLinks(root.optionalSection("source_links"));

        NoiseReduction noise = parseNoiseReduction(root.optionalSection("noise_reduction"), normalizer);

        Section calibration = root.optionalSection("catalog_calibration");
        TrademarkRuleset.CatalogCalibration caps = null;
        if (calibration != null) {
            caps = new TrademarkRuleset.CatalogCalibration(
                    parseCap(calibration.section("catalog_weak_exact"), RiskLevel.LOW),
                    parseCap(calibration.section("catalog_ordinary_exact"), RiskLevel.MEDIUM));
            calibration.finish();
        }
        TrademarkRuleset.RiskScorerConfig riskScorer = parseRiskScorer(root.optionalSection("risk_scorer"));
        PrintedText printed = parsePrintedText(root.optionalSection("printed_text"), normalizer);
        OrdinaryWords ordinary = parseOrdinaryWords(root.optionalSection("ordinary_words"), noise, printed);
        Section rules = root.section("rules");
        List<String> order = ruleOrder(rules);
        TrademarkRuleset.CatalogRule exact = parseCatalogRule(rules.section(RuleIds.CATALOG_EXACT), CATALOG_PLACEHOLDERS);
        TrademarkRuleset.CatalogRule phrase = parseCatalogRule(rules.section(RuleIds.CATALOG_PHRASE), CATALOG_PLACEHOLDERS);
        TrademarkRuleset.CatalogRule fuzzy = parseCatalogRule(rules.section(RuleIds.CATALOG_FUZZY), FUZZY_PLACEHOLDERS);
        TrademarkRuleset.GeoSport geo = parseGeoSport(rules.section(RuleIds.GEO_SPORT_COMBINATION));
        TrademarkRuleset.ColorContainsMark colorContains =
                parseColorContainsMark(rules.section(RuleIds.COLOR_NAME_CONTAINS_MARK));
        TrademarkRuleset.PureColor pureColor = parsePureColor(rules.section(RuleIds.PURE_COLOR_DESCRIPTION));
        FamousNameSettings famousName = parseFamousName(rules.optionalSection(RuleIds.FAMOUS_NAME), normalizer, ordinary);
        rules.finish();
        root.finish();

        return new TrademarkRuleset(packId, version, checkedAt, sha256(text), disclaimer, normalization, matching,
                lexicon, order, exact, phrase, fuzzy, geo, colorContains, pureColor, productClasses, genericWords,
                sourceLinks, caps, noise, riskScorer, printed, famousName, ordinary);
    }

    /**
     * ADR-130: optional, so a ruleset published before it keeps its behaviour. Every list is in the scanner's jar and is named with its
     * SHA-256; the protected words of the ruleset and the famous marks are never ordinary.
     */
    private static OrdinaryWords parseOrdinaryWords(Section section, NoiseReduction noise, PrintedText printed) {
        if (section == null) {
            return OrdinaryWords.NONE;
        }
        if (!noise.declared()) {
            throw new TrademarkRulesetException(section.path() + " needs the section noise_reduction: it is read only with it");
        }
        parseSource(section.section("source"));
        Map<String, Set<String>> lists = new LinkedHashMap<>();
        section.stringMap("lists").forEach((name, sha) -> lists.put(listName(section, name), OrdinaryWords.list(name, sha)));
        if (lists.isEmpty()) {
            throw new TrademarkRulesetException(section.path() + ".lists must name at least one list");
        }
        Set<String> words = new LinkedHashSet<>();
        lists.values().forEach(words::addAll);
        Set<String> grammar = new LinkedHashSet<>();
        for (String name : section.strings("no_meaning_lists", false)) {
            grammar.addAll(named(section, "no_meaning_lists", lists, name));
        }
        Set<String> english = named(section, "english_list", lists, section.text("english_list"));
        Set<String> brands = new LinkedHashSet<>(noise.protectedWords());
        brands.addAll(printed.protectedWords());
        String brandList = section.text("brand_list");
        brands.addAll(OrdinaryWords.list(listName(section, brandList), section.text("brand_list_sha256")));
        int maxShort = section.integer("max_short_letters", 0, 4);
        int minMeaning = section.integer("min_meaning_words", 1, 8);
        int highFrom = section.integer("high_from_words", 2, 12);
        List<String> prominent = section.strings("prominent_fields", true);
        for (String field : prominent) {
            if (!TrademarkRuleset.SCANNABLE_FIELDS.contains(field)) {
                throw new TrademarkRulesetException(section.path() + ".prominent_fields has unknown field '" + field + "'");
            }
        }
        int examples = section.integer("information_examples", 0, 100);
        int similarSearchMinLetters = section.optionalInteger("similar_search_min_letters", 0, 20, 0);
        Set<String> misspelled = Set.of();
        Section misspellings = section.optionalSection("misspelled_brands");
        if (misspellings != null) {
            String list = misspellings.text("list");
            misspelled = OrdinaryWords.list(listName(misspellings, list), misspellings.text("sha256"));
            misspellings.finish();
        }
        // ADR-134: optional. A word that many different marks of several words of the catalog hold is ordinary; the limit is at least what the catalog counts
        int commonInCatalog = section.optionalInteger("common_in_catalog_min_marks", TrademarkCatalog.COUNTED_FROM_MARKS, 100_000, 0);
        Section notes = section.section("notes");
        Set<String> placeholders = Set.of("mark");
        OrdinaryWords.Notes texts = new OrdinaryWords.Notes(template(notes, "word", placeholders),
                template(notes, "word_alone", placeholders), template(notes, "brand_word", placeholders),
                template(notes, "phrase", placeholders), template(notes, "phrase_information", placeholders),
                commonInCatalog == 0 ? "" : template(notes, "common_in_catalog", Set.of("mark", "min")));
        notes.finish();
        section.finish();
        return new OrdinaryWords(words, grammar, brands, english, maxShort, minMeaning, highFrom, Set.copyOf(prominent), examples, texts, similarSearchMinLetters,
                misspelled, commonInCatalog);
    }

    private static String listName(Section section, String name) {
        if (!name.matches("[a-z0-9][a-z0-9.-]{0,63}")) {
            throw new TrademarkRulesetException(section.path() + " names a list '" + name + "' that is not [a-z0-9][a-z0-9.-]{0,63}");
        }
        return name;
    }

    private static Set<String> named(Section section, String key, Map<String, Set<String>> lists, String name) {
        Set<String> words = lists.get(name);
        if (words == null) {
            throw new TrademarkRulesetException(section.path() + "." + key + " names '" + name + "', which is not in lists");
        }
        return words;
    }

    /** ADR-114: optional, so a ruleset published before it keeps its behaviour. The words are the scanner's own list, named with its SHA-256. */
    private static PrintedText parsePrintedText(Section section, TextNormalizer normalizer) {
        if (section == null) {
            return PrintedText.NONE;
        }
        parseSource(section.section("source"));
        String list = section.text("word_list");
        String sha = section.text("word_list_sha256");
        int minLetters = section.integer("min_letters", 1, 20);
        Set<String> shortWords = singleWords(section, "short_words", normalizer);
        for (String word : shortWords) {
            if (word.length() >= minLetters) {
                throw new TrademarkRulesetException(section.path() + ".short_words entry '" + word
                        + "' is not shorter than min_letters: the word list decides it");
            }
        }
        Set<String> protectedWords = singleWords(section, "protected_words", normalizer);
        String note = template(section, "common_word_note", Set.of("mark"));
        section.finish();
        return PrintedText.of(list, sha, minLetters, shortWords, protectedWords, note);
    }

    /**
     * ADR-115: optional, so a ruleset published before it finds what it found. The lists are the scanner's own, named with their SHA-256. The list of phrases and
     * its groups are optional together (ADR-122). The list of characters and that of phrases have versions, and a ruleset may let the cues of a name stand in any text
     * of the listing or design and say what to write instead of an entry (ADR-129).
     */
    private static FamousNameSettings parseFamousName(Section section, TextNormalizer normalizer, OrdinaryWords words) {
        boolean misspellings = !words.misspelledBrands().isEmpty();
        if (section == null) {
            return null;
        }
        parseSource(section.section("source"));
        Map<String, String> lists = section.stringMap("lists");
        Set<String> named = new HashSet<>(lists.keySet());
        String characters = versionOf(FamousNameSettings.CHARACTERS, named);
        String phrases = versionOf(FamousNameSettings.PHRASES, named);
        // ADR-135: optional, each named with its groups
        String colleges = versionOf(FamousNameSettings.COLLEGES, named);
        String organisations = versionOf(FamousNameSettings.ORGANISATIONS, named);
        String people = versionOf(FamousNameSettings.PEOPLE, named);
        String entities = versionOf(FamousNameSettings.ENTITIES, named);
        // ADR-138: optional, named with its keys and its group
        String fameList = versionOf(FamousNameSettings.FAME, named);
        // ADR-139: named with that list, with the keys of its notes
        String historicList = versionOf(FamousNameSettings.HISTORIC, named);
        String plainList = versionOf(FamousNameSettings.PLAIN, named);
        // ADR-144: optional, named with that list and with its keys
        String titleReadings = versionOf(FamousNameSettings.TITLE_READINGS, named);
        if (titleReadings != null && fameList == null) {
            throw new TrademarkRulesetException(section.path() + ".lists: " + titleReadings + " is read only with a list " + FamousNameSettings.FAME);
        }
        String supplyList = versionOf(FamousNameSettings.SUPPLY_NAMES, named);
        if (supplyList != null && titleReadings == null) {
            throw new TrademarkRulesetException(section.path() + ".lists: " + supplyList + " is read only with a list of title readings");
        }
        if (characters == null || entities == null || !named.equals(Set.copyOf(FamousNameSettings.LISTS))
                || (fameList == null) != (historicList == null) || (fameList == null) != (plainList == null)) {
            throw new TrademarkRulesetException(section.path() + ".lists must name " + FamousNameSettings.LISTS + " and one list " + FamousNameSettings.CHARACTERS
                    + " and " + FamousNameSettings.ENTITIES + ", and may name one list each of " + FamousNameSettings.PHRASES + ", " + FamousNameSettings.COLLEGES + ", "
                    + FamousNameSettings.ORGANISATIONS + " and " + FamousNameSettings.PEOPLE + ", and " + FamousNameSettings.FAME + " only with "
                    + FamousNameSettings.HISTORIC + " and " + FamousNameSettings.PLAIN);
        }
        lists.forEach((list, sha) -> {
            String held = FamousNames.sha256(list);
            if (!held.equals(sha)) {
                throw new TrademarkRulesetException(section.path() + ".lists: '" + list + "' is " + sha + " but this build holds " + held);
            }
        });
        Section groups = section.section("groups");
        Map<FamousNames.Group, FamousNameSettings.Text> texts = new EnumMap<>(FamousNames.Group.class);
        Set<String> placeholders = fameList == null ? FAMOUS_PLACEHOLDERS : FAME_PLACEHOLDERS;
        for (FamousNames.Group group : FamousNames.Group.values()) {
            if (phrases == null && FamousNames.Group.OF_PHRASES.contains(group) || !misspellings && group == FamousNames.Group.BRAND_MISSPELLED
                    || colleges == null && FamousNames.Group.OF_COLLEGES.contains(group)
                    || organisations == null && FamousNames.Group.OF_ORGANISATIONS.contains(group)
                    || people == null && FamousNames.Group.OF_PEOPLE.contains(group)
                    || fameList == null && FamousNames.Group.OF_FAME.contains(group)) {
                continue;
            }
            Section entry = groups.section(group.name().toLowerCase(Locale.ROOT));
            RiskLevel risk = parseRisk(entry);
            if (risk == RiskLevel.LOW) {
                throw new TrademarkRulesetException(entry.path() + ".risk must be MEDIUM or HIGH");
            }
            texts.put(group, new FamousNameSettings.Text(risk, template(entry, "message", placeholders), template(entry, "suggestion", placeholders)));
            entry.finish();
        }
        groups.finish();
        int cueWords = section.integer("owner_cue_words", 1, 20);
        int minLetters = section.integer("min_letters", 1, 20);
        Set<String> ordinary = names(section, "ordinary_labels", normalizer);
        Set<String> cueOnly = names(section, "characters_with_an_ordinary_sense", normalizer);
        boolean allTexts = section.optionalFlag("cues_from_all_texts", false);
        String instead = section.optionalText("instead");
        if (instead != null) {
            Templates.validate(section.path() + ".instead", instead, Set.of("instead"));
        }
        Map<String, FamousNameSettings.Guard> guards = parseGuardedCharacters(section, normalizer);
        Set<String> fullNameFields = Set.of();
        if (people != null) {
            fullNameFields = new LinkedHashSet<>(section.strings("full_name_fields", true));
            for (String field : fullNameFields) {
                if (!TrademarkRuleset.SCANNABLE_FIELDS.contains(field)) {
                    throw new TrademarkRulesetException(section.path() + ".full_name_fields has unknown field '" + field + "'");
                }
            }
        }
        FamousNameSettings.Fame fame = fameList == null ? null : parseFame(section, fameList, historicList, plainList);
        int joined = section.optionalInteger("joined_min_letters", 7, 50, 0);
        FamousNameSettings.Variants variants = joined == 0 ? null : new FamousNameSettings.Variants(joined,
                section.integer("split_min_letters", 3, 20), section.integer("variant_min_letters", 6, 50), words.words(),
                section.integer("title_min_classes", 1, 3), Set.copyOf(section.integers("pod_classes", 1, 45)));
        FamousNameSettings.Supply supply = null;
        if (supplyList != null) {
            Section notes = section.section("supply_notes");
            Set<String> ofSupply = Set.of("mark", "word");
            supply = new FamousNameSettings.Supply(supplyList, template(notes, "blank_maker", ofSupply), template(notes, "blank_maker_title", ofSupply),
                    template(notes, "carrier_payment", ofSupply), template(notes, "selling_place", ofSupply), template(notes, "fits", ofSupply));
            notes.finish();
        }
        FamousNameSettings.Places places = titleReadings == null ? null : new FamousNameSettings.Places(titleReadings,
                section.integer("prose_cue_words", 1, 50), template(section, "across_punctuation_note", Set.of("mark")), supply);
        section.finish();
        List<String> namedLists = java.util.stream.Stream.of(colleges, organisations, people).filter(java.util.Objects::nonNull).toList();
        return new FamousNameSettings(texts, cueWords, minLetters, ordinary, cueOnly, characters, phrases, allTexts, instead, guards, namedLists, fullNameFields,
                entities, fame, variants, places);
    }

    /** ADR-138: the keys that come with the list {@code fame.vN.json}, all of them required with it. */
    private static FamousNameSettings.Fame parseFame(Section section, String list, String historicList, String plainList) {
        Set<String> fields = new LinkedHashSet<>(section.strings("famous_fields", true));
        for (String field : fields) {
            if (!TrademarkRuleset.SCANNABLE_FIELDS.contains(field)) {
                throw new TrademarkRulesetException(section.path() + ".famous_fields has unknown field '" + field + "'");
            }
        }
        int minMarks = section.integer("everyday_min_marks", TrademarkCatalog.COUNTED_FROM_MARKS, 100_000);
        Map<String, String> kinds = section.stringMap("kind_labels");
        if (!kinds.keySet().equals(Set.copyOf(FamousNameSettings.KINDS))) {
            throw new TrademarkRulesetException(section.path() + ".kind_labels must name each of " + FamousNameSettings.KINDS);
        }
        return new FamousNameSettings.Fame(list, fields, minMarks, kinds, template(section, "catalog_note", Set.of("mark")),
                template(section, "sense_note", Set.of("mark", "word")), historicList, plainList, template(section, "plain_note", Set.of("mark", "word")),
                template(section, "historic_note", Set.of("mark", "name")), template(section, "estate_note", Set.of("mark", "name")));
    }

    /** ADR-134: optional, so a ruleset published before it keeps its behaviour. Every name is one of the list of characters (checked when the lists are read). */
    private static Map<String, FamousNameSettings.Guard> parseGuardedCharacters(Section section, TextNormalizer normalizer) {
        Map<String, FamousNameSettings.Guard> guards = new LinkedHashMap<>();
        for (Section entry : section.optionalSections("guarded_characters")) {
            String name = entry.text("name");
            String form = normalizer.normalizeMark(name);
            Set<List<String>> cues = new LinkedHashSet<>();
            for (String cue : entry.strings("cues", true)) {
                List<String> tokens = normalizer.tokenTexts(cue);
                if (tokens.isEmpty()) {
                    throw new TrademarkRulesetException(entry.path() + ".cues entry '" + cue + "' has no letter or digit");
                }
                cues.add(tokens);
            }
            Set<String> spellings = new LinkedHashSet<>(entry.strings("exact_spellings", true));
            for (String spelling : spellings) {
                if (!normalizer.normalizeMark(spelling).equals(form)) {
                    throw new TrademarkRulesetException(entry.path() + ".exact_spellings entry '" + spelling + "' is not a way to write '" + name + "'");
                }
            }
            Set<String> fields = new LinkedHashSet<>(entry.strings("spelling_fields", true));
            for (String field : fields) {
                if (!TrademarkRuleset.SCANNABLE_FIELDS.contains(field)) {
                    throw new TrademarkRulesetException(entry.path() + ".spelling_fields has unknown field '" + field + "'");
                }
            }
            Set<String> notAfter = singleWords(entry, "not_after", normalizer);
            Set<String> notBefore = singleWords(entry, "not_before", normalizer);
            entry.finish();
            if (form.isEmpty() || guards.put(form, new FamousNameSettings.Guard(cues, spellings, fields, notAfter, notBefore)) != null) {
                throw new TrademarkRulesetException(section.path() + ".guarded_characters names '" + name + "' twice, or a name without a letter or digit");
            }
        }
        return guards;
    }

    /** The one list of these versions among the names, which is taken out of them; null for none. Of two the second stays, and the caller refuses it. */
    private static String versionOf(Pattern versions, Set<String> named) {
        String list = named.stream().filter(name -> versions.matcher(name).matches()).sorted().findFirst().orElse(null);
        named.remove(list);
        return list;
    }

    private static Set<String> names(Section section, String key, TextNormalizer normalizer) {
        Set<String> names = new LinkedHashSet<>();
        for (String entry : section.strings(key, false)) {
            String form = normalizer.normalizeMark(entry);
            if (form.isEmpty() || !names.add(form)) {
                throw new TrademarkRulesetException(section.path() + "." + key + " entry '" + entry + "' is empty or listed twice (after normalization)");
            }
        }
        return names;
    }

    private static Set<String> singleWords(Section section, String key, TextNormalizer normalizer) {
        Set<String> words = new LinkedHashSet<>();
        for (String entry : section.strings(key, false)) {
            List<String> tokens = normalizer.tokenTexts(entry);
            if (tokens.size() != 1) {
                throw new TrademarkRulesetException(section.path() + "." + key + " entry '" + entry + "' must be a single word");
            }
            if (!words.add(tokens.get(0))) {
                throw new TrademarkRulesetException(section.path() + "." + key + " lists '" + entry + "' twice (after normalization)");
            }
        }
        return words;
    }

    private static TrademarkRuleset.RiskScorerConfig parseRiskScorer(Section section) {
        if (section == null) {
            return null;
        }
        parseSource(section.section("source"));
        String scorerVersion = section.text("version");
        Section thresholds = section.section("thresholds");
        int highMin = thresholds.integer("high_min", 0, 100);
        int mediumMin = thresholds.integer("medium_min", 0, highMin);
        int lowMin = thresholds.integer("low_min", 0, mediumMin);
        thresholds.finish();
        int baseScore = section.integer("base_score", 0, 100);
        Section weightsSection = section.section("weights");
        Map<String, Integer> weights = new LinkedHashMap<>();
        for (String key : weightsSection.keys()) {
            weights.put(key, weightsSection.integer(key, -100, 100));
        }
        weightsSection.finish();
        section.finish();
        return new TrademarkRuleset.RiskScorerConfig(scorerVersion, highMin, mediumMin, lowMin, baseScore, weights);
    }

    private static NoiseReduction parseNoiseReduction(Section section, TextNormalizer normalizer) {
        if (section == null) {
            return NoiseReduction.NONE;
        }
        parseSource(section.section("source"));
        String listVersion = section.text("list_version");
        if (!listVersion.matches("[a-z0-9][a-z0-9._-]{0,63}")) {
            throw new TrademarkRulesetException(section.path() + ".list_version must match [a-z0-9][a-z0-9._-]{0,63}");
        }
        String sha = section.text("list_sha256");
        if (!sha.matches("[0-9a-f]{64}")) {
            throw new TrademarkRulesetException(section.path() + ".list_sha256 must be 64 lower-case hex digits");
        }
        Set<String> protectedWords = singleWords(section, "protected_words", normalizer);
        List<String> exempt = section.strings("exempt_fields", true);
        for (String field : exempt) {
            if (!TrademarkRuleset.SCANNABLE_FIELDS.contains(field)) {
                throw new TrademarkRulesetException(section.path() + ".exempt_fields has unknown field '" + field + "'");
            }
        }
        // ADR-082: a finding in these two fields is never lowered, whatever else the section says
        if (!exempt.containsAll(List.of("brand", "shop_name"))) {
            throw new TrademarkRulesetException(section.path() + ".exempt_fields must hold brand and shop_name");
        }
        Map<String, Map<String, List<Integer>>> byMarketplace = new LinkedHashMap<>();
        Section table = section.section("template_product_types");
        for (String marketplace : table.keys()) {
            if (!marketplace.equals("amazon") && !marketplace.equals("etsy")) {
                throw new TrademarkRulesetException(table.path() + " has unknown marketplace '" + marketplace + "' (amazon or etsy)");
            }
            Map<String, List<Integer>> types = new LinkedHashMap<>();
            table.integerLists(marketplace, 1, 45).forEach((type, classes) -> {
                if (types.put(NoiseReduction.upper(type), classes.stream().distinct().sorted().toList()) != null) {
                    throw new TrademarkRulesetException(table.path() + "." + marketplace + " lists product type '" + type + "' twice");
                }
            });
            byMarketplace.put(NoiseReduction.upper(marketplace), types);
        }
        table.finish();
        Set<String> notePlaceholders = Set.of("mark", "mark_classes", "product_classes", "class_source", "from", "to");
        String wordNote = template(section, "common_word_note", notePlaceholders);
        String classNote = template(section, "out_of_class_note", notePlaceholders);
        // FP-1 (ADR-088): optional, so a published ruleset without it (2026-12b) keeps its behaviour; a ruleset
        // that declares it (2026-12c) lowers a common word that names the listing's own product type.
        String productTypeWordNote = section.optionalText("product_type_word_note");
        if (productTypeWordNote != null) {
            Templates.validate(section.path() + ".product_type_word_note", productTypeWordNote, notePlaceholders);
            productTypeWordNote = productTypeWordNote.trim();
        } else {
            productTypeWordNote = "";
        }
        Section sources = section.section("class_sources");
        String fromType = sources.text("product_type");
        String fromDefault = sources.text("project_default");
        ClassHints hints = parseClassHints(section, sources, normalizer);
        sources.finish();
        section.finish();
        return new NoiseReduction(listVersion, sha, protectedWords, exempt, byMarketplace, wordNote, classNote, productTypeWordNote,
                fromType, fromDefault, hints, Set.of());
    }

    /**
     * ADR-134: the category of a listing, the product noun of its title and the classes of printed text. All optional, so a ruleset published before them keeps
     * its behaviour. Words are written as they are read; a plural counts as its singular.
     */
    private static ClassHints parseClassHints(Section section, Section sources, TextNormalizer normalizer) {
        Map<String, Map<String, List<Integer>>> categories = new LinkedHashMap<>();
        Section table = section.optionalSection("category_classes");
        if (table != null) {
            for (String marketplace : table.keys()) {
                if (!marketplace.equals("amazon") && !marketplace.equals("etsy")) {
                    throw new TrademarkRulesetException(table.path() + " has unknown marketplace '" + marketplace + "' (amazon or etsy)");
                }
                Map<String, List<Integer>> words = new LinkedHashMap<>();
                table.integerLists(marketplace, 1, 45).forEach((written, classes) ->
                        addForms(words, table.path() + "." + marketplace, written, classes.stream().distinct().sorted().toList(), normalizer));
                categories.put(NoiseReduction.upper(marketplace), words);
            }
            table.finish();
        }
        Map<String, List<Integer>> nouns = new LinkedHashMap<>();
        for (Section kind : section.optionalSections("title_nouns")) {
            List<Integer> classes = kind.integers("classes", 1, 45).stream().distinct().sorted().toList();
            for (String noun : kind.strings("nouns", true)) {
                addForms(nouns, kind.path(), noun, classes, normalizer);
            }
            kind.finish();
        }
        boolean printed = section.optionalFlag("classes_on_printed_text", false);
        String fromCategory = categories.isEmpty() ? "" : sources.text("category");
        String fromTitle = nouns.isEmpty() ? "" : sources.text("title");
        String fromChoice = printed ? sources.text("chosen") : "";
        return new ClassHints(categories, nouns, printed, fromCategory, fromTitle, fromChoice, normalizer);
    }

    /** The match form of a word or phrase and its plurals, each with the classes; one form may not have two sets of classes. */
    private static void addForms(Map<String, List<Integer>> words, String where, String written, List<Integer> classes, TextNormalizer normalizer) {
        String form = normalizer.normalizeMark(written);
        if (form.isEmpty()) {
            throw new TrademarkRulesetException(where + " entry '" + written + "' has no letter or digit");
        }
        List<String> forms = new ArrayList<>(List.of(form, form + "s", form + "es"));
        if (form.endsWith("y")) {
            forms.add(form.substring(0, form.length() - 1) + "ies");
        }
        for (String each : forms) {
            List<Integer> other = words.putIfAbsent(each, classes);
            if (other != null && !other.equals(classes)) {
                throw new TrademarkRulesetException(where + " gives '" + each + "' two sets of classes: " + other + " and " + classes);
            }
        }
    }

    private static TrademarkRuleset.CatalogCalibration.Cap parseCap(Section section, RiskLevel expected) {
        parseSource(section.section("source"));
        RiskLevel risk = parseRisk(section, "cap");
        if (risk != expected) {
            throw new TrademarkRulesetException(section.path() + ".cap must be " + expected);
        }
        String note = template(section, "note", Set.of("mark", "signals", "from", "to"));
        section.finish();
        return new TrademarkRuleset.CatalogCalibration.Cap(risk, note);
    }

    /** LF line endings, no BOM. This is the text that gets hashed. */
    static String normalize(String text) {
        String withoutBom = text.startsWith("﻿") ? text.substring(1) : text;
        return withoutBom.replace("\r\n", "\n").replace('\r', '\n');
    }

    private static NormalizationSettings parseNormalization(Section section) {
        parseSource(section.section("source"));
        Map<Integer, String> fold = codePointMap(section, "fold_map");
        Map<Integer, String> homoglyphs = codePointMap(section, "homoglyphs");
        Section leet = section.section("leet");
        int minLetters = leet.integer("min_letters_around", 1, 5);
        Map<Integer, String> leetMap = codePointMap(leet, "map");
        leet.finish();
        Section punctuation = section.section("punctuation");
        Set<Integer> delete = new LinkedHashSet<>();
        for (String entry : punctuation.strings("delete_chars", false)) {
            delete.add(singleCodePoint(punctuation.path() + ".delete_chars", entry));
        }
        punctuation.finish();
        section.finish();
        return new NormalizationSettings(fold, homoglyphs, leetMap, minLetters, delete);
    }

    /** A mapping whose keys are single characters, as code points. */
    private static Map<Integer, String> codePointMap(Section parent, String key) {
        Map<Integer, String> result = new HashMap<>();
        for (Map.Entry<String, String> entry : parent.stringMap(key).entrySet()) {
            result.put(singleCodePoint(parent.path() + "." + key + " keys", entry.getKey()), entry.getValue());
        }
        return result;
    }

    private static int singleCodePoint(String where, String value) {
        if (value.codePointCount(0, value.length()) != 1) {
            throw new TrademarkRulesetException(where + " entries must be a single character, got '" + value + "'");
        }
        return value.codePointAt(0);
    }

    private static TrademarkRuleset.Matching parseMatching(Section section) {
        parseSource(section.section("source"));
        List<String> fields = section.strings("scan_fields", true);
        if (new HashSet<>(fields).size() != fields.size()) {
            throw new TrademarkRulesetException("matching.scan_fields contains a duplicate");
        }
        for (String field : fields) {
            if (!TrademarkRuleset.SCANNABLE_FIELDS.contains(field)) {
                throw new TrademarkRulesetException("matching.scan_fields has unknown field '" + field + "' (use "
                        + TrademarkRuleset.SCANNABLE_FIELDS.stream().sorted().toList() + ")");
            }
        }
        int ngram = section.integer("max_ngram_tokens", 1, 8);
        // ADR-114: two optional keys; a ruleset without them looks up exactly what it compares fuzzily
        int exactTokens = section.optionalInteger("max_exact_tokens", ngram, 12, ngram);
        boolean preferLonger = section.optionalFlag("prefer_longer_mark", false);
        boolean preserveHigh = section.optionalFlag("preserve_existing_high", false);
        int minChars = section.integer("fuzzy_min_chars", 1, 200);
        int maxChars = section.integer("fuzzy_max_chars", 1, 200);
        if (minChars > maxChars) {
            throw new TrademarkRulesetException("matching.fuzzy_min_chars must not exceed matching.fuzzy_max_chars");
        }
        double candidate = section.fraction("candidate_threshold");
        double finalThreshold = section.fraction("final_threshold");
        String scoring = section.text("scoring_algorithm_version");
        if (!AlgorithmVersions.SCORING.equals(scoring)) {
            throw new TrademarkRulesetException("matching.scoring_algorithm_version is '" + scoring
                    + "' but this build implements '" + AlgorithmVersions.SCORING + "'");
        }
        int snippet = section.integer("max_snippet_chars", 1, 500);
        section.finish();
        return new TrademarkRuleset.Matching(fields, ngram, minChars, maxChars, candidate, finalThreshold, scoring,
                snippet, exactTokens, preferLonger, preserveHigh);
    }

    private static TrademarkRuleset.Lexicon parseLexicon(Section section, TextNormalizer normalizer) {
        parseSource(section.section("source"));
        List<List<String>> places = phraseList(section, "places", normalizer);
        List<List<String>> sports = phraseList(section, "sport_terms", normalizer);
        Set<String> colors = wordSet(section, "color_words", normalizer);
        Set<String> patterns = wordSet(section, "pattern_words", normalizer);
        section.finish();
        return new TrademarkRuleset.Lexicon(places, sports, colors, patterns);
    }

    private static List<List<String>> phraseList(Section section, String key, TextNormalizer normalizer) {
        List<List<String>> result = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (String entry : section.strings(key, true)) {
            List<String> tokens = normalizer.tokenTexts(entry);
            if (tokens.isEmpty()) {
                throw new TrademarkRulesetException("lexicon." + key + " entry '" + entry + "' has no letters or digits");
            }
            if (!seen.add(String.join(" ", tokens))) {
                throw new TrademarkRulesetException("lexicon." + key + " lists '" + entry + "' twice (after normalization)");
            }
            result.add(tokens);
        }
        return result;
    }

    private static Set<String> wordSet(Section section, String key, TextNormalizer normalizer) {
        Set<String> result = new LinkedHashSet<>();
        for (String entry : section.strings(key, true)) {
            List<String> tokens = normalizer.tokenTexts(entry);
            if (tokens.size() != 1) {
                throw new TrademarkRulesetException("lexicon." + key + " entry '" + entry + "' must be a single word");
            }
            if (!result.add(tokens.get(0))) {
                throw new TrademarkRulesetException("lexicon." + key + " lists '" + entry + "' twice (after normalization)");
            }
        }
        return result;
    }

    /** The declared order of the rules; every known rule exactly once, and each after the rules it needs. */
    private static List<String> ruleOrder(Section rules) {
        List<String> declared = rules.keys();
        for (String id : declared) {
            if (!RuleIds.ALL.contains(id) && !RuleIds.OPTIONAL.contains(id)) {
                throw new TrademarkRulesetException("rules declares unknown rule '" + id + "'");
            }
        }
        for (String id : RuleIds.ALL) {
            if (!declared.contains(id)) {
                throw new TrademarkRulesetException("rules is missing required rule '" + id + "'");
            }
        }
        RuleIds.REQUIRES.forEach((rule, needed) -> needed.forEach(prerequisite -> {
            if (declared.indexOf(prerequisite) > declared.indexOf(rule)) {
                throw new TrademarkRulesetException("rules must declare '" + prerequisite + "' before '" + rule
                        + "', which reads its results");
            }
        }));
        return declared;
    }

    private static TrademarkRuleset.CatalogRule parseCatalogRule(Section section, Set<String> placeholders) {
        parseSource(section.section("source"));
        RiskLevel risk = parseRisk(section);
        String message = template(section, "message", placeholders);
        String suggestion = template(section, "suggestion", placeholders);
        section.finish();
        return new TrademarkRuleset.CatalogRule(risk, message, suggestion);
    }

    private static TrademarkRuleset.GeoSport parseGeoSport(Section section) {
        parseSource(section.section("source"));
        RiskLevel risk = parseRisk(section);
        int distance = section.integer("max_token_distance", 1, 50);
        String message = template(section, "message", GEO_PLACEHOLDERS);
        String suggestion = template(section, "suggestion", GEO_PLACEHOLDERS);
        section.finish();
        return new TrademarkRuleset.GeoSport(risk, distance, message, suggestion);
    }

    private static TrademarkRuleset.ColorContainsMark parseColorContainsMark(Section section) {
        parseSource(section.section("source"));
        String note = template(section, "note", Set.of());
        section.finish();
        return new TrademarkRuleset.ColorContainsMark(note);
    }

    private static TrademarkRuleset.PureColor parsePureColor(Section section) {
        parseSource(section.section("source"));
        RiskLevel risk = parseRisk(section);
        if (risk != RiskLevel.LOW) {
            throw new TrademarkRulesetException(section.path() + ".risk must be LOW: the finding is informational and "
                    + "must not raise the overall risk (ADR-009)");
        }
        int minTokens = section.integer("min_tokens", 1, 20);
        String message = template(section, "message", PURE_COLOR_PLACEHOLDERS);
        String suggestion = template(section, "suggestion", PURE_COLOR_PLACEHOLDERS);
        section.finish();
        return new TrademarkRuleset.PureColor(risk, minTokens, message, suggestion);
    }

    private static TrademarkRuleset.ProductClasses parseProductClasses(Section section) {
        if (section == null) {
            return TrademarkRuleset.ProductClasses.NONE;
        }
        parseSource(section.section("source"));
        int levels = section.integer("out_of_class_downgrade_levels", 1, 2);
        String note = template(section, "note", PRODUCT_NOTE_PLACEHOLDERS);
        Map<String, List<Integer>> types = new LinkedHashMap<>();
        section.integerLists("types", 1, 45).forEach((type, classes) -> {
            if (!PRODUCT_TYPE_KEY.matcher(type).matches()) {
                throw new TrademarkRulesetException("product_classes.types key '" + type
                        + "' must match [a-z][a-z0-9_]{0,31}");
            }
            if (new HashSet<>(classes).size() != classes.size()) {
                throw new TrademarkRulesetException("product_classes.types." + type + " lists a Nice class twice");
            }
            types.put(type, classes.stream().sorted().toList());
        });
        section.finish();
        return new TrademarkRuleset.ProductClasses(levels, types, note);
    }

    private static TrademarkRuleset.GenericWords parseGenericWords(Section section, TextNormalizer normalizer) {
        if (section == null) {
            return TrademarkRuleset.GenericWords.NONE;
        }
        parseSource(section.section("source"));
        // the list may be empty: the shipped ruleset lists no word until the maintainer has reviewed each one
        Set<String> words = new LinkedHashSet<>();
        for (String entry : section.strings("words", false)) {
            List<String> tokens = normalizer.tokenTexts(entry);
            if (tokens.isEmpty()) {
                throw new TrademarkRulesetException("generic_words.words entry '" + entry
                        + "' has no letters or digits");
            }
            if (!words.add(String.join(" ", tokens))) {
                throw new TrademarkRulesetException("generic_words.words lists '" + entry
                        + "' twice (after normalization)");
            }
        }
        List<String> contextFields = section.strings("context_fields", true);
        if (new HashSet<>(contextFields).size() != contextFields.size()) {
            throw new TrademarkRulesetException("generic_words.context_fields contains a duplicate");
        }
        for (String field : contextFields) {
            if (!TrademarkRuleset.SCANNABLE_FIELDS.contains(field)) {
                throw new TrademarkRulesetException("generic_words.context_fields has unknown field '" + field
                        + "' (use " + TrademarkRuleset.SCANNABLE_FIELDS.stream().sorted().toList() + ")");
            }
        }
        RiskLevel maxRisk = parseRisk(section, "max_risk_without_context");
        String note = template(section, "note", GENERIC_NOTE_PLACEHOLDERS);
        section.finish();
        return new TrademarkRuleset.GenericWords(words, contextFields, maxRisk, note);
    }

    private static TrademarkRuleset.SourceLinks parseSourceLinks(Section section) {
        if (section == null) {
            return TrademarkRuleset.SourceLinks.NONE;
        }
        parseSource(section.section("source"));
        List<TrademarkRuleset.SourceLinks.Template> templates = new ArrayList<>();
        Set<String> keys = new HashSet<>();
        for (Section entry : section.sections("sources")) {
            String key = entry.text("source_key");
            if (!SOURCE_KEY.matcher(key).matches()) {
                throw new TrademarkRulesetException(entry.path() + ".source_key must match [a-z0-9][a-z0-9._-]{0,31}, got '"
                        + key + "'");
            }
            if (!keys.add(key)) {
                throw new TrademarkRulesetException("source_links.sources lists source_key '" + key + "' twice");
            }
            String label = entry.text("label");
            Pattern idPattern = idPattern(entry.path() + ".id_pattern", entry.text("id_pattern"));
            String urlTemplate = entry.text("url_template");
            validateUrlTemplate(entry.path() + ".url_template", urlTemplate);
            entry.finish();
            templates.add(new TrademarkRuleset.SourceLinks.Template(key, label, idPattern, urlTemplate));
        }
        section.finish();
        return new TrademarkRuleset.SourceLinks(templates);
    }

    private static Pattern idPattern(String where, String regex) {
        try {
            return Pattern.compile(regex);
        } catch (PatternSyntaxException e) {
            throw new TrademarkRulesetException(where + " is not a valid regular expression: " + e.getDescription());
        }
    }

    /**
     * An https address with one {@code {id}} after the host, no other brace and no whitespace: what is inserted is an id
     * the code has already limited to letters, digits and {@code ._-}, so it cannot change the host or add a path.
     */
    private static void validateUrlTemplate(String where, String url) {
        if (url.length() > MAX_URL_TEMPLATE_CHARS) {
            throw new TrademarkRulesetException(where + " must not be longer than " + MAX_URL_TEMPLATE_CHARS
                    + " characters");
        }
        if (!url.startsWith("https://")) {
            throw new TrademarkRulesetException(where + " must start with https://, got '" + url + "'");
        }
        if (url.chars().anyMatch(Character::isWhitespace)) {
            throw new TrademarkRulesetException(where + " must not contain whitespace");
        }
        int placeholder = url.indexOf("{id}");
        if (placeholder < 0 || url.indexOf("{id}", placeholder + 1) >= 0) {
            throw new TrademarkRulesetException(where + " must contain {id} exactly once");
        }
        String withoutId = url.replace("{id}", "");
        if (withoutId.indexOf('{') >= 0 || withoutId.indexOf('}') >= 0) {
            throw new TrademarkRulesetException(where + " has a stray '{' or '}' (the only placeholder is {id})");
        }
        String afterScheme = url.substring("https://".length());
        int hostEnd = afterScheme.length();
        for (char separator : new char[] {'/', '?', '#'}) {
            int at = afterScheme.indexOf(separator);
            if (at >= 0) {
                hostEnd = Math.min(hostEnd, at);
            }
        }
        if (!afterScheme.substring(0, hostEnd).matches("[A-Za-z0-9.-]+(:[0-9]{1,5})?")) {
            throw new TrademarkRulesetException(where + " must have a plain host before the first '/', '?' or '#' "
                    + "(the placeholder cannot be part of it)");
        }
    }

    private static String template(Section section, String key, Set<String> allowed) {
        String text = section.text(key);
        Templates.validate(section.path() + "." + key, text, allowed);
        return text;
    }

    private static RiskLevel parseRisk(Section section) {
        return parseRisk(section, "risk");
    }

    private static RiskLevel parseRisk(Section section, String key) {
        String value = section.text(key);
        try {
            RiskLevel risk = RiskLevel.valueOf(value.toUpperCase(Locale.ROOT));
            if (risk.isDetermined()) {
                return risk;
            }
        } catch (IllegalArgumentException ignored) {
            // reported below
        }
        throw new TrademarkRulesetException(section.path() + "." + key + " must be LOW, MEDIUM or HIGH, got '" + value
                + "'");
    }

    /** Every block's source is an internal heuristic: only {@code unverified} is accepted (ADR-009). */
    private static void parseSource(Section source) {
        String status = source.text("status");
        if (!"unverified".equalsIgnoreCase(status)) {
            throw new TrademarkRulesetException(source.path() + ".status must be 'unverified' (these are internal "
                    + "heuristics, not a marketplace or legal rule), got '" + status + "'");
        }
        source.optionalText("note");
        source.finish();
    }

    private static LocalDate parseDate(String value) {
        try {
            return LocalDate.parse(value);
        } catch (DateTimeParseException e) {
            throw new TrademarkRulesetException("checked_at must be an ISO date (yyyy-MM-dd), got '" + value + "'");
        }
    }

    private static String sha256(String text) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 not available", e);
        }
    }
}
