package com.thanhdatpb.listingguard.api.workspace.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.reset;

import com.thanhdatpb.listingguard.api.app.Viewer;
import com.thanhdatpb.listingguard.api.app.alerts.AlertsScreen;
import com.thanhdatpb.listingguard.api.console.ConsoleAccount;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceListings;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ChangeKind;
import com.thanhdatpb.listingguard.api.workspace.alerts.AlertActions.AlertException;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.Project;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.ProjectException;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.ProjectRole;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** Scenarios 1 to 5 of ADR-077 §8, and the answers the alerts screen of UI-3 will ask for. */
class ProjectAlertsIntegrationTest extends ProjectAlertsBase {

    @Autowired
    AlertsScreen screen;

    @Test
    void scenario1_onlyTheProjectThatIsTouchedIsTold() {
        World w = world();
        World elsewhere = world();
        serveCatalog(List.of("Qualmark"), List.of());
        Listing one = inAlpha(w, "A-1", "Soft Zorvex hoodie for you", "LIVE");
        listing(w.team(), w.shopB(), w.templateB(), "B-1", "A plain mug for you", w.sellerB().getId(), "LIVE");
        listing(elsewhere.team(), elsewhere.shopA(), elsewhere.templateA(), "X-1", "A plain shirt for you", elsewhere.sellerA().getId(), "LIVE");
        audit();
        assertThat(alertsOf(one)).isEmpty();
        reset(mailer);

        catalogAndAudit("Qualmark", "Zorvex");

        assertThat(recipients(w)).as("at once: HIGH on a listing on sale").containsExactlyInAnyOrder(w.sellerA().getEmail(), w.leadA().getEmail());
        dispatcher.sendSummary(w.client());
        assertThat(recipients(w)).containsExactlyInAnyOrder(w.sellerA().getEmail(), w.leadA().getEmail(), w.owner().getEmail());
        assertThat(recipients(elsewhere)).as("another client").isEmpty();
        assertThat(mails(w)).noneSatisfy(mail -> assertThat(mail.body()).contains("B-1"));
        assertThat(bodyFor(w, w.sellerA())).contains("A-1", "Zorvex", "Rủi ro cao", "Cần sửa ngay", "Listing của bạn",
                "https://console.example.test/console/workspace/listings/" + one.id());
        assertThat(bodyFor(w, w.leadA())).contains("A-1", "Project Alpha", w.sellerA().getEmail());
        assertThat(bodyFor(w, w.owner())).as("the owner counts by project and quotes no listing").contains("Alpha: 1 cảnh báo mới, 1 cần sửa ngay")
                .doesNotContain("A-1", "hoodie", "Beta");
        Map<String, Object> alert = alertOf(one);
        assertThat(alert).containsEntry("status", "NEW").containsEntry("urgency", "FIX_NOW").containsEntry("mark_status", "REGISTERED")
                .containsEntry("subject_kind", "CATALOG").containsEntry("phrase", "Zorvex");
        assertThat(alert.get("mark_status_date")).isNotNull();

        // nothing is told twice
        reset(mailer);
        dispatcher.sendNow(w.client());
        dispatcher.sendSummary(w.client());
        assertThat(mails(w)).isEmpty();
    }

    @Test
    void scenario2_whatOnePersonDidNotGetIsKeptForThem() {
        World w = world();
        serveCatalog(List.of("Qualmark"), List.of());
        inAlpha(w, "A-1", "Soft Zorvex hoodie for you", "LIVE");
        inAlpha(w, "A-2", "Soft Brimwick hoodie for you", "LIVE");
        audit();
        reset(mailer);
        for (int i = 0; i < 2; i++) {
            // the daily cap of the test is 2
            jdbc.update("INSERT INTO workspace_alert_log (client_id, recipient_id, sent_on, listing_count) VALUES (?, ?, ?, 1)", w.client(),
                    w.sellerA().getId(), java.sql.Date.valueOf(MONDAY));
        }

        catalogAndAudit("Qualmark", "Zorvex");

        assertThat(recipients(w)).containsExactly(w.leadA().getEmail());
        reset(mailer);
        morningOf(MONDAY.plusDays(1));
        dispatcher.sendSummary(w.client());
        assertThat(bodyFor(w, w.sellerA())).contains("A-1");
        assertThat(bodyFor(w, w.leadA())).isEmpty();

        // switched off: nothing, and nothing is lost
        store.setEmailEnabled(w.client(), w.sellerA().getId(), false);
        reset(mailer);
        catalogAndAudit("Qualmark", "Zorvex", "Brimwick");
        morningOf(MONDAY.plusDays(3));
        dispatcher.sendSummary(w.client());
        assertThat(bodyFor(w, w.sellerA())).isEmpty();
        store.setEmailEnabled(w.client(), w.sellerA().getId(), true);
        reset(mailer);
        morningOf(MONDAY.plusDays(4));
        dispatcher.sendSummary(w.client());
        assertThat(bodyFor(w, w.sellerA())).contains("A-2").doesNotContain("A-1");
    }

    @Test
    void scenario3_onlyHighOnAListingOnSaleGoesAtOnce() {
        World w = world();
        serveCatalog(List.of("Qualmark"), List.of());
        inAlpha(w, "L-LIVE", "Soft Zorvex hoodie for you", "LIVE");
        inAlpha(w, "L-EXPORTED", "Warm Zorvex hoodie for you", "EXPORTED");
        inAlpha(w, "L-DRAFT", "Long Zorvex hoodie for you", "DRAFT");
        Listing warning = inAlpha(w, "L-WARNING", "Quonkleberrx jam jar label", "LIVE");
        audit();
        reset(mailer);

        catalogAndAudit("Qualmark", "Zorvex", "Quonkleberry");

        assertThat(alertOf(warning)).containsEntry("level", "medium");
        assertThat(bodyFor(w, w.leadA())).contains("L-LIVE").doesNotContain("L-EXPORTED", "L-DRAFT", "L-WARNING");
        reset(mailer);
        dispatcher.sendSummary(w.client());
        assertThat(bodyFor(w, w.leadA())).contains("L-EXPORTED", "L-DRAFT", "L-WARNING").doesNotContain("L-LIVE");
        assertThat(bodyFor(w, w.sellerA())).contains("L-EXPORTED", "L-DRAFT", "L-WARNING").doesNotContain("L-LIVE");
        // at most one summary a day
        reset(mailer);
        dispatcher.sendSummary(w.client());
        assertThat(mails(w)).isEmpty();
    }

    @Test
    void scenario4_aMarkThatTouchesMoreThanTwentyListingsIsOneGroup() {
        World w = world();
        serveCatalog(List.of("Qualmark"), List.of());
        List<Listing> many = new ArrayList<>();
        for (int i = 1; i <= 21; i++) {
            many.add(inAlpha(w, "G-" + i, "Soft Zorvex hoodie number " + i, "LIVE"));
        }
        audit();
        reset(mailer);

        catalogAndAudit("Qualmark", "Zorvex");

        assertThat(jdbc.queryForObject("SELECT listing_count FROM workspace_alert_group WHERE client_id = ?", Integer.class, w.client())).isEqualTo(21);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM workspace_alert WHERE client_id = ? AND group_id IS NOT NULL AND status = 'NEW'",
                Integer.class, w.client())).isEqualTo(21);
        assertThat(recipients(w)).containsExactlyInAnyOrder(w.leadA().getEmail(), w.owner().getEmail());
        assertThat(mails(w)).hasSize(2);
        assertThat(bodyFor(w, w.leadA())).contains("Nhãn “Zorvex” chạm 21 listing của project Alpha",
                "https://console.example.test/console/workspace?project=" + w.alpha().id() + "&q=Zorvex").doesNotContain("G-1 ");
        dispatcher.sendSummary(w.client());
        assertThat(bodyFor(w, w.sellerA())).as("the seller gets no e-mail of their own for this mark").isEmpty();
        assertThat(alertOf(many.get(0))).containsEntry("status", "NEW");

        // twenty are not gathered
        World small = world();
        serveCatalog(List.of("Qualmark"), List.of());
        for (int i = 1; i <= 20; i++) {
            inAlpha(small, "S-" + i, "Soft Brimwick hoodie number " + i, "LIVE");
        }
        audit();
        catalogAndAudit("Qualmark", "Zorvex", "Brimwick");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM workspace_alert_group WHERE client_id = ?", Integer.class, small.client())).isZero();
        assertThat(bodyFor(small, small.sellerA())).contains("S-20");
    }

    @Test
    void scenario5_falsePositivesNeedTheLead() {
        World w = world();
        serveCatalog(List.of("Qualmark"), List.of());
        Listing one = inAlpha(w, "A-1", "Soft Zorvex hoodie for you", "DRAFT");
        Listing two = inAlpha(w, "A-2", "Warm Zorvex hoodie for you", "DRAFT");
        audit();
        catalogAndAudit("Qualmark", "Zorvex");
        projectAlerts.seen(w.client(), one.id());
        assertThat(alertOf(one)).containsEntry("status", "IN_PROGRESS");

        UUID alert = alertId(one);
        actions.ask(actorOf(w.sellerA()), alert, "The word is part of our own name");
        assertThatThrownBy(() -> actions.ask(actorOf(w.sellerA()), alert, "again")).isInstanceOf(AlertException.class).hasMessage("waiting");
        assertThat(alertOf(one)).as("it still shows while it waits").containsEntry("status", "IN_PROGRESS");
        reset(mailer);
        dispatcher.sendSummary(w.client());
        assertThat(bodyFor(w, w.leadA())).contains("A-1", "đang chờ lead xác nhận");
        assertThatThrownBy(() -> actions.confirm(actorOf(w.sellerA()), alert)).isInstanceOf(AlertException.class).hasMessage("forbidden");
        assertThatThrownBy(() -> actions.confirm(actorOf(w.team().adminAccount()), alert)).isInstanceOf(AlertException.class).hasMessage("forbidden");
        assertThatThrownBy(() -> actions.confirm(actorOf(w.leadB()), alert)).isInstanceOf(AlertException.class).hasMessage("not-found");

        actions.reject(actorOf(w.leadA()), alert);
        assertThat(alertOf(one)).containsEntry("status", "IN_PROGRESS");

        actions.ask(actorOf(w.sellerA()), alert, "Asked once more");
        actions.confirm(actorOf(w.leadA()), alert);
        assertThat(alertOf(one)).containsEntry("status", "FALSE_POSITIVE").containsEntry("resolved_by", w.leadA().getId());
        assertThat(alertOf(two)).as("the same mark and words in the project").containsEntry("status", "FALSE_POSITIVE")
                .containsEntry("resolution_note", "false_positive_set");

        // a listing that meets the same set later is not told
        serveCatalog(List.of("Qualmark"), List.of());
        Listing three = inAlpha(w, "A-3", "Long Zorvex hoodie for you", "LIVE");
        audit();
        reset(mailer);
        catalogAndAudit("Qualmark", "Zorvex");
        assertThat(alertsOf(three)).isEmpty();
        assertThat(alertOf(one)).containsEntry("status", "FALSE_POSITIVE");
        assertThat(mails(w)).isEmpty();
    }

    @Test
    void scenario5_anAlertEndsWhenTheListingIsMendedOrTheMarkEnds() {
        World w = world();
        serveCatalog(List.of("Qualmark"), List.of());
        Listing mended = inAlpha(w, "A-1", "Soft Zorvex hoodie for you", "DRAFT");
        Listing ended = inAlpha(w, "A-2", "Soft Brimwick hoodie for you", "DRAFT");
        audit();
        catalogAndAudit("Qualmark", "Zorvex", "Brimwick");
        assertThat(alertOf(mended)).containsEntry("status", "NEW");

        edit(w, mended, "Soft plain hoodie for you", w.sellerA());
        audit.auditNow(w.client(), mended.id());
        projectAlerts.afterSave(w.client(), mended.id());
        assertThat(alertOf(mended)).containsEntry("status", "FIXED").containsEntry("resolved_by", w.sellerA().getId())
                .containsEntry("resolution_note", null);
        assertThat(alertOf(mended).get("resolved_at")).isNotNull();

        String without = serveCatalog(List.of("Qualmark"), List.of());
        audit();
        assertThat(alertOf(ended)).containsEntry("status", "FIXED").containsEntry("resolved_by", null)
                .containsEntry("resolution_note", "mark_ended:catalog=" + without);

        // the mark back in a listing is news again only when the catalog brings it back
        morningOf(MONDAY.plusDays(1));
        catalogAndAudit("Qualmark", "Brimwick");
        assertThat(alertOf(ended)).containsEntry("status", "NEW").containsEntry("resolved_at", null);
    }

    @Test
    void scenario5_onlyAGrantedMarkAlerts() {
        World w = world();
        serveCatalog(List.of("Qualmark"), List.of());
        Listing listing = inAlpha(w, "A-1", "Soft Zorvex hoodie for you", "LIVE");
        audit();
        reset(mailer);

        serveCatalog(List.of("Qualmark"), List.of("Zorvex"));
        audit();
        assertThat(findingsOf(listing)).as("the check page still shows it").isNotEmpty();
        assertThat(alertsOf(listing)).as("applied for: no alert and no e-mail").isEmpty();
        assertThat(mails(w)).isEmpty();

        morningOf(MONDAY.plusDays(1));
        catalogAndAudit("Qualmark", "Zorvex");
        assertThat(alertOf(listing)).containsEntry("status", "NEW").containsEntry("urgency", "FIX_NOW").containsEntry("mark_status", "REGISTERED");
        assertThat(recipients(w)).containsExactlyInAnyOrder(w.sellerA().getEmail(), w.leadA().getEmail());
    }

    @Test
    void aListingNobodyIsResponsibleForGoesToTheLeadsOrElseToTheOwner() {
        World w = world();
        Project gamma = projectStore.createProject(w.client(), "Gamma", "GAMMA", null);
        var shop = shop(w.client(), gamma, "Gamma Shop");
        var template = etsyTemplate(w.team(), shop);
        serveCatalog(List.of("Qualmark"), List.of());
        listing(w.team(), w.shopA(), w.templateA(), "A-FREE", "Soft Zorvex hoodie for you", null, "LIVE");
        // the seller of Alpha is responsible for a listing of a project they are not in: nothing crosses
        listing(w.team(), shop, template, "C-FOREIGN", "Warm Zorvex hoodie for you", w.sellerA().getId(), "LIVE");
        audit();
        reset(mailer);

        catalogAndAudit("Qualmark", "Zorvex");

        assertThat(recipients(w)).containsExactlyInAnyOrder(w.leadA().getEmail(), w.owner().getEmail());
        assertThat(bodyFor(w, w.leadA())).contains("A-FREE").doesNotContain("C-FOREIGN");
        assertThat(bodyFor(w, w.owner())).contains("C-FOREIGN").doesNotContain("A-FREE");
    }

    @Test
    void theScreenAnswersByTheRoleOfTheReader() {
        World w = world();
        serveCatalog(List.of("Qualmark"), List.of());
        inAlpha(w, "A-1", "Soft Zorvex hoodie for you", "LIVE");
        listing(w.team(), w.shopB(), w.templateB(), "B-1", "Warm Zorvex hoodie for you", w.sellerB().getId(), "DRAFT");
        audit();
        catalogAndAudit("Qualmark", "Zorvex");

        Viewer seller = viewer(w.sellerA(), w, ProjectRole.SELLER, null);
        assertThat(screen.mine(seller, 1, 50).rows()).singleElement().satisfies(row -> {
            assertThat(row.sku()).isEqualTo("A-1");
            assertThat(row.status().code()).isEqualTo("NEW");
            assertThat(row.status().label()).isEqualTo("Mới");
            assertThat(row.can().askFalsePositive()).isTrue();
            assertThat(row.can().decideFalsePositive()).isFalse();
        });
        assertThatThrownBy(() -> screen.ofProject(seller, w.alpha().id())).isInstanceOf(ProjectException.class);
        assertThatThrownBy(() -> screen.company(seller)).isInstanceOf(ProjectException.class);
        assertThat(screen.home(seller).led()).isNull();
        assertThat(screen.home(seller).company()).isNull();

        Viewer lead = viewer(w.leadA(), w, ProjectRole.LEAD, null);
        assertThat(screen.ofProject(lead, w.alpha().id()).sellers()).singleElement()
                .satisfies(group -> assertThat(group.email()).isEqualTo(w.sellerA().getEmail()));
        assertThatThrownBy(() -> screen.ofProject(lead, w.beta().id())).isInstanceOf(ProjectException.class);
        assertThat(screen.home(lead).led().open()).isEqualTo(1);

        Viewer owner = viewer(w.owner(), w, ProjectRole.LEAD, ProjectRole.LEAD);
        assertThat(screen.company(owner).projects()).extracting(p -> p.name()).containsExactly("Alpha", "Beta");
        assertThat(screen.home(owner).company().open()).isEqualTo(2);

        // an ADMIN who is in no project sees the projects and none of their alerts
        Viewer admin = viewer(w.team().adminAccount(), w, null, null);
        assertThat(screen.mine(admin, 1, 50).rows()).isEmpty();
        assertThatThrownBy(() -> screen.ofProject(admin, w.alpha().id())).isInstanceOf(ProjectException.class);
        assertThat(screen.home(admin).company()).isNull();
    }

    private static Viewer viewer(ConsoleAccount account, World w, ProjectRole inAlpha, ProjectRole inBeta) {
        List<Viewer.Membership> projects = new ArrayList<>();
        projects.add(new Viewer.Membership(w.alpha().id(), "Alpha", "ALPHA", true, inAlpha));
        projects.add(new Viewer.Membership(w.beta().id(), "Beta", "BETA", true, inBeta));
        return new Viewer(account.getId(), account.getClientId(), account.getEmail(), account.getRole(), projects, Locale.forLanguageTag("vi"), ZONE);
    }

    private void edit(World w, Listing listing, String title, ConsoleAccount by) {
        Listing now = listings.find(w.client(), listing.id()).orElseThrow();
        Listing next = new Listing(now.id(), now.clientId(), now.accountId(), now.templateId(), now.sku(), now.parentSku(), now.role(), title,
                new LinkedHashMap<>(Map.of("title", title)), fields(title, "A plain description."), "1".repeat(64), now.ownerAccountId(), now.status(),
                now.source(), now.clonedFrom(), now.version(), now.createdAt(), now.updatedAt(), now.deletedAt());
        listings.updateAll(w.client(), List.of(new WorkspaceListings.Write(now.id(), next, ChangeKind.EDIT, by.getId(), now.version())));
    }
}
