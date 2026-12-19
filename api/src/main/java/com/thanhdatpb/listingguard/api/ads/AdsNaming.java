package com.thanhdatpb.listingguard.api.ads;

import java.util.*;
import java.util.regex.Pattern;

/** Token pattern, not an administrator-supplied regular expression. Case and punctuation stay exact. */
public final class AdsNaming {
    private static final Pattern TOKEN = Pattern.compile("\\[([^]\\[]+)\\]");
    private static final Set<String> TOKENS = Set.of("SKU", "ddmmyy", "firstname", "type", "subtype", "kw/ASIN", "desc");
    private AdsNaming() {}
    public static void validatePattern(String pattern) {
        if (pattern == null || pattern.isBlank() || pattern.length() > 500) { throw AdsFailure.invalid("naming-pattern"); }
        var m = TOKEN.matcher(pattern);
        while (m.find()) { if (!TOKENS.contains(m.group(1))) { throw AdsFailure.invalid("naming-token"); } }
        String literals = m.replaceAll("");
        if (literals.contains("[") || literals.contains("]")) { throw AdsFailure.invalid("naming-pattern"); }
    }
    public static String generate(String pattern, Map<String, String> tokens) {
        validatePattern(pattern);
        var m = TOKEN.matcher(pattern);
        var out = new StringBuilder();
        while (m.find()) {
            String value = tokens.get(m.group(1));
            if (value == null || value.isBlank() || value.contains("[") || value.contains("]")) { throw AdsFailure.invalid("naming-value"); }
            if (m.group(1).equals("ddmmyy") && !value.matches("[0-9]{6}")) { throw AdsFailure.invalid("naming-date"); }
            m.appendReplacement(out, java.util.regex.Matcher.quoteReplacement(value));
        }
        return m.appendTail(out).toString();
    }
    public static boolean matches(String pattern, String name) {
        validatePattern(pattern);
        if (name == null || name.length() > 1000) { return false; }
        var matcher = TOKEN.matcher(pattern);
        boolean[] positions = new boolean[name.length() + 1];
        positions[0] = true;
        int end = 0;
        while (matcher.find()) {
            positions = literal(positions, name, pattern.substring(end, matcher.start()));
            boolean[] next = new boolean[name.length() + 1];
            if (matcher.group(1).equals("ddmmyy")) {
                for (int i = 0; i + 6 <= name.length(); i++) {
                    if (positions[i] && name.substring(i, i + 6).matches("[0-9]{6}")) { next[i + 6] = true; }
                }
            } else {
                boolean reachable = false;
                for (int i = 0; i < name.length(); i++) {
                    reachable |= positions[i];
                    char c = name.charAt(i);
                    if (c == '[' || c == ']') { reachable = false; }
                    next[i + 1] = reachable;
                }
            }
            positions = next;
            end = matcher.end();
        }
        return literal(positions, name, pattern.substring(end))[name.length()];
    }
    private static boolean[] literal(boolean[] positions, String name, String value) {
        boolean[] next = new boolean[name.length() + 1];
        for (int i = 0; i + value.length() <= name.length(); i++) {
            if (positions[i] && name.startsWith(value, i)) { next[i + value.length()] = true; }
        }
        return next;
    }
}
