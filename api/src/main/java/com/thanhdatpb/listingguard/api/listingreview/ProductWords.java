package com.thanhdatpb.listingguard.api.listingreview;

import java.text.Normalizer;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * The product types of the trademark ruleset by the plain words staff write for them, in Vietnamese (with or without marks) and
 * English. Words that name two kinds of product, or none, give no type: then the classes come from the listing itself.
 */
final class ProductWords {

    private static final Map<String, List<String>> WORDS = Map.of(
            "apparel", List.of("áo", "áo thun", "áo phông", "áo hoodie", "hoodie", "sweatshirt", "shirt", "t shirt", "tshirt", "tee", "quần", "nón", "mũ", "tất", "tạp dề", "hat"),
            "mug", List.of("cốc", "ly", "tách", "mug", "tumbler", "bình nước"),
            "poster", List.of("poster", "tranh", "áp phích", "art print"),
            "sticker", List.of("sticker", "decal", "hình dán"),
            "phone_case", List.of("ốp lưng", "ốp điện thoại", "ốp", "phone case"),
            "jewelry", List.of("trang sức", "vòng cổ", "dây chuyền", "khuyên tai", "vòng tay", "jewelry", "necklace", "bracelet", "earrings"),
            "bag", List.of("túi", "balo", "ba lô", "ví", "tote", "bag", "backpack"),
            "furniture_decor", List.of("gối", "đồ trang trí nhà", "pillow"),
            "fabric", List.of("chăn", "mền", "khăn", "vải", "blanket", "towel"),
            "toy", List.of("đồ chơi", "thú nhồi bông", "toy", "plush"));

    private static final Pattern MARKS = Pattern.compile("\\p{M}+");
    private static final Pattern GAPS = Pattern.compile("[^\\p{L}\\p{Nd}]+");

    private ProductWords() {
    }

    static Optional<String> typeOf(String product) {
        if (product == null || product.isBlank()) {
            return Optional.empty();
        }
        // with marks first: people also type without them, and then "ly" or "ao" must still be read
        Set<String> found = types(spaced(product), false);
        if (found.isEmpty()) {
            found = types(spaced(plain(product)), true);
        }
        return found.size() == 1 ? Optional.of(found.iterator().next()) : Optional.empty();
    }

    static boolean mentionsType(String text, String productType) {
        if (text == null) {
            return false;
        }
        String normalized = spaced(text);
        return WORDS.getOrDefault(productType, List.of()).stream()
                .anyMatch(word -> normalized.contains(spaced(word)) || normalized.contains(spaced(word + "s")));
    }

    private static Set<String> types(String text, boolean withoutMarks) {
        Set<String> found = new LinkedHashSet<>();
        WORDS.forEach((type, words) -> {
            if (words.stream().anyMatch(word -> text.contains(spaced(withoutMarks ? plain(word) : word)))) {
                found.add(type);
            }
        });
        return found;
    }

    private static String spaced(String text) {
        return " " + GAPS.matcher(Normalizer.normalize(text, Normalizer.Form.NFC).toLowerCase(Locale.ROOT)).replaceAll(" ").strip() + " ";
    }

    private static String plain(String text) {
        return MARKS.matcher(Normalizer.normalize(text, Normalizer.Form.NFD)).replaceAll("").replace('đ', 'd').replace('Đ', 'D');
    }
}
