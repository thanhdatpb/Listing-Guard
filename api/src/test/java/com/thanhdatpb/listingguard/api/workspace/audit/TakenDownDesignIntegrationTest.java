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
import com.thanhdatpb.listingguard.api.perf.CountingDataSourceConfig;
import com.thanhdatpb.listingguard.api.perf.QueryCounter;
import com.thanhdatpb.listingguard.api.workspace.ListingStatusService;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.SellerAccount;
import com.thanhdatpb.listingguard.api.workspace.assets.ListingAssets;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.ProjectRole;
import com.thanhdatpb.listingguard.api.workspace.takedown.TakenDownDesigns;
import jakarta.servlet.http.Cookie;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;

/**
 * ADR-119, "Đã bị gỡ": a lead marks a listing or a design check, the same picture in another listing of the client blocks "ready to export", one that looks like it
 * is only shown, and each person sees of it what they may see. Every design is drawn here.
 */
@Import(CountingDataSourceConfig.class)
@TestPropertySource(properties = {"listing-guard.app.nav.enabled=true", "listing-guard.app.web.enabled=true", "listing-guard.console.mode=workspace",
        "listing-guard.workspace.assets.enabled=true", "listing-guard.workspace.design-check.enabled=true",
        "listing-guard.workspace.takedowns.enabled=true", "listing-guard.workspace.takedowns.auto-start=false"})
class TakenDownDesignIntegrationTest extends VariationsBase {

    private static final String FOLDER = ImageTextFixtures.folder();
    private static final String DAY = "2026-12-01";
    private static final String SAME = "Giống thiết kế đã bị gỡ ngày 01/12/2026";
    private static final String NEAR = "Gần giống thiết kế đã bị gỡ ngày 01/12/2026";

    @DynamicPropertySource
    static void directory(DynamicPropertyRegistry registry) {
        registry.add("listing-guard.workspace.assets.directory", () -> FOLDER);
    }

    @Autowired
    private ObjectMapper json;
    @Autowired
    private ListingAssets assets;
    @Autowired
    private TakenDownDesigns designs;
    @Autowired
    private ListingStatusService statusService;

    // ------------------------------------------------------------------ drawn designs

    /** A design of a dozen shapes, drawn at {@code scale} times 300 by 360 pixels: the same seed is the same design. */
    private static byte[] design(int seed, double scale) {
        BufferedImage image = new BufferedImage((int) (300 * scale), (int) (360 * scale), BufferedImage.TYPE_INT_RGB);
        Graphics2D g = image.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setColor(Color.WHITE);
        g.fillRect(0, 0, image.getWidth(), image.getHeight());
        g.scale(scale, scale);
        Random random = new Random(seed * 7919L);
        for (int i = 0; i < 12; i++) {
            g.setColor(new Color(random.nextInt(140), random.nextInt(140), random.nextInt(140)));
            int x = 20 + random.nextInt(180);
            int y = 20 + random.nextInt(240);
            int width = 20 + random.nextInt(80);
            int height = 15 + random.nextInt(70);
            if (random.nextBoolean()) {
                g.fillOval(x, y, width, height);
            } else {
                g.fillRect(x, y, width, height);
            }
        }
        g.dispose();
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            ImageIO.write(image, "png", out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    // ------------------------------------------------------------------ people and requests

    private ConsoleAccount designer(World w) {
        ConsoleAccount account = console.saveAndFlush(new ConsoleAccount("td-" + UUID.randomUUID() + "@example.test", w.client(), ConsoleRole.MEMBER));
        projectStore.putMember(w.client(), w.alpha().id(), account.getId(), ProjectRole.DESIGNER, null);
        return account;
    }

    private MockHttpServletResponse call(ConsoleAccount who, AbstractMockHttpServletRequestBuilder<?> request) throws Exception {
        org.springframework.web.context.request.RequestContextHolder.resetRequestAttributes();
        return mvc.perform(request.param("lang", "vi").cookie(new Cookie(ConsoleLocaleResolver.COOKIE, "vi")).with(signedIn(userOf(who))).with(csrf().asHeader()))
                .andReturn().getResponse();
    }

    private JsonNode data(ConsoleAccount who, AbstractMockHttpServletRequestBuilder<?> request) throws Exception {
        MockHttpServletResponse response = call(who, request);
        assertThat(response.getStatus()).isEqualTo(200);
        return json.readTree(response.getContentAsString(StandardCharsets.UTF_8)).path("data");
    }

    private JsonNode images(ConsoleAccount who, Listing listing) throws Exception {
        return data(who, get("/app-api/listings/" + listing.id() + "/images"));
    }

    private JsonNode check(ConsoleAccount who, String id) throws Exception {
        return data(who, get("/app-api/design-checks/" + id));
    }

    private static AbstractMockHttpServletRequestBuilder<?> takedown(String subject, String date, String more) {
        return post("/app-api/" + subject + "/takedowns").contentType(MediaType.APPLICATION_JSON)
                .content("{\"reason\":\"COPYRIGHT\",\"date\":\"" + date + "\"" + more + "}");
    }

    private void takeDown(ConsoleAccount who, String subject) throws Exception {
        assertThat(data(who, takedown(subject, DAY, "")).path("outcome").asText()).isEqualTo("DONE");
    }

    private static String of(Listing listing) {
        return "listings/" + listing.id();
    }

    private Listing listing(World w, SellerAccount shop, String sku, byte[] picture) {
        Listing listing = etsyListing(w, w.owner(), shop, sku, "Plain mug " + sku, "A plain mug.", "gift");
        if (picture != null) {
            assets.add(actorOf(w.owner()), listing.id(), ListingAssets.Kind.DESIGN, picture);
        }
        return listing;
    }

    private String add(World w, Listing listing, ListingAssets.Kind kind, byte[] picture) {
        return assets.add(actorOf(w.owner()), listing.id(), kind, picture).id().toString();
    }

    /** What is said beside each picture of the form, null where nothing is. */
    private List<String> elsewhere(ConsoleAccount who, Listing listing) throws Exception {
        List<String> said = new ArrayList<>();
        for (JsonNode item : images(who, listing).path("items")) {
            assertThat(item.has("elsewhere")).isTrue();
            said.add(item.path("elsewhere").textValue());
        }
        return said;
    }

    private String record(World w, Listing listing, String day, String... pictures) throws Exception {
        String more = pictures.length == 0 ? "" : ",\"pictures\":[\"" + String.join("\",\"", pictures) + "\"]";
        return data(w.lead(), takedown(of(listing), day, more)).path("outcome").asText();
    }

    /** The pictures the takedowns of a listing kept. */
    private List<String> kept(Listing listing) {
        return jdbc.queryForList("SELECT p.picture_id::text FROM workspace_takedown_picture p JOIN workspace_takedown t ON t.id = p.takedown_id WHERE t.listing_id = ?",
                String.class, listing.id());
    }

    private String upload(ConsoleAccount who, World w, byte[] picture) throws Exception {
        var request = multipart("/app-api/design-checks").file(new MockMultipartFile("file", "a.png", "image/png", picture));
        request.param("project", w.alpha().id().toString()).param("name", "A design").param("marketplace", "ETSY");
        return data(who, request).path("id").asText();
    }

    /** As the job: the listings a takedown changes something for are audited again, by the runs it asked for. */
    @Override
    protected void audit() {
        for (int i = 0; i < 1000 && designs.tellNext(); i++) {
            // one line a turn
        }
        super.audit();
    }

    /** Works the job until nothing is left: the database is shared, so pictures of other tests may be waiting. */
    private void hash() {
        for (int i = 0; i < 1000 && designs.hashNext(); i++) {
            // one picture a turn
        }
    }

    private ListingStatusService.Verdict verdict(World w, Listing listing) {
        return statusService.verdicts(w.client(), List.of(listing.id())).get(listing.id());
    }

    private int runs(World w) {
        return jdbc.queryForObject("SELECT count(*) FROM workspace_audit_run WHERE client_id = ?", Integer.class, w.client());
    }

    private List<Map<String, Object>> alike(Listing listing) {
        return jdbc.queryForList("SELECT rule_id, level, message FROM workspace_listing_finding WHERE listing_id = ? AND pack = 'taken-down-designs' ORDER BY position",
                listing.id());
    }

    // ------------------------------------------------------------------ the tests

    @Test
    void theSamePictureBlocksTheExportOneLikeItDoesNotAndTakingItBackEndsBoth() throws Exception {
        serve("takedown", "quorra vale");
        World w = world();
        Listing gone = listing(w, w.alphaShop(), "TD-1", design(1, 1));
        assets.add(actorOf(w.owner()), gone.id(), ListingAssets.Kind.MOCKUP, design(4, 1));
        Listing same = listing(w, w.betaShop(), "TD-2", design(1, 1));
        Listing smaller = listing(w, w.alphaShop(), "TD-3", design(1, 0.5));
        Listing other = listing(w, w.alphaShop(), "TD-4", design(2, 1));
        Listing mockup = listing(w, w.alphaShop(), "TD-5", design(4, 1));
        hash();
        audit();
        for (Listing listing : List.of(gone, same, smaller, other, mockup)) {
            assertThat(verdict(w, listing).blocks()).as(listing.sku()).isEmpty();
        }
        String before = jdbc.queryForObject("SELECT analysis_version FROM workspace_listing_audit WHERE listing_id = ?", String.class, other.id());

        takeDown(w.lead(), of(gone));

        assertThat(verdict(w, same).blocks()).as("until it is audited again").containsExactly(ListingStatusService.Block.UNCHECKED);
        assertThat(verdict(w, smaller).blocks()).containsExactly(ListingStatusService.Block.UNCHECKED);
        assertThat(verdict(w, other).blocks()).as("nothing changed for it").isEmpty();
        int runs = runs(w);
        audit();
        assertThat(runs(w)).as("a run for each of the two shops that hold such a picture").isEqualTo(runs + 2);
        assertThat(designs.tellNext()).as("once").isFalse();
        assertThat(alike(same)).singleElement().satisfies(f -> {
            assertThat(f).containsEntry("rule_id", "taken_down_same").containsEntry("level", "error").containsEntry("message", SAME);
        });
        assertThat(alike(gone)).as("it is not put up again as it was").singleElement().satisfies(f -> assertThat(f.get("rule_id")).isEqualTo("taken_down_same"));
        assertThat(alike(smaller)).singleElement().satisfies(f -> {
            assertThat(f).containsEntry("rule_id", "taken_down_near").containsEntry("level", "warning").containsEntry("message", NEAR);
        });
        assertThat(alike(other)).isEmpty();
        assertThat(alike(mockup)).as("a listing with designs is taken down by its designs, not by its mock-ups").isEmpty();
        assertThat(verdict(w, same).blocks()).containsExactly(ListingStatusService.Block.ERROR);
        assertThat(verdict(w, smaller).mayGo()).isTrue();
        assertThat(statusService.markReady(actorOf(w.owner()), List.of(same.id()), false, null)).singleElement()
                .satisfies(outcome -> assertThat(outcome.result()).isNotEqualTo(ListingStatusService.Result.MOVED));
        assertThat(jdbc.queryForObject("SELECT analysis_version FROM workspace_listing_audit WHERE listing_id = ?", String.class, other.id())).isEqualTo(before);

        // a listing that gets the picture later
        assets.add(actorOf(w.owner()), other.id(), ListingAssets.Kind.MOCKUP, design(1, 1));
        audit();
        assertThat(verdict(w, other).blocks()).containsExactly(ListingStatusService.Block.ERROR);

        String entry = images(w.lead(), gone).path("takedowns").path("entries").get(0).path("id").asText();
        var undo = "/app-api/" + of(gone) + "/takedowns/" + entry + "/undo";
        assertThat(data(w.lead(), post(undo)).path("outcome").asText()).isEqualTo("DONE");
        assertThat(data(w.lead(), post(undo)).path("outcome").asText()).as("only once").isEqualTo("REJECTED");
        audit();
        for (Listing listing : List.of(gone, same, smaller, other)) {
            assertThat(alike(listing)).as(listing.sku()).isEmpty();
            assertThat(verdict(w, listing).blocks()).as(listing.sku()).isEmpty();
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM workspace_takedown WHERE listing_id = ?", Integer.class, gone.id())).as("nothing is changed or removed").isEqualTo(2);
        JsonNode kept = images(w.lead(), gone).path("takedowns").path("entries");
        assertThat(kept).hasSize(1);
        assertThat(kept.get(0).path("facts").asText()).isEqualTo("Etsy · 01/12/2026 · Bản quyền");
        assertThat(kept.get(0).path("undone").asText()).contains(w.lead().getEmail());
    }

    @Test
    void aPictureHashedLaterIsComparedAndSaysSoUntilThen() throws Exception {
        World w = world();
        Listing gone = listing(w, w.alphaShop(), "TD-1", design(11, 1));
        takeDown(w.lead(), of(gone));
        Listing smaller = listing(w, w.alphaShop(), "TD-2", design(11, 0.5));
        audit();
        assertThat(alike(smaller)).isEmpty();
        JsonNode waiting = images(w.seller(), smaller).path("items").get(0).path("takenDown");
        assertThat(waiting.path("level").asText()).isEqualTo("WATCH");
        assertThat(waiting.path("message").asText()).isEqualTo("Hình này chưa được so với các thiết kế đã bị gỡ.");

        // the listing gives its picture up before the job came to it: another copy of it is read
        String copy = upload(w.owner(), w, design(11, 1));
        assets.remove(actorOf(w.owner()), gone.id(), assets.list(actorOf(w.owner()), gone.id()).get(0).id());
        hash();
        audit();

        assertThat(alike(smaller)).singleElement().satisfies(f -> assertThat(f.get("rule_id")).isEqualTo("taken_down_near"));
        JsonNode near = images(w.seller(), smaller).path("items").get(0).path("takenDown");
        assertThat(near.path("message").asText()).isEqualTo(NEAR);
        assertThat(near.path("levelLabel").asText()).isEqualTo("Nên xem");
        assertThat(near.path("href").asText()).as("a seller of the project sees the listing").isEqualTo("/listings/" + gone.id());
        assertThat(check(w.owner(), copy).path("level").asText()).isEqualTo("FIX");
    }

    @Test
    void aDesignCheckIsComparedAndEachPersonSeesOnlyTheWayToWhatTheyMaySee() throws Exception {
        World w = world();
        ConsoleAccount designer = designer(w);
        Listing gone = listing(w, w.betaShop(), "TD-1", design(21, 1));
        String same = upload(designer, w, design(21, 1));
        String smaller = upload(designer, w, design(21, 0.5));
        String other = upload(designer, w, design(22, 1));
        hash();
        JsonNode before = check(designer, same);
        assertThat(before.path("takenDown").isNull()).isTrue();
        assertThat(before.path("takedowns").path("canRecord").asBoolean()).isFalse();

        takeDown(w.owner(), of(gone));

        JsonNode page = check(designer, same);
        assertThat(page.path("level").asText()).isEqualTo("FIX");
        assertThat(page.path("levelLabel").asText()).isEqualTo("Cần sửa ngay");
        assertThat(page.path("takenDown").path("message").asText()).isEqualTo(SAME);
        assertThat(page.path("takenDown").path("href").isNull()).as("a designer sees no listing").isTrue();
        assertThat(check(w.lead(), same).path("takenDown").path("href").isNull()).as("a lead of another project does not either").isTrue();
        assertThat(check(w.owner(), same).path("takenDown").path("href").asText()).isEqualTo("/listings/" + gone.id());
        assertThat(check(designer, smaller).path("takenDown").path("message").asText()).isEqualTo(NEAR);
        assertThat(check(designer, smaller).path("level").asText()).isEqualTo("WATCH");
        assertThat(check(designer, other).path("takenDown").isNull()).isTrue();
        JsonNode list = data(designer, get("/app-api/design-checks")).path("items");
        for (JsonNode row : list) {
            assertThat(row.path("level").asText()).as(row.path("id").asText()).isEqualTo(row.path("id").asText().equals(same) ? "FIX" : "WATCH");
        }

        // a design check that is taken down itself: another designer sees its day, not the check
        ConsoleAccount second = designer(w);
        String theirs = upload(second, w, design(23, 1));
        String mine = upload(designer, w, design(23, 1));
        takeDown(w.lead(), "design-checks/" + mine);
        assertThat(check(second, theirs).path("takenDown").path("message").asText()).isEqualTo(SAME);
        assertThat(check(second, theirs).path("takenDown").path("href").isNull()).isTrue();
        assertThat(check(w.lead(), theirs).path("takenDown").path("href").asText()).isEqualTo("/design-check/" + mine);
        JsonNode entry = check(designer, mine).path("takedowns").path("entries").get(0);
        assertThat(entry.path("recorded").asText()).as("a designer sees no colleague").doesNotContain(w.lead().getEmail());
        assertThat(check(w.lead(), mine).path("takedowns").path("entries").get(0).path("recorded").asText()).contains(w.lead().getEmail());

        // another client has the same picture, and hears nothing
        World elsewhere = world();
        Listing far = listing(elsewhere, elsewhere.alphaShop(), "TD-1", design(21, 1));
        String farCheck = upload(elsewhere.owner(), elsewhere, design(21, 1));
        hash();
        audit();
        assertThat(alike(far)).isEmpty();
        assertThat(images(elsewhere.owner(), far).path("items").get(0).path("takenDown").isNull()).isTrue();
        assertThat(check(elsewhere.owner(), farCheck).path("takenDown").isNull()).isTrue();
    }

    /** ADR-124: what a person wrote about the likeness with one design that was taken down says nothing about the likeness with another one. */
    @Test
    void aReasonIsKeptForTheLikenessItWasWrittenAbout() throws Exception {
        World w = world();
        ConsoleAccount designer = designer(w);
        Listing first = listing(w, w.alphaShop(), "TD-1", design(81, 1));
        Listing second = listing(w, w.alphaShop(), "TD-2", design(81, 0.8));
        String mine = upload(designer, w, design(81, 0.5));
        hash();
        takeDown(w.lead(), of(first));
        JsonNode keep = check(designer, mine).path("tasks").get(0).path("keep");
        assertThat(keep.path("reason").isNull()).isTrue();
        assertThat(data(designer, post("/app-api/design-checks/" + mine + "/reasons").contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(
                Map.of("subject", keep.path("subject").asText(), "reason", "Another drawing, compared by hand")))).path("outcome").asText()).isEqualTo("DONE");
        assertThat(check(designer, mine).path("tasks").get(0).path("keep").path("reason").asText()).isEqualTo("Another drawing, compared by hand");

        String entry = images(w.lead(), first).path("takedowns").path("entries").get(0).path("id").asText();
        assertThat(data(w.lead(), post("/app-api/" + of(first) + "/takedowns/" + entry + "/undo")).path("outcome").asText()).isEqualTo("DONE");
        assertThat(check(designer, mine).path("takenDown").isNull()).isTrue();
        takeDown(w.lead(), of(second));
        assertThat(check(designer, mine).path("takenDown").path("message").asText()).isEqualTo(NEAR);
        assertThat(check(designer, mine).path("tasks").get(0).path("keep").path("reason").isNull()).as("nobody wrote about this one").isTrue();
    }

    @Test
    void onlyALeadOfTheProjectOrAnOwnerRecordsAndNothingIsKeptOfAnotherClient() throws Exception {
        World w = world();
        ConsoleAccount designer = designer(w);
        Listing listing = listing(w, w.alphaShop(), "TD-1", design(31, 1));
        String mine = upload(designer, w, design(32, 1));
        for (ConsoleAccount who : List.of(w.seller(), w.reviewer(), w.team().adminAccount())) {
            assertThat(images(who, listing).path("takedowns").path("canRecord").asBoolean()).as(who.getEmail()).isFalse();
            assertThat(call(who, takedown(of(listing), DAY, "")).getStatus()).as(who.getEmail()).isEqualTo(403);
        }
        assertThat(call(designer, takedown("design-checks/" + mine, DAY, "")).getStatus()).isEqualTo(403);
        assertThat(call(w.team().adminAccount(), takedown("design-checks/" + mine, DAY, "")).getStatus()).isEqualTo(403);
        ConsoleAccount stranger = world().owner();
        assertThat(call(stranger, takedown(of(listing), DAY, "")).getStatus()).isEqualTo(404);
        assertThat(call(stranger, takedown("design-checks/" + mine, DAY, "")).getStatus()).isEqualTo(404);
        assertThat(call(w.lead(), takedown(of(listing(w, w.betaShop(), "TD-2", null)), DAY, "")).getStatus()).as("not in project Beta").isEqualTo(404);
        org.springframework.web.context.request.RequestContextHolder.resetRequestAttributes();
        assertThat(mvc.perform(takedown(of(listing), DAY, "").with(signedIn(userOf(w.lead())))).andReturn().getResponse().getStatus()).as("no token").isEqualTo(403);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM workspace_takedown WHERE client_id = ?", Integer.class, w.client())).isZero();

        takeDown(w.lead(), of(listing));
        String entry = images(w.owner(), listing).path("takedowns").path("entries").get(0).path("id").asText();
        assertThat(call(w.seller(), post("/app-api/" + of(listing) + "/takedowns/" + entry + "/undo")).getStatus()).isEqualTo(403);
        assertThat(call(stranger, post("/app-api/" + of(listing) + "/takedowns/" + entry + "/undo")).getStatus()).isEqualTo(404);
        // the line of one listing is not taken back through another
        assertThat(data(w.lead(), post("/app-api/design-checks/" + mine + "/takedowns/" + entry + "/undo")).path("outcome").asText()).isEqualTo("REJECTED");
        assertThat(images(w.owner(), listing).path("takedowns").path("entries").get(0).path("undone").isNull()).isTrue();
    }

    @Test
    void aSizeChartOfThreeListingsIsTakenDownOnlyWhenItIsChosen() throws Exception {
        serve("takedown", "quorra vale");
        World w = world();
        byte[] picture = design(71, 1);
        Listing gone = listing(w, w.alphaShop(), "TD-1", null);
        String chart = add(w, gone, ListingAssets.Kind.MOCKUP, picture);
        String own = add(w, gone, ListingAssets.Kind.MOCKUP, design(72, 1));
        Listing second = listing(w, w.alphaShop(), "TD-2", design(73, 1));
        add(w, second, ListingAssets.Kind.MOCKUP, picture);
        Listing third = listing(w, w.betaShop(), "TD-3", null);
        add(w, third, ListingAssets.Kind.MOCKUP, picture);
        hash();
        audit();
        assertThat(elsewhere(w.lead(), gone)).as("the third is in a project the lead does not see: it counts and is not named")
                .containsExactly("Ảnh này đang có ở 2 listing khác", null);
        assertThat(elsewhere(w.seller(), gone)).as("who may not record has no form to read it in").containsExactly(null, null);

        for (String nothing : List.of("", ",\"pictures\":null", ",\"pictures\":[]")) {
            JsonNode answer = data(w.lead(), takedown(of(gone), DAY, nothing));
            assertThat(answer.path("outcome").asText()).as(nothing).isEqualTo("REJECTED");
            assertThat(answer.path("notice").asText()).isEqualTo("Hãy chọn ít nhất một hình của listing này.");
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM workspace_takedown WHERE client_id = ?", Integer.class, w.client())).isZero();
        audit();
        for (Listing listing : List.of(gone, second, third)) {
            assertThat(verdict(w, listing).blocks()).as(listing.sku()).isEmpty();
        }

        assertThat(record(w, gone, DAY, own)).isEqualTo("DONE");
        assertThat(kept(gone)).containsExactly(own);
        audit();
        assertThat(verdict(w, gone).blocks()).containsExactly(ListingStatusService.Block.ERROR);
        for (Listing listing : List.of(second, third)) {
            assertThat(alike(listing)).as(listing.sku()).isEmpty();
            assertThat(verdict(w, listing).blocks()).as(listing.sku()).isEmpty();
        }

        // it is the shared picture that was taken down: whoever says so has read the number
        assertThat(record(w, gone, "2026-12-02", chart)).isEqualTo("DONE");
        audit();
        for (Listing listing : List.of(gone, second, third)) {
            assertThat(verdict(w, listing).blocks()).as(listing.sku()).containsExactly(ListingStatusService.Block.ERROR);
        }
    }

    @Test
    void withoutAChoiceOnlyTheDesignsOfAListingAreTaken() throws Exception {
        World w = world();
        Listing designs = listing(w, w.alphaShop(), "TD-1", null);
        String front = add(w, designs, ListingAssets.Kind.DESIGN, design(81, 1));
        add(w, designs, ListingAssets.Kind.MOCKUP, design(82, 1));
        String back = add(w, designs, ListingAssets.Kind.DESIGN, design(83, 1));
        assertThat(record(w, designs, DAY)).isEqualTo("DONE");
        assertThat(kept(designs)).containsExactlyInAnyOrder(front, back);

        Listing oneDesign = listing(w, w.alphaShop(), "TD-2", null);
        String only = add(w, oneDesign, ListingAssets.Kind.DESIGN, design(84, 1));
        assertThat(record(w, oneDesign, DAY)).isEqualTo("DONE");
        assertThat(kept(oneDesign)).containsExactly(only);

        Listing oneMockup = listing(w, w.alphaShop(), "TD-3", null);
        String mockup = add(w, oneMockup, ListingAssets.Kind.MOCKUP, design(85, 1));
        assertThat(record(w, oneMockup, DAY)).as("the only picture is not taken by itself either").isEqualTo("REJECTED");
        assertThat(images(w.lead(), oneMockup).path("takedowns").path("entries")).isEmpty();
        assertThat(record(w, oneMockup, DAY, mockup)).isEqualTo("DONE");
        assertThat(kept(oneMockup)).containsExactly(mockup);

        Listing none = listing(w, w.alphaShop(), "TD-4", null);
        assertThat(record(w, none, DAY)).as("a listing that keeps no picture has none to choose").isEqualTo("DONE");
        assertThat(kept(none)).isEmpty();
    }

    @Test
    void theNumberBesideAPictureIsOfListingsThatAreThereAndNeverOfAnotherClient() throws Exception {
        World w = world();
        byte[] picture = design(91, 1);
        Listing here = listing(w, w.alphaShop(), "TD-1", null);
        add(w, here, ListingAssets.Kind.MOCKUP, picture);
        // the same file as a design and as a mock-up is one listing
        Listing twice = listing(w, w.alphaShop(), "TD-2", picture);
        add(w, twice, ListingAssets.Kind.MOCKUP, picture);
        Listing third = listing(w, w.betaShop(), "TD-3", null);
        String removed = add(w, third, ListingAssets.Kind.MOCKUP, picture);
        World other = world();
        Listing far = listing(other, other.alphaShop(), "TD-1", null);
        add(other, far, ListingAssets.Kind.MOCKUP, picture);

        assertThat(elsewhere(w.owner(), here)).containsExactly("Ảnh này đang có ở 2 listing khác");
        assertThat(elsewhere(w.owner(), twice)).containsExactly("Ảnh này đang có ở 2 listing khác", "Ảnh này đang có ở 2 listing khác");
        assertThat(elsewhere(other.owner(), far)).as("three listings of another client have it").containsExactly((String) null);

        assets.remove(actorOf(w.owner()), third.id(), UUID.fromString(removed));
        assertThat(elsewhere(w.owner(), here)).containsExactly("Ảnh này đang có ở 1 listing khác");
        jdbc.update("UPDATE workspace_listing SET deleted_at = now() WHERE id = ?", twice.id());
        assertThat(elsewhere(w.owner(), here)).as("nothing is said of none").containsExactly((String) null);
    }

    @Test
    void whatCannotBeKeptIsRefusedInWords() throws Exception {
        World w = world();
        Listing listing = listing(w, w.alphaShop(), "TD-1", design(41, 1));
        assets.add(actorOf(w.owner()), listing.id(), ListingAssets.Kind.MOCKUP, design(42, 1));
        String mockup = assets.list(actorOf(w.owner()), listing.id()).get(1).id().toString();
        String tomorrow = LocalDate.now(ZoneOffset.UTC).plusDays(2).toString();
        for (var refused : List.of(takedown(of(listing), tomorrow, ""), takedown(of(listing), "", ""), takedown(of(listing), "01/12/2026", ""),
                takedown(of(listing), DAY, ",\"note\":\"" + "x".repeat(301) + "\""), takedown(of(listing), DAY, ",\"pictures\":[]"),
                takedown(of(listing), DAY, ",\"pictures\":[\"" + UUID.randomUUID() + "\"]"))) {
            JsonNode answer = data(w.lead(), refused);
            assertThat(answer.path("outcome").asText()).isEqualTo("REJECTED");
            assertThat(answer.path("notice").asText()).isNotBlank();
        }
        assertThat(call(w.lead(), post("/app-api/" + of(listing) + "/takedowns").contentType(MediaType.APPLICATION_JSON)
                .content("{\"reason\":\"SOMETHING\",\"date\":\"" + DAY + "\"}")).getStatus()).isEqualTo(400);

        assertThat(data(w.lead(), takedown(of(listing), DAY, ",\"marketplace\":\"AMAZON\",\"note\":\" case 12\\n \",\"pictures\":[\"" + mockup + "\"]")).path("outcome").asText())
                .isEqualTo("DONE");
        assertThat(data(w.lead(), takedown(of(listing), DAY, ",\"marketplace\":\"AMAZON\"")).path("outcome").asText()).as("a second click").isEqualTo("REJECTED");
        assertThat(jdbc.queryForList("SELECT picture_id::text FROM workspace_takedown_picture WHERE client_id = ?", String.class, w.client())).containsExactly(mockup);
        JsonNode entry = images(w.seller(), listing).path("takedowns").path("entries").get(0);
        assertThat(entry.path("note").asText()).isEqualTo("case 12");
        assertThat(entry.path("facts").asText()).startsWith("Amazon · ");
        assertThat(entry.path("undone").isNull()).isTrue();
    }

    @Test
    void eachScreenAndEachRequestStaysWithin15Statements() throws Exception {
        World w = world();
        Listing gone = listing(w, w.alphaShop(), "TD-1", design(61, 1));
        Listing two = listing(w, w.alphaShop(), "TD-2", design(61, 1));
        assets.add(actorOf(w.owner()), two.id(), ListingAssets.Kind.DESIGN, design(61, 0.5));
        String first = upload(w.owner(), w, design(61, 1));
        upload(w.owner(), w, design(61, 0.5));
        hash();
        takeDown(w.lead(), of(gone));
        for (String path : List.of(of(two) + "/images", "design-checks", "design-checks/" + first)) {
            var counted = QueryCounter.count(() -> call(w.lead(), get("/app-api/" + path)));
            assertThat(counted.result().getStatus()).as(path).isEqualTo(200);
            assertThat(counted.count()).as(path + "\n" + counted.describe()).isLessThanOrEqualTo(15);
        }
        for (String path : List.of(of(two), "design-checks/" + first)) {
            // as many statements for any number of shops, listings and pictures
            var counted = QueryCounter.count(() -> call(w.lead(), takedown(path, DAY, "")));
            assertThat(counted.result().getContentAsString(StandardCharsets.UTF_8)).as(path).contains("DONE");
            assertThat(counted.count()).as(path + "\n" + counted.describe()).isLessThanOrEqualTo(15);
        }
    }

    @Test
    void theHashOfTheDatabaseComparesAsTheHashOfTheApplicationAndGoesWithTheClient() {
        World w = world();
        listing(w, w.alphaShop(), "TD-1", design(51, 1));
        listing(w, w.alphaShop(), "TD-2", design(52, 1));
        hash();
        List<Map<String, Object>> rows = jdbc.queryForList("SELECT hash, mirrored, status FROM workspace_picture_hash WHERE client_id = ? ORDER BY sha256", w.client());
        assertThat(rows).hasSize(2).allSatisfy(row -> assertThat(row.get("status")).isEqualTo("DONE"));
        var first = new com.thanhdatpb.listingguard.image.likeness.PictureHash((Long) rows.get(0).get("hash"), (Long) rows.get(0).get("mirrored"));
        var second = new com.thanhdatpb.listingguard.image.likeness.PictureHash((Long) rows.get(1).get("hash"), (Long) rows.get(1).get("mirrored"));
        assertThat(jdbc.queryForObject("SELECT LEAST(bit_count((a.hash # b.hash)::bit(64)), bit_count((a.hash # b.mirrored)::bit(64))) FROM workspace_picture_hash a, "
                + "workspace_picture_hash b WHERE a.client_id = ? AND b.client_id = a.client_id AND a.sha256 < b.sha256", Integer.class, w.client()))
                .isEqualTo(first.distance(second)).isGreaterThan(8);
        assertThat(designs.hashNext()).as("nothing is hashed twice").isFalse();
    }
}
