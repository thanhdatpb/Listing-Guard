package com.thanhdatpb.listingguard.api.workspace.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import com.thanhdatpb.listingguard.api.console.ConsoleAccount;
import com.thanhdatpb.listingguard.api.trademark.AuditCatalogFixtures;
import com.thanhdatpb.listingguard.api.trademark.CatalogActivations;
import com.thanhdatpb.listingguard.api.trademark.TrademarkProperties;
import com.thanhdatpb.listingguard.api.trademark.tsdr.FakeTsdrServer;
import com.thanhdatpb.listingguard.api.trademark.tsdr.TsdrClient;
import com.thanhdatpb.listingguard.api.trademark.tsdr.TsdrProperties;
import com.thanhdatpb.listingguard.api.trademark.tsdr.TsdrStatusJob;
import com.thanhdatpb.listingguard.api.trademark.tsdr.TsdrStatusLock;
import com.thanhdatpb.listingguard.api.trademark.tsdr.TsdrStatusStore;
import com.thanhdatpb.listingguard.api.trademark.tsdr.TsdrStatusStore.Candidate;
import com.thanhdatpb.listingguard.api.workspace.ListingEditor;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.Marketplace;
import com.thanhdatpb.listingguard.api.workspace.assets.ImageTextReader;
import com.thanhdatpb.listingguard.api.workspace.assets.ListingAssets;
import com.thanhdatpb.listingguard.api.workspace.designcheck.DesignChecks;
import com.thanhdatpb.listingguard.image.ocr.OcrReader;
import com.thanhdatpb.listingguard.image.sidecar.SidecarState;
import com.thanhdatpb.listingguard.trademark.catalog.uspto.UsptoStatusMap;
import java.awt.Color;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/**
 * ADR-113, part 1: which marks the {@code tsdr-status} job picks. A mark named only by the text typed for a design, only by the text read on a picture or only by a
 * design check is picked like one of a title; a deleted listing names nothing; a serial number is picked once, the highest level first and then the most listings and
 * design checks; the notes and the report hold counts only. Every mark, serial number, listing and picture is made up.
 */
@TestPropertySource(properties = {"listing-guard.workspace.assets.enabled=true", "listing-guard.ai.sidecar.base-url=http://127.0.0.1:9",
        "listing-guard.workspace.image-text.auto-start=false", "listing-guard.workspace.design-check.enabled=true"})
class TsdrMarksPickedIntegrationTest extends ListingPageBase {

    private static final String FOLDER = ImageTextFixtures.folder();
    private static final String KEY = "tsdr-picked-test-key-0123456789";

    @DynamicPropertySource
    static void directory(DynamicPropertyRegistry registry) {
        registry.add("listing-guard.workspace.assets.directory", () -> FOLDER);
    }

    @Autowired
    private TsdrStatusStore tsdr;
    @Autowired
    private TsdrStatusLock lock;
    @Autowired
    private ListingEditor listingEditor;
    @Autowired
    private ListingAssets assets;
    @Autowired
    private DesignChecks designChecks;
    @Autowired
    private ImageTextReader reader;
    @MockitoBean
    private OcrReader ocr;
    @TempDir
    Path catalogs;

    /** Serial numbers of the marks of this test, new for each: the database is shared, and an answer of another test must not hide a mark. */
    private final Map<String, String> serials = new LinkedHashMap<>();
    private long catalogId;

    /** Serves a catalog of these marks, each with a made-up USPTO serial number of its own. */
    private void catalogOf(String... marks) {
        String[] lines = new String[marks.length];
        for (int i = 0; i < marks.length; i++) {
            serials.put(marks[i], "9" + String.format("%07d", ThreadLocalRandom.current().nextInt(10_000_000)));
            lines[i] = AuditCatalogFixtures.registered(marks[i], "uspto:" + serials.get(marks[i]));
        }
        String version = AuditCatalogFixtures.importCatalog(importer, trademarkRulesets, "tsdr-pick-" + UUID.randomUUID().toString().substring(0, 8), lines);
        activations.activate(version, CatalogActivations.Reason.MANUAL, null, "test");
        runtime.refreshActivation();
        catalogId = runtime.serving("ETSY").catalogVersionId();
    }

    private List<Candidate> picked() {
        Instant now = Instant.now();
        return tsdr.selectMatched(catalogId, now, now.minus(Duration.ofDays(30)), now.minus(Duration.ofDays(30)), now.minus(Duration.ofDays(1)), 100);
    }

    private List<String> fieldsNaming(String mark) {
        return jdbc.queryForList("SELECT DISTINCT field FROM workspace_listing_finding WHERE serial = ?", String.class, serials.get(mark));
    }

    /** The findings of stored trademark checks of this client that name one of the marks of this test. */
    private int checksNaming(World w) {
        return jdbc.queryForObject("SELECT count(*) FROM trademark_check_finding f JOIN trademark_check c ON c.id = f.check_id WHERE c.client_id = ? "
                + "AND f.source_ids && ?::text[]", Integer.class, w.client(),
                "{" + String.join(",", serials.values().stream().map(serial -> "uspto:" + serial).toList()) + "}");
    }

    /** Sets the level of every finding of this mark: the order of the marks is under test here, not the ruleset. */
    private void level(String mark, String level) {
        jdbc.update("UPDATE workspace_listing_finding SET level = ? WHERE serial = ?", level, serials.get(mark));
        jdbc.update("UPDATE workspace_design_check SET findings = (SELECT jsonb_agg(CASE WHEN f ->> 'serial' = ? THEN f || jsonb_build_object('level', ?::text) "
                + "ELSE f END) FROM jsonb_array_elements(findings) f) WHERE findings @> jsonb_build_array(jsonb_build_object('serial', ?::text))",
                serials.get(mark), level, serials.get(mark));
    }

    private void designText(World w, Listing listing, String text) {
        long version = listings.find(w.client(), listing.id()).orElseThrow().version();
        listingEditor.save(actorOf(w.seller()), listing.id(), version, Map.of(), text, null, true);
    }

    private boolean unread(Listing listing) {
        return jdbc.queryForObject("SELECT count(*) FROM workspace_listing_asset WHERE listing_id = ? AND ocr_status IS NULL", Integer.class, listing.id()) > 0;
    }

    /** Works the reading job until the pictures of this listing were read: pictures of other tests may stand in front of them. */
    private void read(Listing listing) {
        for (int i = 0; i < 500 && unread(listing); i++) {
            if (!reader.readNext()) {
                break;
            }
        }
        assertThat(unread(listing)).isFalse();
    }

    private void designCheck(World w, ConsoleAccount by, String name, String typed, Color color) {
        designChecks.create(actorOf(by), w.alpha().id(), name, Marketplace.ETSY, typed, ImageTextFixtures.picture(color));
    }

    @Test
    void aMarkNamedOnlyByTheTypedTextTheReadTextOrADesignCheckIsPickedAndADeletedListingNamesNothing() {
        when(ocr.state()).thenReturn(SidecarState.READY);
        catalogOf("Brintal Cove", "Ostrelin Fable", "Mirkwen Atlas", "Tavriel Nook");
        World w = world();
        Listing typed = etsyListing(w, w.seller(), w.alphaShop(), "TS-TYPED", "Blue mug", "Plain.", "gift");
        designText(w, typed, "Brintal Cove");
        when(ocr.read(any())).thenReturn(ImageTextFixtures.reading("OSTRELIN FABLE"));
        Listing pictured = etsyListing(w, w.seller(), w.alphaShop(), "TS-PICTURED", "Green mug", "Plain.", "gift");
        assets.add(actorOf(w.seller()), pictured.id(), ListingAssets.Kind.DESIGN, ImageTextFixtures.picture(Color.RED));
        read(pictured);
        Listing gone = etsyListing(w, w.seller(), w.alphaShop(), "TS-GONE", "Red mug", "Plain.", "gift");
        designText(w, gone, "Tavriel Nook");
        audit();
        // the job does not read this picture: only the typed text of the design names the mark
        designCheck(w, w.lead(), "Atlas mug", "Mirkwen Atlas", Color.BLUE);

        assertThat(fieldsNaming("Brintal Cove")).containsExactly("design_text");
        assertThat(fieldsNaming("Ostrelin Fable")).containsExactly("image_ocr");
        assertThat(fieldsNaming("Mirkwen Atlas")).isEmpty();
        assertThat(checksNaming(w)).as("no stored trademark check names any of them").isZero();
        assertThat(picked()).extracting(Candidate::serial).containsExactlyInAnyOrderElementsOf(serials.values());

        jdbc.update("UPDATE workspace_listing SET deleted_at = now() WHERE id = ?", gone.id());

        assertThat(picked()).extracting(Candidate::serial)
                .containsExactlyInAnyOrder(serials.get("Brintal Cove"), serials.get("Ostrelin Fable"), serials.get("Mirkwen Atlas"));
    }

    @Test
    void eachSerialNumberIsPickedOnceTheHighestLevelFirstThenTheMostListingsAndDesignChecks() {
        catalogOf("Ulwyn Harbor", "Velmora Quest", "Gelmara Drift");
        World w = world();
        etsyListing(w, w.seller(), w.alphaShop(), "TS-A", "Gelmara Drift mug", "Plain.", "gift");
        etsyListing(w, w.seller(), w.alphaShop(), "TS-B1", "Velmora Quest mug", "Plain.", "gift");
        etsyListing(w, w.seller(), w.alphaShop(), "TS-B2", "Velmora Quest cup", "Plain.", "gift");
        etsyListing(w, w.seller(), w.alphaShop(), "TS-C", "Ulwyn Harbor mug", "Plain.", "gift");
        designCheck(w, w.lead(), "Quest mug", "Velmora Quest", Color.GREEN);
        audit();
        level("Gelmara Drift", "high");
        level("Velmora Quest", "medium");
        level("Ulwyn Harbor", "medium");

        // the audit stored its own check of each title with the scanner's risk: the level of the listing decides, not that risk
        assertThat(checksNaming(w)).isPositive();

        List<Candidate> picked = picked();

        assertThat(picked).extracting(Candidate::serial)
                .containsExactly(serials.get("Gelmara Drift"), serials.get("Velmora Quest"), serials.get("Ulwyn Harbor"));
        assertThat(picked).extracting(Candidate::listings, Candidate::designs).containsExactly(tuple(1L, 0L), tuple(2L, 1L), tuple(1L, 0L));
    }

    @Test
    void theNotesAndTheReportHoldCountsAndNoTextOfAListingOrADesign() throws Exception {
        catalogOf("Sorrel Vantage");
        World w = world();
        etsyListing(w, w.seller(), w.alphaShop(), "TS-PRIVATE-SKU", "Sorrel Vantage secret title", "Plain.", "gift");
        designCheck(w, w.lead(), "Private design name", "Sorrel Vantage", Color.YELLOW);
        audit();
        String serial = serials.get("Sorrel Vantage");
        try (FakeTsdrServer server = new FakeTsdrServer()) {
            // a dead mark: the report names no other
            server.serve(serial, FakeTsdrServer.Behaviour.OK, FakeTsdrServer.xml(codeOf(UsptoStatusMap.Target.CANCELLED), "CANCELLED", "2024-05-06"));
            TsdrStatusJob job = job(FakeTsdrServer.properties(Map.of("download.enabled", "true", "download.base-url", server.baseUrl(), "download.api-key", KEY)));

            TsdrStatusJob.Result dry = job.run(new TsdrStatusJob.Options(null, null, true));
            TsdrStatusJob.Result live = job.run(new TsdrStatusJob.Options(null, null, false));

            assertThat(dry.notes()).anyMatch(note -> note.matches("  would ask: uspto:" + serial + " \\(1 listing\\(s\\), 1 design\\(s\\), [0-9]+ check finding\\(s\\)\\)"));
            assertThat(server.calls(serial)).isEqualTo(1);
            String report = Files.readString(live.reportDir().resolve("report.json"), StandardCharsets.UTF_8);
            assertThat(report).contains("\"serialNumber\" : \"" + serial + "\"", "\"listings\" : 1", "\"designs\" : 1");
            assertThat(dry.notes() + live.message() + live.notes() + report + Files.readString(live.reportDir().resolve("dead-marks.csv")))
                    .doesNotContain("TS-PRIVATE-SKU", "secret title", "Private design name", w.client().toString(), w.seller().getEmail(), KEY);
        }
    }

    private static UsptoStatusMap statusMap() throws IOException {
        return UsptoStatusMap.parse(new ClassPathResource("uspto/uspto-status-map-2026-11.yaml").getContentAsString(StandardCharsets.UTF_8));
    }

    private static String codeOf(UsptoStatusMap.Target target) throws IOException {
        return statusMap().entries().entrySet().stream().filter(entry -> entry.getValue().target() == target).map(Map.Entry::getKey).sorted()
                .findFirst().orElseThrow();
    }

    private TsdrStatusJob job(TsdrProperties properties) throws IOException {
        TrademarkProperties trademark = new TrademarkProperties("classpath:rulesets/trademark-risk-2026-11b.yaml", List.of("ETSY"), "", catalogs.toString());
        TsdrClient client = new TsdrClient(properties.download(), Clock.systemUTC(), duration -> {
        });
        return new TsdrStatusJob(properties, trademark, statusMap(), tsdr, lock, () -> new TsdrStatusJob.ServedCatalog(catalogId, "tsdr-picked"), client, Clock.systemUTC());
    }
}
