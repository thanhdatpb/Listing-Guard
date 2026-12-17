package com.thanhdatpb.listingguard.trademark;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.thanhdatpb.listingguard.trademark.catalog.CompositeFamousEntityLookup;
import com.thanhdatpb.listingguard.trademark.catalog.FamousEntity;
import com.thanhdatpb.listingguard.trademark.catalog.FamousEntityLookup;
import com.thanhdatpb.listingguard.trademark.catalog.FamousEntitySignalLookup;
import com.thanhdatpb.listingguard.trademark.catalog.FamousEntitySnapshot;
import com.thanhdatpb.listingguard.trademark.normalize.TextNormalizer;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPInputStream;
import org.junit.jupiter.api.Test;

class FamousEntitySnapshotTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private final TextNormalizer normalizer = new TextNormalizer(TestRulesets.shipped().normalization());

    @Test
    void packagedSnapshotIsWithinBudgetMatchesItsChecksumAndCarriesProvenance() throws IOException {
        byte[] content;
        try (InputStream input = getClass().getResourceAsStream("/" + FamousEntitySnapshot.DEFAULT_RESOURCE)) {
            assertThat(input).isNotNull();
            content = input.readAllBytes();
        }
        assertThat(content.length).isLessThanOrEqualTo(10 * 1024 * 1024);
        FamousEntitySnapshot snapshot = FamousEntitySnapshot.load(new ByteArrayInputStream(content), normalizer);
        assertThat(snapshot.entityCount()).isGreaterThan(4_000);
        assertThat(snapshot.version()).startsWith("wikidata-cc0-");
        try (InputStream input = getClass()
                .getResourceAsStream("/" + FamousEntitySnapshot.DEFAULT_RESOURCE + ".sha256")) {
            assertThat(input).isNotNull();
            assertThat(new String(input.readAllBytes(), StandardCharsets.US_ASCII).split("\\s+")[0])
                    .isEqualTo(snapshot.sha256());
        }

        byte[] plain;
        try (InputStream input = new GZIPInputStream(new ByteArrayInputStream(content))) {
            plain = input.readAllBytes();
        }
        String firstLine = new String(plain, StandardCharsets.UTF_8).lines().findFirst().orElseThrow();
        JsonNode firstRow = JSON.readTree(firstLine);
        String normalizedLabel = normalizer.normalizeMark(firstRow.path("label").asText());
        FamousEntity entity = snapshot.findByNormalizedForms(List.of(normalizedLabel)).get(normalizedLabel).getFirst();
        assertThat(entity.wikidataId()).isEqualTo(firstRow.path("wikidata_id").asText());
        assertThat(entity.sourceUrl()).isEqualTo(firstRow.path("source_url").asText());
        assertThat(entity.retrievedDate().toString()).isEqualTo(firstRow.path("retrieved_date").asText());
    }

    @Test
    void packagedSnapshotCanProduceFamousEntitySignalsWithoutDatabaseBundle() throws IOException {
        String row = """
                {"wikidata_id":"Q42","label":"Douglas Adams","aliases":["Douglas Noël Adams"],
                 "kind":"CELEBRITY","license":"CC0-1.0","retrieved_date":"2026-12-16",
                 "snapshot_version":"wikidata-cc0-2026-12-16",
                 "source_url":"https://www.wikidata.org/wiki/Q42"}
                """.strip().replace("\n", "");
        FamousEntitySnapshot snapshot = FamousEntitySnapshot.load(
                new ByteArrayInputStream(row.getBytes(StandardCharsets.UTF_8)), normalizer);
        FamousEntitySignalLookup signals = new FamousEntitySignalLookup(snapshot, snapshot.version());

        var result = signals.findSignals(List.of("douglas adams"));

        assertThat(result).containsKey("douglas adams");
        assertThat(result.get("douglas adams").famousEntity().wikidataId()).isEqualTo("Q42");
        assertThat(result.get("douglas adams").famousEntity().retrievedDate().toString()).isEqualTo("2026-12-16");
    }

    @Test
    void compositeLookupPrefersDatabaseEntityAndAvoidsDuplicateQids() {
        FamousEntity entity = new FamousEntity("Q42", "Douglas Adams", "douglas adams", List.of(), List.of(),
                FamousEntity.Kind.CELEBRITY, "db-version");
        FamousEntityLookup database = forms -> Map.of("douglas adams", List.of(entity));
        FamousEntityLookup snapshot = forms -> Map.of("douglas adams", List.of(entity));

        var matches = new CompositeFamousEntityLookup(List.of(database, snapshot))
                .findByNormalizedForms(List.of("douglas adams"));

        assertThat(matches.get("douglas adams")).containsExactly(entity);
    }
}
