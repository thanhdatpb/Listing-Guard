package com.thanhdatpb.listingguard.api.workspace.audit;

import static com.thanhdatpb.listingguard.api.console.ConsoleTestSupport.signedIn;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.thanhdatpb.listingguard.api.check.CheckRequest;
import com.thanhdatpb.listingguard.api.console.ConsoleAccount;
import com.thanhdatpb.listingguard.api.console.ConsoleUser;
import com.thanhdatpb.listingguard.api.trademark.TrademarkCheckService;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.SellerAccount;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ExportFormat;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.Marketplace;
import com.thanhdatpb.listingguard.trademark.config.NoiseReduction;
import com.thanhdatpb.listingguard.trademark.config.TrademarkRulesetLoader;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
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
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;

/**
 * One made-up listing gets the same trademark level through the API, the paste page, the re-audit and an import: the classes of its product come from
 * the product type, the category and the title on every one of them (ADR-134, amended). The mark is made up and registered in class 25; a mug is class 21.
 */
@TestPropertySource(properties = {"listing-guard.app.nav.enabled=true", "listing-guard.app.web.enabled=true", "listing-guard.console.mode=workspace",
        "listing-guard.app.quick-check.enabled=true", "listing-guard.trademark.noise-reduction.enabled=true"})
@Import(NoiseReductionAuditIntegrationTest.Words.class)
class ProductClassesEverySurfaceIntegrationTest extends ProjectAlertsBase {

    private static final String MARK = "Garden of the Meadow";
    private static final String DESCRIPTION = "A plain description.";
    private static final String HIGH = "HIGH";
    private static final String LOW = "LOW";

    @DynamicPropertySource
    static void ruleset(DynamicPropertyRegistry registry) throws IOException {
        Set<String> words = new LinkedHashSet<>(List.of("garden", "meadow"));
        String shipped = new ClassPathResource("rulesets/trademark-risk-2026-12m.yaml").getContentAsString(StandardCharsets.UTF_8);
        Path file = Files.createTempFile("noise-ruleset", ".yaml");
        Files.writeString(file, shipped.replace(TrademarkRulesetLoader.parse(shipped).noise().listSha256(), NoiseReduction.sha256Of(words)));
        registry.add("listing-guard.trademark.noise-reduction.ruleset", () -> file.toUri().toString());
    }

    @Autowired
    private MockMvc mvc;
    @Autowired
    private ObjectMapper json;
    @Autowired
    private TrademarkCheckService trademarks;

    private record Surfaces(World w, String key, SellerAccount amazon) {
    }

    private int imports;

    private Surfaces surfaces() {
        serveCatalog(List.of(MARK), List.of());
        World w = world();
        String key = provisioning.createKey(w.client(), "surfaces", 5).secret();
        SellerAccount amazon = accounts.create(w.client(), Marketplace.AMAZON, "Amazon Shop", null, ExportFormat.XLSM, w.alpha().id(), null);
        return new Surfaces(w, key, amazon);
    }

    private static ConsoleUser userOf(ConsoleAccount account) {
        return new ConsoleUser(account.getEmail(), account.getClientId());
    }

    private JsonNode answer(AbstractMockHttpServletRequestBuilder<?> request) throws Exception {
        org.springframework.web.context.request.RequestContextHolder.resetRequestAttributes();
        MockHttpServletResponse response = mvc.perform(request).andReturn().getResponse();
        String body = response.getContentAsString(StandardCharsets.UTF_8);
        assertThat(response.getStatus()).as(body).isEqualTo(200);
        return json.readTree(body);
    }

    private ObjectNode etsy(String title, String category) {
        ObjectNode fields = fields(title, DESCRIPTION, "gift");
        if (category == null) {
            fields.remove("category");
        } else {
            fields.put("category", category);
        }
        return fields;
    }

    private ObjectNode amazon(String title, String productType) {
        ObjectNode fields = json.createObjectNode().put("title", title).put("description", DESCRIPTION);
        if (productType != null) {
            fields.put("product_type", productType);
        }
        return fields;
    }

    /** The Amazon flat file with every column its adapter asks for. */
    private static String amazonFile(ObjectNode listing) {
        return "item_sku\titem_name\tbrand_name\tbullet_point1\tbullet_point2\tbullet_point3\tbullet_point4\tbullet_point5\tproduct_description\t"
                + "standard_price\tquantity\tgeneric_keywords\tfeed_product_type\tparentage\tparent_sku\nS-1\t" + listing.path("title").asText()
                + "\t\t\t\t\t\t\t" + DESCRIPTION + "\t12.50\t5\t\t" + listing.path("product_type").asText("") + "\t\t\n";
    }

    private JsonNode apiCheck(Surfaces s, String marketplace, ObjectNode listing, String productType) throws Exception {
        ObjectNode request = json.createObjectNode().put("marketplace", marketplace);
        request.set("listing", listing);
        if (productType != null) {
            request.put("product_type", productType);
        }
        return answer(post("/api/v1/trademark-checks").header("X-API-Key", s.key()).contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(request)));
    }

    private String api(Surfaces s, String marketplace, ObjectNode listing, String productType) throws Exception {
        for (JsonNode finding : apiCheck(s, marketplace, listing, productType).path("findings")) {
            if (MARK.equalsIgnoreCase(finding.path("mark").asText())) {
                return finding.path("risk").asText();
            }
        }
        return LOW;
    }

    private static String level(String word) {
        return switch (word.toLowerCase(java.util.Locale.ROOT)) {
            case "high", "error" -> HIGH;
            case "medium", "warning" -> "MEDIUM";
            default -> LOW;
        };
    }

    /** The level the paste page and the re-audit show for the made-up mark: they list only what is above information. */
    private static String shown(JsonNode findings) {
        for (JsonNode finding : findings) {
            if (finding.toString().toLowerCase(java.util.Locale.ROOT).contains(MARK.toLowerCase(java.util.Locale.ROOT))) {
                return level(finding.path("level").asText());
            }
        }
        return LOW;
    }

    private String paste(Surfaces s, String marketplace, ObjectNode listing, String productType) throws Exception {
        String data = marketplace.equals("ETSY")
                ? "SKU\tTitle\tDescription\tTags\tPrice\tQuantity\tCategory\tWho made\tWhen made\nS-1\t" + listing.path("title").asText() + "\t" + DESCRIPTION
                        + "\tgift\t19.99\t5\t" + listing.path("category").asText("") + "\ti_did\tmade_to_order\n"
                : amazonFile(listing);
        ConsoleUser seller = userOf(s.w().sellerA());
        JsonNode rows = answer(post("/app-api/check/listings/scan").with(signedIn(seller)).with(csrf().asHeader()).contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(java.util.Map.of("data", data, "marketplace", marketplace, "productType", productType == null ? "" : productType))))
                .path("data").path("rows");
        assertThat(rows).as("the pasted row was read").hasSize(1);
        return shown(rows.get(0).path("findings"));
    }

    private String reaudit(Surfaces s, String marketplace, ObjectNode listing) throws Exception {
        // the Etsy listings export has no category column
        String file = marketplace.equals("ETSY")
                ? "SKU,TITLE,DESCRIPTION,PRICE,QUANTITY,TAGS,MATERIALS\nS-1," + listing.path("title").asText() + "," + DESCRIPTION + ",19.99,5,gift,clay\n"
                : amazonFile(listing);
        var upload = multipart("/app-api/check/reaudit/run").file(new MockMultipartFile("file", "export.csv", "text/csv", file.getBytes(StandardCharsets.UTF_8)));
        upload.param("marketplace", marketplace).param("account", "Shop " + java.util.UUID.randomUUID());
        JsonNode done = answer(upload.with(signedIn(userOf(s.w().sellerA()))).with(csrf().asHeader())).path("data");
        assertThat(done.path("result").path("rowsChecked").asInt()).as(done.toString()).isEqualTo(1);
        var risks = json.createArrayNode();
        for (String bucket : List.of("newRisks", "knownRisks", "weakMatches")) {
            done.path("result").path(bucket).forEach(risks::add);
        }
        return shown(risks);
    }

    private String imported(Surfaces s, String marketplace, ObjectNode listing) {
        SellerAccount shop = marketplace.equals("ETSY") ? s.w().shopA() : s.amazon();
        Listing stored = insert(s.w().team(), shop, etsyTemplate(s.w().team(), shop), "S-" + ++imports, listing, s.w().sellerA().getId());
        audit();
        return findingsOf(stored).stream().filter(finding -> MARK.equalsIgnoreCase((String) finding.get("mark")))
                .map(finding -> level((String) finding.get("level"))).findFirst().orElse(LOW);
    }

    @Test
    void anEtsyListingHasOneLevelOnEverySurfaceWithAndWithoutACategory() throws Exception {
        Surfaces s = surfaces();
        // no category and no product named in the title: nothing says what the product is, so nothing is lowered
        ObjectNode unknown = etsy(MARK + " gift", null);
        assertThat(List.of(api(s, "ETSY", unknown, null), paste(s, "ETSY", unknown, null), reaudit(s, "ETSY", unknown), imported(s, "ETSY", unknown)))
                .containsOnly(HIGH);
        // the one product the title names
        ObjectNode named = etsy(MARK + " mug", null);
        assertThat(List.of(api(s, "ETSY", named, null), paste(s, "ETSY", named, null), reaudit(s, "ETSY", named), imported(s, "ETSY", named)))
                .containsOnly(LOW);
        // the category; the re-audit reads the Etsy export, which has no such column
        ObjectNode filed = etsy(MARK + " gift", "Mugs");
        assertThat(List.of(api(s, "ETSY", filed, null), paste(s, "ETSY", filed, null), imported(s, "ETSY", filed))).containsOnly(LOW);
        // the classes are part of the analysis version, so an answer stored without them is not reused
        assertThat(apiCheck(s, "ETSY", filed, null).path("analysisVersion").asText())
                .isNotEqualTo(apiCheck(s, "ETSY", unknown, null).path("analysisVersion").asText());
        // a product the person chose wins over the category
        assertThat(List.of(api(s, "ETSY", filed, "apparel"), paste(s, "ETSY", filed, "apparel"))).containsOnly(HIGH);
        // the check of a rewrite stores nothing and reads the classes too
        assertThat(trademarks.evaluate(s.w().client(), new CheckRequest("ETSY", filed)).findings()).extracting(finding -> finding.risk().name())
                .containsOnly(LOW);
    }

    @Test
    void anAmazonListingHasOneLevelOnEverySurfaceWithAndWithoutAProductType() throws Exception {
        Surfaces s = surfaces();
        ObjectNode unknown = amazon(MARK + " gift", null);
        assertThat(List.of(api(s, "AMAZON", unknown, null), paste(s, "AMAZON", unknown, null), reaudit(s, "AMAZON", unknown),
                imported(s, "AMAZON", unknown))).containsOnly(HIGH);
        ObjectNode typed = amazon(MARK + " gift", "MUG");
        assertThat(List.of(api(s, "AMAZON", typed, null), paste(s, "AMAZON", typed, null), reaudit(s, "AMAZON", typed), imported(s, "AMAZON", typed)))
                .containsOnly(LOW);
    }
}
