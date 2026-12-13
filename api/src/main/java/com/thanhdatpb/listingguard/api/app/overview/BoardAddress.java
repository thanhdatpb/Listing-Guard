package com.thanhdatpb.listingguard.api.app.overview;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * The address of a number of the board in the list of listings: the Console's board linked to its own list ({@code /console/workspace?project=..&check=..})
 * and to its queue; the list of the app keeps the same questions under other names (ADR-085): a status is a tab, a check is a cause. Pure text, so that the
 * table of what becomes what is tested row by row.
 */
final class BoardAddress {

    static final String LIST = "/console/workspace?";
    static final String QUEUE = "/console/workspace/queue?";

    private BoardAddress() {
    }

    /** {@code href} of the Console list, in the app's list; the href itself when it asks for something the list cannot. */
    static String list(String href, String listing) {
        Map<String, String> asked = query(href.substring(LIST.length()));
        Map<String, String> kept = new LinkedHashMap<>();
        copy(asked, kept, "project");
        copy(asked, kept, "account");
        copy(asked, kept, "owner");
        String status = asked.get("status");
        String check = asked.get("check");
        if (status != null) {
            String tab = tab(status);
            if (tab == null) {
                return href;
            }
            kept.put("tab", tab);
        } else if (check != null) {
            String cause = cause(check);
            if (cause == null) {
                return href;
            }
            kept.put("tab", "ALL");
            kept.put("issue", cause);
        } else {
            kept.put("tab", "ALL");
        }
        return join(listing, kept);
    }

    /** A queue address: the sets that need attention, narrowed to the cause of its tier when the tier is one the list knows. */
    static String queue(String href, String listing) {
        Map<String, String> asked = query(href.substring(QUEUE.length()));
        Map<String, String> kept = new LinkedHashMap<>();
        copy(asked, kept, "project");
        kept.put("tab", "ATTENTION");
        String tier = asked.get("tier");
        if (tier != null) {
            switch (tier.toUpperCase(Locale.ROOT)) {
                case "TRADEMARK_HIGH" -> kept.put("issue", "TRADEMARK");
                case "ERROR" -> kept.put("issue", "ERROR");
                case "WARNING" -> kept.put("issue", "WATCH");
                default -> {
                }
            }
        }
        return join(listing, kept);
    }

    private static String tab(String status) {
        return switch (status.toUpperCase(Locale.ROOT)) {
            case "DRAFT", "CHANGES_REQUESTED" -> "DRAFT";
            case "IN_REVIEW" -> "REVIEW";
            case "READY_TO_EXPORT", "APPROVED" -> "READY";
            case "EXPORTED", "LIVE" -> "LIVE";
            default -> null;
        };
    }

    private static String cause(String check) {
        return switch (check.toUpperCase(Locale.ROOT)) {
            case "BLOCKED" -> "BLOCKED";
            case "NEW_RISK" -> "ERROR";
            default -> null;
        };
    }

    private static void copy(Map<String, String> from, Map<String, String> to, String key) {
        if (from.containsKey(key)) {
            to.put(key, from.get(key));
        }
    }

    private static Map<String, String> query(String text) {
        Map<String, String> found = new LinkedHashMap<>();
        for (String pair : text.split("&")) {
            int at = pair.indexOf('=');
            if (at > 0) {
                found.put(pair.substring(0, at), pair.substring(at + 1));
            }
        }
        return found;
    }

    private static String join(String listing, Map<String, String> kept) {
        StringBuilder out = new StringBuilder(listing).append('?');
        kept.forEach((key, value) -> out.append(out.charAt(out.length() - 1) == '?' ? "" : "&").append(key).append('=').append(value));
        return out.toString();
    }
}
