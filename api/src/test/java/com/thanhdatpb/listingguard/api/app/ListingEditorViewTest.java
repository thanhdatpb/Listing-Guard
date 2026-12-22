package com.thanhdatpb.listingguard.api.app;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.thanhdatpb.listingguard.api.app.api.AnchorRef;
import com.thanhdatpb.listingguard.api.app.api.ListingEditorView;
import com.thanhdatpb.listingguard.api.app.api.PreviewZone;
import com.thanhdatpb.listingguard.api.app.nav.AppNav;
import com.thanhdatpb.listingguard.api.workspace.review.ReviewModels.Comment;
import java.util.ArrayList;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ListingEditorViewTest {

    @Test
    void declaresNewTabsAndOmitsDisabledOrUnauthorizedTabsFromJson() throws Exception {
        var registry = new ArrayList<>(ListingEditorView.PILOT_TABS);
        registry.add(new ListingEditorView.Tab("EXAMPLE", "app.listingtab.example", "example.enabled", "VIEW_EXAMPLE"));
        var view = ListingEditorView.of(registry, flag -> !flag.contains(".assets."), permission -> !permission.equals("VIEW_EXAMPLE"));
        var json = new ObjectMapper().valueToTree(view);
        assertThat(json.path("tabs").findValuesAsText("id")).containsExactly("CONTENT", "HISTORY");
        assertThat(json.path("tabs").get(0).path("permission").asText()).isEqualTo("VIEW_LISTING");
        assertThat(json.path("tabs").get(0).path("flag").asText()).endsWith(".content.enabled");
        var all = ListingEditorView.of(registry, flag -> true, permission -> true);
        assertThat(all.tabs()).extracting(ListingEditorView.Tab::id).containsExactly("CONTENT", "ASSETS", "HISTORY", "EXAMPLE");
    }

    @Test
    void reservedRolesAllHaveAnEmptyMenuAndNoScreenGrants() {
        var access = new ScreenAccess(null, null, null, null, null, null, null, null, null, null, null);
        for (var role : AppNav.ReservedRole.values()) {
            assertThat(role.menu().groups()).isEmpty();
            for (var screen : ScreenId.values()) {
                assertThat(access.check(role, screen)).isEqualTo(ScreenAccess.Decision.HIDDEN);
            }
        }
        assertThat(AppNav.ReservedRole.values()).contains(AppNav.ReservedRole.PRODUCT_DESIGN, AppNav.ReservedRole.MARVEL);
    }

    @Test
    void existingCommentHasACellAnchor() {
        UUID root = UUID.randomUUID();
        UUID child = UUID.randomUUID();
        var comment = new Comment(UUID.randomUUID(), null, root, child, "title", null, null, null, "Demo", null, null, null, null);
        assertThat(AnchorRef.fromComment(comment)).isEqualTo(new AnchorRef(AnchorRef.Kind.CELL, child, "title", null));
        var whole = new Comment(UUID.randomUUID(), null, root, null, null, null, null, null, "Demo", null, null, null, null);
        assertThat(AnchorRef.fromComment(whole)).isEqualTo(new AnchorRef(AnchorRef.Kind.CELL, root, null, null));
        assertThat(PreviewZone.values()).extracting(PreviewZone::name).containsExactly("IMAGE", "APLUS", "VIDEO", "TEXT");
    }
}
