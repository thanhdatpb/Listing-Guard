package com.thanhdatpb.listingguard.api.workspace.audit;

import static com.thanhdatpb.listingguard.api.console.ConsoleTestSupport.signedIn;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.thanhdatpb.listingguard.api.app.workbench.WorkbenchScreen;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.test.web.servlet.MockMvc;

/** ADR-081 §2.1: with the switch off, which is the default, no bean of the workbench exists. */
class WorkbenchDisabledIntegrationTest extends AuditIntegrationBase {

    @Autowired
    ApplicationContext context;

    @Test
    void noBeanOfTheWorkbenchExists() {
        assertThat(context.getBeanNamesForType(WorkbenchScreen.class)).isEmpty();
    }

    @Autowired
    MockMvc mvc;

    @Test
    void noAddressOfTheWorkbenchAnswers() throws Exception {
        Team team = team();
        for (String path : new String[] {"/console/workbench/" + UUID.randomUUID(), "/console/vendor/alpine/cdn.min.js"}) {
            assertThat(mvc.perform(get(path).with(signedIn(team.admin()))).andReturn().getResponse().getStatus()).as(path).isEqualTo(404);
        }
        String report = "/console/workbench/feedback/false-positive";
        for (String path : new String[] {report, report + "/" + UUID.randomUUID() + "/confirm", report + "/" + UUID.randomUUID() + "/reject"}) {
            assertThat(mvc.perform(post(path).with(signedIn(team.admin())).with(csrf()).param("listing", UUID.randomUUID().toString()))
                    .andReturn().getResponse().getStatus()).as(path).isEqualTo(404);
        }
    }
}
