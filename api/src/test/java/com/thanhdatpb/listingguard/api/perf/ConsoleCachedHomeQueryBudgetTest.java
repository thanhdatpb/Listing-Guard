package com.thanhdatpb.listingguard.api.perf;

import com.thanhdatpb.listingguard.api.TestcontainersConfig;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;

/**
 * The query budget with the home cache on ({@code listing-guard.console.home-cache-ttl}, ADR-065): the home page of a client read a second time inside the
 * time sends the statements of the menu and the plan, and not the dozen of the health report, so it is inside the budget of {@value #BUDGET}.
 */
@SpringBootTest(properties = {
        "listing-guard.workspace.enabled=true",
        "listing-guard.workspace.audit.enabled=true",
        "listing-guard.workspace.audit.auto-start=false",
        "listing-guard.console.enabled=true",
        "listing-guard.console.mode=workspace",
        "listing-guard.console.home-cache-ttl=5m",
        "listing-guard.console.base-url=https://console.example.test",
        "listing-guard.console.mail-from=noreply@example.test",
        "spring.mail.host=mail.example.test",
        "spring.servlet.multipart.max-file-size=25MB",
        "spring.servlet.multipart.max-request-size=60MB"
})
@ActiveProfiles("test")
@AutoConfigureMockMvc
@Import({TestcontainersConfig.class, CountingDataSourceConfig.class})
class ConsoleCachedHomeQueryBudgetTest extends ConsoleQueryBudgetBase {

    @Override
    int homeLimit() {
        return BUDGET;
    }
}
