package com.thanhdatpb.listingguard.api.perf;

import com.thanhdatpb.listingguard.api.TestcontainersConfig;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;

/** The query budget with the classic console (the default) and the workspace on, no background audit (ADR-065). */
@SpringBootTest(properties = {
        "listing-guard.workspace.enabled=true",
        "listing-guard.console.enabled=true",
        "listing-guard.console.base-url=https://console.example.test",
        "listing-guard.console.mail-from=noreply@example.test",
        "spring.mail.host=mail.example.test",
        "spring.servlet.multipart.max-file-size=25MB",
        "spring.servlet.multipart.max-request-size=60MB"
})
@ActiveProfiles("test")
@AutoConfigureMockMvc
@Import({TestcontainersConfig.class, CountingDataSourceConfig.class})
class ConsoleClassicQueryBudgetTest extends ConsoleQueryBudgetBase {

    @Override
    int homeLimit() {
        return 25;
    }
}
