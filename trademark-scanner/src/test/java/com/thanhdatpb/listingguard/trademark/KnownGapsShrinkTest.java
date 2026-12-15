package com.thanhdatpb.listingguard.trademark;

import static org.assertj.core.api.Assertions.fail;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;

/**
 * The shrink-only gate of the golden gap files (ADR-095).
 *
 * <p>{@code known-gaps.jsonl} and {@code fuzzy-known-gaps.jsonl} may lose ids when a miss is fixed, never gain
 * one. The test compares each file with its committed form on {@code origin/main} ({@code git show
 * origin/main:<path>}); every id that is in the working tree but not on main is an added gap and fails.
 *
 * <p>A file that does not exist on main yet (its step is not merged) is skipped with a message: before this
 * branch merges, both files are new. So is a checkout without the {@code origin/main} ref or without git;
 * CI fetches main before the build ({@code .github/workflows/ci.yml}), so there the comparison always runs.
 */
class KnownGapsShrinkTest {

    private static final String MUST_CATCH_GAPS = "trademark-scanner/src/test/resources/matching/known-gaps.jsonl";
    private static final String FUZZY_GAPS = "trademark-scanner/src/test/resources/matching/fuzzy-known-gaps.jsonl";

    private static final ObjectMapper JSON = new ObjectMapper();

    @Test
    void mustCatchKnownGapsOnlyShrinkAgainstMain() throws IOException, InterruptedException {
        checkOnlyShrinks(MUST_CATCH_GAPS);
    }

    @Test
    void fuzzyKnownGapsOnlyShrinkAgainstMain() throws IOException, InterruptedException {
        checkOnlyShrinks(FUZZY_GAPS);
    }

    private void checkOnlyShrinks(String relativePath) throws IOException, InterruptedException {
        Path root = repositoryRoot();
        if (root == null) {
            System.out.printf("[known-gaps shrink] %s: git is not available - check skipped%n", relativePath);
            return;
        }
        Path current = root.resolve(relativePath);
        Set<String> currentIds = readIds(Files.readString(current, StandardCharsets.UTF_8));

        Command main = git(root, "show", "origin/main:" + relativePath);
        if (main.exitCode() != 0) {
            String reason = main.output().isBlank() ? "origin/main is not available" : main.output().strip();
            System.out.printf("[known-gaps shrink] %s: no committed copy on origin/main yet - check skipped (%s)%n",
                    relativePath, reason);
            return;
        }
        Set<String> mainIds = readIds(main.output());

        Set<String> added = addedIds(currentIds, mainIds);
        Set<String> removed = new LinkedHashSet<>(mainIds);
        removed.removeAll(currentIds);

        System.out.printf("[known-gaps shrink] %s: ids main=%d working=%d removed=%d added=%d%n",
                relativePath, mainIds.size(), currentIds.size(), removed.size(), added.size());
        if (!removed.isEmpty()) {
            System.out.printf("[known-gaps shrink]   removed (fixed): %s%n", String.join(", ", removed));
        }
        if (!added.isEmpty()) {
            fail(relativePath + " must only shrink: added ids against origin/main: " + String.join(", ", added));
        }
    }

    private static Set<String> readIds(String jsonl) throws IOException {
        Set<String> ids = new LinkedHashSet<>();
        for (String line : jsonl.lines().filter(l -> !l.isBlank()).toList()) {
            JsonNode row = JSON.readTree(line);
            String id = row.path("id").asText();
            if (id.isBlank()) {
                throw new IllegalArgumentException("a row has no id: " + line);
            }
            ids.add(id);
        }
        return ids;
    }

    /** The ids present in the working tree but not on main: exactly what the gate rejects. */
    static Set<String> addedIds(Set<String> current, Set<String> main) {
        Set<String> added = new LinkedHashSet<>(current);
        added.removeAll(main);
        return added;
    }

    /**
     * The comparison itself, proven without a second checkout: an id on main and in the working tree is fine,
     * an id only in the working tree is an added gap.
     */
    @Test
    void addedIdsAreDetected() {
        Set<String> main = new LinkedHashSet<>(List.of("FT-001", "FT-002"));
        Set<String> current = new LinkedHashSet<>(List.of("FT-002", "FT-003"));
        org.assertj.core.api.Assertions.assertThat(addedIds(current, main)).containsExactly("FT-003");
        org.assertj.core.api.Assertions.assertThat(addedIds(main, main)).isEmpty();
    }

    /** The repository root, or null when this checkout has no git. */
    private static Path repositoryRoot() throws IOException, InterruptedException {
        Command command = git(Path.of("").toAbsolutePath(), "rev-parse", "--show-toplevel");
        if (command.exitCode() != 0) {
            return null;
        }
        return Path.of(command.output().strip());
    }

    /** Runs git in {@code directory}; output is stdout and stderr together. */
    private static Command git(Path directory, String... arguments) throws IOException, InterruptedException {
        List<String> command = new java.util.ArrayList<>();
        command.add("git");
        command.addAll(List.of(arguments));
        ProcessBuilder builder = new ProcessBuilder(command).directory(directory.toFile());
        builder.redirectErrorStream(true);
        Process process;
        try {
            process = builder.start();
        } catch (IOException e) {
            return new Command(-1, "git could not start: " + e.getMessage());
        }
        String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        if (!process.waitFor(30, TimeUnit.SECONDS)) {
            process.destroyForcibly();
            return new Command(-1, "git timed out");
        }
        return new Command(process.exitValue(), output);
    }

    private record Command(int exitCode, String output) {
    }
}
