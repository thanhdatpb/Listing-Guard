package com.thanhdatpb.listingguard.api.workspace.audit;

import static org.assertj.core.api.Assertions.assertThat;

import com.thanhdatpb.listingguard.api.app.ScreenAccess;
import com.thanhdatpb.listingguard.api.app.ScreenParity;
import com.thanhdatpb.listingguard.api.app.ViewerResolver;
import com.thanhdatpb.listingguard.api.console.ConsoleAccount;
import com.thanhdatpb.listingguard.api.console.ConsoleRole;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.ProjectRole;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;

/**
 * {@code ScreenAccess} grants what the pages grant, no more and no less (ADR-080 §1.1.3): every screen is opened by every role and the two answers are compared.
 * Here every part of the workspace is on, the pilot is off and the tools of a pasted Sheet are hidden.
 */
@TestPropertySource(properties = {"listing-guard.console.mode=workspace", "listing-guard.app.nav.enabled=true"})
class ScreenAccessParityIntegrationTest extends DashboardBase {

    @Autowired
    ViewerResolver viewers;
    @Autowired
    ScreenAccess screens;

    private ConsoleAccount newPerson(World w, ConsoleRole role) {
        return console.saveAndFlush(new ConsoleAccount("parity-" + UUID.randomUUID() + "@example.test", w.client(), role));
    }

    Map<String, ConsoleAccount> people(World w) {
        ConsoleAccount adminLead = newPerson(w, ConsoleRole.ADMIN);
        projectStore.putMember(w.client(), w.alpha().id(), adminLead.getId(), ProjectRole.LEAD, null);
        Map<String, ConsoleAccount> people = new LinkedHashMap<>();
        people.put("SELLER", w.seller());
        people.put("LEAD", w.lead());
        people.put("REVIEWER", w.reviewer());
        people.put("OWNER", w.owner());
        people.put("ADMIN", w.team().adminAccount());
        people.put("ADMIN+LEAD", adminLead);
        people.put("NO PROJECT", w.outsider());
        return people;
    }

    @Test
    void everyScreenAnswersAsItsPageDoesForEveryRole() throws Exception {
        var w = world();
        List<String> different = new ArrayList<>();
        for (var person : people(w).entrySet()) {
            different.addAll(ScreenParity.mismatches(mvc, viewers, screens, person.getKey(), userOf(person.getValue())));
        }
        assertThat(different).isEmpty();
    }
}
