package com.thanhdatpb.listingguard.api.workspace.audit;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.thanhdatpb.listingguard.api.client.ClientRepository;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceDataCommandsAccess;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.SellerAccount;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ListingStatus;
import com.thanhdatpb.listingguard.api.workspace.family.FamilyVariations;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** The export and the purge of what ADR-070 adds (V67): the marks of a listing, the counters of the numbers of the sets and the new kinds of save. Synthetic data only. */
class VariationsDataIntegrationTest extends VariationsBase {

    @Autowired
    private ClientRepository clients;
    @Autowired
    private ObjectMapper mapper;

    @Test
    void theExportCarriesTheMarksAndTheCountersAndThePurgeDeletesTheCountersBeforeTheirBrandAndProject() throws IOException {
        World w = world();
        SellerAccount shop = amazonShop(w, "Amazon A");
        examplePatterns(w);
        List<Listing> family = family(w, shop, "ZB-SET", 3);
        settle(shop, ListingStatus.EXPORTED);
        tx(() -> skuPatterns.parents(w.client(), shop, 2, List.of(), true));
        variations.create(actorOf(w.seller()), new FamilyVariations.Request(family.get(0).id(), family.get(1).id(), "color_name", "Pink", "", null), 1);
        variations.stop(actorOf(w.seller()), family.get(0).id(), List.of(family.get(3).id()), true);

        Path dir = Files.createTempDirectory("lg-variations-export");
        try {
            WorkspaceDataCommandsAccess.export(jdbc, clients, mapper, transactions, clients.findById(w.client()).orElseThrow(), dir.resolve("out"));
            Path out = dir.resolve("out");
            JsonNode counters = mapper.readTree(Files.readString(out.resolve("sku-counters.json"), StandardCharsets.UTF_8)).path("sku_counters");
            assertThat(counters).hasSize(1);
            assertThat(counters.get(0).path("brand").asText()).isEqualTo("ZB");
            assertThat(counters.get(0).path("next").asInt()).isEqualTo(3);
            assertThat(Files.readString(out.resolve("manifest.json"))).contains("\"sku_counters\" : \"sku-counters.json\"");
            // the listing rows say when a child was added and when one was stopped, and no number of a counter or of a family is a text of a listing
            String all;
            try (var files = Files.list(out)) {
                all = String.join("\n", files.filter(p -> p.getFileName().toString().endsWith(".tsv") || p.getFileName().toString().endsWith(".json")).map(p -> {
                    try {
                        return Files.readString(p, StandardCharsets.UTF_8);
                    } catch (IOException e) {
                        throw new IllegalStateException(e);
                    }
                }).toList());
            }
            assertThat(all).contains("\"added_at\"").contains("\"discontinued_at\"");
            JsonNode saves = mapper.readTree(Files.readString(out.resolve("family-saves.json"), StandardCharsets.UTF_8)).path("family_saves");
            assertThat(saves.findValuesAsText("kind")).contains("ADD", "STOP");
        } finally {
            try (var walk = Files.walk(dir)) {
                walk.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
            }
        }
        // a client that never made a set from a pattern has no file of counters
        World other = world();
        Path none = Files.createTempDirectory("lg-variations-none");
        try {
            WorkspaceDataCommandsAccess.export(jdbc, clients, mapper, transactions, clients.findById(other.client()).orElseThrow(), none.resolve("out"));
            assertThat(none.resolve("out").resolve("sku-counters.json")).doesNotExist();
            assertThat(Files.readString(none.resolve("out").resolve("manifest.json"))).doesNotContain("sku_counters");
        } finally {
            try (var walk = Files.walk(none)) {
                walk.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
            }
        }
        var tables = WorkspaceDataCommandsAccess.tables();
        assertThat(tables.indexOf("workspace_sku_counter")).isGreaterThanOrEqualTo(0).isLessThan(tables.indexOf("workspace_brand"));
        assertThat(tables.indexOf("workspace_sku_counter")).isLessThan(tables.indexOf("workspace_project"));
        WorkspaceDataCommandsAccess.purge(jdbc, clients, mapper, transactions, clients.findById(w.client()).orElseThrow());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM workspace_sku_counter WHERE client_id = ?", Long.class, w.client())).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM workspace_listing WHERE client_id = ?", Long.class, w.client())).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM workspace_project WHERE client_id = ?", Long.class, w.client())).isZero();
    }
}
