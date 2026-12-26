package com.thanhdatpb.listingguard.trademark.rules;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.thanhdatpb.listingguard.trademark.AdjustmentReason;
import com.thanhdatpb.listingguard.trademark.RiskAdjustment;
import com.thanhdatpb.listingguard.trademark.RiskLevel;
import com.thanhdatpb.listingguard.trademark.config.FamousNameSettings;
import com.thanhdatpb.listingguard.trademark.config.Templates;
import com.thanhdatpb.listingguard.trademark.normalize.NormalizedField;
import com.thanhdatpb.listingguard.trademark.normalize.TextNormalizer;
import com.thanhdatpb.listingguard.trademark.normalize.Token;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.StreamSupport;

/**
 * Names a listing says to tell what the goods are, how a parcel travels, where to follow the shop and what a thing fits (ADR-144): the maker of the blank shirt,
 * a carrier, a payment, a marketplace, a phone. Such a name is read this way only beside a word of its group. It reads the candidates of the rules, never the
 * watched marks, and nothing of printed text, the brand or the shop name.
 */
public final class SupplyNames {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Set<String> PROSE = Set.of("description", "bullet_points");
    private static final Set<String> PROMINENT = Set.of("title", "tags");
    private static final Pattern STYLE_NUMBER = Pattern.compile("[a-z]{0,3}[0-9]{3,5}[a-z]{0,3}");
    private static final Pattern MODEL = Pattern.compile("s?[0-9]{1,4}|pro|max|plus|ultra|mini");
    private static final int WORDS_IN_NOTE = 3;
    /** A span that holds only these beside the name is still the name: a similar search reads "on a Champion" as one run of words. */
    private static final Set<String> SMALL_WORDS = Set.of("a", "an", "and", "at", "by", "for", "from", "in", "of", "on", "the", "to", "via", "with");

    /**
     * @param prose       the level a name keeps at most in the description and the bullet points
     * @param prominent   the same for the title and the tags; null where the group changes nothing there
     * @param styleNumber a number right after the name is a style number, which says it too
     * @param model       the words after the name that name a model of it belong to it
     * @param onlyBefore  the word must stand before the name, as in "compatible with"
     */
    private record Group(RiskLevel prose, String note, RiskLevel prominent, String prominentNote, boolean styleNumber, boolean model, boolean onlyBefore,
                         List<List<String>> names, List<List<String>> beside) {
    }

    /** The words of one field and, at the place of each, how it is read; null where it is not part of a name. */
    private record Field(List<String> words, Read[] reads) {
    }

    /** How the word at one place is read. */
    private record Read(RiskLevel cap, String note, String word) {
    }

    private final int within;
    private final List<Group> groups;

    private SupplyNames(int within, List<Group> groups) {
        this.within = within;
        this.groups = groups;
    }

    public static SupplyNames load(FamousNameSettings.Supply supply, TextNormalizer normalizer) {
        try (InputStream in = SupplyNames.class.getResourceAsStream("/matching/" + supply.list())) {
            JsonNode list = JSON.readTree(in.readAllBytes());
            JsonNode makers = list.path("blank_maker");
            JsonNode carriers = list.path("carrier_payment");
            JsonNode places = list.path("selling_place");
            JsonNode fits = list.path("fits");
            return new SupplyNames(list.path("within_words").asInt(), List.of(
                    new Group(RiskLevel.LOW, supply.makerNote(), RiskLevel.MEDIUM, supply.makerTitleNote(), true, false, false,
                            forms(makers.path("names"), normalizer), forms(makers.path("beside"), normalizer)),
                    new Group(RiskLevel.LOW, supply.carrierNote(), null, null, false, false, false,
                            forms(carriers.path("names"), normalizer), forms(carriers.path("beside"), normalizer)),
                    new Group(RiskLevel.LOW, supply.placeNote(), null, null, false, false, false,
                            forms(places.path("names"), normalizer), forms(places.path("beside"), normalizer)),
                    new Group(RiskLevel.MEDIUM, supply.fitsNote(), null, null, false, true, true,
                            forms(fits.path("names"), normalizer), forms(fits.path("before"), normalizer))));
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot read " + supply.list(), e);
        }
    }

    private static List<List<String>> forms(JsonNode names, TextNormalizer normalizer) {
        return StreamSupport.stream(names.spliterator(), false).map(name -> normalizer.tokenTexts(name.asText())).filter(form -> !form.isEmpty()).distinct().toList();
    }

    public List<Candidate> apply(ScanContext context, List<Candidate> candidates) {
        if (context.printed()) {
            return candidates;
        }
        Map<String, Field> read = new HashMap<>();
        for (NormalizedField field : context.fields()) {
            int index = field.name().indexOf('[');
            String base = index < 0 ? field.name() : field.name().substring(0, index);
            if (PROSE.contains(base) || PROMINENT.contains(base)) {
                List<String> words = field.tokens().stream().map(Token::text).toList();
                read.put(field.name(), new Field(words, read(words, PROSE.contains(base))));
            }
        }
        List<Candidate> result = new ArrayList<>(candidates.size());
        for (Candidate candidate : candidates) {
            Read name = covering(read.get(candidate.field()), candidate.tokenFrom(), candidate.tokenTo());
            if (name == null || candidate.risk().ordinal() <= name.cap().ordinal() || context.watched(candidate.normalizedToken())
                    || candidate.catalogMark() != null && context.watched(candidate.catalogMark().normalized())) {
                result.add(candidate);
                continue;
            }
            String mark = candidate.mark() == null ? candidate.normalizedToken() : candidate.mark();
            List<RiskAdjustment> adjustments = new ArrayList<>(candidate.riskAdjustments());
            adjustments.add(new RiskAdjustment(AdjustmentReason.SUPPLY_NAME, adjustments.isEmpty() ? candidate.risk() : adjustments.get(0).from(), name.cap(),
                    Templates.fill(name.note(), Map.of("mark", mark, "word", name.word()))));
            result.add(candidate.withAdjustment(name.cap(), adjustments));
        }
        return result;
    }

    /** How the name of the span is read: only when every word of it is part of a name of the list, small words aside. */
    private static Read covering(Field field, int from, int to) {
        if (field == null) {
            return null;
        }
        Read found = null;
        for (int i = from; i <= to; i++) {
            Read read = field.reads()[i];
            if (read == null && !SMALL_WORDS.contains(field.words().get(i))) {
                return null;
            }
            found = found == null ? read : found;
        }
        return found;
    }

    private Read[] read(List<String> words, boolean prose) {
        Read[] reads = new Read[words.size()];
        for (Group group : groups) {
            RiskLevel cap = prose ? group.prose() : group.prominent();
            if (cap == null) {
                continue;
            }
            for (List<String> name : group.names()) {
                for (int from = 0; from + name.size() <= words.size(); from++) {
                    int to = from + name.size();
                    if (!words.subList(from, to).equals(name)) {
                        continue;
                    }
                    String beside = beside(words, from, to, group);
                    if (beside.isEmpty()) {
                        continue;
                    }
                    int end = to;
                    if (group.styleNumber() && end < words.size() && STYLE_NUMBER.matcher(words.get(end)).matches()) {
                        end++;
                    }
                    while (group.model() && end < words.size() && MODEL.matcher(words.get(end)).matches()) {
                        end++;
                    }
                    Read read = new Read(cap, prose ? group.note() : group.prominentNote(), beside);
                    for (int i = from; i < end; i++) {
                        if (reads[i] == null) {
                            reads[i] = read;
                        }
                    }
                }
            }
        }
        return reads;
    }

    /** The words of the group, and a style number, that stand close enough to the name at {@code [from, to)}, as they stand in the text; empty without one. */
    private String beside(List<String> words, int from, int to, Group group) {
        TreeSet<Integer> found = new TreeSet<>();
        if (group.styleNumber() && to < words.size() && STYLE_NUMBER.matcher(words.get(to)).matches()) {
            found.add(to);
        }
        for (List<String> phrase : group.beside()) {
            for (int at = 0; at + phrase.size() <= words.size(); at++) {
                int end = at + phrase.size();
                // the last word of a phrase before the name, or its first after it, is at most `within` words away
                boolean before = end <= from && from - (end - 1) <= within;
                boolean after = !group.onlyBefore() && at >= to && at - (to - 1) <= within;
                if ((before || after) && words.subList(at, end).equals(phrase)) {
                    for (int i = at; i < end; i++) {
                        found.add(i);
                    }
                }
            }
        }
        return found.stream().limit(WORDS_IN_NOTE).map(words::get).collect(Collectors.joining(" "));
    }
}
