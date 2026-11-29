package com.thanhdatpb.listingguard.api.workspace.sku;

import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.OptionalInt;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A pattern for the SKUs of a project (ADR-070 §1): the SKU of a parent and the SKU of a child, made of fixed text and tokens.
 *
 * <table>
 * <caption>Tokens</caption>
 * <tr><td>{@code {BRAND}}</td><td>the short code of the brand of the account (ADR-066)</td></tr>
 * <tr><td>{@code {YYYY}} {@code {YY}} {@code {MM}}</td><td>the year and the month the set is made (parent pattern only)</td></tr>
 * <tr><td>{@code {SEQ:n}}</td><td>the number of the set in the project, brand and month, padded with zeros to {@code n} digits (parent pattern only)</td></tr>
 * <tr><td>{@code {PARENT}}</td><td>the SKU of the parent (child pattern only)</td></tr>
 * <tr><td>{@code {CHILD:n}}</td><td>the number of the child in its set, padded to {@code n} digits (child pattern only)</td></tr>
 * </table>
 *
 * <p>Everything else is fixed text (for example {@code N}). A pattern is a plain value: parsing, rendering and matching have no state and no database; the number of
 * the set is {@link SkuNumbers}' (a counter under a lock) and the choice of a free SKU is {@link SkuPatterns}'. A pattern that cannot make a different SKU for each set
 * (a parent pattern with no {@code {SEQ}}) or each child (a child pattern with no {@code {CHILD}}) is refused: it would only make duplicates.
 */
public final class SkuPattern {

    /** Whether a pattern names the SKU of a parent or of a child. */
    public enum Kind {
        PARENT, CHILD
    }

    /** The longest pattern a project keeps. */
    public static final int MAX_LENGTH = 100;
    /** The widest padding of a number: {@code {SEQ:9}}. */
    public static final int MAX_WIDTH = 9;

    private enum Type {
        LITERAL, BRAND, YYYY, YY, MM, SEQ, PARENT, CHILD
    }

    private record Token(Type type, String text, int width) {
    }

    /**
     * What is wrong with a pattern: {@code code} is the tail of a {@code sku.pattern.problem.<code>} message of the console; {@code detail} is the token or
     * character it is about ({@code ""} when there is none).
     */
    public record Problem(String code, String detail) {
    }

    /** The answer of {@link #parse}: the pattern, or the problems that make it unusable (one of the two is empty). */
    public record Parsed(SkuPattern pattern, List<Problem> problems) {

        public boolean valid() {
            return pattern != null;
        }
    }

    /** The values of the tokens of one SKU; a field the pattern does not use may be left out. */
    public record Values(String brand, YearMonth month, int seq, String parent, int child) {
    }

    private final Kind kind;
    private final String source;
    private final List<Token> tokens;

    private SkuPattern(Kind kind, String source, List<Token> tokens) {
        this.kind = kind;
        this.source = source;
        this.tokens = List.copyOf(tokens);
    }

    public Kind kind() {
        return kind;
    }

    /** The text of the pattern as it was written (stripped). */
    public String source() {
        return source;
    }

    // ------------------------------------------------------------------ parsing

    /** Reads a pattern. Never throws: what is wrong is in {@link Parsed#problems()}, all of it at once. */
    public static Parsed parse(String text, Kind kind) {
        String value = text == null ? "" : text.strip();
        List<Problem> problems = new ArrayList<>();
        if (value.isEmpty()) {
            return new Parsed(null, List.of(new Problem("empty", "")));
        }
        if (value.length() > MAX_LENGTH) {
            return new Parsed(null, List.of(new Problem("long", Integer.toString(MAX_LENGTH))));
        }
        List<Token> tokens = new ArrayList<>();
        StringBuilder literal = new StringBuilder();
        int i = 0;
        while (i < value.length()) {
            char c = value.charAt(i);
            if (c == '{') {
                int close = value.indexOf('}', i + 1);
                if (close < 0) {
                    problems.add(new Problem("unclosed", value.substring(i, Math.min(value.length(), i + 8))));
                    break;
                }
                flush(literal, tokens);
                String body = value.substring(i + 1, close);
                if (body.indexOf('{') >= 0) {
                    problems.add(new Problem("unclosed", "{" + body.substring(0, body.indexOf('{'))));
                    i = i + 1 + body.indexOf('{');
                    continue;
                }
                token(body, kind, tokens, problems);
                i = close + 1;
            } else if (c == '}') {
                problems.add(new Problem("stray", "}"));
                i++;
            } else {
                if (Character.isISOControl(c)) {
                    problems.add(new Problem("char", "U+" + String.format("%04X", (int) c)));
                } else if (Character.isWhitespace(c)) {
                    problems.add(new Problem("space", ""));
                }
                literal.append(c);
                i++;
            }
        }
        flush(literal, tokens);
        if (problems.isEmpty()) {
            if (kind == Kind.PARENT && tokens.stream().noneMatch(t -> t.type == Type.SEQ)) {
                problems.add(new Problem("parent.needs_seq", "{SEQ}"));
            }
            if (kind == Kind.CHILD && tokens.stream().noneMatch(t -> t.type == Type.CHILD)) {
                problems.add(new Problem("child.needs_child", "{CHILD}"));
            }
            if (kind == Kind.CHILD && tokens.stream().noneMatch(t -> t.type == Type.PARENT)) {
                problems.add(new Problem("child.needs_parent", "{PARENT}"));
            }
        }
        if (!problems.isEmpty()) {
            return new Parsed(null, List.copyOf(distinct(problems)));
        }
        return new Parsed(new SkuPattern(kind, value, tokens), List.of());
    }

    private static List<Problem> distinct(List<Problem> problems) {
        return new ArrayList<>(new java.util.LinkedHashSet<>(problems));
    }

    private static void flush(StringBuilder literal, List<Token> tokens) {
        if (!literal.isEmpty()) {
            tokens.add(new Token(Type.LITERAL, literal.toString(), 0));
            literal.setLength(0);
        }
    }

    private static void token(String body, Kind kind, List<Token> tokens, List<Problem> problems) {
        String name = body;
        String width = null;
        int colon = body.indexOf(':');
        if (colon >= 0) {
            name = body.substring(0, colon);
            width = body.substring(colon + 1);
        }
        String shown = "{" + body + "}";
        Type type;
        try {
            type = Type.valueOf(name.strip().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            problems.add(new Problem("unknown", shown));
            return;
        }
        if (type == Type.LITERAL || !name.equals(name.strip()) || !name.equals(name.toUpperCase(Locale.ROOT))) {
            problems.add(new Problem("unknown", shown));
            return;
        }
        int number = 1;
        if (width != null) {
            if (type != Type.SEQ && type != Type.CHILD) {
                problems.add(new Problem("width.not_allowed", shown));
                return;
            }
            try {
                number = Integer.parseInt(width);
            } catch (NumberFormatException e) {
                problems.add(new Problem("width", shown));
                return;
            }
            if (number < 1 || number > MAX_WIDTH) {
                problems.add(new Problem("width", shown));
                return;
            }
        }
        boolean parentOnly = type == Type.YYYY || type == Type.YY || type == Type.MM || type == Type.SEQ;
        boolean childOnly = type == Type.PARENT || type == Type.CHILD;
        if (kind == Kind.PARENT && childOnly || kind == Kind.CHILD && parentOnly) {
            problems.add(new Problem(kind == Kind.PARENT ? "child_token" : "parent_token", shown));
            return;
        }
        tokens.add(new Token(type, shown, number));
    }

    // ------------------------------------------------------------------ rendering

    /**
     * The SKU for these values.
     *
     * @throws IllegalArgumentException a value the pattern needs is missing (a brand without a code, a month, a parent SKU)
     */
    public String render(Values values) {
        StringBuilder sku = new StringBuilder();
        for (Token token : tokens) {
            switch (token.type) {
                case LITERAL -> sku.append(token.text);
                case BRAND -> sku.append(required(values.brand(), "brand"));
                case YYYY -> sku.append(String.format("%04d", requiredMonth(values).getYear()));
                case YY -> sku.append(String.format("%02d", requiredMonth(values).getYear() % 100));
                case MM -> sku.append(String.format("%02d", requiredMonth(values).getMonthValue()));
                case SEQ -> sku.append(pad(values.seq(), token.width));
                case PARENT -> sku.append(required(values.parent(), "parent"));
                case CHILD -> sku.append(pad(values.child(), token.width));
            }
        }
        return sku.toString();
    }

    private static String required(String value, String what) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("A " + what + " is needed.");
        }
        return value;
    }

    private static YearMonth requiredMonth(Values values) {
        if (values.month() == null) {
            throw new IllegalArgumentException("A month is needed.");
        }
        return values.month();
    }

    private static String pad(int number, int width) {
        String text = Integer.toString(Math.max(number, 0));
        return text.length() >= width ? text : "0".repeat(width - text.length()) + text;
    }

    /** The tokens the pattern needs a value for, so a caller can say which one is missing before it renders. */
    public boolean usesBrand() {
        return tokens.stream().anyMatch(t -> t.type == Type.BRAND);
    }

    public boolean usesMonth() {
        return tokens.stream().anyMatch(t -> t.type == Type.YYYY || t.type == Type.YY || t.type == Type.MM);
    }

    // ------------------------------------------------------------------ matching

    private Pattern regex(String brand, String parent) {
        StringBuilder regex = new StringBuilder("^");
        for (Token token : tokens) {
            switch (token.type) {
                case LITERAL -> regex.append(Pattern.quote(token.text));
                case BRAND -> regex.append(Pattern.quote(brand == null ? "" : brand));
                case YYYY -> regex.append("\\d{4}");
                case YY -> regex.append("\\d{2}");
                case MM -> regex.append("(?:0[1-9]|1[0-2])");
                case SEQ -> regex.append("\\d{").append(token.width).append(",}");
                case PARENT -> regex.append(Pattern.quote(parent == null ? "" : parent));
                case CHILD -> regex.append("(?<child>\\d{").append(token.width).append(",})");
            }
        }
        return Pattern.compile(regex.append('$').toString());
    }

    /**
     * Whether a SKU is one this pattern could have made: the fixed text and the brand code and the parent SKU are exact, the numbers have at least the padded width
     * (a set 100 of a pattern that pads to 2 is still a match), the month is 01 to 12. A SKU a person typed by hand that fits is a match: the pattern does not know
     * who made it.
     */
    public boolean matches(String sku, String brand, String parent) {
        return sku != null && regex(brand, parent).matcher(sku).matches();
    }

    /** The number of the child a child SKU carries, when it matches this (child) pattern for this brand and parent. */
    public OptionalInt childNumber(String sku, String brand, String parent) {
        if (kind != Kind.CHILD || sku == null) {
            return OptionalInt.empty();
        }
        Matcher matcher = regex(brand, parent).matcher(sku);
        if (!matcher.matches()) {
            return OptionalInt.empty();
        }
        try {
            return OptionalInt.of(Integer.parseInt(matcher.group("child")));
        } catch (NumberFormatException e) {
            return OptionalInt.empty();
        }
    }

    @Override
    public String toString() {
        return source;
    }
}
