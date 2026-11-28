package com.thanhdatpb.listingguard.api.perf;

import com.thanhdatpb.listingguard.api.TestcontainersConfig;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;

/**
 * The query budget with the projects on, in the workspace console and with the background audit on (ADR-066, ADR-065): the picker, the menu and the project
 * filter of the list add a few statements (what the person holds, the project they chose) and the list, the home page and a listing page stay in the budget
 * whatever they list. The fixture's accounts belong to no project until the first request of the client moves them into the first one, so this also
 * holds the first move of a client to the budget of a request.
 */
@SpringBootTest(properties = {
        "listing-guard.workspace.enabled=true",
        "listing-guard.workspace.projects.enabled=true",
        "listing-guard.workspace.audit.enabled=true",
        "listing-guard.workspace.audit.auto-start=false",
        "listing-guard.console.enabled=true",
        "listing-guard.console.mode=workspace",
        "listing-guard.console.base-url=https://console.example.test",
        "listing-guard.console.mail-from=noreply@example.test",
        "spring.mail.host=mail.example.test",
        "spring.servlet.multipart.max-file-size=25MB",
        "spring.servlet.multipart.max-request-size=60MB"
})
@ActiveProfiles("test")
@AutoConfigureMockMvc
@Import({TestcontainersConfig.class, CountingDataSourceConfig.class})
class ConsoleProjectsQueryBudgetTest extends ConsoleQueryBudgetBase {

    @Override
    int homeLimit() {
        return 32;
    }
}
