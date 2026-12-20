package com.thanhdatpb.listingguard.api.workspace.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.when;

import com.thanhdatpb.listingguard.api.workspace.ListingStatusService;
import com.thanhdatpb.listingguard.api.workspace.ListingStatusService.Block;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceExports;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.WorkspaceException;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceOverrides;
import com.thanhdatpb.listingguard.api.workspace.assets.ImageTextReader;
import com.thanhdatpb.listingguard.api.workspace.assets.ListingAssets;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditTypes.TrademarkReason;
import com.thanhdatpb.listingguard.api.workspace.family.FamilyExports;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.ProjectException;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectService;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectSettings;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectSettings.TrademarkVerification;
import com.thanhdatpb.listingguard.api.workspace.review.ReviewService.SubmitResult;
import com.thanhdatpb.listingguard.image.ocr.OcrReader;
import com.thanhdatpb.listingguard.image.sidecar.SidecarState;
import java.awt.Color;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

@TestPropertySource(properties = {"listing-guard.workspace.assets.enabled=true", "listing-guard.ai.sidecar.base-url=http://127.0.0.1:9",
        "listing-guard.workspace.image-text.auto-start=false"})
class StrictTrademarkPublicationIntegrationTest extends ReviewBase {

    private static final String PICTURES = ImageTextFixtures.folder();

    @DynamicPropertySource
    static void picturesDirectory(DynamicPropertyRegistry registry) {
        registry.add("listing-guard.workspace.assets.directory", () -> PICTURES);
    }

    @Autowired private ProjectService projectService;
    @Autowired private WorkspaceOverrides overrides;
    @Autowired private com.thanhdatpb.listingguard.api.workspace.WorkspaceTemplates templates;
    @Autowired private ListingAssets assets;
    @Autowired private ImageTextReader imageReader;
    @MockitoSpyBean private AuditWorker background;
    @MockitoBean private OcrReader ocr;

    @BeforeEach
    void workerIsAvailableWhileTheTestDrainsItsQueue() {
        doReturn(true).when(background).backgroundAvailable();
    }

    private void policy(Set_ s, TrademarkVerification policy) {
        projectService.putSetting(actorOf(s.w().owner()), s.w().alpha().id(), ProjectSettings.TRADEMARK_VERIFICATION, policy.name());
        nextRequest();
    }

    private ListingStatusService.Verdict verdict(Listing listing) {
        return statuses.verdicts(listing.clientId(), List.of(listing.id())).get(listing.id());
    }

    private static FamilyExports.Options options(WorkspaceExports.Medium medium) {
        return new FamilyExports.Options(FamilyExports.Scope.WHOLE, true, false, "", "",
                WorkspaceExports.Kind.BULK, medium, null, false, false, false, null);
    }

    static Stream<Arguments> historicalReasons() {
        return Arrays.stream(TrademarkVerification.values()).flatMap(policy ->
                Stream.concat(Arrays.stream(TrademarkReason.values()), Stream.of((TrademarkReason) null))
                        .map(reason -> Arguments.of(policy, reason)));
    }

    @ParameterizedTest
    @MethodSource("historicalReasons")
    void gateAndOldOverrideRespectProjectPolicy(TrademarkVerification policy, TrademarkReason reason) {
        Set_ s = cleanSet(1);
        Listing row = fresh(s.parent());
        jdbc.update("UPDATE workspace_listing_audit SET trademark_reason = ?, trademark_ran = ? WHERE client_id = ? AND listing_id = ?",
                reason == null ? null : reason.name(), reason == TrademarkReason.RAN, row.clientId(), row.id());
        policy(s, policy);

        boolean legacy = policy == TrademarkVerification.LEGACY;
        assertThat(verdict(row).mayGo()).isEqualTo(legacy && reason != null && !reason.holdsBack());
        overrides.add(row.clientId(), row.id(), s.w().owner().getId(), "fixture", row.contentHash(), "CLEAN", "INCOMPLETE");
        assertThat(verdict(row).mayGo()).isEqualTo(legacy);
        assertThat(verdict(row).mandatoryBlock()).isEqualTo(!legacy);
    }

    @Test
    void strictAuditAllowsCleanListingsAndKeepsHighRiskOverridePermission() {
        Set_ s = cleanSet(1);
        policy(s, TrademarkVerification.REQUIRE_COMPLETE_CATALOG);
        serve("strict-fixture", "Unrelatedfictionalmark");
        audit();

        assertThat(verdict(fresh(s.parent())).mayGo()).isTrue();
        assertThat(findingsOf(s.parent())).noneMatch(f -> "CATALOG".equals(f.get("source")));
        sent(s);
        assertThat(approve(s.w().reviewer(), s).done()).isTrue();
        var result = familyExports.export(actorOf(s.w().seller()), List.of(s.parent().id()), options(WorkspaceExports.Medium.CLIPBOARD), 2);
        assertThat(result.clipboard()).contains(s.parent().sku(), s.child(1).sku());

        // Hold the persisted verification evidence fixed and exercise the business severity decisions.
        jdbc.update("UPDATE workspace_listing_audit SET warning_count = 1, state = 'WARNING' WHERE listing_id = ?", s.parent().id());
        assertThat(verdict(fresh(s.parent())).mayGo()).isTrue();
        jdbc.update("UPDATE workspace_listing_audit SET error_count = 1, state = 'ERROR' WHERE listing_id = ?", s.parent().id());
        assertThat(verdict(fresh(s.parent())).blocks()).contains(Block.ERROR);
        overrides.add(s.w().client(), s.parent().id(), s.w().owner().getId(), "fixture", fresh(s.parent()).contentHash(), "ERROR", "ERROR");
        assertThat(verdict(fresh(s.parent())).mayGo()).isTrue();
    }

    @Test
    void policyChangeAfterApprovalRequiresNewEvidenceAndRejectsUnauthorizedChanges() {
        Set_ s = cleanSet(1);
        approved(s);
        var roots = List.of(s.parent().id());
        var actor = actorOf(s.w().seller());
        var options = options(WorkspaceExports.Medium.TXT);
        assertThat(familyExports.plan(actor, roots, options).preview().exportable()).isEqualTo(2);
        assertThatThrownBy(() -> projectService.putSetting(actor, s.w().alpha().id(), ProjectSettings.TRADEMARK_VERIFICATION,
                TrademarkVerification.REQUIRE_COMPLETE_CATALOG.name())).isInstanceOf(ProjectException.class);
        assertThatThrownBy(() -> projectService.putSetting(actor, s.w().beta().id(), ProjectSettings.TRADEMARK_VERIFICATION,
                TrademarkVerification.REQUIRE_COMPLETE_CATALOG.name())).isInstanceOf(ProjectException.class);

        policy(s, TrademarkVerification.REQUIRE_COMPLETE_CATALOG);
        assertThat(familyExports.plan(actor, roots, options).preview().exportable()).isZero();
        assertThatThrownBy(() -> familyExports.export(actor, roots, options, 2)).isInstanceOf(WorkspaceException.class);
        assertThat(statusesOf(s)).containsOnly("APPROVED");
    }

    @Test
    void aCurrentPreviewCannotSurviveWithdrawnApproval() {
        Set_ s = cleanSet(1);
        policy(s, TrademarkVerification.REQUIRE_COMPLETE_CATALOG);
        serve("strict-withdraw", "Unrelatedfictionalmark");
        audit();
        sent(s);
        assertThat(approve(s.w().reviewer(), s).done()).isTrue();

        var actor = actorOf(s.w().seller());
        var roots = List.of(s.parent().id());
        var options = options(WorkspaceExports.Medium.CLIPBOARD);
        assertThat(familyExports.plan(actor, roots, options).preview().exportable()).isEqualTo(2);
        reviews.withdraw(actor, s.parent().id());
        assertThat(verdict(s.parent()).mandatoryBlock()).isFalse();
        assertThat(familyExports.plan(actor, roots, options).preview().exportable()).isZero();
        assertThatThrownBy(() -> familyExports.export(actor, roots, options, 2)).isInstanceOf(WorkspaceException.class);

        sent(s);
        assertThat(approve(s.w().reviewer(), s).done()).isTrue();
        assertThat(familyExports.export(actor, roots, options, 2).clipboard()).contains(s.parent().sku(), s.child(1).sku());
    }

    @Test
    void aCompletedAuditCannotAuthorizeAnExportWhileTheBackgroundWorkerIsUnavailable() {
        Set_ s = cleanSet(1);
        policy(s, TrademarkVerification.REQUIRE_COMPLETE_CATALOG);
        serve("strict-worker", "Unrelatedfictionalmark");
        audit();
        assertThat(verdict(s.parent()).mayGo()).isTrue();

        doReturn(false).when(background).backgroundAvailable();
        assertThat(verdict(s.parent()).blocks()).contains(Block.TRADEMARK_SERVICE_UNAVAILABLE);
        assertThat(verdict(s.parent()).mayGo()).isFalse();
    }

    @Test
    void profileChangesHoldAReadyListingInANonReviewedProject() {
        Set_ s = cleanSet(1);
        projectStore.putSetting(s.w().client(), s.w().alpha().id(), ProjectSettings.REVIEW_REQUIRED_DEFINITION, "false", null);
        policy(s, TrademarkVerification.REQUIRE_COMPLETE_CATALOG);

        var actor = actorOf(s.w().seller());
        var roots = List.of(s.parent().id());
        var options = options(WorkspaceExports.Medium.CLIPBOARD);
        assertThat(familyExports.plan(actor, roots, options).preview().exportable()).isZero();
        serve("strict-profile", "Unrelatedfictionalmark");
        audit();
        assertThat(families.markReady(actor, s.parent().id(), false, null).moved()).isTrue();
        assertThat(familyExports.plan(actor, roots, options).preview().exportable()).isEqualTo(2);

        profileService.setLevel(actorOf(s.w().lead()), s.w().alpha().id(), "listing-rules:AMAZON:title_length", "OFF", "Fixture policy");
        nextRequest();
        assertThat(verdict(s.parent()).mandatoryBlock()).isTrue();
        assertThatThrownBy(() -> familyExports.export(actor, roots, options, 2)).isInstanceOf(WorkspaceException.class);

        audit();
        var result = familyExports.export(actor, roots, options, 2);
        assertThat(result.clipboard()).contains(s.parent().sku(), s.child(1).sku());
    }

    @Test
    void catalogChangesHoldAnOldPreviewAndMixedFamilyExportOnlyWritesVerifiedRows() {
        Set_ s = cleanSet(2);
        policy(s, TrademarkVerification.REQUIRE_COMPLETE_CATALOG);
        serve("strict-preview", "Unrelatedfictionalmark");
        audit();
        sent(s);
        assertThat(approve(s.w().reviewer(), s).done()).isTrue();
        var actor = actorOf(s.w().seller());
        var roots = List.of(s.parent().id());
        var options = options(WorkspaceExports.Medium.TXT);
        assertThat(familyExports.plan(actor, roots, options).preview().exportable()).isEqualTo(3);

        serve("strict-preview-next", "Differentfictionalmark");
        assertThat(verdict(s.parent()).blocks()).contains(Block.TRADEMARK_CATALOG_CHANGED);
        assertThatThrownBy(() -> familyExports.export(actor, roots, options, 3)).isInstanceOf(WorkspaceException.class);
        audit();

        jdbc.update("UPDATE workspace_listing SET readings_hash = ? WHERE id = ?", "a".repeat(64), s.child(2).id());
        var preview = familyExports.plan(actor, roots, options).preview();
        assertThat(preview.exportable()).isEqualTo(2);
        assertThat(preview.held()).extracting(WorkspaceExports.Held::sku).containsExactly(s.child(2).sku());
        assertThatThrownBy(() -> familyExports.export(actor, roots, options, 3)).isInstanceOf(WorkspaceException.class);

        var result = familyExports.export(actor, roots, options, 2);
        assertThat(new String(result.files().getFirst().bytes(), StandardCharsets.UTF_8))
                .contains(s.parent().sku() + "\t", s.child(1).sku() + "\t").doesNotContain(s.child(2).sku() + "\t");
    }

    @Test
    void mandatoryBlocksCannotBeOpenedWhileSendingOrApproving() {
        Set_ s = cleanSet(1);
        policy(s, TrademarkVerification.REQUIRE_COMPLETE_CATALOG);
        assertThat(reviews.send(actorOf(s.w().owner()), List.of(s.parent().id()), true, "fixture").getFirst().result())
                .isEqualTo(SubmitResult.BLOCKED);

        serve("strict-review", "Unrelatedfictionalmark");
        audit();
        var round = sent(s);
        audit.request(s.w().client(), s.shop().id(), AuditTypes.Reason.MANUAL, List.of(s.parent().id()), null);
        assertThat(reviews.approve(actorOf(s.w().owner()), s.parent().id(), round.id(), seen(s), true, "fixture").done()).isFalse();
        assertThat(verdict(s.parent()).blocks()).contains(Block.TRADEMARK_PENDING);
    }

    @Test
    void changesToDesignOrFullContentInvalidateExistingProof() {
        Set_ s = cleanSet(1);
        policy(s, TrademarkVerification.REQUIRE_COMPLETE_CATALOG);
        serve("strict-content", "Unrelatedfictionalmark");
        audit();
        assertThat(verdict(s.parent()).mayGo()).isTrue();

        jdbc.update("UPDATE workspace_listing SET design_text = 'New fixture text' WHERE id = ?", s.parent().id());
        assertThat(verdict(s.parent()).blocks()).contains(Block.TRADEMARK_CONTENT_CHANGED);
        audit.auditNow(s.w().client(), s.parent().id());
        assertThat(verdict(s.parent()).mayGo()).isTrue();

        jdbc.update("UPDATE workspace_listing SET content_hash = ? WHERE id = ?", "b".repeat(64), s.parent().id());
        assertThat(verdict(s.parent()).mandatoryBlock()).isTrue();
    }

    @Test
    void addingAPictureRequiresAnotherCompleteAuditIncludingOcr() {
        Set_ s = cleanSet(1);
        policy(s, TrademarkVerification.REQUIRE_COMPLETE_CATALOG);
        serve("strict-picture", "Unrelatedfictionalmark");
        audit();
        assertThat(verdict(s.child(1)).mayGo()).isTrue();

        when(ocr.state()).thenReturn(SidecarState.READY);
        assets.add(actorOf(s.w().owner()), s.child(1).id(), ListingAssets.Kind.DESIGN, ImageTextFixtures.picture(Color.GREEN));
        assertThat(verdict(s.child(1)).mandatoryBlock()).isTrue();
        audit();
        assertThat(verdict(s.child(1)).blocks()).contains(Block.TRADEMARK_UNVERIFIED);

        when(ocr.read(any())).thenReturn(ImageTextFixtures.reading("PLAIN FIXTURE TEXT"));
        for (int i = 0; i < 100 && imageReader.readNext(); i++) {
            // Drain queued images, including any remaining shared PostgreSQL fixtures.
        }
        audit();
        assertThat(verdict(s.child(1)).mayGo()).isTrue();
    }

    @Test
    void customDataMustBeAuditedBeforeItCanBeExported() {
        Set_ s = cleanSet(1);
        policy(s, TrademarkVerification.REQUIRE_COMPLETE_CATALOG);
        serve("strict-custom", "Unrelatedfictionalmark");
        audit();
        sent(s);
        assertThat(approve(s.w().reviewer(), s).done()).isTrue();
        var options = new FamilyExports.Options(FamilyExports.Scope.WHOLE, true, false, "", "",
                WorkspaceExports.Kind.CUSTOM, WorkspaceExports.Medium.TXT, null, false, false, false, null);
        var actor = actorOf(s.w().seller());
        var roots = List.of(s.parent().id());
        importCustom(s.w(), s.shop(), List.of(List.of(s.child(1).sku(), "Front", "Type a word")));
        assertThat(familyExports.plan(actor, roots, options).preview().exportable()).isZero();

        audit.auditNow(s.w().client(), s.child(1).id());
        var result = familyExports.export(actor, roots, options, 1);
        assertThat(new String(result.files().getFirst().bytes(), StandardCharsets.UTF_8)).contains("Type a word");
    }

    @Test
    void watchlistChangesAlsoInvalidateVerificationAndRawWorkbookIsUnavailable() {
        Set_ s = cleanSet(1);
        var template = templates.find(s.w().client(), s.parent().templateId()).orElseThrow();
        assertThat(templates.downloadableOriginal(s.w().client(), template)).isPresent();

        policy(s, TrademarkVerification.REQUIRE_COMPLETE_CATALOG);
        assertThat(templates.downloadableOriginal(s.w().client(), template)).isEmpty();
        serve("strict-watchlist", "Unrelatedfictionalmark");
        audit();
        assertThat(verdict(s.parent()).mayGo()).isTrue();

        watch(s.w().team(), "Anotherfictionalmark");
        assertThat(verdict(s.parent()).mandatoryBlock()).isTrue();
    }

    @Test
    void strictFamilyRemovalWritesOnlyTheDeleteOperationAndSku() {
        var w = world();
        var account = amazonShop(w, "Strict takedown fixture");
        var s = new Set_(w, account, familyWithAction(w, account, "REMOVE-SET", 1));
        cleanAgain(account);
        approved(s);
        settle(account, com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ListingStatus.EXPORTED);
        variations.stop(actorOf(w.seller()), s.parent().id(), List.of(s.child(1).id()), true);
        policy(s, TrademarkVerification.REQUIRE_COMPLETE_CATALOG);

        var options = new FamilyExports.Options(FamilyExports.Scope.CHANGED, false, true, "", "",
                WorkspaceExports.Kind.BULK, WorkspaceExports.Medium.TXT, null, false, false, false, null);
        var roots = List.of(s.parent().id());
        var actor = actorOf(w.seller());
        assertThat(familyExports.plan(actor, roots, options).preview().exportable()).isEqualTo(1);
        var out = familyExports.export(actor, roots, options, 1);
        String row = new String(out.files().getFirst().bytes(), StandardCharsets.UTF_8).lines()
                .filter(line -> line.startsWith(s.child(1).sku() + "\t")).findFirst().orElseThrow();
        assertThat(Arrays.stream(row.split("\t", -1)).filter(value -> !value.isEmpty()).toList())
                .containsExactly(s.child(1).sku(), "Delete");
    }

    @Test
    void emptyCatalogRemainsUnusableEvenIfTheRuntimeSnapshotSaysReady() {
        Set_ s = cleanSet(1);
        policy(s, TrademarkVerification.REQUIRE_COMPLETE_CATALOG);
        String version = serve("strict-empty", "Unrelatedfictionalmark");
        jdbc.update("DELETE FROM trademark_entry WHERE catalog_version_id = (SELECT id FROM trademark_catalog_version WHERE version = ?)", version);
        audit();
        assertThat(verdict(s.parent()).blocks()).contains(Block.TRADEMARK_CATALOG_UNAVAILABLE);
    }
}
