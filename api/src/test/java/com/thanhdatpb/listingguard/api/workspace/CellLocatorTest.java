package com.thanhdatpb.listingguard.api.workspace;

import static com.thanhdatpb.listingguard.api.workspace.PlanFixtures.FIELDS;
import static com.thanhdatpb.listingguard.api.workspace.PlanFixtures.grid;
import static com.thanhdatpb.listingguard.api.workspace.PlanFixtures.row;
import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.thanhdatpb.listingguard.api.workspace.CellLocator.Cell;
import com.thanhdatpb.listingguard.api.workspace.ImportModels.Params;
import com.thanhdatpb.listingguard.api.workspace.ListingImportService.Draft;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Template;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceProperties.EditScope;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.Marketplace;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.TemplateKind;
import com.thanhdatpb.listingguard.workspace.sheets.SheetGrid;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** The cells the field of a finding is in (ADR-073 §6), without a database. Every SKU and text is invented. */
class CellLocatorTest {

    private final StandardTargets targets = StandardTargets.load();
    private final CellLocator locator = new CellLocator(new ListingContent(targets, EtsyFields.load(), new ObjectMapper()), targets);

    private record Fixture(Template template, Map<String, String> data) {
    }

    private static Fixture amazon() {
        PlanFixtures f = new PlanFixtures(EditScope.OWN);
        f.account(Marketplace.AMAZON);
        SheetGrid grid = grid(FIELDS, List.of(row("P-1", "Synthetic shirt", "parent", "", "", "", "", ""),
                row("P-1-S", "Synthetic shirt S", "child", "P-1", "", "Warm and snug", "S", "yes")));
        Params params = f.params(TemplateKind.AMAZON_BULK, grid, f.memberId);
        Template template = f.template(TemplateKind.AMAZON_BULK, FIELDS, params);
        Draft draft = f.service.prepare(f.admin, params, grid).drafts.stream().filter(d -> d.sku().equals("P-1-S")).findFirst().orElseThrow();
        return new Fixture(template, draft.data());
    }

    @Test
    void theFieldOfAFindingIsTheColumnItsStandardFieldWasBuiltFrom() {
        Fixture fixture = amazon();

        List<Cell> title = locator.locate(Marketplace.AMAZON, fixture.template(), fixture.data(), "title");

        assertThat(title).hasSize(1);
        assertThat(title.get(0).textIn(fixture.data())).isEqualTo("Synthetic shirt S");
        assertThat(title.get(0).put(fixture.data(), "Plain shirt S")).isEqualTo("Plain shirt S");
    }

    @Test
    void anEntryOfAListCountsOnlyTheColumnsThatHaveText() {
        Fixture fixture = amazon();

        List<Cell> first = locator.locate(Marketplace.AMAZON, fixture.template(), fixture.data(), "bullet_points[0]");

        assertThat(first).hasSize(1);
        assertThat(first.get(0).textIn(fixture.data())).as("bullet_point1 is empty, so the first bullet is in the second column").isEqualTo("Warm and snug");
        assertThat(locator.locate(Marketplace.AMAZON, fixture.template(), fixture.data(), "bullet_points[1]")).isEmpty();
    }

    @Test
    void aColumnNumberNamesThatColumnAndAFieldNoColumnHoldsIsNowhere() {
        Fixture fixture = amazon();
        int index = fixture.template().columns().stream().filter(c -> c.key().equals("size_name")).findFirst().orElseThrow().index();

        assertThat(locator.locate(Marketplace.AMAZON, fixture.template(), fixture.data(), "col:" + index)).extracting(Cell::key).containsExactly("size_name");
        assertThat(locator.locate(Marketplace.AMAZON, fixture.template(), fixture.data(), "col:999")).isEmpty();
        assertThat(locator.locate(Marketplace.AMAZON, fixture.template(), fixture.data(), "col:x")).isEmpty();
        assertThat(locator.locate(Marketplace.AMAZON, fixture.template(), fixture.data(), "materials")).isEmpty();
        assertThat(locator.locate(Marketplace.AMAZON, fixture.template(), fixture.data(), "bullet_points[x]")).isEmpty();
    }

    @Test
    void whatNamesTheRowOrItsSetIsNeverWritten() {
        Fixture fixture = amazon();

        assertThat(locator.editable(Marketplace.AMAZON, fixture.template(), fixture.data(), "item_sku")).isFalse();
        assertThat(locator.editable(Marketplace.AMAZON, fixture.template(), fixture.data(), "parent_sku")).isFalse();
        assertThat(locator.editable(Marketplace.AMAZON, fixture.template(), fixture.data(), "parentage")).isFalse();
        assertThat(locator.editable(Marketplace.AMAZON, fixture.template(), fixture.data(), "item_name")).isTrue();
        assertThat(locator.editableHeaders(Marketplace.AMAZON, fixture.template(), fixture.data())).contains("item_name", "bullet_point2", "x_custom_flag")
                .doesNotContain("item_sku", "parent_sku", "parentage");
    }

    @Test
    void anEntryOfACellThatHoldsAListIsCutAndPutBackWithoutTouchingTheOthers() {
        Cell tag = new Cell("tags", "TAGS", 1, ",");
        Map<String, String> data = Map.of("tags", "mug,zeta,gift");

        assertThat(tag.whole()).isFalse();
        assertThat(tag.textIn(data)).isEqualTo("zeta");
        assertThat(tag.put(data, "plain")).isEqualTo("mug,plain,gift");
        assertThat(tag.without(data)).isEqualTo("mug,gift");
        assertThat(new Cell("tags", "TAGS", 9, ",").put(data, "x")).isEqualTo("mug,zeta,gift");
    }

    @Test
    void aColumnIsFoundByItsHeaderIgnoringCaseAndTheSpacesAtTheEnds() {
        Fixture fixture = amazon();

        assertThat(locator.column(fixture.template(), " ITEM_NAME ")).map(Cell::key).contains("item_name");
        assertThat(locator.column(fixture.template(), "nothing")).isEmpty();
    }
}
