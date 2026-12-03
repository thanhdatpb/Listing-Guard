package com.thanhdatpb.listingguard.api.workspace.duplicates;

import com.fasterxml.jackson.databind.JsonNode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * The paragraph {@code dedup-text-1} of a listing (ADR-082 §3.2): the title, then the tags (on Amazon the search terms play that part), then the text read from
 * the pictures, in that order so that what a model with a length limit cuts is the text of the pictures. Every part is NFC, lower case, with its white space
 * collapsed. The hash of the paragraph (with the name of the recipe) tells the job whether a listing that changed needs a new vector: a change of price or
 * of a bullet leaves the paragraph as it was.
 */
public final class DuplicateText {

    /** The recipe; another recipe is another hash, so every vector is made again. */
    public static final String RECIPE = "dedup-text-1";
    /** What the sidecar accepts for one text (code points); the part that comes last is the one that is cut. */
    static final int MAX_CODE_POINTS = 8_000;
    /** The hash of a listing with no text to embed: it has no vector and is not asked for again. */
    public static final String EMPTY_HASH = hash("");

    private static final Pattern SPACES = Pattern.compile("\\s+");

    private DuplicateText() {
    }

    /** The paragraph of a listing, or an empty string when it has no title, no tag and no text on a picture. */
    public static String paragraph(JsonNode fields, List<String> pictureTexts) {
        List<String> parts = new ArrayList<>();
        if (fields != null && fields.isObject()) {
            add(parts, fields.get("title"));
            add(parts, fields.get("tags"));
            add(parts, fields.get("search_terms"));
        }
        if (pictureTexts != null) {
            pictureTexts.forEach(text -> addText(parts, text));
        }
        String joined = String.join("\n", parts);
        if (joined.codePointCount(0, joined.length()) > MAX_CODE_POINTS) {
            joined = joined.substring(0, joined.offsetByCodePoints(0, MAX_CODE_POINTS));
        }
        return joined;
    }

    /** The same normalisation for a title that is compared by pg_trgm. */
    public static String normalize(String text) {
        if (text == null) {
            return "";
        }
        return SPACES.matcher(Normalizer.normalize(text, Normalizer.Form.NFC).toLowerCase(Locale.ROOT)).replaceAll(" ").strip();
    }

    public static String hash(String paragraph) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest((RECIPE + "\n" + paragraph).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void add(List<String> parts, JsonNode node) {
        if (node == null || node.isNull()) {
            return;
        }
        if (node.isArray()) {
            // the entries of a list are one part, in their order
            List<String> items = new ArrayList<>();
            node.forEach(item -> {
                if (item.isValueNode()) {
                    String text = normalize(item.asText());
                    if (!text.isEmpty()) {
                        items.add(text);
                    }
                }
            });
            if (!items.isEmpty()) {
                parts.add(String.join(" ", items));
            }
        } else if (node.isValueNode()) {
            addText(parts, node.asText());
        }
    }

    private static void addText(List<String> parts, String text) {
        String normal = normalize(text);
        if (!normal.isEmpty()) {
            parts.add(normal);
        }
    }
}
