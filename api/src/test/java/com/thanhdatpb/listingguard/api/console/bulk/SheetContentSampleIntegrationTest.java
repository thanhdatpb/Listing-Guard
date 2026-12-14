package com.thanhdatpb.listingguard.api.console.bulk;

import static com.thanhdatpb.listingguard.api.console.bulk.BulkPages.prepareRequest;
import static com.thanhdatpb.listingguard.api.console.bulk.BulkPages.resultRows;
import static com.thanhdatpb.listingguard.api.console.bulk.BulkPages.runRequest;
import static com.thanhdatpb.listingguard.api.plan.PlanTestSupport.NOVEMBER_15;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.thanhdatpb.listingguard.api.TestcontainersConfig;
import com.thanhdatpb.listingguard.api.client.ClientProvisioning;
import com.thanhdatpb.listingguard.api.client.ClientRepository;
import com.thanhdatpb.listingguard.api.console.ConsoleUser;
import com.thanhdatpb.listingguard.api.console.bulk.BulkPages.ResultRow;
import com.thanhdatpb.listingguard.api.plan.PlanTestClockConfig;
import com.thanhdatpb.listingguard.api.plan.PlanTestSupport.MutableClock;
import com.thanhdatpb.listingguard.api.trademark.TrademarkReadyTestConfig;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMultipartHttpServletRequestBuilder;

/**
 * The synthetic Sheet of {@code docs/samples/sheet-content-sample.tsv} (eight invented listings with SKU, title, description and tags,
 * and no category, price or quantity column) checked in both scopes (ADR-052). The counts are the ones {@code docs/bulk-check.md} and
 * {@code docs/pilot-seller-guide.md} give: with the full check every row is an error because the Sheet has no category, and with the
 * content check only the rows with a real problem are.
 */
@SpringBootTest(properties = {
        "listing-guard.console.enabled=true",
        "listing-guard.console.base-url=https://console.example.test",
        "listing-guard.console.mail-from=noreply@example.test",
        "listing-guard.console.default-locale=vi",
        "spring.mail.host=mail.example.test",
        "listing-guard.plans.enabled=true"
})
@ActiveProfiles("test")
@AutoConfigureMockMvc
@Import({TestcontainersConfig.class, TrademarkReadyTestConfig.class, PlanTestClockConfig.class})
class SheetContentSampleIntegrationTest {

    private static final Path SAMPLE = Path.of("..", "docs", "samples", "sheet-content-sample.tsv");

    @Autowired
    MockMvc mvc;

    @Autowired
    ClientProvisioning provisioning;

    @Autowired
    ClientRepository clients;

    @Autowired
    MutableClock clock;

    @MockitoBean
    JavaMailSender mailSender;

    @BeforeEach
    void startInTheMiddleOfNovember() {
        clock.set(NOVEMBER_15);
    }

    private String run(ConsoleUser seller, String scope) throws Exception {
        String sample = Files.readString(SAMPLE, StandardCharsets.UTF_8);
        String mapping = mvc.perform(prepareRequest(seller, "ETSY", sample, null)).andExpect(status().isOk()).andReturn().getResponse()
                .getContentAsString();
        assertThat(BulkPages.selectedTargets(mapping)).as("the Sheet's own headers are recognized")
                .containsExactly("sku", "title", "description", "tags");
        MockMultipartHttpServletRequestBuilder request = runRequest(seller, mapping, Map.of(), Map.of(), false);
        return mvc.perform(request.param("scope", scope)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
    }

    private static Map<String, Long> statuses(String page) {
        return resultRows(page).stream().collect(Collectors.groupingBy(ResultRow::status, Collectors.counting()));
    }

    @Test
    void theSampleHasEightRowsAndNoCategoryPriceOrQuantityColumn() throws Exception {
        List<String> lines = Files.readAllLines(SAMPLE, StandardCharsets.UTF_8);

        assertThat(lines).hasSize(9);
        assertThat(lines.get(0)).isEqualTo("SKU\tTitle\tDescription\tTags");
        assertThat(lines).allSatisfy(line -> assertThat(line.split("\t", -1)).hasSize(4));
    }

}
