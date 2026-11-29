package com.thanhdatpb.listingguard.api.workspace.audit;

import static org.assertj.core.api.Assertions.assertThat;

import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.page.DraftChecker.Draft;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

/**
 * How long the test of one listing's unsaved text takes with a synthetic catalog (ADR-068 §8: p95 under one second): the rules, the clone comparison and the whole trademark scan of the
 * typed text, with {@code LG_PERF_MARKS} marks in the catalog (default 50,000). Off unless {@code LG_RUN_PERF=1}. The numbers are printed ("[draft check]") for docs/deploy-readiness.md.
 */
@EnabledIfEnvironmentVariable(named = "LG_RUN_PERF", matches = "1")
@org.springframework.test.context.TestPropertySource(properties = "listing-guard.workspace.listing-page.check-per-minute=1000")
class ListingPageDraftCheckBenchmarkIntegrationTest extends ListingPageBase {

    private static final String CONSONANTS = "bcdfghjklmnprstvz";
    private static final String VOWELS = "aeiou";

    /** An invented pronounceable word of 3 to 5 syllables, such as "kumorabi" (the same words as {@code WorkspaceAuditMeasureTest}): no real mark. */
    private static String invented(Random random) {
        StringBuilder word = new StringBuilder();
        int syllables = 3 + random.nextInt(3);
        for (int i = 0; i < syllables; i++) {
            word.append(CONSONANTS.charAt(random.nextInt(CONSONANTS.length()))).append(VOWELS.charAt(random.nextInt(VOWELS.length())));
        }
        return word.toString();
    }

    @Test
    void aTestOfOneListingTakesUnderASecondAtP95WithALargeCatalog() {
        int marks = Integer.parseInt(System.getenv().getOrDefault("LG_PERF_MARKS", "50000"));
        Random random = new Random(68);
        java.util.Set<String> unique = new java.util.LinkedHashSet<>();
        while (unique.size() < marks) {
            unique.add(invented(random));
        }
        List<String> catalog = new ArrayList<>(unique);
        serve("bench", catalog.toArray(new String[0]));
        // a freshly imported table has no statistics: PostgreSQL would scan it for every trigram lookup. The server does this after an import (autovacuum), the test does it at once
        jdbc.execute("ANALYZE trademark_entry");
        World w = world();
        Listing listing = etsyListing(w, w.seller(), w.alphaShop(), "B-1", "Plain mug", "Plain description of a mug.", "gift, mug");
        List<Long> times = new ArrayList<>();
        for (int i = 0; i < 40; i++) {
            // a title of invented words with a mark of the catalog (some with its own case and extra spaces), tags, and a long description with another mark
            String title = invented(random) + "  " + catalog.get(random.nextInt(marks)).toUpperCase(java.util.Locale.ROOT) + "!! " + invented(random) + " mug for " + i + " people";
            String description = ("A long plain description of a mug " + invented(random) + ". ").repeat(20) + catalog.get(random.nextInt(marks)) + " inside.";
            Map<String, String> typed = Map.of("title", title, "description", description, "tags", invented(random) + ", " + invented(random) + ", gift");
            long start = System.nanoTime();
            var item = checker.check(actorOf(w.seller()), List.of(new Draft(listing.id(), typed))).items().get(0);
            times.add((System.nanoTime() - start) / 1_000_000);
            assertThat(item.valid()).isTrue();
            assertThat(item.trademarkRan()).isTrue();
        }
        System.out.println("[draft check] all runs, ms: " + times);
        // the first runs warm the scanner; the figures are of the rest
        List<Long> steady = times.subList(5, times.size()).stream().sorted().toList();
        long p50 = steady.get(steady.size() / 2);
        long p95 = steady.get((int) Math.ceil(steady.size() * 0.95) - 1);
        System.out.printf("[draft check] %d marks: p50 %d ms, p95 %d ms, max %d ms (first run %d ms)%n", marks, p50, p95, steady.get(steady.size() - 1), times.get(0));
        assertThat(p95).as("p95 of the test of one listing, ms").isLessThan(1000);
    }
}
