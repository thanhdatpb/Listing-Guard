package com.thanhdatpb.listingguard.api.workspace.audit;

import static com.thanhdatpb.listingguard.api.console.ConsoleTestSupport.signedIn;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.thanhdatpb.listingguard.api.console.ConsoleAccount;
import com.thanhdatpb.listingguard.api.console.ConsoleRole;
import com.thanhdatpb.listingguard.api.console.ConsoleUser;
import com.thanhdatpb.listingguard.api.perf.CountingDataSourceConfig;
import com.thanhdatpb.listingguard.api.perf.QueryCounter;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.ProjectRole;
import com.thanhdatpb.listingguard.trademark.config.NoiseReduction;
import com.thanhdatpb.listingguard.trademark.config.TrademarkRulesetLoader;
import java.awt.Color;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.core.io.ClassPathResource;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;

/**
 * ADR-134: the classes of the product reach the panel of a listing and the words of a design with a chosen product. The ruleset is the shipped
 * {@code 2026-12j} with the invented word list of {@link NoiseReductionAuditIntegrationTest}; the mark is made up and registered in class 25.
 */
@TestPropertySource(properties = {
        "listing-guard.workspace.rule-profiles.enabled=true",
        "listing-guard.trademark.noise-reduction.enabled=true",
        "listing-guard.app.nav.enabled=true",
        "listing-guard.app.web.enabled=true",
        "listing-guard.console.mode=workspace",
        "listing-guard.workspace.assets.enabled=true",
        "listing-guard.ai.sidecar.base-url=",
        "listing-guard.workspace.design-check.enabled=true",
        "listing-guard.workspace.families.enabled=true",
        "listing-guard.workspace.listing-page.enabled=true"
})
@Import({NoiseReductionAuditIntegrationTest.Words.class, CountingDataSourceConfig.class})
class ProductClassesSurfacesIntegrationTest extends ProjectAlertsBase {

    private static final String MARK = "Garden of the Meadow";
    private static final String LIST = "/app-api/design-checks";
    private static final String FOLDER = ImageTextFixtures.folder();

    @DynamicPropertySource
    static void rulesetAndFiles(DynamicPropertyRegistry registry) throws IOException {
        Set<String> words = new LinkedHashSet<>(List.of("garden", "meadow"));
        String shipped = new ClassPathResource("rulesets/trademark-risk-2026-12j.yaml").getContentAsString(StandardCharsets.UTF_8);
        Path file = Files.createTempFile("noise-ruleset", ".yaml");
        Files.writeString(file, shipped.replace(TrademarkRulesetLoader.parse(shipped).noise().listSha256(), NoiseReduction.sha256Of(words)));
        registry.add("listing-guard.trademark.noise-reduction.ruleset", () -> file.toUri().toString());
        registry.add("listing-guard.workspace.assets.directory", () -> FOLDER);
    }

    @Autowired
    private MockMvc mvc;
    @Autowired
    private ObjectMapper json;

    private JsonNode data(ConsoleAccount who, AbstractMockHttpServletRequestBuilder<?> request) throws Exception {
        org.springframework.web.context.request.RequestContextHolder.resetRequestAttributes();
        MockHttpServletResponse response = mvc.perform(request.with(signedIn(new ConsoleUser(who.getEmail(), who.getClientId()))).with(csrf().asHeader()))
                .andReturn().getResponse();
        String body = response.getContentAsString(StandardCharsets.UTF_8);
        assertThat(response.getStatus()).as(body).isEqualTo(200);
        return json.readTree(body).path("data");
    }

    private Listing inCategory(World w, String sku, String category) {
        ObjectNode fields = fields(MARK + " gift", "A plain description.");
        fields.put("category", category);
        Listing listing = insert(w.team(), w.shopA(), w.templateA(), sku, fields, w.sellerA().getId());
        jdbc.update("UPDATE workspace_listing SET status = 'LIVE' WHERE id = ?", listing.id());
        return listings.find(w.client(), listing.id()).orElseThrow();
    }

    private String levelOfMark(Listing listing) {
        return findingsOf(listing).stream().filter(f -> MARK.equalsIgnoreCase((String) f.get("mark")))
                .map(f -> (String) f.get("level")).findFirst().orElse(null);
    }

    private JsonNode panel(ConsoleAccount who, Listing listing) throws Exception {
        return data(who, get("/app-api/listings/" + listing.id() + "/findings/" + listing.id()));
    }

    @Test
    void theCategoryOfAnEtsyListingGivesItsClassesAndThePanelSaysWhereTheyCameFrom() throws Exception {
        World w = world();
        serveCatalog(List.of(MARK), List.of());
        Listing shirt = inCategory(w, "S-1", "Clothing > Shirts & Tees > T-shirts");
        Listing mug = inCategory(w, "S-2", "Home & Living > Kitchen & Dining > Drink & Barware > Mugs");
        audit();

        // a phrase of four ordinary words: high where the mark shares the class of the product, information where it does not
        assertThat(levelOfMark(shirt)).isEqualTo("high");
        assertThat(levelOfMark(mug)).isEqualTo("info");
        assertThat(panel(w.sellerA(), shirt).path("classes").asText()).isEqualTo("Nhóm Nice của listing này: 25, theo category của listing");
        assertThat(panel(w.sellerA(), mug).path("classes").asText()).isEqualTo("Nhóm Nice của listing này: 21, theo category của listing");

        QueryCounter.Counted<JsonNode> counted = QueryCounter.count(() -> panel(w.sellerA(), shirt));
        System.out.println("query budget, the findings of a row: " + counted.count() + " statements");
        assertThat(counted.count()).as("statements of the findings of a row%n%s", counted.describe()).isLessThanOrEqualTo(15);
    }

    @Test
    void aChosenProductGivesTheClassesOfADesignAndWithoutOneEveryClassCounts() throws Exception {
        serveCatalog(List.of(MARK), List.of());
        World w = world();
        ConsoleAccount designer = person(w.team(), "designer", ConsoleRole.MEMBER);
        projectStore.putMember(w.client(), w.alpha().id(), designer.getId(), ProjectRole.DESIGNER, null);

        List<String> codes = new ArrayList<>();
        data(designer, get(LIST)).path("products").forEach(product -> codes.add(product.path("code").asText()));
        assertThat(codes).contains("apparel", "mug", "bag").doesNotContain("doormat");

        JsonNode any = send(designer, w, "Any goods");
        assertThat(any.path("level").asText()).isEqualTo("FIX");
        assertThat(any.path("products").isNull()).isTrue();

        // only information is left of the mark: the design still waits for a person, because no machine read the picture
        JsonNode onMug = send(designer, w, "Mug art", "mug");
        assertThat(onMug.path("level").asText()).isEqualTo("WATCH");
        assertThat(onMug.path("products").asText()).startsWith("Sản phẩm: ");
        assertThat(jdbc.queryForList("SELECT products FROM workspace_design_check WHERE client_id = ? AND name = 'Mug art'", String.class, w.client()))
                .containsExactly("mug");

        JsonNode onBoth = send(designer, w, "Mug and shirt art", "mug", "apparel");
        assertThat(onBoth.path("level").asText()).as("the shirt shares the class").isEqualTo("FIX");
    }

    private JsonNode send(ConsoleAccount designer, World w, String name, String... products) throws Exception {
        var upload = multipart(LIST).file(new MockMultipartFile("file", "a.png", "image/png", ImageTextFixtures.picture(Color.MAGENTA)));
        upload.param("project", w.alpha().id().toString()).param("name", name).param("marketplace", "ETSY").param("text", MARK);
        for (String product : products) {
            upload.param("product", product);
        }
        String id = data(designer, upload).path("id").asText();
        return data(designer, get(LIST + "/" + id));
    }
}
