package com.thanhdatpb.listingguard.api.workspace.project;

import static org.assertj.core.api.Assertions.assertThat;

import com.thanhdatpb.listingguard.api.console.ConsoleRole;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.ProjectRole;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectPermissions.Grant;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectPermissions.Operation;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * The matrix of who may do what in a project (ADR-066 §3), one cell for each role and operation, written out as a table so a change of a cell is a change
 * of this file. {@code N} is no, {@code O} is only the listings the person is responsible for, {@code Y} is yes. The ADR holds the same table.
 */
class ProjectPermissionsTest {

    private record Row(String who, ConsoleRole role, ProjectRole member, String cells) {
    }

    /** The columns: VIEW EDIT IMPORT REVIEW INVESTIGATE_TRADEMARK EXPORT OPEN_GATE MANAGE_PROJECT MANAGE_MEMBERS MANAGE_BRANDS MANAGE_ACCOUNTS CHANGE_OWNER MANAGE_WATCHLIST MANAGE_RULE_PROFILE (ADR-067: a lead and an OWNER) MANAGE_REVIEW (ADR-072: a lead and an OWNER) RECORD_TAKEDOWN (ADR-119: a lead and an OWNER) */
    private static final List<Row> TABLE = List.of(
            new Row("OWNER (in no project)", ConsoleRole.OWNER, null, "Y Y Y Y Y Y Y Y Y Y Y Y Y Y Y Y"),
            new Row("ADMIN (in no project)", ConsoleRole.ADMIN, null, "Y N N N N N N Y Y Y Y N Y N N N"),
            new Row("ADMIN who is a REVIEWER", ConsoleRole.ADMIN, ProjectRole.REVIEWER, "Y N N Y N N N Y Y Y Y N Y N N N"),
            new Row("MEMBER, LEAD", ConsoleRole.MEMBER, ProjectRole.LEAD, "Y Y Y Y Y Y Y N Y Y Y Y Y Y Y Y"),
            new Row("MEMBER, SELLER", ConsoleRole.MEMBER, ProjectRole.SELLER, "Y O Y N N O N N N N N N N N N N"),
            new Row("MEMBER, REVIEWER", ConsoleRole.MEMBER, ProjectRole.REVIEWER, "Y N N Y N N N N N N N N N N N N"),
            new Row("MEMBER, DESIGNER (ADR-111: only the design check)", ConsoleRole.MEMBER, ProjectRole.DESIGNER, "N N N N N N N N N N N N N N N N"),
            new Row("MEMBER, not in the project", ConsoleRole.MEMBER, null, "N N N N N N N N N N N N N N N N"),
            new Row("TRADEMARK_REVIEWER, assigned", ConsoleRole.TRADEMARK_REVIEWER, ProjectRole.REVIEWER, "Y N N N Y N N N N N N N N N N N"),
            new Row("TRADEMARK_REVIEWER, unassigned", ConsoleRole.TRADEMARK_REVIEWER, null, "N N N N N N N N N N N N N N N N"),
            new Row("TRADEMARK_REVIEWER, incompatible role", ConsoleRole.TRADEMARK_REVIEWER, ProjectRole.LEAD, "N N N N N N N N N N N N N N N N"));

    private static Grant of(char cell) {
        return switch (cell) {
            case 'Y' -> Grant.YES;
            case 'O' -> Grant.OWN;
            default -> Grant.NO;
        };
    }

    @Test
    void everyRoleAndOperationHasTheCellOfTheTable() {
        Operation[] operations = Operation.values();
        for (Row row : TABLE) {
            String[] cells = row.cells().split(" ");
            assertThat(cells).as(row.who()).hasSize(operations.length);
            Map<Operation, Grant> actual = new EnumMap<>(Operation.class);
            for (int i = 0; i < operations.length; i++) {
                actual.put(operations[i], ProjectPermissions.grant(row.role(), row.member(), operations[i], null));
                assertThat(actual.get(operations[i])).as(row.who() + " / " + operations[i]).isEqualTo(of(cells[i].charAt(0)));
            }
        }
    }

    @Test
    void theColumnsOfTheTableAreTheOperationsInTheirOrder() {
        assertThat(Operation.values()).containsExactly(Operation.VIEW, Operation.EDIT, Operation.IMPORT, Operation.REVIEW, Operation.INVESTIGATE_TRADEMARK, Operation.EXPORT,
                Operation.OPEN_GATE, Operation.MANAGE_PROJECT, Operation.MANAGE_MEMBERS, Operation.MANAGE_BRANDS, Operation.MANAGE_ACCOUNTS,
                Operation.CHANGE_OWNER, Operation.MANAGE_WATCHLIST, Operation.MANAGE_RULE_PROFILE, Operation.MANAGE_REVIEW,
                Operation.RECORD_TAKEDOWN);
    }

    @Test
    void aReviewerNeverEditsAndAnAdminIsNeverAReviewerByThatAlone() {
        for (ConsoleRole role : ConsoleRole.values()) {
            assertThat(ProjectPermissions.grant(role, ProjectRole.REVIEWER, Operation.EDIT, null)).as(role + " reviewer edit")
                    .isEqualTo(role == ConsoleRole.OWNER ? Grant.YES : Grant.NO);
        }
        assertThat(ProjectPermissions.grant(ConsoleRole.ADMIN, null, Operation.REVIEW, null)).isEqualTo(Grant.NO);
    }

    @Test
    void aDesignerSeesOwnChecksAndALeadOwnerOrAdminSeesThemAll() {
        assertThat(ProjectPermissions.designChecks(ConsoleRole.MEMBER, ProjectRole.DESIGNER)).isEqualTo(Grant.OWN);
        assertThat(ProjectPermissions.designChecks(ConsoleRole.MEMBER, ProjectRole.LEAD)).isEqualTo(Grant.YES);
        assertThat(ProjectPermissions.designChecks(ConsoleRole.OWNER, null)).isEqualTo(Grant.YES);
        assertThat(ProjectPermissions.designChecks(ConsoleRole.ADMIN, null)).isEqualTo(Grant.YES);
        assertThat(ProjectPermissions.designChecks(ConsoleRole.MEMBER, ProjectRole.SELLER)).isEqualTo(Grant.NO);
        assertThat(ProjectPermissions.designChecks(ConsoleRole.MEMBER, ProjectRole.REVIEWER)).isEqualTo(Grant.NO);
        assertThat(ProjectPermissions.designChecks(ConsoleRole.MEMBER, null)).isEqualTo(Grant.NO);
        assertThat(ProjectPermissions.designChecks(ConsoleRole.TRADEMARK_REVIEWER, ProjectRole.DESIGNER)).isEqualTo(Grant.NO);
    }

    @Test
    void aDesignIsGivenToASellerOfTheProjectAndToNobodyElse() {
        for (ConsoleRole role : ConsoleRole.values()) {
            for (ProjectRole member : ProjectRole.values()) {
                assertThat(ProjectPermissions.receivesDesigns(role, member)).as(role + " " + member)
                        .isEqualTo(role != ConsoleRole.TRADEMARK_REVIEWER && member == ProjectRole.SELLER);
            }
            assertThat(ProjectPermissions.receivesDesigns(role, null)).as(role + " who is not in the project").isFalse();
        }
    }

    @Test
    void theExportSettingChangesWhatASellerMayExportAndNothingElse() {
        assertThat(ProjectPermissions.grant(ConsoleRole.MEMBER, ProjectRole.SELLER, Operation.EXPORT, ProjectSettings.OWNER_AFTER_APPROVAL)).isEqualTo(Grant.OWN);
        assertThat(ProjectPermissions.grant(ConsoleRole.MEMBER, ProjectRole.SELLER, Operation.EXPORT, ProjectSettings.LEAD_ONLY)).isEqualTo(Grant.NO);
        assertThat(ProjectPermissions.grant(ConsoleRole.MEMBER, ProjectRole.SELLER, Operation.EXPORT, ProjectSettings.ANY_SELLER)).isEqualTo(Grant.YES);
        assertThat(ProjectPermissions.grant(ConsoleRole.MEMBER, ProjectRole.LEAD, Operation.EXPORT, ProjectSettings.LEAD_ONLY)).isEqualTo(Grant.YES);
        assertThat(ProjectPermissions.grant(ConsoleRole.OWNER, null, Operation.EXPORT, ProjectSettings.LEAD_ONLY)).isEqualTo(Grant.YES);
        assertThat(ProjectPermissions.grant(ConsoleRole.MEMBER, ProjectRole.REVIEWER, Operation.EXPORT, ProjectSettings.ANY_SELLER)).isEqualTo(Grant.NO);
    }

    @Test
    void theSettingsKnowTheirTypesAndDefaults() {
        assertThat(ProjectSettings.find(ProjectSettings.EXPORT_PERMISSION)).get().extracting(ProjectSettings.Definition::defaultValue)
                .isEqualTo(ProjectSettings.OWNER_AFTER_APPROVAL);
        assertThat(ProjectSettings.find(ProjectSettings.REVIEW_SELF_APPROVE)).get().extracting(ProjectSettings.Definition::defaultValue).isEqualTo("false");
        var permission = ProjectSettings.find(ProjectSettings.EXPORT_PERMISSION).orElseThrow();
        assertThat(ProjectSettings.normalize(permission, "lead_only")).contains("LEAD_ONLY");
        assertThat(ProjectSettings.normalize(permission, "everybody")).isEmpty();
        var bool = ProjectSettings.find(ProjectSettings.REVIEW_SELF_APPROVE).orElseThrow();
        assertThat(ProjectSettings.normalize(bool, "on")).contains("true");
        assertThat(ProjectSettings.normalize(bool, "maybe")).isEmpty();
    }

    @Test
    void codesAreMadeOfNamesWithoutCollisions() {
        assertThat(ProjectCodes.suggest("Pilot Website", java.util.Set.of())).isEqualTo("PILOTWEB");
        assertThat(ProjectCodes.suggest("Đức Việt", java.util.Set.of())).isEqualTo("DUCVIET");
        assertThat(ProjectCodes.suggest("Happy", java.util.Set.of("happy"))).isEqualTo("HAPPY2");
        assertThat(ProjectCodes.suggest("!!!", java.util.Set.of())).isEqualTo("B");
        assertThat(ProjectCodes.valid("HAPPY-1")).isTrue();
        assertThat(ProjectCodes.valid("-x")).isFalse();
        assertThat(ProjectCodes.valid("a".repeat(17))).isFalse();
    }
}
