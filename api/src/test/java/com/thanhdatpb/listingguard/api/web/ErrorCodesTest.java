package com.thanhdatpb.listingguard.api.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.thanhdatpb.listingguard.api.ads.AdsModels.SkuState;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * {@code docs/api/error-codes.md} lists every problem code the API produces (OPS-1). The table is kept in sync by
 * scanning the codes out of {@code api/src/main/java}: a code in the source that is missing from the table, or a row
 * in the table whose code no longer exists in the source, fails this test. It needs no database and no Spring context.
 */
class ErrorCodesTest {

    private static final Pattern CODE_LITERAL = Pattern.compile("\"([a-z][a-z0-9-]+)\"");
    private static final Pattern TABLE_ROW =
            Pattern.compile("^\\| \\d+ \\| `([a-z][a-z0-9-]+)` \\|", Pattern.MULTILINE);

    @Test
    void everyCodeInTheSourceIsInTheTableAndNoRowIsStale() throws IOException {
        Path root = repoRoot();
        Set<String> scanned = scanSource(root.resolve("api/src/main/java"));
        Set<String> table = tableCodes(root.resolve("docs/api/error-codes.md"));
        assertThat(scanned).as("the scan of api/src/main/java found no codes").isNotEmpty();
        assertThat(table).as("docs/api/error-codes.md has no table rows").isNotEmpty();

        Set<String> missing = new HashSet<>(scanned);
        missing.removeAll(table);
        assertThat(missing).as("codes produced by api/src/main/java but missing from docs/api/error-codes.md")
                .isEmpty();

        Set<String> stale = new HashSet<>(table);
        stale.removeAll(scanned);
        assertThat(stale).as("codes in docs/api/error-codes.md that no longer exist in api/src/main/java")
                .isEmpty();
    }

    /** An ads code is {@code ads-} and a suffix (AdsFailure), so the scan above sees the prefix only: the row of the family has to name each suffix. */
    @Test
    void theRowOfTheAdsFamilyNamesEverySuffixOfTheSource() throws IOException {
        Path root = repoRoot();
        String row = Files.readAllLines(root.resolve("docs/api/error-codes.md")).stream().filter(line -> line.contains("| `ads-` |")).findFirst().orElseThrow();
        Set<String> suffixes = new HashSet<>();
        try (Stream<Path> files = Files.list(root.resolve("api/src/main/java/com/thanhdatpb/listingguard/api/ads"))) {
            for (Path file : files.toList()) {
                String text = Files.readString(file);
                // AdsFailure.invalid("x"), new AdsFailure(status, "x"), row("x", line), require(rights, "x") and the permission constant
                addAll(text, Pattern.compile("(?:AdsFailure\\.invalid\\(|new\\s+AdsFailure\\([\\w.]+,|\\brow\\(|\\(\\)\\),|EXPORT_PERMISSION =)\\s*\"([a-z][a-z0-9-]*)\""), suffixes);
            }
        }
        for (SkuState state : SkuState.values()) {
            if (state != SkuState.OK) {
                suffixes.add("sku-" + state.name().toLowerCase(Locale.ROOT).replace('_', '-'));
            }
        }
        assertThat(suffixes).as("the scan of the ads package found too few codes").hasSizeGreaterThan(30);
        // a suffix that ends with a hyphen is completed by the name of a field
        assertThat(suffixes.stream().filter(s -> !row.contains("`" + s + (s.endsWith("-") ? "" : "`"))).toList())
                .as("ads codes missing from the `ads-` row of docs/api/error-codes.md").isEmpty();
    }

    private static Path repoRoot() {
        Path dir = Path.of("").toAbsolutePath();
        while (dir != null) {
            if (Files.isRegularFile(dir.resolve("docs/api/error-codes.md"))
                    && Files.isDirectory(dir.resolve("api/src/main/java"))) {
                return dir;
            }
            dir = dir.getParent();
        }
        throw new IllegalStateException(
                "Could not find the repository root from " + Path.of("").toAbsolutePath());
    }

    private static Set<String> scanSource(Path source) throws IOException {
        Set<String> codes = new HashSet<>();
        try (Stream<Path> files = Files.walk(source)) {
            files.filter(path -> path.toString().endsWith(".java")).forEach(path -> {
                try {
                    scanFile(path, codes);
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            });
        }
        return codes;
    }

    private static void scanFile(Path path, Set<String> codes) throws IOException {
        String text = Files.readString(path);
        // `CODE = "xxx"` constants (PlanNotAllowedException, QuotaExceededException, ...).
        addAll(text, Pattern.compile("\\bCODE\\s*=\\s*\"([a-z][a-z0-9-]+)\""), codes);
        // Problems.of(status, "code", ...): the first quoted literal of the call is the code.
        addAll(text, Pattern.compile("Problems\\.of\\([^;]{0,300}?\"([a-z][a-z0-9-]+)\""), codes);
        // ProblemResponses.write(..., status, "code", ...) in the filters.
        addAll(text, Pattern.compile("ProblemResponses\\.write\\([^;]{0,500}?\"([a-z][a-z0-9-]+)\""), codes);
        // Exception and failure constructors that take a literal code.
        addAll(text, Pattern.compile(
                "(?:new\\s+(?:ReviewCaseException|Failure|PhraseScreeningException)|failure)"
                        + "\\(\\s*HttpStatus\\.[A-Z_]+\\s*,\\s*\"([a-z][a-z0-9-]+)\""), codes);
        addAll(text, Pattern.compile("\\bconflict\\(\\s*\"([a-z][a-z0-9-]+)\""), codes);
        // Refusal and AlertException calls: every hyphenated literal inside the call is a code
        // (including the two branches of `e.status == 413 ? "size" : "invalid-table"`).
        addCallLiterals(text, "new\\s+Refusal\\(", codes);
        addCallLiterals(text, "new\\s+AlertException\\(", codes);
        // app-api problem(status, "code").
        addAll(text, Pattern.compile("\\bproblem\\(\\s*HttpStatus\\.[A-Z_]+\\s*,\\s*\"([a-z][a-z0-9-]+)\""),
                codes);
        // Problems.codeFor: every literal inside that method is a generic fallback code.
        // (The rest of the file also mentions the "code" field name, which is not a code.)
        if (path.getFileName().toString().equals("Problems.java")) {
            int from = text.indexOf("codeFor(");
            int to = from >= 0 ? text.indexOf("static String title(", from) : -1;
            if (from >= 0 && to > from) {
                addAll(text.substring(from, to), CODE_LITERAL, codes);
            }
        }
        // AppApiSupport helpers: support.bad(...) is "bad-request", support.missing() is "not-found".
        if (text.contains("support.bad(")) {
            codes.add("bad-request");
        }
        if (text.contains("support.missing()")) {
            codes.add("not-found");
        }
    }

    private static void addAll(String text, Pattern pattern, Set<String> codes) {
        Matcher matcher = pattern.matcher(text);
        while (matcher.find()) {
            codes.add(matcher.group(1));
        }
    }

    private static void addCallLiterals(String text, String call, Set<String> codes) {
        Matcher matcher = Pattern.compile(call).matcher(text);
        while (matcher.find()) {
            int end = text.indexOf(')', matcher.end());
            if (end < 0) {
                continue;
            }
            Matcher literal = CODE_LITERAL.matcher(text.substring(matcher.end(), end));
            while (literal.find()) {
                codes.add(literal.group(1));
            }
        }
    }

    private static Set<String> tableCodes(Path doc) throws IOException {
        Set<String> codes = new HashSet<>();
        Matcher matcher = TABLE_ROW.matcher(Files.readString(doc));
        while (matcher.find()) {
            codes.add(matcher.group(1));
        }
        return codes;
    }
}
