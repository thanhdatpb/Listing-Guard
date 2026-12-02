package com.thanhdatpb.listingguard.api.workspace.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.reset;

import com.thanhdatpb.listingguard.api.console.ConsoleAccount;
import com.thanhdatpb.listingguard.api.console.ConsoleRole;
import com.thanhdatpb.listingguard.api.perf.CountingDataSourceConfig;
import com.thanhdatpb.listingguard.api.perf.QueryCounter;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.SellerAccount;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.Project;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.ProjectRole;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Import;

/** Scenario 6 of ADR-077 §8: the reminder and the overdue line count working days, and a send costs the same statements for 2 projects and for 20. */
@Import(CountingDataSourceConfig.class)
class ProjectAlertsOverdueIntegrationTest extends ProjectAlertsBase {

    @Test
    void scenario6_remindersAndOverdueCountWorkingDays() {
        World w = world();
        serveCatalog(List.of("Qualmark"), List.of());
        inAlpha(w, "A-1", "Soft Zorvex hoodie for you", "DRAFT");
        audit();
        catalogAndAudit("Qualmark", "Zorvex");
        dispatcher.sendSummary(w.client());

        // Thursday: Tuesday and Thursday are the two working days gone, Wednesday is a holiday
        assertThat(summaryOn(w, LocalDate.of(2027, 3, 4))).isEmpty();
        assertThat(summaryOn(w, LocalDate.of(2027, 3, 5))).containsExactly(w.leadA().getEmail());
        assertThat(bodyFor(w, w.leadA())).contains("Nhắc xử lý: đã mở quá 2 ngày làm việc", "A-1");
        assertThat(summaryOn(w, LocalDate.of(2027, 3, 8))).as("reminded once").isEmpty();
        assertThat(summaryOn(w, LocalDate.of(2027, 3, 9))).as("five working days are not more than five").isEmpty();
        assertThat(summaryOn(w, LocalDate.of(2027, 3, 10))).containsExactly(w.owner().getEmail());
        assertThat(bodyFor(w, w.owner())).contains("Quá hạn: chưa xử lý quá 5 ngày làm việc", "Alpha: 1 cảnh báo").doesNotContain("A-1");
        assertThat(summaryOn(w, LocalDate.of(2027, 3, 11))).isEmpty();
    }

    private java.util.Set<String> summaryOn(World w, LocalDate day) {
        morningOf(day);
        reset(mailer);
        dispatcher.sendSummary(w.client());
        return recipients(w);
    }

    private record Cost(int now, int summary) {
    }

    @Test
    void scenario6_aSendCostsTheSameStatementsForTwoProjectsAndForTwenty() throws Exception {
        Cost two = cost(2);
        Cost twenty = cost(20);
        System.out.println("[alert send statements] 2 projects: at once " + two.now() + ", summary " + two.summary() + "; 20 projects: at once "
                + twenty.now() + ", summary " + twenty.summary());
        assertThat(twenty).isEqualTo(two);
    }

    /** One client with this many projects, each with a lead, a seller and one listing the new mark touches; the statements of each kind of send. */
    private Cost cost(int projects) throws Exception {
        Team team = team();
        UUID client = team.client().getId();
        person(team, "owner", ConsoleRole.OWNER);
        serveCatalog(List.of("Qualmark"), List.of());
        for (int i = 0; i < projects; i++) {
            Project project = projectStore.createProject(client, "Project " + i, "P" + i, null);
            ConsoleAccount seller = person(team, "seller" + i, ConsoleRole.MEMBER);
            ConsoleAccount lead = person(team, "lead" + i, ConsoleRole.MEMBER);
            projectStore.putMember(client, project.id(), seller.getId(), ProjectRole.SELLER, null);
            projectStore.putMember(client, project.id(), lead.getId(), ProjectRole.LEAD, null);
            SellerAccount shop = shop(client, project, "Shop " + i);
            listing(team, shop, etsyTemplate(team, shop), "N-" + i, "Soft Zorvex hoodie number " + i, seller.getId(), "LIVE");
        }
        audit();
        catalogAndAudit("Qualmark", "Zorvex");
        forget(client);
        int[] sent = new int[2];
        var now = QueryCounter.count(() -> sent[0] = dispatcher.sendNow(client));
        forget(client);
        var summary = QueryCounter.count(() -> sent[1] = dispatcher.sendSummary(client));
        assertThat(sent[0]).as("a lead and a seller of each project").isEqualTo(2 * projects);
        assertThat(sent[1]).as("and the owner in the summary").isEqualTo(2 * projects + 1);
        return new Cost(now.count(), summary.count());
    }

    private void forget(UUID client) {
        jdbc.update("DELETE FROM workspace_alert_delivery WHERE client_id = ?", client);
        jdbc.update("DELETE FROM workspace_alert_log WHERE client_id = ?", client);
    }
}
