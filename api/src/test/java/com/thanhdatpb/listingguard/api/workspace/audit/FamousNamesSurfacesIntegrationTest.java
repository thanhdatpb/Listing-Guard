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
 * ADR-138 on every surface that checks words: the keyword check, the design check, the check before an import, the preview of a bulk change and the audit of a
 * listing treat a famous name as "Cần sửa ngay", also when the catalog does not have it. The ruleset is trademark-risk-2026-12k with noise reduction on.
 */
@TestPropertySource(properties = {"listing-guard.app.nav.enabled=true", "listing-guard.app.web.enabled=true", "listing-guard.console.mode=workspace",
        "listing-guard.console.default-locale=vi", "listing-guard.app.quick-check.enabled=true", "listing-guard.phrase-screening.enabled=true",
        "listing-guard.phrase-screening.max-phrases-per-day=100000000", "listing-guard.workspace.assets.enabled=true", "listing-guard.ai.sidecar.base-url=",
        "listing-guard.workspace.design-check.enabled=true", "listing-guard.trademark.noise-reduction.enabled=true"})
@Import(NoiseReductionAuditIntegrationTest.Words.class)
class FamousNamesSurfacesIntegrationTest extends QueueBase {

    private static final String FOLDER = ImageTextFixtures.folder();
    /** The same invented words as the list the Words bean holds. */
    private static final Set<String> NOISE_WORDS = Set.of("garden", "meadow");

    @DynamicPropertySource
    static void settings(DynamicPropertyRegistry registry) throws IOException {
        registry.add("listing-guard.workspace.assets.directory", () -> FOLDER);
        String shipped = new ClassPathResource("rulesets/trademark-risk-2026-12k.yaml").getContentAsString(StandardCharsets.UTF_8);
        Path file = Files.createTempFile("famous-ruleset", ".yaml");
        Files.writeString(file, shipped.replace(TrademarkRulesetLoader.parse(shipped).noise().listSha256(), NoiseReduction.sha256Of(NOISE_WORDS)));
        registry.add("listing-guard.trademark.noise-reduction.ruleset", () -> file.toUri().toString());
    }

    @Autowired
    private ObjectMapper json;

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
    void theKeywordCheckStopsAFamousNameAndSaysInBothLanguagesWhyASharedNameIsLower() throws Exception {
        World w = world();
        serve("famous", "Zorvex");
        Map<String, String> body = Map.of("data", "star wars\nbatman mug\npuma jungle\n", "marketplace", "ETSY", "productType", "");

        Map<String, JsonNode> rows = rowsByPhrase(send(w.seller(), "/app-api/check/keywords", body));

        assertThat(rows.keySet()).containsExactlyInAnyOrder("BLOCK star wars", "BLOCK batman mug", "REVIEW puma jungle");
        assertThat(rows.get("BLOCK star wars").path("match").asText()).contains("Star Wars", "tên nổi tiếng").doesNotContain("đăng ký");
        assertThat(rows.get("BLOCK star wars").path("reason").asText()).contains("Tên nổi tiếng");
        assertThat(rows.get("REVIEW puma jungle").path("reason").asText()).contains("Puma", "nghĩa khác");

        JsonNode english = data(w.seller(), post("/app-api/check/keywords").cookie(new Cookie(ConsoleLocaleResolver.COOKIE, "en"))
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body)));
        assertThat(rowsByPhrase(english).get("REVIEW puma jungle").path("reason").asText()).contains("Puma", "another sense");
    }

    @Test
    void theDesignCheckStopsAFamousNameOfAPrintedText() throws Exception {
        World w = world();
        ConsoleAccount designer = console.saveAndFlush(new ConsoleAccount("dz-" + UUID.randomUUID() + "@example.test", w.client(), ConsoleRole.MEMBER));
        projectStore.putMember(w.client(), w.alpha().id(), designer.getId(), ProjectRole.DESIGNER, null);
        serve("famous", "Zorvex");
        JsonNode sent = data(designer, multipart("/app-api/design-checks").file(new MockMultipartFile("file", "a.png", "image/png",
                ImageTextFixtures.picture(Color.BLUE))).param("project", w.alpha().id().toString()).param("name", "Saga mug").param("marketplace", "ETSY"));
        String design = "/app-api/design-checks/" + sent.path("id").asText();

        assertThat(send(designer, design + "/confirm", Map.of("text", "Star Wars")).path("outcome").asText()).isEqualTo("DONE");

        JsonNode result = data(designer, get(design));
        assertThat(result.path("level").asText()).isEqualTo("FIX");
        assertThat(result.toString()).contains("Star Wars", "tên nổi tiếng");
    }

    @Test
    void theCheckBeforeAnImportStopsAFamousNameInTheTitle() throws Exception {
        World w = world();
        serve("famous", "Zorvex");
        String data = "SKU\tTitle\tDescription\tTags\tPrice\tQuantity\tCategory\tWho made\tWhen made\n"
                + "FN-1\tBatman mug\tA gift\tgift\t19.99\t5\tMugs\ti_did\tmade_to_order\n";

        JsonNode findings = send(w.seller(), "/app-api/check/listings/scan", Map.of("data", data, "marketplace", "ETSY", "productType", ""))
                .path("rows").get(0).path("findings");

        List<String> high = new ArrayList<>();
        findings.forEach(finding -> {
            if (finding.path("pack").asText().equals("trademark-risk") && finding.path("level").asText().equals("high")) {
                high.add(finding.path("message").asText());
            }
        });
        assertThat(high).anyMatch(message -> message.contains("Batman") && message.contains("nổi tiếng"));
    }

    @Test
    void thePreviewOfABulkChangeShowsTheFamousNameItWouldBring() throws Exception {
        Marked m = marked();
        World w = m.w();
        serve("famous", "Zorvex");
        Group group = markGroup(w.lead(), w);
        Map<String, Object> change = new LinkedHashMap<>(Map.of("project", w.alpha().id().toString(), "kind", group.kind().name(), "key", group.key(),
                "scope", "all", "operation", "REPLACE", "find", MARK, "replacement", "Star Wars", "wholeWord", true, "ignoreCase", true));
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
        assertThat(messages).anyMatch(message -> message.contains("Star Wars") && message.contains("tên nổi tiếng"));
    }

    @Test
    void theAuditOfAListingStopsAFamousNameOfAnotherClassAndOfOrdinaryWords() {
        World w = world();
        serve("famous", "Zorvex");
        Listing listing = etsyListing(w, w.seller(), w.alphaShop(), "FN-2", "Stranger Things Mug", "A mug for a fan", "gift");

        audit();

        List<Map<String, Object>> findings = findingsOf(listing);
        assertThat(findings).filteredOn(f -> "Stranger Things".equals(f.get("mark"))).singleElement()
                .satisfies(f -> assertThat(f).containsEntry("level", "high"));
    }
}
