package com.thanhdatpb.listingguard.api.workspace.audit;

import static com.thanhdatpb.listingguard.api.console.ConsoleTestSupport.signedIn;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.thanhdatpb.listingguard.api.console.ConsoleAccount;
import com.thanhdatpb.listingguard.api.console.ConsoleLocaleResolver;
import com.thanhdatpb.listingguard.api.console.ConsoleRole;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.bulk.PreviewJobs;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.ProjectRole;
import com.thanhdatpb.listingguard.api.workspace.queue.QueueModels.Group;
import com.thanhdatpb.listingguard.trademark.config.NoiseReduction;
import com.thanhdatpb.listingguard.trademark.config.TrademarkRulesetLoader;
import jakarta.servlet.http.Cookie;
import java.awt.Color;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import com.thanhdatpb.listingguard.api.check.CheckRequest;
import com.thanhdatpb.listingguard.api.trademark.AppEvidence;
import com.thanhdatpb.listingguard.api.trademark.TrademarkCheckService;
import com.thanhdatpb.listingguard.api.trademark.TrademarkRetentionCleanup;
import com.thanhdatpb.listingguard.trademark.RiskLevel;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;

/**
 * ADR-130 on every surface that checks words with a catalog: the keyword check, the design check, the check before an import, the preview of a bulk change and
 * the audit of a listing give ordinary words the same levels and say why. The ruleset is trademark-risk-2026-12i with noise reduction on; its lists of ordinary
 * words are the shipped ones. The catalog holds ordinary words, as a register of a million marks does, and one made-up mark.
 */
@TestPropertySource(properties = {"listing-guard.app.nav.enabled=true", "listing-guard.app.web.enabled=true", "listing-guard.console.mode=workspace",
        "listing-guard.console.default-locale=vi", "listing-guard.app.quick-check.enabled=true", "listing-guard.phrase-screening.enabled=true",
        "listing-guard.phrase-screening.max-phrases-per-day=100000000", "listing-guard.workspace.assets.enabled=true", "listing-guard.ai.sidecar.base-url=",
        "listing-guard.workspace.design-check.enabled=true", "listing-guard.trademark.noise-reduction.enabled=true"})
@Import(NoiseReductionAuditIntegrationTest.Words.class)
class OrdinaryWordsSurfacesIntegrationTest extends QueueBase {

    private static final String FOLDER = ImageTextFixtures.folder();
    /** The same invented words as the list the Words bean holds. */
    private static final Set<String> NOISE_WORDS = Set.of("garden", "meadow");
    /** Words of the shipped lists that the invented catalog registers. */
    private static final List<String> ORDINARY_MARKS = List.of("Love", "Sun", "Camp", "Life", "Good", "Vibes", "Tea", "Jar", "Wild", "Retro", "Coffee",
            "Vintage", "Free");
    private static final String DESCRIPTION = "love sun camp life good vibes tea jar wild retro coffee vintage free";

    @DynamicPropertySource
    static void settings(DynamicPropertyRegistry registry) throws IOException {
        registry.add("listing-guard.workspace.assets.directory", () -> FOLDER);
        String shipped = new ClassPathResource("rulesets/trademark-risk-2026-12i.yaml").getContentAsString(StandardCharsets.UTF_8);
        Path file = Files.createTempFile("ordinary-ruleset", ".yaml");
        Files.writeString(file, shipped.replace(TrademarkRulesetLoader.parse(shipped).noise().listSha256(), NoiseReduction.sha256Of(NOISE_WORDS)));
        registry.add("listing-guard.trademark.noise-reduction.ruleset", () -> file.toUri().toString());
    }

    @Autowired
    private ObjectMapper json;

    private void serveWords() {
        List<String> marks = new ArrayList<>(ORDINARY_MARKS);
        marks.add("Happy Days");
        marks.add("Be Kind");
        marks.add("Zorvex");
        serve("ordinary", marks.toArray(String[]::new));
    }

    private JsonNode data(ConsoleAccount who, AbstractMockHttpServletRequestBuilder<?> request) throws Exception {
        nextRequest();
        MockHttpServletResponse response = mvc.perform(request.with(signedIn(userOf(who))).with(csrf().asHeader())).andReturn().getResponse();
        String body = response.getContentAsString(StandardCharsets.UTF_8);
        assertThat(response.getStatus()).as(body).isEqualTo(200);
        return json.readTree(body).path("data");
    }

    private JsonNode send(ConsoleAccount who, String path, Object body) throws Exception {
        var request = post(path);
        if (body != null) {
            request.contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body));
        }
        return data(who, request);
    }

    private static Map<String, JsonNode> rowsByPhrase(JsonNode result) {
        Map<String, JsonNode> rows = new LinkedHashMap<>();
        for (JsonNode group : result.path("groups")) {
            group.path("rows").forEach(row -> rows.put(group.path("code").asText() + " " + row.path("phrase").asText(), row));
        }
        return rows;
    }

    @Test
    void theKeywordCheckGivesOrdinaryWordsTheirLevelAndSaysWhyInBothLanguages() throws Exception {
        World w = world();
        serveWords();
        Map<String, String> body = Map.of("data", "love\nbe kind\nhappy days\nzorvex mug\n", "marketplace", "ETSY", "productType", "");

        Map<String, JsonNode> rows = rowsByPhrase(send(w.seller(), "/app-api/check/keywords", body));

        // one ordinary word, and a phrase with one word that carries meaning: information only
        assertThat(rows.keySet()).containsExactlyInAnyOrder("CLEAR love", "CLEAR be kind", "REVIEW happy days", "BLOCK zorvex mug");
        assertThat(rows.get("REVIEW happy days").path("reason").asText()).contains("Happy Days", "gồm toàn từ thường");

        JsonNode english = data(w.seller(), post("/app-api/check/keywords").cookie(new Cookie(ConsoleLocaleResolver.COOKIE, "en"))
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body)));
        assertThat(rowsByPhrase(english).get("REVIEW happy days").path("reason").asText()).contains("Happy Days", "ordinary words");
    }

    @Test
    void theDesignCheckGivesAWordThatIsTheWholeTextAndAPhraseTheirLevels() throws Exception {
        World w = world();
        ConsoleAccount designer = console.saveAndFlush(new ConsoleAccount("dz-" + UUID.randomUUID() + "@example.test", w.client(), ConsoleRole.MEMBER));
        projectStore.putMember(w.client(), w.alpha().id(), designer.getId(), ProjectRole.DESIGNER, null);
        serveWords();
        JsonNode sent = data(designer, multipart("/app-api/design-checks").file(new MockMultipartFile("file", "a.png", "image/png",
                ImageTextFixtures.picture(Color.RED))).param("project", w.alpha().id().toString()).param("name", "Word mug").param("marketplace", "ETSY"));
        String design = "/app-api/design-checks/" + sent.path("id").asText();

        assertThat(send(designer, design + "/confirm", Map.of("text", "Love")).path("outcome").asText()).isEqualTo("DONE");
        JsonNode word = data(designer, get(design));
        assertThat(word.path("level").asText()).isEqualTo("WATCH");
        assertThat(word.toString()).contains("toàn bộ chữ in");

        assertThat(send(designer, design + "/confirm", Map.of("text", "Happy Days")).path("outcome").asText()).isEqualTo("DONE");
        JsonNode phrase = data(designer, get(design));
        assertThat(phrase.path("level").asText()).isEqualTo("WATCH");
        assertThat(phrase.toString()).contains("gồm toàn từ thường");
    }

    @Test
    void theCheckBeforeAnImportCapsTheInformationItemsAndSaysHowManyThereAre() throws Exception {
        World w = world();
        serveWords();
        String data = "SKU\tTitle\tDescription\tTags\tPrice\tQuantity\tCategory\tWho made\tWhen made\n"
                + "OW-1\tHappy Days Zorvex mug\t" + DESCRIPTION + "\tgift\t19.99\t5\tMugs\ti_did\tmade_to_order\n";

        JsonNode findings = send(w.seller(), "/app-api/check/listings/scan", Map.of("data", data, "marketplace", "ETSY", "productType", ""))
                .path("rows").get(0).path("findings");

        List<JsonNode> trademark = new ArrayList<>();
        findings.forEach(finding -> {
            if (finding.path("pack").asText().equals("trademark-risk")) {
                trademark.add(finding);
            }
        });
        assertThat(trademark).filteredOn(f -> f.path("message").asText().contains("gồm toàn từ thường"))
                .extracting(f -> f.path("level").asText() + " " + f.path("field").asText()).containsExactly("medium title");
        assertThat(trademark).filteredOn(f -> f.path("level").asText().equals("high")).extracting(f -> f.path("message").asText())
                .anyMatch(message -> message.contains("Zorvex"));
        List<JsonNode> information = trademark.stream()
                .filter(f -> f.path("level").asText().equals("low") && !f.path("ruleId").asText().equals(InformationFindings.TOTAL_RULE))
                .collect(Collectors.toList());
        assertThat(information).hasSize(10).allSatisfy(f -> assertThat(f.path("message").asText()).contains("chỉ là một từ thường"));
        assertThat(trademark).filteredOn(f -> f.path("ruleId").asText().equals(InformationFindings.TOTAL_RULE)).singleElement()
                .satisfies(total -> assertThat(total.path("message").asText()).startsWith("13 kết quả từ catalog"));
    }

    @Test
    void thePreviewOfABulkChangeSaysWhyAFindingItWouldBringIsLower() throws Exception {
        Marked m = marked();
        World w = m.w();
        serveWords();
        Group group = markGroup(w.lead(), w);
        Map<String, Object> change = new LinkedHashMap<>(Map.of("project", w.alpha().id().toString(), "kind", group.kind().name(), "key", group.key(),
                "scope", "all", "operation", "REPLACE", "find", MARK, "replacement", "Happy Days", "wholeWord", true, "ignoreCase", true));
        change.put("where", "cells");
        JsonNode started = send(w.lead(), "/app-api/bulk-fix/preview", change);
        assertThat(started.path("outcome").asText()).isEqualTo("STARTED");
        String token = started.path("token").asText();
        nextRequest();
        previews.await(previews.find(actorOf(w.lead()), UUID.fromString(token)).orElseThrow(), Duration.ofSeconds(60));

        JsonNode preview = data(w.lead(), get("/app-api/bulk-fix/preview/" + token));

        assertThat(preview.path("state").asText()).isEqualTo(PreviewJobs.State.DONE.name());
        Set<String> messages = new LinkedHashSet<>();
        preview.path("sets").forEach(set -> set.path("rows").forEach(row -> row.path("fresh").forEach(line -> messages.add(line.path("message").asText()))));
        assertThat(messages).anyMatch(message -> message.contains("Happy Days") && message.contains("gồm toàn từ thường"));
    }

    @Autowired TrademarkCheckService trademarkChecks;
    @Autowired TrademarkRetentionCleanup retention;

    @Test
    void compactAndFullChecksGiveTheSamePageAndOnlyTheOldListingCheckExpiresEarly() {
        World w = world();
        serveWords();
        Listing listing = etsyListing(w, w.seller(), w.alphaShop(), "OW-3", "Happy Days Zorvex mug", DESCRIPTION, "gift");
        var input = new CheckRequest("ETSY", listing.fields());
        var scope = new AppEvidence(listing.id(), "old", mark -> false, mark -> false, ListingAuditor::loweredToInformation);
        var old = trademarkChecks.checkApp(w.client(), w.alpha().id(), input, null, null, null, scope);
        var full = trademarkChecks.checkListing(w.client(), w.alpha().id(), input, null, null);
        assertThat(old.result().checkId()).isNotEqualTo(full.checkId());
        assertThat(old.result().riskLevel()).isEqualTo(full.riskLevel());
        assertThat(old.omitted()).isPositive();
        assertThat(old.result().findings().stream().filter(f -> f.risk() != RiskLevel.LOW).toList())
                .isEqualTo(full.findings().stream().filter(f -> f.risk() != RiskLevel.LOW).toList());
        var info = full.findings().stream().filter(f -> f.risk() == RiskLevel.LOW && f.riskAdjustments().stream()
                .anyMatch(adj -> ListingAuditor.loweredToInformation(adj.reason()))).toList();
        assertThat(old.result().findings().stream().filter(f -> f.risk() == RiskLevel.LOW).toList()).isEqualTo(info.stream().limit(10).toList());
        assertThat(old.omitted() + 10).isEqualTo(info.size());
        jdbc.update("UPDATE trademark_check SET created_at = now() - interval '6 days' WHERE id IN (?, ?)", old.result().checkId(), full.checkId());
        retention.runOnce();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM trademark_check WHERE id = ?", Integer.class, old.result().checkId())).isOne();
        audit();
        jdbc.update("UPDATE trademark_check SET created_at = now() - interval '8 days' WHERE id IN (?, ?)", old.result().checkId(), full.checkId());
        retention.runOnce();
        assertThat(jdbc.queryForList("SELECT id FROM trademark_check WHERE id IN (?, ?)", UUID.class, old.result().checkId(), full.checkId()))
                .containsExactly(full.checkId());
        assertThat(findingsOf(listing)).filteredOn(f -> "info".equals(f.get("level")) && f.get("mark") != null)
                .extracting(f -> f.get("mark")).containsExactlyInAnyOrderElementsOf(info.stream().limit(10).map(f -> (Object) f.mark()).toList());
    }

    @Test
    void theAuditKeepsTenExamplesAndOneTotalOfTheInformationFindings() {
        World w = world();
        serveWords();
        Listing listing = etsyListing(w, w.seller(), w.alphaShop(), "OW-2", "Happy Days Zorvex mug", DESCRIPTION, "gift");

        audit();

        List<Map<String, Object>> findings = findingsOf(listing);
        assertThat(findings).filteredOn(f -> "info".equals(f.get("level")) && f.get("mark") != null).hasSize(10);
        assertThat(findings).filteredOn(f -> InformationFindings.TOTAL_RULE.equals(f.get("rule_id"))).singleElement()
                .satisfies(total -> assertThat(total).containsEntry("level", "info").containsEntry("field", null).containsEntry("mark", null));
        assertThat(findings).filteredOn(f -> "Happy Days".equals(f.get("mark"))).singleElement()
                .satisfies(f -> assertThat(f).containsEntry("level", "medium"));
        assertThat(findings).filteredOn(f -> "Zorvex".equals(f.get("mark"))).singleElement().satisfies(f -> assertThat(f).containsEntry("level", "high"));
    }
}
