package com.thanhdatpb.listingguard.api.workspace.duplicates;

import static com.thanhdatpb.listingguard.api.console.ConsoleTestSupport.signedIn;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import com.fasterxml.jackson.databind.JsonNode;
import com.thanhdatpb.listingguard.api.ai.SidecarEmbeddingProvider;
import com.thanhdatpb.listingguard.api.app.duplicates.DuplicatesScreen;
import com.thanhdatpb.listingguard.api.workspace.duplicates.DuplicateFinder.Basis;
import com.thanhdatpb.listingguard.api.workspace.duplicates.DuplicateFinder.Match;
import com.thanhdatpb.listingguard.api.workspace.duplicates.DuplicateFinder.Result;
import com.thanhdatpb.listingguard.api.workspace.duplicates.DuplicateFinder.State;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.request.RequestContextHolder;

/**
 * The near-duplicate search of ADR-082 §3 against a database with pgvector and a sidecar that embeds without a model: who sees what, the threshold, the limit, the
 * families, the job that keeps the vectors current, and the state that says "not complete" instead of "no duplicate".
 */
class DuplicateSearchIntegrationTest extends DuplicateTestBase {

    static final FakeSidecar SIDECAR = new FakeSidecar();

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("listing-guard.ai.sidecar.base-url", SIDECAR::baseUrl);
        registry.add("listing-guard.workspace.duplicates.enabled", () -> "true");
    }

    @AfterAll
    static void stop() {
        SIDECAR.stop();
    }

    @Autowired
    DuplicateIndex index;
    @Autowired
    DuplicateFinder finder;
    @Autowired
    DuplicatesScreen screen;
    @Autowired
    DuplicateProperties properties;
    @Autowired
    @Qualifier("sidecarEmbeddingProvider")
    SidecarEmbeddingProvider provider;
    @Autowired
    TransactionTemplate transaction;
    @Autowired
    MockMvc mvc;

    @BeforeEach
    void sidecar() {
        String id = provider.modelId();
        SIDECAR.model.set(id.substring("sidecar:".length(), id.length() - ":384".length()));
        SIDECAR.failing = false;
        RequestContextHolder.resetRequestAttributes();
    }

    private List<UUID> ids(Result result) {
        return result.matches().stream().map(Match::listingId).toList();
    }

    private MvcResult api(com.thanhdatpb.listingguard.api.console.ConsoleUser user, UUID listing) throws Exception {
        RequestContextHolder.resetRequestAttributes();
        return mvc.perform(get("/app-api/listings/" + listing + "/duplicates").with(signedIn(user))).andReturn();
    }

    private JsonNode body(MvcResult result) throws Exception {
        return json.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    // ------------------------------------------------------------------ who sees what

    @Test
    void aSellerSeesTheirProjectAndOnlyAYesForTheOthers() throws Exception {
        World w = world();
        UUID x = w.listing(w.alphaShop, "X", "angle=0 ruby mug");
        UUID y = w.listing(w.alphaShop, "Y", "angle=20 ruby mug cup");
        w.listing(w.alphaShop, "Z", "angle=100 something else");
        UUID hidden = w.listing(w.betaShop, "SECRET-SKU", "angle=10 secret beta mug");
        index.drain();

        Result seller = finder.find(w.actor(w.seller), x).orElseThrow();
        assertThat(ids(seller)).containsExactly(y);
        assertThat(seller.state()).isEqualTo(State.COMPARED);
        assertThat(screen.comparesContents()).isTrue();
        assertThat(seller.similarElsewhere()).as("a listing of another project is as close").isTrue();
        assertThat(seller.indexed()).as("the progress counts what the person sees, not the other project").isEqualTo(3).isEqualTo(seller.total());

        Result owner = finder.find(w.actor(w.owner), x).orElseThrow();
        assertThat(ids(owner)).as("the owner sees every project, the closer first").containsExactly(hidden, y);
        assertThat(owner.similarElsewhere()).isFalse();
        assertThat(owner.indexed()).isEqualTo(4);

        assertThat(finder.find(w.actor(w.outsider), x)).as("a person of no project does not see the listing").isEmpty();

        // the JSON says the same and not a word more
        MvcResult answer = api(w.seller, x);
        assertThat(answer.getResponse().getStatus()).isEqualTo(200);
        String text = answer.getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(text).doesNotContain(hidden.toString(), "SECRET-SKU", "secret", "Beta", "BETA", w.betaShop.toString(), w.beta.toString());
        JsonNode data = body(answer).get("data");
        assertThat(data.get("similarElsewhere").asBoolean()).isTrue();
        assertThat(data.get("state").asText()).isEqualTo("COMPARED");
        assertThat(data.get("matches")).hasSize(1);
        assertThat(data.get("matches").get(0).get("listingId").asText()).isEqualTo(y.toString());
        assertThat(data.fieldNames()).toIterable().containsExactlyInAnyOrder("listingId", "state", "indexed", "total", "threshold", "matches", "similarElsewhere");
    }

    @Test
    void aListingOfAnotherProjectIsTheSame404AsOneThatDoesNotExist() throws Exception {
        World w = world();
        UUID x = w.listing(w.alphaShop, "X", "angle=0 ruby mug");
        UUID inBeta = w.listing(w.betaShop, "B", "angle=0 ruby mug");

        for (UUID id : List.of(inBeta, UUID.randomUUID())) {
            MvcResult answer = api(w.seller, id);
            assertThat(answer.getResponse().getStatus()).isEqualTo(404);
            JsonNode problem = body(answer);
            assertThat(problem.get("code").asText()).isEqualTo("not-found");
            assertThat(answer.getResponse().getContentAsString()).doesNotContain(inBeta.toString().equals(id.toString()) ? "ruby" : "zzz");
        }
        assertThat(api(w.seller, x).getResponse().getStatus()).isEqualTo(200);
        assertThat(api(w.outsider, x).getResponse().getStatus()).isEqualTo(404);
    }

    @Test
    void anotherClientAndAnotherMarketplaceAreNeverCompared() {
        World w = world();
        UUID x = w.listing(w.alphaShop, "X", "angle=0 ruby mug");
        w.listing(w.etsyShop, "E", "angle=0 ruby mug");
        World other = world();
        other.listing(other.alphaShop, "X", "angle=0 ruby mug");
        index.drain();

        Result seller = finder.find(w.actor(w.seller), x).orElseThrow();
        assertThat(seller.matches()).isEmpty();
        assertThat(seller.state()).isEqualTo(State.COMPARED);
        assertThat(seller.similarElsewhere()).as("a listing of another client does not exist for this one").isFalse();
    }

    // ------------------------------------------------------------------ the threshold, the limit, the families

    @Test
    void theThresholdAndTheLimitDecideWhatIsListed() {
        World w = world();
        UUID x = w.listing(w.alphaShop, "X", "angle=0 base");
        for (int angle : new int[]{5, 10, 15, 20, 25, 30, 35, 45, 60}) {
            w.listing(w.alphaShop, "S" + angle, "angle=" + angle + " near " + angle);
        }
        index.drain();

        Result usual = finder.find(w.actor(w.owner), x).orElseThrow();
        assertThat(usual.matches()).as("at most five").hasSize(5);
        assertThat(usual.matches()).extracting(Match::sku).containsExactly("S5", "S10", "S15", "S20", "S25");
        assertThat(usual.matches()).extracting(Match::similarity).isSortedAccordingTo(java.util.Comparator.reverseOrder());

        DuplicateFinder wide = new DuplicateFinder(jdbc, transaction, access, new DuplicateProperties(true, 0.78, 0.8, 20, 16, Duration.ofSeconds(15), false), index);
        assertThat(wide.find(w.actor(w.owner), x).orElseThrow().matches()).extracting(Match::sku)
                .as("0.78 keeps 35 degrees (0.819) and drops 45 (0.707)").containsExactly("S5", "S10", "S15", "S20", "S25", "S30", "S35");
        DuplicateFinder strict = new DuplicateFinder(jdbc, transaction, access, new DuplicateProperties(true, 0.9, 0.8, 20, 16, Duration.ofSeconds(15), false), index);
        assertThat(strict.find(w.actor(w.owner), x).orElseThrow().matches()).extracting(Match::sku)
                .as("0.90 keeps 25 degrees (0.906) and drops 30 (0.866)").containsExactly("S5", "S10", "S15", "S20", "S25");
        DuplicateFinder exact = new DuplicateFinder(jdbc, transaction, access, new DuplicateProperties(true, 1.0, 0.8, 20, 16, Duration.ofSeconds(15), false), index);
        assertThat(exact.find(w.actor(w.owner), x).orElseThrow().matches()).as("nothing is as close as the listing itself").isEmpty();
    }

    @Test
    void aFamilyTakesOneLineAndTheFamilyOfTheListingItselfIsLeftOut() {
        World w = world();
        UUID x = w.listing(w.alphaShop, "X", "angle=0 base");
        w.listing(w.alphaShop, "FAM", "angle=10 family parent");
        w.listing(w.alphaShop, "FAM-1", "FAM", "angle=12 family child one");
        w.listing(w.alphaShop, "FAM-2", "FAM", "angle=14 family child two");
        UUID own = w.listing(w.alphaShop, "OWN", "angle=3 own parent");
        w.listing(w.alphaShop, "OWN-1", "OWN", "angle=4 own child");
        UUID ownChild = w.listing(w.alphaShop, "OWN-2", "OWN", "angle=5 own other child");
        index.drain();

        Result result = finder.find(w.actor(w.owner), x).orElseThrow();
        assertThat(result.matches()).extracting(m -> m.sku().startsWith("FAM") ? "FAM" : m.sku().startsWith("OWN") ? "OWN" : m.sku())
                .as("one line for the family FAM, one for the family OWN, and none for X").containsExactlyInAnyOrder("FAM", "OWN");

        Result fromChild = finder.find(w.actor(w.owner), ownChild).orElseThrow();
        assertThat(fromChild.matches()).extracting(Match::listingId).as("the members of its own family are not duplicates of it").doesNotContain(own);
        assertThat(fromChild.matches()).extracting(Match::sku).noneMatch(sku -> sku.startsWith("OWN"));
    }

    @Test
    void aNearCopyOfTheTitleIsFoundWithoutAnyVectorAndTheStateSaysTheIndexIsNotComplete() {
        World w = world();
        UUID x = w.listing(w.alphaShop, "X", "Funny cat mug for coffee lovers");
        UUID y = w.listing(w.alphaShop, "Y", "Funny cat mug for coffee lovers!");
        w.listing(w.alphaShop, "Z", "Garden gnome statue for the lawn");
        SIDECAR.failing = true;
        index.drain();

        Result result = finder.find(w.actor(w.seller), x).orElseThrow();
        assertThat(result.state()).as("never \"no duplicate\" while vectors are missing").isEqualTo(State.INCOMPLETE);
        assertThat(result.indexed()).isZero();
        assertThat(result.total()).isEqualTo(3);
        assertThat(result.matches()).hasSize(1);
        Match near = result.matches().get(0);
        assertThat(near.listingId()).isEqualTo(y);
        assertThat(near.basis()).isEqualTo(Basis.TITLE);
        assertThat(near.similarity()).isNull();
        assertThat(near.titleSimilarity()).isGreaterThanOrEqualTo(0.8);
    }

    @Test
    void aNearCopyOfTheTitleIsPutBeforeTheOthers() {
        World w = world();
        UUID x = w.listing(w.alphaShop, "X", "angle=0 funny cat mug for coffee lovers");
        UUID close = w.listing(w.alphaShop, "CLOSE", "angle=5 something quite different about cats");
        UUID copy = w.listing(w.alphaShop, "COPY", "angle=40 funny cat mug for coffee lovers");
        index.drain();

        Result result = finder.find(w.actor(w.owner), x).orElseThrow();
        assertThat(ids(result)).containsExactly(copy, close);
        assertThat(result.matches().get(0).basis()).isEqualTo(Basis.TITLE);
    }

    @Test
    void aListingWithNoTextHasNothingToCompareAndSaysSo() {
        World w = world();
        UUID x = w.listing(w.alphaShop, "X", "");
        index.drain();

        Result result = finder.find(w.actor(w.owner), x).orElseThrow();
        assertThat(result.state()).isEqualTo(State.NO_TEXT);
        assertThat(result.matches()).isEmpty();
        assertThat(jdbc.queryForObject("SELECT content_embedding IS NULL FROM workspace_listing WHERE id = ?", Boolean.class, x)).isTrue();
        assertThat(index.pending()).as("it is not asked for again").isFalse();
    }

    // ------------------------------------------------------------------ the job

    private Map<String, Object> row(UUID listing) {
        return jdbc.queryForMap("SELECT version, updated_at, content_hash, embedding_source_hash, embedding_input_hash, embedding_model, embedded_at, "
                + "content_embedding IS NOT NULL AS has_vector FROM workspace_listing WHERE id = ?", listing);
    }

    @Test
    void aVectorIsMadeLaterAndWritingItChangesNothingOfTheListing() {
        World w = world();
        UUID x = w.listing(w.alphaShop, "X", "angle=0 ruby mug");
        Map<String, Object> before = row(x);
        assertThat(before.get("has_vector")).isEqualTo(false);
        assertThat(index.pending()).isTrue();
        int calls = SIDECAR.calls.get();

        assertThat(index.drain()).isEqualTo(1);

        Map<String, Object> after = row(x);
        assertThat(SIDECAR.calls.get() - calls).isEqualTo(1);
        assertThat(after.get("has_vector")).isEqualTo(true);
        assertThat(after.get("embedding_model")).isEqualTo(index.model());
        assertThat(after.get("embedding_source_hash")).isEqualTo(after.get("content_hash"));
        assertThat(after.get("embedding_input_hash")).isEqualTo(DuplicateText.hash("angle=0 ruby mug"));
        assertThat(after.get("embedded_at")).isNotNull();
        assertThat(after.get("version")).as("a vector is no new version").isEqualTo(before.get("version"));
        assertThat(after.get("updated_at")).isEqualTo(before.get("updated_at"));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM workspace_listing_history WHERE listing_id = ?", Integer.class, x)).isZero();
        assertThat(index.pending()).isFalse();
    }

    @Test
    void aChangeOfTheTextIsEmbeddedAgainAndOneThatLeavesTheParagraphAsItWasCostsNoCall() {
        World w = world();
        UUID x = w.listing(w.alphaShop, "X", "angle=0 ruby mug");
        UUID y = w.listing(w.alphaShop, "Y", "angle=90 blue mug");
        index.drain();
        assertThat(ids(finder.find(w.actor(w.owner), x).orElseThrow())).isEmpty();

        // a save that changes the price: the hash of the listing changes, its paragraph does not
        int calls = SIDECAR.calls.get();
        jdbc.update("UPDATE workspace_listing SET content_hash = ? WHERE id = ?", contentHash("another price"), x);
        assertThat(index.pending()).isTrue();
        assertThat(index.drain()).isEqualTo(1);
        assertThat(SIDECAR.calls.get()).as("no call to the sidecar").isEqualTo(calls);
        assertThat(row(x).get("embedding_source_hash")).isEqualTo(contentHash("another price"));
        assertThat(index.pending()).isFalse();

        // a save that changes the title: the vector follows it
        retitle(w.client, y, "angle=20 blue mug");
        assertThat(index.drain()).isEqualTo(1);
        assertThat(SIDECAR.calls.get()).isEqualTo(calls + 1);
        assertThat(ids(finder.find(w.actor(w.owner), x).orElseThrow())).containsExactly(y);
    }

    @Test
    void theTextOnAPictureIsPartOfTheParagraphAndChangingItMakesTheVectorAgain() {
        World w = world();
        UUID x = w.listing(w.alphaShop, "X", "angle=0 ruby mug");
        UUID y = w.listing(w.alphaShop, "Y", "angle=90 blue mug");
        index.drain();
        assertThat(ids(finder.find(w.actor(w.owner), x).orElseThrow())).isEmpty();

        jdbc.update("INSERT INTO workspace_listing_asset (id, client_id, listing_id, kind, storage, object_key, sha256, mime, bytes, width, height, position, ocr_status, ocr_text, created_at) "
                + "VALUES (?, ?, ?, 'DESIGN', 'LOCAL', 'k', repeat('a', 64), 'image/png', 10, 10, 10, 0, 'DONE', 'angle=5 text read from the design', now())",
                UUID.randomUUID(), w.client, y);
        // the writer of the reading says so; the title and the tags did not change
        index.markStale(w.client, y);
        assertThat(index.drain()).isEqualTo(1);

        assertThat(row(y).get("embedding_input_hash")).isEqualTo(DuplicateText.hash("angle=90 blue mug\nangle=5 text read from the design"));
        assertThat(ids(finder.find(w.actor(w.owner), x).orElseThrow())).as("the lettering on the design makes it a near neighbour").containsExactly(y);
    }

    @Test
    void aSidecarThatDoesNotAnswerLeavesTheListingOnTheListAndBreaksNothing() {
        World w = world();
        UUID x = w.listing(w.alphaShop, "X", "angle=0 ruby mug");
        index.drain();
        retitle(w.client, x, "angle=30 ruby mug");
        SIDECAR.failing = true;

        assertThat(index.drain()).isZero();
        assertThat(index.pending()).isTrue();
        Result result = finder.find(w.actor(w.owner), x).orElseThrow();
        assertThat(result.state()).as("the old vector is not a current one").isEqualTo(State.INCOMPLETE);

        SIDECAR.failing = false;
        assertThat(index.drain()).isEqualTo(1);
        assertThat(finder.find(w.actor(w.owner), x).orElseThrow().state()).isEqualTo(State.COMPARED);
    }

    @Test
    void aVectorOfAnotherModelIsNeverComparedAndIsMadeAgain() {
        World w = world();
        UUID x = w.listing(w.alphaShop, "X", "angle=0 ruby mug");
        UUID y = w.listing(w.alphaShop, "Y", "angle=10 ruby cup");
        index.drain();
        assertThat(ids(finder.find(w.actor(w.owner), x).orElseThrow())).containsExactly(y);

        jdbc.update("UPDATE workspace_listing SET embedding_model = 'sidecar:old-model:384' WHERE id = ?", y);
        assertThat(ids(finder.find(w.actor(w.owner), x).orElseThrow())).as("the old vector is not read").isEmpty();

        int calls = SIDECAR.texts.get();
        assertThat(index.drain()).isEqualTo(1);
        assertThat(SIDECAR.texts.get() - calls).isEqualTo(1);
        assertThat(ids(finder.find(w.actor(w.owner), x).orElseThrow())).containsExactly(y);
    }

    @Test
    void aListingThatWasDeletedIsNotEmbeddedAndNotFound() {
        World w = world();
        UUID x = w.listing(w.alphaShop, "X", "angle=0 ruby mug");
        UUID gone = w.listing(w.alphaShop, "G", "angle=1 ruby mug");
        index.drain();
        jdbc.update("UPDATE workspace_listing SET deleted_at = ? WHERE id = ?", Timestamp.from(java.time.Instant.now()), gone);

        assertThat(finder.find(w.actor(w.owner), x).orElseThrow().matches()).isEmpty();
        assertThat(index.pending()).isFalse();
    }

    @Test
    void rebuildPutsTheListingsOfOneClientBackOnTheListAndTouchesNoOther() {
        World w = world();
        UUID x = w.listing(w.alphaShop, "X", "angle=0 ruby mug");
        World other = world();
        UUID y = other.listing(other.alphaShop, "Y", "angle=0 ruby mug");
        index.drain();
        assertThat(index.pending()).isFalse();
        int calls = SIDECAR.texts.get();

        assertThat(DuplicateIndex.rebuild(jdbc, w.client)).isEqualTo(1);
        assertThat(row(x).get("embedding_source_hash")).isNull();
        assertThat(row(y).get("embedding_source_hash")).as("another client is not touched").isEqualTo(row(y).get("content_hash"));
        assertThat(row(x).get("has_vector")).as("the old vector keeps answering until it is replaced").isEqualTo(true);

        assertThat(index.drain()).isEqualTo(1);
        assertThat(SIDECAR.texts.get() - calls).as("made again although the paragraph is the same").isEqualTo(1);
        assertThat(DuplicateIndex.status(jdbc, w.client)).containsExactly(1, 0);
    }
}
