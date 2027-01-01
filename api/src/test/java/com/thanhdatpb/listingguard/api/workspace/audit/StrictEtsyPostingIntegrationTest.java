package com.thanhdatpb.listingguard.api.workspace.audit;

import static com.thanhdatpb.listingguard.api.console.ConsoleTestSupport.signedIn;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.thanhdatpb.listingguard.api.console.ConsoleAccount;
import com.thanhdatpb.listingguard.api.plan.Pack;
import com.thanhdatpb.listingguard.api.plan.PlanNotAllowedException;
import com.thanhdatpb.listingguard.api.trademark.TrademarkCheckService;
import com.thanhdatpb.listingguard.api.trademark.TrademarkUnavailableException;
import com.thanhdatpb.listingguard.api.workspace.ListingStatusService.Block;
import com.thanhdatpb.listingguard.api.workspace.ListingStatusService.Outcome;
import com.thanhdatpb.listingguard.api.workspace.ListingStatusService.Result;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceExportLog;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceExports.PostResult;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceOverrides;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ListingStatus;
import com.thanhdatpb.listingguard.api.workspace.assets.ListingAssets;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditTypes.TrademarkReason;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectService;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectSettings;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectSettings.TrademarkVerification;
import com.thanhdatpb.listingguard.image.ocr.OcrReader;
import com.thanhdatpb.listingguard.image.sidecar.SidecarState;
import java.awt.Color;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MvcResult;

/**
 * The strict gate (ADR-106) on the Etsy publication path: {@code POST /app-api/export/posted} with {@code POSTED}, which a person uses after posting a
 * listing by hand. The listing is first made ready (or approved) with complete evidence, then one thing about that evidence is changed; a refused call
 * leaves the listing, its history and the export log as they were. Both branches of the path run: with a review asked for and without. No marketplace is
 * called, and every client, SKU, mark and picture is synthetic.
 */
@TestPropertySource(properties = {"listing-guard.app.nav.enabled=true", "listing-guard.app.web.enabled=true", "listing-guard.console.mode=workspace",
        "listing-guard.workspace.assets.enabled=true", "listing-guard.ai.sidecar.base-url=http://127.0.0.1:9",
        "listing-guard.workspace.image-text.auto-start=false"})
class StrictEtsyPostingIntegrationTest extends ReviewBase {

    private static final String PICTURES = ImageTextFixtures.folder();

    @DynamicPropertySource
    static void picturesDirectory(DynamicPropertyRegistry registry) {
        registry.add("listing-guard.workspace.assets.directory", () -> PICTURES);
    }

    @Autowired private ProjectService projectService;
    @Autowired private WorkspaceOverrides overrides;
    @Autowired private WorkspaceExportLog exportLog;
    @Autowired private ListingAssets assets;
    @MockitoSpyBean private AuditWorker background;
    @MockitoSpyBean private AuditContexts currentContexts;
    @MockitoSpyBean private TrademarkCheckService trademarks;
    @MockitoBean private OcrReader ocr;

    /** One way the evidence of a listing stops being complete and current, the reason the stored audit then has and the block that names it. */
    enum Broken {
        NOT_CONFIGURED(TrademarkReason.NOT_CONFIGURED, Block.TRADEMARK_CATALOG_UNAVAILABLE),
        NO_PLAN(TrademarkReason.NO_PLAN, Block.TRADEMARK_UNVERIFIED),
        WATCHLIST_ONLY(TrademarkReason.WATCHLIST_ONLY, Block.TRADEMARK_WATCHLIST_ONLY),
        UNAVAILABLE(TrademarkReason.UNAVAILABLE, Block.TRADEMARK_SERVICE_UNAVAILABLE),
        INCOMPLETE(TrademarkReason.INCOMPLETE, Block.TRADEMARK_UNVERIFIED),
        WORKER_UNAVAILABLE(TrademarkReason.RAN, Block.TRADEMARK_SERVICE_UNAVAILABLE),
        AUDIT_MISSING(null, Block.TRADEMARK_UNCHECKED),
        NEW_CATALOG_VERSION(TrademarkReason.RAN, Block.TRADEMARK_CATALOG_CHANGED),
        NEW_RULESET_VERSION(TrademarkReason.RAN, Block.TRADEMARK_UNVERIFIED),
        NEW_RULE_PROFILE(TrademarkReason.RAN, Block.TRADEMARK_CONTENT_CHANGED),
        NEW_WATCHLIST(TrademarkReason.RAN, Block.TRADEMARK_UNVERIFIED),
        CHANGED_FIELDS(TrademarkReason.RAN, Block.TRADEMARK_CONTENT_CHANGED),
        CHANGED_DESIGN_TEXT(TrademarkReason.RAN, Block.TRADEMARK_CONTENT_CHANGED),
        ADDED_PICTURE_NOT_YET_AUDITED(TrademarkReason.RAN, Block.TRADEMARK_PENDING),
        CHANGED_PICTURE_READING(TrademarkReason.RAN, Block.TRADEMARK_CONTENT_CHANGED);

        private final TrademarkReason stored;
        private final Block block;

        Broken(TrademarkReason stored, Block block) {
            this.stored = stored;
            this.block = block;
        }
    }

    /** A listing of the Etsy shop of project Alpha that the gate lets go: "ready to export", or "approved" where a review is asked for. */
    private record Ready(World w, Listing listing) {
    }

    @BeforeEach
    void workerIsAvailableWhileTheTestDrainsItsQueue() {
        doReturn(true).when(background).backgroundAvailable();
    }

    private World world(boolean reviewed) {
        World w = world();
        if (!reviewed) {
            projectStore.putSetting(w.client(), w.alpha().id(), ProjectSettings.REVIEW_REQUIRED_DEFINITION, "false", null);
        }
        nextRequest();
        return w;
    }

    private void policy(World w, TrademarkVerification policy) {
        projectService.putSetting(actorOf(w.owner()), w.alpha().id(), ProjectSettings.TRADEMARK_VERIFICATION, policy.name());
        nextRequest();
    }

    private Listing listing(World w) {
        Listing made = etsyListing(w, w.seller(), w.alphaShop(), "ET-1", "Plain ceramic mug", "A plain description.", "mug, ceramic, gift");
        audit();
        return made;
    }

    private void letGo(World w, Listing listing, boolean reviewed) {
        if (reviewed) {
            approved(new Set_(w, w.alphaShop(), List.of(listing)));
        } else {
            assertThat(statuses.markReady(actorOf(w.seller()), List.of(listing.id()), false, null)).extracting(Outcome::result).containsExactly(Result.MOVED);
        }
    }

    private Ready ready(boolean reviewed) {
        World w = world(reviewed);
        policy(w, TrademarkVerification.REQUIRE_COMPLETE_CATALOG);
        serve("etsy-strict", "Unrelatedfictionalmark");
        Listing made = listing(w);
        letGo(w, made, reviewed);
        assertThat(statuses.verdicts(w.client(), List.of(made.id())).get(made.id()).mayGo()).as("complete evidence before anything changes").isTrue();
        return new Ready(w, fresh(made));
    }

    private void breakEvidence(Broken broken, Ready r) {
        UUID client = r.w().client();
        UUID id = r.listing().id();
        switch (broken) {
            case NOT_CONFIGURED -> {
                noCatalog();
                audit.auditNow(client, id);
            }
            case NO_PLAN -> {
                doThrow(new PlanNotAllowedException("FREE", Pack.TRADEMARK_RISK)).when(trademarks)
                        .checkApp(any(), any(), any(), any(), any(), any(), any(), anyBoolean());
                audit.auditNow(client, id);
            }
            case WATCHLIST_ONLY -> {
                noCatalog();
                watch(r.w().team(), "Anotherfictionalmark");
                audit.auditNow(client, id);
            }
            case UNAVAILABLE -> {
                doThrow(new TrademarkUnavailableException("synthetic")).when(trademarks)
                        .checkApp(any(), any(), any(), any(), any(), any(), any(), anyBoolean());
                audit.auditNow(client, id);
            }
            case INCOMPLETE -> {
                addPicture(r);
                audit();
            }
            case WORKER_UNAVAILABLE -> doReturn(false).when(background).backgroundAvailable();
            case AUDIT_MISSING -> {
                jdbc.update("DELETE FROM workspace_listing_finding WHERE listing_id = ?", id);
                jdbc.update("DELETE FROM workspace_listing_audit WHERE listing_id = ?", id);
            }
            case NEW_CATALOG_VERSION -> serve("etsy-strict-next", "Differentfictionalmark");
            case NEW_RULESET_VERSION -> doAnswer(call -> withNewerRules((AuditContexts.Context) call.callRealMethod()))
                    .when(currentContexts).of(any(), any(), any());
            case NEW_RULE_PROFILE -> {
                profileService.setLevel(actorOf(r.w().lead()), r.w().alpha().id(), "listing-rules:ETSY:title_length", "OFF", "Fixture policy");
                nextRequest();
            }
            case NEW_WATCHLIST -> watch(r.w().team(), "Anotherfictionalmark");
            case CHANGED_FIELDS -> jdbc.update("UPDATE workspace_listing SET fields = jsonb_set(fields, '{title}', '\"Another fixture title\"') WHERE id = ?", id);
            case CHANGED_DESIGN_TEXT -> jdbc.update("UPDATE workspace_listing SET design_text = 'New fixture text' WHERE id = ?", id);
            case ADDED_PICTURE_NOT_YET_AUDITED -> addPicture(r);
            case CHANGED_PICTURE_READING -> jdbc.update("UPDATE workspace_listing SET readings_hash = ? WHERE id = ?", "a".repeat(64), id);
        }
        nextRequest();
    }

    private void noCatalog() {
        jdbc.execute("TRUNCATE trademark_catalog_activation");
        runtime.evaluate();
    }

    private void addPicture(Ready r) {
        when(ocr.state()).thenReturn(SidecarState.READY);
        assets.add(actorOf(r.w().owner()), r.listing().id(), ListingAssets.Kind.DESIGN, ImageTextFixtures.picture(Color.GREEN));
    }

    private static AuditContexts.Context withNewerRules(AuditContexts.Context c) {
        return new AuditContexts.Context(c.marketplace(), c.rulesVersion() + "-next", c.trademarkRuleset(), c.catalogVersion(), c.watchlistVersion(),
                c.watchlistRevision(), c.catalogAvailability(), c.cloneLeftover(), c.projectId(), c.ruleProfile(), c.niceClasses(), c.catalogActivation(),
                c.commonWords());
    }

    private MvcResult markPosted(ConsoleAccount who, Listing listing) throws Exception {
        nextRequest();
        return mvc.perform(post("/app-api/export/posted").contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsString(Map.of("listing", listing.id(), "action", "POSTED")))
                .with(signedIn(userOf(who))).with(csrf().asHeader())).andReturn();
    }

    private boolean done(MvcResult result) throws Exception {
        String body = result.getResponse().getContentAsString();
        assertThat(result.getResponse().getStatus()).as(body).isEqualTo(200);
        return mapper.readTree(body).path("data").path("done").asBoolean();
    }

    /** Everything a publication writes: the listing's status, version and export marks, its history and the client's export log. */
    private String publication(Listing listing) {
        return jdbc.queryForObject("SELECT concat_ws('|', status, version, exported_hash, exported_at, live_status, live_status_at, "
                + "(SELECT count(*) FROM workspace_export_log e WHERE e.client_id = l.client_id), "
                + "(SELECT count(*) FROM workspace_listing_history h WHERE h.listing_id = l.id)) FROM workspace_listing l WHERE l.id = ?",
                String.class, listing.id());
    }

    private void assertHeld(Ready r, ConsoleAccount who, Block expected) throws Exception {
        String before = publication(r.listing());
        assertThat(done(markPosted(who, r.listing()))).isFalse();
        nextRequest();
        // the same method again, to see why: a refused call writes nothing, so it can be asked twice
        var outcome = workspaceExports.markPosted(actorOf(who), r.listing().id());
        assertThat(outcome.result()).isEqualTo(PostResult.BLOCKED);
        assertThat(outcome.blocks()).contains(expected);
        assertThat(publication(r.listing())).isEqualTo(before);
    }

    private void assertPosted(Ready r, int withoutTrademarkCheck) {
        assertThat(fresh(r.listing()).status()).isEqualTo(ListingStatus.LIVE);
        assertThat(listings.exportedAt(r.w().client(), List.of(r.listing().id()))).containsKey(r.listing().id());
        assertThat(exportLog.recent(r.w().client(), r.w().alphaShop().id(), 5)).singleElement().satisfies(e -> {
            assertThat(e.format().name()).isEqualTo("ETSY_POSTED");
            assertThat(e.listings()).isEqualTo(1);
            assertThat(e.untrademarked()).isEqualTo(withoutTrademarkCheck);
        });
    }

    @ParameterizedTest(name = "reviewed={0}")
    @ValueSource(booleans = {false, true})
    void completeCurrentEvidencePosts(boolean reviewed) throws Exception {
        Ready r = ready(reviewed);

        assertThat(done(markPosted(r.w().seller(), r.listing()))).isTrue();

        assertPosted(r, 0);
    }

    static Stream<Arguments> brokenEvidence() {
        return Stream.of(false, true).flatMap(reviewed -> Arrays.stream(Broken.values()).map(broken -> Arguments.of(broken, reviewed)));
    }

    @ParameterizedTest(name = "{0}, reviewed={1}")
    @MethodSource("brokenEvidence")
    void incompleteOrStaleEvidenceIsNotPosted(Broken broken, boolean reviewed) throws Exception {
        Ready r = ready(reviewed);

        breakEvidence(broken, r);

        assertThat(jdbc.query("SELECT trademark_reason FROM workspace_listing_audit WHERE listing_id = ?", (rs, n) -> rs.getString(1), r.listing().id()))
                .isEqualTo(broken.stored == null ? List.of() : List.of(broken.stored.name()));
        assertHeld(r, r.w().seller(), broken.block);
    }

    @ParameterizedTest(name = "reviewed={0}")
    @ValueSource(booleans = {false, true})
    void anAdministratorsReasonDoesNotStandInForEvidence(boolean reviewed) throws Exception {
        Ready r = ready(reviewed);
        breakEvidence(Broken.NEW_CATALOG_VERSION, r);

        overrides.add(r.w().client(), r.listing().id(), r.w().owner().getId(), "fixture", r.listing().contentHash(), "CLEAN", "TRADEMARK_CATALOG_CHANGED");

        assertHeld(r, r.w().seller(), Block.TRADEMARK_CATALOG_CHANGED);
        assertHeld(r, r.w().owner(), Block.TRADEMARK_CATALOG_CHANGED);
    }

    @ParameterizedTest(name = "reviewed={0}")
    @ValueSource(booleans = {false, true})
    void anAdministratorsReasonStillOpensABusinessErrorWhileTheEvidenceIsCurrent(boolean reviewed) throws Exception {
        Ready r = ready(reviewed);
        jdbc.update("UPDATE workspace_listing_audit SET error_count = 1, state = 'ERROR' WHERE listing_id = ?", r.listing().id());
        assertHeld(r, r.w().seller(), Block.ERROR);

        overrides.add(r.w().client(), r.listing().id(), r.w().owner().getId(), "fixture", r.listing().contentHash(), "ERROR", "ERROR");

        assertThat(done(markPosted(r.w().seller(), r.listing()))).isTrue();
        assertPosted(r, 0);
    }

    @Test
    void theGateCannotBeOpenedOnTheWayToReady() throws Exception {
        World w = world(false);
        policy(w, TrademarkVerification.REQUIRE_COMPLETE_CATALOG);
        Listing draft = listing(w);
        String before = publication(draft);

        assertThat(statuses.markReady(actorOf(w.owner()), List.of(draft.id()), true, "fixture")).extracting(Outcome::result).containsExactly(Result.BLOCKED);
        assertThat(done(markPosted(w.seller(), draft))).isFalse();

        assertThat(publication(draft)).isEqualTo(before);
    }

    @ParameterizedTest(name = "reviewed={0}")
    @ValueSource(booleans = {false, true})
    void anEditThroughTheEditorTakesTheListingOffTheWayToPosted(boolean reviewed) throws Exception {
        Ready r = ready(reviewed);

        edit(r.w(), r.listing(), Map.of("title", "Plain ceramic mug, larger"));

        // without a review the edit is a draft again; with one the status may stay and the approval, which is of the old content, no longer counts
        String before = publication(r.listing());
        assertThat(done(markPosted(r.w().seller(), r.listing()))).isFalse();
        nextRequest();
        assertThat(workspaceExports.markPosted(actorOf(r.w().seller()), r.listing().id()).result())
                .isEqualTo(reviewed ? PostResult.NOT_APPROVED : PostResult.NOT_READY);
        assertThat(publication(r.listing())).isEqualTo(before);
    }

    @ParameterizedTest(name = "reviewed={0}")
    @ValueSource(booleans = {false, true})
    void anotherTenantOrSomeoneWhoMayNotExportCannotPost(boolean reviewed) throws Exception {
        Ready r = ready(reviewed);
        World other = world(reviewed);
        String before = publication(r.listing());

        assertThat(markPosted(other.owner(), r.listing()).getResponse().getStatus()).isEqualTo(404);
        assertThat(markPosted(r.w().outsider(), r.listing()).getResponse().getStatus()).isEqualTo(404);
        MvcResult reviewer = markPosted(r.w().reviewer(), r.listing());
        assertThat(reviewer.getResponse().getStatus()).isEqualTo(422);
        assertThat(mapper.readTree(reviewer.getResponse().getContentAsString()).path("code").asText()).isEqualTo("forbidden");
        nextRequest();
        assertThat(workspaceExports.markPosted(actorOf(other.owner()), r.listing().id()).result()).isEqualTo(PostResult.UNKNOWN);

        assertThat(publication(r.listing())).isEqualTo(before);
        assertThat(exportLog.recent(other.client(), other.alphaShop().id(), 5)).isEmpty();
    }

    @Test
    void theDefaultPolicyStillPostsAListingThatWasNotCheckedForTrademark() throws Exception {
        World w = world(false);
        Listing made = listing(w);
        letGo(w, made, false);

        assertThat(done(markPosted(w.seller(), made))).isTrue();

        assertPosted(new Ready(w, made), 1);
    }

    @ParameterizedTest(name = "reviewed={0}")
    @ValueSource(booleans = {false, true})
    void turningStrictOnHoldsAListingCheckedBeforeAndTurningItOffReleasesIt(boolean reviewed) throws Exception {
        World w = world(reviewed);
        serve("etsy-legacy", "Unrelatedfictionalmark");
        Listing made = listing(w);
        letGo(w, made, reviewed);
        Ready r = new Ready(w, fresh(made));

        policy(w, TrademarkVerification.REQUIRE_COMPLETE_CATALOG);
        assertHeld(r, w.seller(), Block.TRADEMARK_UNVERIFIED);

        policy(w, TrademarkVerification.LEGACY);
        assertThat(done(markPosted(w.seller(), r.listing()))).isTrue();
        assertPosted(r, 0);
    }
}
