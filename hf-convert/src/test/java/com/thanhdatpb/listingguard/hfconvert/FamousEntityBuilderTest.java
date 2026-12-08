package com.thanhdatpb.listingguard.hfconvert;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.thanhdatpb.listingguard.trademark.catalog.load.DataBundleManifest;
import com.thanhdatpb.listingguard.trademark.config.TrademarkRuleset;
import com.thanhdatpb.listingguard.trademark.config.TrademarkRulesetLoader;
import com.thanhdatpb.listingguard.trademark.normalize.TextNormalizer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class FamousEntityBuilderTest {

    private static final TrademarkRuleset RULESET = TrademarkRulesetLoader.loadClasspath(
            "rulesets/trademark-risk-2026-11b.yaml");
    private static final ObjectMapper JSON = new ObjectMapper();

    @TempDir
    Path dir;

    @Test
    void buildsNormalizedFamousEntitiesFiltersCommonWordsAndUpdatesManifest() throws Exception {
        String sparqlJson = """
                {
                  "results": {
                    "bindings": [
                      {
                        "item": { "value": "http://www.wikidata.org/entity/Q101" },
                        "itemLabel": { "value": "Zorvex Studios" },
                        "kind": { "value": "BRAND" },
                        "aliases": { "value": "Zorvex|Gold" }
                      },
                      {
                        "item": { "value": "http://www.wikidata.org/entity/Q102" },
                        "itemLabel": { "value": "Gold" },
                        "kind": { "value": "CHARACTER" },
                        "aliases": { "value": "" }
                      },
                      {
                        "item": { "value": "http://www.wikidata.org/entity/Q103" },
                        "itemLabel": { "value": "Quillmont United" },
                        "kind": { "value": "SPORTS_TEAM" },
                        "aliases": { "value": "Quillmont FC" }
                      }
                    ]
                  }
                }
                """;

        FamousEntityBuilder builder = new FamousEntityBuilder(new TextNormalizer(RULESET.normalization()));
        FamousEntityBuilder.BuildReport report = builder.buildFromSparqlJson(
                sparqlJson,
                dir,
                "bundle-wikidata-test",
                "hf-uspto-2026-10",
                LocalDate.of(2026, 12, 8),
                Set.of("gold"),
                "c".repeat(64));

        assertThat(report.entitiesWritten()).isEqualTo(2);
        assertThat(report.commonWordsSkipped()).isEqualTo(1);
        assertThat(report.filteredCommonWords()).containsExactly("gold");
        assertThat(report.querySha256()).isEqualTo(FamousEntityBuilder.QUERY_SHA256);

        List<String> lines = Files.readAllLines(dir.resolve("famous_entity.jsonl"), StandardCharsets.UTF_8);
        assertThat(lines).hasSize(2);
        JsonNode first = JSON.readTree(lines.get(0));
        assertThat(first.get("wikidata_id").asText()).isEqualTo("Q101");
        assertThat(first.get("kind").asText()).isEqualTo("BRAND");
        assertThat(first.get("normalized_aliases")).hasSize(1);
        assertThat(first.get("normalized_aliases").get(0).asText()).isEqualTo("zorvex");

        DataBundleManifest manifest = DataBundleManifest.load(dir);
        manifest.verifyFiles(dir);
        assertThat(manifest.sources()).extracting(DataBundleManifest.Source::key).containsExactly("wikidata_cc0");
        assertThat(manifest.sources().get(0).license()).contains("CC0-1.0");
        assertThat(manifest.file(DataBundleManifest.Role.FAMOUS_ENTITY)).isNotNull();
    }
}
