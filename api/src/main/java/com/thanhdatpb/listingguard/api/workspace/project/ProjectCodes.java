package com.thanhdatpb.listingguard.api.workspace.project;

import java.text.Normalizer;
import java.util.Locale;
import java.util.Set;

/** The short codes of projects and brands (ADR-066): ASCII letters, digits, {@code _} and {@code -}, at most 16, compared ignoring case. */
public final class ProjectCodes {

    private ProjectCodes() {
    }

    /** A code made of a name: accents dropped, only letters and digits kept, upper case, at most eight characters, never empty. */
    public static String suggest(String name, Set<String> taken) {
        String decomposed = Normalizer.normalize(name == null ? "" : name, Normalizer.Form.NFD);
        StringBuilder base = new StringBuilder();
        for (char c : decomposed.toCharArray()) {
            if (c == 'đ' || c == 'Đ') {
                base.append('D');
            } else if ((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9')) {
                base.append(Character.toUpperCase(c));
            }
        }
        String code = base.length() == 0 ? "B" : base.substring(0, Math.min(8, base.length()));
        String candidate = code;
        int n = 2;
        while (taken.contains(candidate.toLowerCase(Locale.ROOT))) {
            candidate = code + n++;
        }
        return candidate;
    }

    /** Whether the text is a valid code (the same rule as the check constraint of V63). */
    public static boolean valid(String code) {
        return code != null && code.matches("[A-Za-z0-9][A-Za-z0-9_-]{0,15}");
    }
}
