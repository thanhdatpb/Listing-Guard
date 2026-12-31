package com.thanhdatpb.listingguard.api.evaluation;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * AI-EVAL02: eval/ai/manifest.json names the tests and datasets of every AI evaluation. This keeps it honest: a named test exists, a
 * frozen dataset is unchanged and no required gate or scenario is dropped. scripts/ai-eval.py runs the tests and reports.
 */
class AiEvaluationManifestTest {
    private static final Path ROOT = Path.of("..");
    private static final Pattern TEST = Pattern.compile("(?m)^[ \\t]*@(?:Test|ParameterizedTest)\\b");
    private static final Pattern DISABLED = Pattern.compile("(?m)^[ \\t]*@Disabled\\b");
    private static final Pattern DISABLED_CLASS = Pattern.compile("(?m)^@Disabled\\b");
    private static final Set<String> GATES = Set.of("no-unauthorized-retrieval", "no-unverified-citation", "no-ai-strict-override",
            "no-automatic-change", "protected-high-preserved", "deterministic-fallback", "compatible-api", "reproducible");
    private static final Set<String> SCENARIOS = Set.of("amazon", "etsy", "vi-en", "common-word-ambiguity", "brand-reference",
            "product-context", "ocr", "conflicting-knowledge", "retired-source", "missing-catalog", "stale-revision",
            "cross-tenant-project", "prompt-injection", "fabricated-citation", "invented-legal-claim", "provider-failure",
            "budget-exhaustion", "concurrency", "membership-revocation", "malformed-rewrite-output");

    @Test
    void theManifestNamesRealTestsAndUnchangedDatasets() throws Exception {
        JsonNode manifest = new ObjectMapper().readTree(ROOT.resolve("eval/ai/manifest.json").toFile());
        assertRequired(manifest.path("gates"), GATES);
        assertRequired(manifest.path("scenarios"), SCENARIOS);
        Map<String, List<Path>> sources = testSources();
        for (String section : List.of("tracks", "gates", "scenarios")) {
            for (JsonNode entry : manifest.path(section)) {
                for (JsonNode ref : entry.path("tests")) {
                    assertThat(declared(ref.asText(), sources)).as("%s is declared by one test class", ref.asText()).isTrue();
                }
            }
        }
        // a package is merged whole: once one of its pending tests exists, a missing one is a rename or a deletion
        Map<String, List<String>> pending = new HashMap<>();
        for (String section : List.of("tracks", "gates", "scenarios")) {
            for (JsonNode entry : manifest.path(section)) {
                entry.path("pending").fields().forEachRemaining(task -> task.getValue()
                        .forEach(ref -> pending.computeIfAbsent(task.getKey(), key -> new ArrayList<>()).add(ref.asText())));
            }
        }
        for (var task : pending.entrySet()) {
            var missing = new ArrayList<String>();
            for (String ref : task.getValue()) {
                if (!declared(ref, sources)) {
                    missing.add(ref);
                }
            }
            if (missing.size() < task.getValue().size()) {
                assertThat(missing).as("%s is merged, so every test it lists must exist", task.getKey()).isEmpty();
            }
        }
        for (JsonNode track : manifest.path("tracks")) {
            for (JsonNode data : track.path("data")) {
                Path path = ROOT.resolve(data.path("path").asText());
                if (!Files.exists(path) && data.has("pending")) {
                    continue;
                }
                assertThat(path).exists();
                if (data.has("sha256")) {
                    assertThat(sha256(path)).as("%s changed: add a new version, or update the manifest on purpose", data.path("path").asText())
                            .isEqualTo(data.path("sha256").asText());
                }
            }
        }
    }

    /** A test method that runs: annotated {@code @Test} or {@code @ParameterizedTest} right before it, and not {@code @Disabled}. */
    private static boolean declared(String ref, Map<String, List<Path>> sources) throws IOException {
        String[] parts = ref.split("#");
        List<Path> files = sources.getOrDefault(parts[0], List.of());
        if (files.size() != 1) {
            return false;
        }
        // block comments go only where they start a line, so that a "/*" inside a string takes no code with it
        String source = Files.readString(files.getFirst()).replace("\r", "").replaceAll("(?m)^[ \\t]*/\\*[\\s\\S]*?\\*/", "");
        if (DISABLED_CLASS.matcher(source).find()) {
            return false;
        }
        Pattern method = Pattern.compile("(?m)^(?![ \\t]*//).*\\bvoid " + Pattern.quote(parts[1]) + "\\(");
        for (String block : source.split("\n[ \t]*\n")) {
            if (method.matcher(block).find()) {
                return TEST.matcher(block).find() && !DISABLED.matcher(block).find();
            }
        }
        return false;
    }

    private static void assertRequired(JsonNode entries, Set<String> required) {
        var ids = new ArrayList<String>();
        for (JsonNode entry : entries) {
            ids.add(entry.path("id").asText());
            assertThat(entry.path("tests")).as("%s has a test that runs today", entry.path("id").asText()).isNotEmpty();
        }
        assertThat(ids).containsExactlyInAnyOrderElementsOf(required);
    }

    private static Map<String, List<Path>> testSources() throws IOException {
        var files = new ArrayList<Path>();
        try (Stream<Path> modules = Files.list(ROOT)) {
            for (Path module : modules.map(module -> module.resolve("src/test/java")).filter(Files::isDirectory).toList()) {
                try (Stream<Path> walk = Files.walk(module)) {
                    walk.filter(file -> file.toString().endsWith(".java")).forEach(files::add);
                }
            }
        }
        return files.stream().collect(Collectors.groupingBy(file -> file.getFileName().toString().replace(".java", "")));
    }

    /** Over every file below {@code path}, without CR bytes: a Windows checkout does not read as a change. */
    private static String sha256(Path path) throws IOException, NoSuchAlgorithmException {
        var digest = MessageDigest.getInstance("SHA-256");
        try (Stream<Path> walk = Files.walk(path)) {
            for (Path file : walk.filter(Files::isRegularFile).sorted(Comparator.comparing((Path file) -> name(path, file))).toList()) {
                digest.update((name(path, file) + "\n").getBytes(StandardCharsets.UTF_8));
                digest.update(Files.readString(file).replace("\r", "").getBytes(StandardCharsets.UTF_8));
            }
        }
        return HexFormat.of().formatHex(digest.digest());
    }

    private static String name(Path root, Path file) {
        return file.equals(root) ? file.getFileName().toString() : root.relativize(file).toString().replace('\\', '/');
    }
}
