package com.thanhdatpb.listingguard.api.workspace.audit;

import static com.thanhdatpb.listingguard.api.console.ConsoleTestSupport.signedIn;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.thanhdatpb.listingguard.api.console.ConsoleAccount;
import com.thanhdatpb.listingguard.api.perf.CountingDataSourceConfig;
import com.thanhdatpb.listingguard.api.perf.QueryCounter;
import com.thanhdatpb.listingguard.api.workspace.ListingEditor;
import com.thanhdatpb.listingguard.api.workspace.ListingStatusService;
import com.thanhdatpb.listingguard.api.workspace.ListingStatusService.Block;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceExports;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.WorkspaceException;
import com.thanhdatpb.listingguard.api.workspace.assets.ImageTextReader;
import com.thanhdatpb.listingguard.api.workspace.assets.ListingAssets;
import com.thanhdatpb.listingguard.api.workspace.family.FamilyExports;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectService;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectSettings;
import com.thanhdatpb.listingguard.api.workspace.review.ReviewService.SubmitResult;
import com.thanhdatpb.listingguard.image.ocr.OcrReader;
import com.thanhdatpb.listingguard.image.sidecar.SidecarState;
import java.awt.Color;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;

/** ADR-107: the printed design, what people confirm about it, when that stops counting and what a project that asks for it holds back. All of it is made up. */
@Import(CountingDataSourceConfig.class)
@TestPropertySource(properties = {"listing-guard.app.nav.enabled=true", "listing-guard.app.web.enabled=true", "listing-guard.console.mode=workspace",
        "listing-guard.workspace.assets.enabled=true", "listing-guard.ai.sidecar.base-url=http://127.0.0.1:9",
        "listing-guard.workspace.image-text.auto-start=false"})
class DesignReviewIntegrationTest extends ReviewBase {

    private static final String PICTURES = ImageTextFixtures.folder();

    @DynamicPropertySource
    static void picturesDirectory(DynamicPropertyRegistry registry) {
        registry.add("listing-guard.workspace.assets.directory", () -> PICTURES);
    }

    @Autowired private ProjectService projectService;
    @Autowired private ListingAssets assets;
    @Autowired private ImageTextReader imageReader;
    @Autowired private ListingEditor editor;
    @MockitoSpyBean private AuditWorker background;
    @MockitoBean private OcrReader ocr;

    private final ObjectMapper json = new ObjectMapper();

    @BeforeEach
    void fakes() {
        doReturn(true).when(background).backgroundAvailable();
        when(ocr.state()).thenReturn(SidecarState.READY);
    }

    private void require(Set_ s) {
        projectService.putSetting(actorOf(s.w().owner()), s.w().alpha().id(), ProjectSettings.DESIGN_REVIEW,
                ProjectSettings.DesignReview.REQUIRE_CONFIRMATION.name());
        nextRequest();
    }

    private ListingStatusService.Verdict verdict(Listing listing) {
        return statuses.verdicts(listing.clientId(), List.of(listing.id())).get(listing.id());
    }

    private void type(Set_ s, Listing listing, String text) {
        nextRequest();
        editor.save(actorOf(s.w().seller()), listing.id(), fresh(listing).version(), Map.of(), text, null, true);
        cleanAgain(s.shop());
    }

    private MvcResult call(ConsoleAccount who, AbstractMockHttpServletRequestBuilder<?> request) throws Exception {
        nextRequest();
        return mvc.perform(request.with(signedIn(userOf(who))).with(csrf().asHeader())).andReturn();
    }

    private JsonNode data(ConsoleAccount who, AbstractMockHttpServletRequestBuilder<?> request) throws Exception {
        MvcResult result = call(who, request);
        String body = result.getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(result.getResponse().getStatus()).as(body).isEqualTo(200);
        return json.readTree(body).path("data");
    }

    private static String design(Listing listing) {
        return "/app-api/listings/" + listing.id() + "/design";
    }

    private JsonNode read(ConsoleAccount who, Listing listing) throws Exception {
        return data(who, get(design(listing))).path("selected");
    }

    private JsonNode noText(ConsoleAccount who, Listing listing) throws Exception {
        return data(who, post(design(listing) + "/no-text").contentType(MediaType.APPLICATION_JSON).content("{\"declared\":true}"));
    }

    private JsonNode confirm(ConsoleAccount who, Listing listing, String identity) throws Exception {
        return data(who, post(design(listing) + "/confirm").contentType(MediaType.APPLICATION_JSON).content("{\"identity\":\"" + identity + "\"}"));
    }

    private void confirmed(Set_ s, Listing listing) throws Exception {
        JsonNode answer = confirm(s.w().reviewer(), listing, read(s.w().reviewer(), listing).path("identity").asText());
        assertThat(answer.path("outcome").asText()).as(answer.toString()).isEqualTo("DONE");
    }

    private static FamilyExports.Options clipboard() {
        return new FamilyExports.Options(FamilyExports.Scope.WHOLE, true, false, "", "", WorkspaceExports.Kind.BULK, WorkspaceExports.Medium.CLIPBOARD,
                null, false, false, false, null);
    }

    @Test
    void aProjectThatDoesNotAskKeepsItsFlowAndAConfirmationStillGoesStaleWhenTheTextChanges() throws Exception {
        Set_ s = cleanSet(1);
        assertThat(verdict(fresh(s.parent())).blocks()).isEmpty();
        approved(s);
        assertThat(statusesOf(s)).containsOnly("APPROVED");

        type(s, s.child(1), "Morning fuel\nBắt đầu ngày mới");
        JsonNode typed = read(s.w().reviewer(), s.child(1));
        assertThat(typed.path("textState").path("code").asText()).isEqualTo("ENTERED");
        assertThat(typed.path("text").asText()).isEqualTo("Morning fuel\nBắt đầu ngày mới");
        assertThat(typed.path("previousKnown").asBoolean()).isTrue();
        assertThat(typed.path("previousText").isNull()).isTrue();
        assertThat(typed.path("diff").findValuesAsText("kind")).containsExactly("ADDED", "ADDED");
        confirmed(s, s.child(1));
        assertThat(read(s.w().reviewer(), s.child(1)).path("state").path("code").asText()).isEqualTo("CONFIRMED");

        type(s, s.child(1), "Morning fuel\nEvening rest");
        JsonNode changed = read(s.w().reviewer(), s.child(1));
        assertThat(changed.path("state").path("code").asText()).isEqualTo("CHANGED");
        assertThat(changed.path("history")).hasSize(1);
        assertThat(changed.path("history").get(0).path("text").asText()).contains("Bắt đầu ngày mới");
        assertThat(verdict(fresh(s.child(1))).blocks()).doesNotContain(Block.DESIGN_CHANGED, Block.DESIGN_UNCONFIRMED);
    }

    @Test
    void aProjectThatAsksHoldsApprovalAndExportUntilAReviewerConfirmsWhatIsThereNow() throws Exception {
        Set_ s = cleanSet(1);
        require(s);
        assertThat(verdict(fresh(s.parent())).blocks()).contains(Block.DESIGN_TEXT_MISSING);
        // without the text or the statement it is not sent: that is the seller's part
        assertThat(send(s.w().seller(), s).result()).isEqualTo(SubmitResult.BLOCKED);

        for (Listing row : s.family()) {
            assertThat(noText(s.w().seller(), row).path("outcome").asText()).isEqualTo("DONE");
            assertThat(verdict(fresh(row)).blocks()).containsExactly(Block.DESIGN_UNCONFIRMED);
        }
        // it may be sent unconfirmed: the reviewer is who confirms
        sent(s);
        assertThat(approve(s.w().reviewer(), s).done()).isFalse();
        // the seller does not confirm
        String identity = read(s.w().seller(), s.child(1)).path("identity").asText();
        MvcResult refused = call(s.w().seller(), post(design(s.child(1)) + "/confirm").contentType(MediaType.APPLICATION_JSON)
                .content("{\"identity\":\"" + identity + "\"}"));
        assertThat(refused.getResponse().getStatus()).isEqualTo(403);
        confirmed(s, s.parent());
        assertThat(approve(s.w().reviewer(), s).done()).as("a family is confirmed row by row").isFalse();
        confirmed(s, s.child(1));
        assertThat(approve(s.w().reviewer(), s).done()).isTrue();
        assertThat(familyExports.export(actorOf(s.w().seller()), List.of(s.parent().id()), clipboard(), 2).clipboard()).contains(s.child(1).sku());

        // the text is changed after the approval: the declaration goes, the confirmation no longer counts
        type(s, s.child(1), "A new print");
        assertThat(verdict(fresh(s.child(1))).blocks()).contains(Block.DESIGN_CHANGED);
        assertThatThrownBy(() -> familyExports.export(actorOf(s.w().seller()), List.of(s.parent().id()), clipboard(), 2))
                .isInstanceOf(WorkspaceException.class);
        // a confirmation of what was seen before the change is stale
        assertThat(confirm(s.w().reviewer(), s.child(1), identity).path("outcome").asText()).isEqualTo("REJECTED");
        confirmed(s, s.child(1));
        assertThat(read(s.w().reviewer(), s.child(1)).path("history")).hasSize(2);
        assertThat(verdict(fresh(s.child(1))).blocks()).doesNotContain(Block.DESIGN_CHANGED, Block.DESIGN_UNCONFIRMED);

        assertThat(data(s.w().reviewer(), post(design(s.child(1)) + "/revoke")).path("outcome").asText()).isEqualTo("DONE");
        assertThat(verdict(fresh(s.child(1))).blocks()).contains(Block.DESIGN_UNCONFIRMED);
        assertThat(read(s.w().reviewer(), s.child(1)).path("history")).hasSize(3);
    }

    @Test
    void theExportNeverCarriesThePrintedText() {
        Set_ s = cleanSet(1);
        type(s, s.child(1), "Zzyzzx private print");
        sent(s);
        assertThat(approve(s.w().reviewer(), s).done()).isTrue();
        assertThat(familyExports.export(actorOf(s.w().seller()), List.of(s.parent().id()), clipboard(), 2).clipboard())
                .contains(s.child(1).sku()).doesNotContain("Zzyzzx");
    }

    @Test
    void picturesStaleTheConfirmationAndWhatCouldNotBeReadIsSaid() throws Exception {
        Set_ s = cleanSet(1);
        require(s);
        Listing row = s.child(1);
        type(s, row, "Morning fuel");
        assertThat(read(s.w().reviewer(), row).path("warnings").findValuesAsText("code")).containsExactly("NO_PICTURE");
        confirmed(s, row);

        var picture = assets.add(actorOf(s.w().seller()), row.id(), ListingAssets.Kind.DESIGN, ImageTextFixtures.picture(Color.RED));
        cleanAgain(s.shop());
        JsonNode added = read(s.w().reviewer(), row);
        assertThat(added.path("state").path("code").asText()).isEqualTo("CHANGED");
        assertThat(added.path("pictures").path("addedSinceReview").get(0).asText()).isEqualTo(picture.id().toString());
        assertThat(added.path("warnings").findValuesAsText("code")).containsExactly("PICTURE_NOT_READ");
        assertThat(verdict(fresh(row)).blocks()).contains(Block.DESIGN_CHANGED);

        // a picture with nothing read is said to be that, never to be safe, and reading it does not change the design
        String identity = added.path("identity").asText();
        when(ocr.read(any())).thenReturn(ImageTextFixtures.reading());
        for (int i = 0; i < 100 && imageReader.readNext(); i++) {
            // one picture at a time
        }
        JsonNode empty = read(s.w().reviewer(), row);
        assertThat(empty.path("warnings").findValuesAsText("code")).containsExactly("PICTURE_NO_TEXT");
        assertThat(empty.path("identity").asText()).isEqualTo(identity);
        jdbc.update("UPDATE workspace_listing_asset SET ocr_status = 'FAILED' WHERE id = ?", picture.id());
        assertThat(read(s.w().reviewer(), row).path("warnings").findValuesAsText("code")).containsExactly("PICTURE_NOT_READ");

        confirmed(s, row);
        assets.remove(actorOf(s.w().seller()), row.id(), picture.id());
        JsonNode removed = read(s.w().reviewer(), row);
        assertThat(removed.path("state").path("code").asText()).isEqualTo("CHANGED");
        assertThat(removed.path("pictures").path("removedSinceReview").asInt()).isEqualTo(1);
    }

    @Test
    void nobodyConfirmsTheirOwnPictureAndAnOutsiderSeesNothing() throws Exception {
        Set_ s = cleanSet(1);
        Listing row = s.child(1);
        type(s, row, "Morning fuel");
        var picture = assets.add(actorOf(s.w().owner()), row.id(), ListingAssets.Kind.DESIGN, ImageTextFixtures.picture(Color.BLUE));
        JsonNode own = read(s.w().owner(), row);
        assertThat(own.path("canConfirm").asBoolean()).isFalse();
        assertThat(own.path("whyNot").asText()).isNotBlank();
        assertThat(confirm(s.w().owner(), row, own.path("identity").asText()).path("outcome").asText()).isEqualTo("REJECTED");

        for (String path : List.of(design(row), "/app-api/listings/" + row.id() + "/images/" + picture.id() + "/file")) {
            assertThat(call(s.w().outsider(), get(path)).getResponse().getStatus()).as(path).isEqualTo(404);
        }
        assertThat(call(s.w().outsider(), post(design(row) + "/revoke")).getResponse().getStatus()).isEqualTo(404);
    }

    @Test
    void theDesignOfAFamilyIsReadWithinTheBudgetAndTakesTheLongestText() throws Exception {
        Set_ s = cleanSet(2);
        require(s);
        String longest = "ă".repeat(1000) + "\n" + "b".repeat(999);
        type(s, s.child(2), longest);
        var counted = QueryCounter.count(() -> call(s.w().reviewer(), get(design(s.parent())).param("row", s.child(2).id().toString())));
        JsonNode found = json.readTree(counted.result().getResponse().getContentAsString(StandardCharsets.UTF_8)).path("data");
        assertThat(found.path("required").asBoolean()).isTrue();
        assertThat(found.path("rows")).hasSize(3);
        assertThat(found.path("selected").path("text").asText()).isEqualTo(longest);
        assertThat(counted.count()).as(counted.describe()).isLessThanOrEqualTo(15);
    }
}
