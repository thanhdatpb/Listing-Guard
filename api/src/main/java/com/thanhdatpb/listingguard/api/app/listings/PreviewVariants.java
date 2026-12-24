package com.thanhdatpb.listingguard.api.app.listings;

import com.fasterxml.jackson.databind.JsonNode;
import com.thanhdatpb.listingguard.api.app.listings.ListingPreviewView.Attribute;
import com.thanhdatpb.listingguard.api.app.listings.ListingPreviewView.Variant;
import com.thanhdatpb.listingguard.api.app.listings.ListingPreviewView.VariantGroup;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.family.FamilyModels.Family;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * What the children of a set differ by (ADR-121), read from the variation theme of the set and the attribute columns of its children and from nothing else: a
 * colour or a size is never read out of a title or a SKU. A child whose columns do not tell it from its brothers (a value is missing, or two children have the
 * same values) is named by its SKU.
 */
final class PreviewVariants {

    static final String BY_SKU = "SKU";
    private static final String OTHER = "OTHER";
    /** The names a column of these three goes by, as {@link #word} writes them; the words of {@code standard-targets.yaml}. */
    private static final Map<String, Set<String>> KNOWN = new LinkedHashMap<>();
    /** What a theme says of the three, so that a column called "name" is not read out of "SizeName". */
    private static final Pattern NAMED = Pattern.compile("(colou?r|size|style)(name)?");

    static {
        KNOWN.put("COLOR", Set.of("color", "colour", "colorname", "colourname", "mau", "mausac"));
        KNOWN.put("SIZE", Set.of("size", "sizename", "kichco", "kichthuoc"));
        KNOWN.put("STYLE", Set.of("style", "stylename", "kieu"));
    }

    /** One column the children differ by: its code, the name of the column, and where the theme names it. */
    private record Dimension(String code, String header, int order) {
    }

    /** The groups to draw, and the name of each child that its columns give one. */
    record Variants(List<VariantGroup> groups, Map<UUID, String> names) {
    }

    private PreviewVariants() {
    }

    /** The variants of a set with the values of {@code chosen} (null: of no child) selected; none for a listing that stands alone. */
    static Variants of(Family family, UUID chosen) {
        List<Listing> children = family.children();
        if (children.isEmpty()) {
            return new Variants(List.of(), Map.of());
        }
        String theme = theme(family);
        List<Dimension> dimensions = dimensions(children, theme);
        Map<UUID, List<String>> values = new LinkedHashMap<>();
        Map<List<String>, Integer> seen = new HashMap<>();
        for (Listing child : children) {
            List<String> mine = dimensions.stream().map(dimension -> text(attributes(child).get(dimension.header()))).toList();
            values.put(child.id(), mine);
            seen.merge(mine, 1, Integer::sum);
        }
        Map<UUID, String> names = new HashMap<>();
        values.forEach((id, mine) -> {
            if (!mine.isEmpty() && mine.stream().noneMatch(String::isEmpty) && seen.get(mine) == 1) {
                names.put(id, String.join(" / ", mine));
            }
        });
        List<VariantGroup> groups = new ArrayList<>();
        for (int i = 0; i < dimensions.size(); i++) {
            int place = i;
            Dimension dimension = dimensions.get(i);
            Set<String> distinct = children.stream().filter(child -> names.containsKey(child.id())).map(child -> values.get(child.id()).get(place))
                    .collect(Collectors.toCollection(LinkedHashSet::new));
            String selected = names.containsKey(chosen) ? values.get(chosen).get(place) : null;
            if (!distinct.isEmpty()) {
                groups.add(new VariantGroup(dimension.code(), name(dimension.header()),
                        distinct.stream().map(value -> new Variant(value, value.equals(selected))).toList()));
            }
        }
        List<Variant> bySku = children.stream().filter(child -> !names.containsKey(child.id())).map(child -> new Variant(child.sku(), child.id().equals(chosen))).toList();
        if (!bySku.isEmpty()) {
            groups.add(new VariantGroup(BY_SKU, BY_SKU, bySku));
        }
        return new Variants(List.copyOf(groups), names);
    }

    /** The headers of the columns the children of a set differ by, or would. */
    static Set<String> columns(Family family) {
        return dimensions(family.children(), theme(family)).stream().map(Dimension::header).collect(Collectors.toSet());
    }

    /** The attribute columns of standard fields as names and values, in the order of the names. */
    static List<Attribute> attributesOf(JsonNode fields) {
        List<Attribute> found = new ArrayList<>();
        fields.path("attributes").properties().forEach(entry -> {
            if (!text(entry.getValue()).isEmpty()) {
                found.add(new Attribute(name(entry.getKey()), text(entry.getValue())));
            }
        });
        found.sort(Comparator.comparing(Attribute::name));
        return found;
    }

    private static List<Dimension> dimensions(List<Listing> children, String theme) {
        Set<String> headers = new LinkedHashSet<>();
        children.forEach(child -> headers.addAll(attributes(child).keySet()));
        List<Dimension> found = new ArrayList<>();
        Set<String> taken = new LinkedHashSet<>();
        for (String header : headers.stream().sorted().toList()) {
            String word = word(header);
            String code = KNOWN.entrySet().stream().filter(known -> known.getValue().contains(word)).map(Map.Entry::getKey).findFirst().orElse(OTHER);
            int order = order(theme, code, word);
            // without a theme only a colour, a size or a style is known to be a variation: a material may be the same product's
            if (order < 0 || word.isEmpty() || !taken.add(OTHER.equals(code) ? word : code)) {
                continue;
            }
            found.add(new Dimension(code, header, order));
        }
        found.sort(Comparator.comparingInt(Dimension::order));
        return found;
    }

    /** Where the theme names the column, -1 when it does not; without a theme colour, size and style in this order. */
    private static int order(String theme, String code, String word) {
        if (theme.isEmpty()) {
            return OTHER.equals(code) ? -1 : List.copyOf(KNOWN.keySet()).indexOf(code);
        }
        if (OTHER.equals(code)) {
            return NAMED.matcher(theme).replaceAll(known -> " ".repeat(known.group().length())).indexOf(word);
        }
        return KNOWN.get(code).stream().mapToInt(theme::indexOf).filter(at -> at >= 0).min().orElse(-1);
    }

    private static String theme(Family family) {
        return family.members().stream().map(member -> word(text(member.fields().get("variation_theme")))).filter(theme -> !theme.isEmpty()).findFirst().orElse("");
    }

    private static Map<String, JsonNode> attributes(Listing listing) {
        Map<String, JsonNode> found = new LinkedHashMap<>();
        listing.fields().path("attributes").properties().forEach(entry -> found.put(entry.getKey(), entry.getValue()));
        return found;
    }

    private static String text(JsonNode node) {
        return node == null || !node.isValueNode() ? "" : node.asText().strip();
    }

    /** A header without what Amazon adds to it ({@code color[marketplace_id=X]#1.value} is {@code color}). */
    private static String bare(String header) {
        return header.replaceAll("[\\[#].*", "").strip();
    }

    /** The letters and digits of a header, lower case and without accents, as {@code standard-targets.yaml} compares them. */
    private static String word(String header) {
        return Normalizer.normalize(bare(header).replace('đ', 'd').replace('Đ', 'D'), Normalizer.Form.NFD).toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
    }

    /** A header as words: {@code color_name} is "Color", {@code fabric_type} "Fabric type". */
    private static String name(String header) {
        String words = bare(header).replace('_', ' ').strip().replaceAll("(?i)^(colou?r|size|style) name$", "$1");
        return words.isEmpty() ? header : words.substring(0, 1).toUpperCase(Locale.ROOT) + words.substring(1);
    }
}
