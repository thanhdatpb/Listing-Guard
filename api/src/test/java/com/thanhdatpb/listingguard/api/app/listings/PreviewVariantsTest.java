package com.thanhdatpb.listingguard.api.app.listings;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.thanhdatpb.listingguard.api.app.listings.ListingPreviewView.Variant;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ListingRole;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ListingSource;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ListingStatus;
import com.thanhdatpb.listingguard.api.workspace.family.FamilyModels.Family;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** The variants of the preview (ADR-121) come from the theme and the attribute columns; what these do not say is not guessed. */
class PreviewVariantsTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static Listing listing(String sku, String theme, Map<String, String> attributes) {
        ObjectNode fields = JSON.createObjectNode().put("title", "Red cotton shirt size M");
        if (!theme.isEmpty()) {
            fields.put("variation_theme", theme);
        }
        ObjectNode columns = fields.putObject("attributes");
        attributes.forEach(columns::put);
        return new Listing(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), null, sku, null, ListingRole.STANDALONE, "Red cotton shirt size M", Map.of(), fields,
                "hash", null, ListingStatus.DRAFT, ListingSource.IMPORT, null, 1, Instant.EPOCH, Instant.EPOCH, null);
    }

    private static Family family(String theme, List<Map<String, String>> children) {
        List<Listing> rows = new java.util.ArrayList<>();
        children.forEach(columns -> rows.add(listing("TEE-RED-M-" + (rows.size() + 1), "", columns)));
        return new Family(UUID.randomUUID(), "TEE", listing("TEE", theme, Map.of()), rows);
    }

    /** The groups as "CODE name: a, b", the value of the first child in brackets. */
    private static List<String> drawn(Family family) {
        return PreviewVariants.of(family, family.children().get(0).id()).groups().stream().map(group -> group.code() + " " + group.name() + ": "
                + String.join(", ", group.items().stream().map(PreviewVariantsTest::shown).toList())).toList();
    }

    private static String shown(Variant variant) {
        return variant.selected() ? "[" + variant.name() + "]" : variant.name();
    }

    @Test
    void theThemeSaysWhichColumnsAreDrawnAndInWhichOrder() {
        List<Map<String, String>> children = List.of(Map.of("color_name", "Red", "size_name", "S", "fabric_type", "Cotton"),
                Map.of("color_name", "Blue", "size_name", "S", "fabric_type", "Linen"));
        assertThat(drawn(family("SizeName-ColorName", children))).containsExactly("SIZE Size: [S]", "COLOR Color: [Red], Blue");
        assertThat(drawn(family("color_name", children))).containsExactly("COLOR Color: [Red], Blue");
        // a column of its own that the theme names
        assertThat(drawn(family("Fabric Type / Size", children))).containsExactly("OTHER Fabric type: [Cotton], Linen", "SIZE Size: [S]");
    }

    @Test
    void aColumnIsNotReadOutOfTheMiddleOfAThemeWord() {
        assertThat(drawn(family("SizeName-ColorName", List.of(Map.of("color_name", "Red", "size_name", "S", "name", "Anna"),
                Map.of("color_name", "Red", "size_name", "M", "name", "Ben"))))).containsExactly("SIZE Size: [S], M", "COLOR Color: [Red]");
    }

    @Test
    void withoutAThemeOnlyColourSizeAndStyleAreVariations() {
        assertThat(drawn(family("", List.of(Map.of("Kích cỡ", "S", "Màu sắc", "Đỏ", "material", "Cotton"), Map.of("Kích cỡ", "M", "Màu sắc", "Đỏ", "material", "Linen")))))
                .containsExactly("COLOR Màu sắc: [Đỏ]", "SIZE Kích cỡ: [S], M");
        assertThat(drawn(family("", List.of(Map.of("color[marketplace_id=X]#1.value", "Red"), Map.of("color[marketplace_id=X]#1.value", "Blue")))))
                .containsExactly("COLOR Color: [Red], Blue");
    }

    @Test
    void childrenTheColumnsDoNotTellApartAreNamedByTheirSkuAndNothingIsReadFromTheTitleOrTheSku() {
        assertThat(drawn(family("Color-Size", List.of(Map.of(), Map.of())))).containsExactly("SKU SKU: [TEE-RED-M-1], TEE-RED-M-2");
        assertThat(drawn(family("Color-Size", List.of(Map.of("color", "Red", "size", "S"), Map.of("color", "Blue"), Map.of("color", "Green", "size", "M"),
                Map.of("color", "Green", "size", "M"))))).containsExactly("COLOR Color: [Red]", "SIZE Size: [S]", "SKU SKU: TEE-RED-M-2, TEE-RED-M-3, TEE-RED-M-4");
        // a theme none of the columns answers
        assertThat(drawn(family("Scent", List.of(Map.of("color", "Red"), Map.of("color", "Blue"))))).containsExactly("SKU SKU: [TEE-RED-M-1], TEE-RED-M-2");
    }

    @Test
    void aListingThatStandsAloneHasNoVariants() {
        Family alone = new Family(UUID.randomUUID(), null, listing("LONE", "Color", Map.of("color", "Red")), List.of());
        assertThat(PreviewVariants.of(alone, alone.parent().id()).groups()).isEmpty();
    }
}
