package com.thanhdatpb.listingguard.trademark.scoring;

import com.thanhdatpb.listingguard.trademark.config.FamousNameSettings.Variants;
import com.thanhdatpb.listingguard.trademark.match.CommonWordFilter;
import com.thanhdatpb.listingguard.trademark.scoring.FamousNames.Match;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/** ADR-141. Index canonical spellings once. Keep the scanner's original token offsets for evidence. */
final class NameVariants {
    private final Variants limits;
    private final Map<String, String> spellings = new HashMap<>();
    private final Map<String, String> deletes = new HashMap<>();
    private int longest;

    NameVariants(Variants limits) {
        this.limits = limits;
    }

    void add(String name) {
        if (name.isBlank()) {
            return;
        }
        String compact = name.replace(" ", "");
        boolean multi = name.contains(" ");
        if (multi && (compact.chars().filter(Character::isLetter).count() < limits.joined() || limits.excluded().contains(compact))) {
            return;
        }
        spellings.putIfAbsent(compact, name);
        if (name.contains(" and ")) {
            spellings.putIfAbsent(name.replace(" and ", "").replace(" ", ""), name);
            spellings.putIfAbsent(name.replace(" and ", "n").replace(" ", ""), name);
        }
        longest = Math.max(longest, compact.length());
        if (compact.length() >= limits.typo() && !limits.excluded().contains(compact)) {
            for (int i = 0; i < compact.length(); i++) {
                deletes.merge(drop(compact, i), name, (a, b) -> a.equals(b) ? a : "");
            }
        }
    }

    /** Approximate retained map storage on a compressed-oops JVM, excluding shared labels. */
    long mapBytes() {
        return java.util.stream.Stream.concat(spellings.keySet().stream(), deletes.keySet().stream())
                .mapToLong(key -> 32 + 8 + 24 + 16 + ((key.length() + 7) & ~7)).sum();
    }

    private static String drop(String s, int i) {
        return s.substring(0, i) + s.substring(i + 1);
    }

    private String similar(String word) {
        if (word.length() < limits.typo() - 1 || word.length() > longest + 1 || limits.excluded().contains(word)) {
            return null;
        }
        // "chillin" is "chilling" with its g dropped, not a misspelled Chilli
        if (word.endsWith("in") && limits.excluded().contains(word + "g")) {
            return null;
        }
        String missing = deletes.get(word);
        if (missing != null && !missing.isEmpty()) {
            return missing;
        }
        for (int i = word.length() - 1; i >= 0; i--) {
            String shorter = drop(word, i);
            String name = spellings.get(shorter);
            if (name != null && shorter.length() >= limits.typo() && !limits.excluded().contains(shorter)) {
                return name;
            }
            name = deletes.get(shorter);
            if (name != null && !name.isEmpty() && drop(name.replace(" ", ""), i).equals(shorter)) {
                return name;
            }
        }
        return null;
    }

    /** The name this is with two neighbouring letters swapped back, as "Micheal" for "Michael" (ADR-144). */
    private String swapped(String word) {
        if (word.length() < limits.typo() || limits.excluded().contains(word)) {
            return null;
        }
        char[] letters = word.toCharArray();
        for (int i = 0; i + 1 < letters.length; i++) {
            swap(letters, i);
            String back = String.valueOf(letters);
            swap(letters, i);
            String name = spellings.get(back);
            if (name != null && !back.equals(word) && !limits.excluded().contains(back)) {
                return name;
            }
        }
        return null;
    }

    private static void swap(char[] letters, int i) {
        char first = letters[i];
        letters[i] = letters[i + 1];
        letters[i + 1] = first;
    }

    /** "Game of Throne" is the name without an s, not ordinary words read as another name, as "red white" for "Ed White" would be (ADR-144). */
    private static boolean singularOrPlural(List<String> typed, String name) {
        String[] words = name.split(" ");
        return typed.size() == words.length && java.util.stream.IntStream.range(0, words.length).allMatch(i -> typed.get(i).equals(words[i])
                || typed.get(i).equals(words[i] + "s") || words[i].equals(typed.get(i) + "s"));
    }

    private static boolean ordinary(String word) {
        return word.length() <= 2 || word.chars().allMatch(Character::isDigit) || CommonWordFilter.shipped().isScowlWord(word);
    }

    /** @param layout where punctuation stands (ADR-144): no name is joined or misread across it */
    void find(List<List<String>> texts, Function<List<List<String>>, List<Match>> exact, Layout layout, List<Match> found) {
        for (int text = 0; text < texts.size(); text++) {
            List<String> tokens = texts.get(text);
            for (int start = 0; start < tokens.size(); start++) {
                String first = tokens.get(start);
                if (first.length() > longest + 1) {
                    continue;
                }
                String compact = "";
                for (int end = start + 1; end <= tokens.size() && end <= start + 8; end++) {
                    String last = tokens.get(end - 1);
                    compact += last;
                    if (compact.length() > longest + 1 || layout.crosses(text, start, end)) {
                        break;
                    }
                    String name = spellings.get(compact);
                    boolean typo = name == null;
                    if (typo && end == start + 1 && last.endsWith("s") && !limits.excluded().contains(last)) {
                        name = spellings.get(last.substring(0, last.length() - 1));
                    }
                    if (name == null && (end == start + 1 || compact.length() >= limits.joined())) {
                        name = similar(compact);
                        if (name == null && layout.strictForms()) {
                            name = swapped(compact);
                        }
                        if (name != null && (end > start + 1 && name.split(" ").length != end - start
                                || layout.strictForms() && !singularOrPlural(tokens.subList(start, end), name)
                                && tokens.subList(start, end).stream().allMatch(NameVariants::ordinary))) {
                            name = null;
                        }
                    }
                    if (name == null || name.equals(String.join(" ", tokens.subList(start, end)))) {
                        continue;
                    }
                    if (!name.contains(" ") && end > start + 1 && (typo || end != start + 2
                            || Math.min(first.length(), last.length()) < limits.split())) {
                        continue;
                    }
                    if (end == start + 1 && limits.excluded().contains(first)) {
                        continue;
                    }
                    List<String> canonical = List.of(name.split(" "));
                    List<String> expanded = new ArrayList<>(tokens.subList(0, start));
                    expanded.addAll(canonical);
                    expanded.addAll(tokens.subList(end, tokens.size()));
                    List<List<String>> input = new ArrayList<>(texts);
                    input.set(text, expanded);
                    for (Match m : exact.apply(input)) {
                        if (m.text() == text && m.start() == start && m.endExclusive() == start + canonical.size()) {
                            boolean review = typo && !isBrand(m.kind());
                            // A city in a team spelling can also name a TV series (Dallas).
                            if ("team".equals(m.kind())) {
                                int field = text;
                                int city = start;
                                found.removeIf(old -> old.text() == field && old.start() == city && old.endExclusive() == city + 1
                                        && "series".equals(old.kind()));
                            }
                            found.add(new Match(m.group(), text, start, end, m.name(), m.detail(), review || m.review(), m.instead(), m.kind()));
                        }
                    }
                }
            }
        }
    }

    private static boolean isBrand(String kind) {
        return switch (kind) {
            case "brand", "company", "food", "drink", "toy", "fashion", "restaurant", "shop", "car" -> true;
            default -> false;
        };
    }
}
