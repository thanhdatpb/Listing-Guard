package com.thanhdatpb.listingguard.api.workspace.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.reset;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static com.thanhdatpb.listingguard.api.console.ConsoleTestSupport.signedIn;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.thanhdatpb.listingguard.api.console.ConsoleAccount;
import com.thanhdatpb.listingguard.api.console.ConsoleUser;
import com.thanhdatpb.listingguard.api.trademark.CommonWordList;
import com.thanhdatpb.listingguard.api.trademark.TrademarkNoiseProperties;
import com.thanhdatpb.listingguard.api.trademark.TrademarkProperties;
import com.thanhdatpb.listingguard.api.trademark.TrademarkRulesets;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.ProjectException;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectService;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectSettings;
import com.thanhdatpb.listingguard.trademark.config.NoiseReduction;
import com.thanhdatpb.listingguard.trademark.config.TrademarkRulesetLoader;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Timestamp;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.DefaultResourceLoader;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * ADR-082 §1 in the workspace, with noise reduction on. The catalog and the word list are invented: "garden" and "meadow" are the common words, every mark is
 * registered in class 25, and the listings are Etsy ones, whose category the ruleset maps to nothing.
 */
@TestPropertySource(properties = {
        "listing-guard.workspace.projects.enabled=true",
        "listing-guard.workspace.alerts.mode=project",
        "listing-guard.workspace.rule-profiles.enabled=true",
        "listing-guard.console.time-zone=Asia/Ho_Chi_Minh",
        "listing-guard.trademark.noise-reduction.enabled=true"
})
@Import(NoiseReductionAuditIntegrationTest.Words.class)
class NoiseReductionAuditIntegrationTest extends ProjectAlertsBase {

    private static final Set<String> WORDS = new LinkedHashSet<>(List.of("garden", "meadow"));

    /** The shipped ruleset, naming the invented list instead of the real one. */
    @DynamicPropertySource
    static void ruleset(DynamicPropertyRegistry registry) throws IOException {
        String shipped = new ClassPathResource("rulesets/trademark-risk-2026-12b.yaml").getContentAsString(StandardCharsets.UTF_8);
        Path file = Files.createTempFile("noise-ruleset", ".yaml");
        Files.writeString(file, shipped.replace(TrademarkRulesetLoader.parse(shipped).noise().listSha256(), NoiseReduction.sha256Of(WORDS)));
        registry.add("listing-guard.trademark.noise-reduction.ruleset", () -> file.toUri().toString());
    }

    /** The list has to be there before the ruleset bean is made: this one holds it without a load. */
    @TestConfiguration(proxyBeanMethods = false)
    static class Words {
        @Bean
        @Primary
        CommonWordList inventedWords(JdbcTemplate jdbc, TransactionTemplate transactions) {
            return new CommonWordList(jdbc, transactions) {
                @Override
                public Set<String> stored(String listVersion) {
                    Set<String> loaded = super.stored(listVersion);
                    return loaded.isEmpty() ? WORDS : loaded;
                }
            };
        }
    }

    @Autowired
    ProjectService projects;
    @Autowired
    com.thanhdatpb.listingguard.api.workspace.profile.RuleProfileService profiles;
    @Autowired
    TransactionTemplate transactions;
    @Autowired
    MockMvc mvc;

    private Map<String, Object> findingOf(Listing listing, String mark) {
        return findingsOf(listing).stream().filter(f -> mark.equalsIgnoreCase((String) f.get("mark"))).findFirst().orElseThrow();
    }

    private Timestamp auditedAt(Listing listing) {
        return jdbc.queryForObject("SELECT audited_at FROM workspace_listing_audit WHERE listing_id = ?", Timestamp.class, listing.id());
    }

    private void setClasses(World w, ConsoleAccount who, String classes) {
        projects.putDefaultNiceClasses(actorOf(who), w.alpha().id(), classes);
    }

    @Test
    void theDefaultClassesOfAProjectLowerCommonWordsAndGiveThemBack() {
        World w = world();
        serveCatalog(List.of("Qualmark"), List.of());
        Listing mug = inAlpha(w, "A-1", "Soft garden Zorvex mug for you", "LIVE");
        Listing other = listing(w.team(), w.shopB(), w.templateB(), "B-1", "Soft garden mug for you", w.sellerB().getId(), "LIVE");
        audit();
        catalogAndAudit("Qualmark", "Garden", "Zorvex");

        // no product type the ruleset maps and no default: nothing is lowered
        assertThat(findingOf(mug, "Garden")).containsEntry("level", "high");
        assertThat(alertsOf(mug)).hasSize(2).allSatisfy(alert -> assertThat(alert).containsEntry("status", "NEW"));
        Timestamp otherBefore = auditedAt(other);
        reset(mailer);
        morningOf(MONDAY.plusDays(1));

        setClasses(w, w.leadA(), " 21 ,16");
        assertThat(projects.defaultNiceClasses(actorOf(w.leadA()), w.alpha().id())).isEqualTo("16,21");
        audit();

        assertThat(findingOf(mug, "Garden")).containsEntry("level", "info").containsEntry("is_new", false);
        // not a common word: ADR-009's one level
        assertThat(findingOf(mug, "Zorvex")).containsEntry("level", "medium");
        Map<String, Object> closed = alertsOf(mug).stream().filter(a -> "Garden".equalsIgnoreCase((String) a.get("mark_label"))).findFirst().orElseThrow();
        assertThat(closed).containsEntry("status", "FIXED").containsEntry("resolution_note", "noise_reduction").containsEntry("resolved_by", null);
        assertThat(mails(w)).as("nobody is told of what noise reduction closes").isEmpty();
        assertThat(auditedAt(other)).as("the other project is not audited again").isEqualTo(otherBefore);
        assertThat(findingOf(other, "Garden")).containsEntry("level", "high");

        morningOf(MONDAY.plusDays(2));
        setClasses(w, w.owner(), "");
        audit();

        assertThat(findingOf(mug, "Garden")).containsEntry("level", "high");
        assertThat(alertsOf(mug)).hasSize(2).allSatisfy(alert -> assertThat(alert).containsEntry("status", "NEW"));
    }

    @Test
    void aWatchedCommonWordStaysHigh() {
        World w = world();
        setClasses(w, w.leadA(), "21");
        serveCatalog(List.of("Garden"), List.of());
        watch(w.team(), "Garden");
        Listing mug = inAlpha(w, "A-1", "Soft garden mug for you", "LIVE");
        audit();

        assertThat(findingsOf(mug)).filteredOn(f -> f.get("mark") != null).isNotEmpty()
                .allSatisfy(f -> assertThat(f).containsEntry("level", "high"));
    }

    @Test
    void neitherTheAllowlistNorTheRuleProfileLowersAWatchedMark() {
        World w = world();
        setClasses(w, w.leadA(), "21");
        serveCatalog(List.of("Garden"), List.of());
        watch(w.team(), "Garden");
        profiles.addAllowed(actorOf(w.leadA()), w.alpha().id(), "Garden", "synthetic: allowed in the catalog");
        assertThatThrownBy(() -> profiles.setLevel(actorOf(w.leadA()), w.alpha().id(), "trademark-risk:ANY:watchlist_match", "INFO", "synthetic"))
                .isInstanceOf(ProjectException.class).hasMessageContaining("rules.");
        Listing mug = inAlpha(w, "A-1", "Soft garden mug for you", "LIVE");
        audit();

        assertThat(findingsOf(mug)).filteredOn(f -> "WATCHLIST".equals(f.get("source"))).isNotEmpty()
                .allSatisfy(f -> assertThat(f).containsEntry("level", "high"));
    }

    @Test
    void onlyTheOwnerAndTheLeadsSetTheClassesAndOnlyNiceClasses() {
        World w = world();
        for (ConsoleAccount denied : List.of(w.sellerA(), w.reviewerA(), w.team().adminAccount())) {
            assertThatThrownBy(() -> setClasses(w, denied, "25")).isInstanceOf(ProjectException.class).hasMessageContaining("forbidden");
        }
        assertThatThrownBy(() -> setClasses(w, w.leadB(), "25")).isInstanceOf(ProjectException.class).hasMessageContaining("not-found");
        for (String wrong : List.of("0", "46", "25,25", "apparel", "25,,16", "25;16", "025")) {
            assertThatThrownBy(() -> setClasses(w, w.leadA(), wrong)).as(wrong).isInstanceOf(ProjectException.class).hasMessageContaining("setting.invalid");
        }
        // the generic save of settings does not know the key
        assertThatThrownBy(() -> projects.putSetting(actorOf(w.owner()), w.alpha().id(), ProjectSettings.DEFAULT_NICE_CLASSES, "25"))
                .isInstanceOf(ProjectException.class).hasMessageContaining("setting.unknown");
    }

    @Test
    void thePageIsReadBySellersAndSavedByLeads() throws Exception {
        World w = world();
        String page = "/console/projects/" + w.alpha().id() + "/nice-classes";
        ConsoleUser lead = new ConsoleUser(w.leadA().getEmail(), w.client());
        ConsoleUser seller = new ConsoleUser(w.sellerA().getEmail(), w.client());

        mvc.perform(post(page).param("classes", "25").with(signedIn(lead)).with(csrf())).andExpect(status().is3xxRedirection());
        mvc.perform(get(page).with(signedIn(seller))).andExpect(status().isOk()).andExpect(content().string(org.hamcrest.Matchers.containsString("value=\"25\"")))
                .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("nice-classes-save"))));
        mvc.perform(post(page).param("classes", "9").with(signedIn(seller)).with(csrf())).andExpect(status().isForbidden());
        mvc.perform(get(page).with(signedIn(new ConsoleUser(w.sellerB().getEmail(), w.client())))).andExpect(status().isNotFound());
    }

    @Test
    void aListIsStoredOnlyWhenItIsTheOneTheRulesetNames() throws IOException {
        String shipped = new ClassPathResource("rulesets/trademark-risk-2026-12b.yaml").getContentAsString(StandardCharsets.UTF_8);
        var ruleset = TrademarkRulesetLoader.parse(shipped.replace(TrademarkRulesetLoader.parse(shipped).noise().listSha256(),
                NoiseReduction.sha256Of(WORDS)).replace("scowl-2020.12.07-s20-min5", "invented-1"));
        Path file = Files.createTempFile("words", ".txt");
        CommonWordList words = new CommonWordList(jdbc, transactions);

        Files.writeString(file, "garden\n");
        assertThatThrownBy(() -> words.load(file, ruleset)).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("SHA-256");
        Files.writeString(file, "garden\nmeadow\n");
        assertThat(words.load(file, ruleset)).isEqualTo(new CommonWordList.LoadResult(2, true));
        assertThat(words.load(file, ruleset)).as("again: nothing changes").isEqualTo(new CommonWordList.LoadResult(2, false));
        assertThat(jdbc.queryForList("SELECT word FROM common_english_words WHERE list_version = 'invented-1' ORDER BY word", String.class))
                .containsExactly("garden", "meadow");
    }

    @Test
    void withoutTheListTheApplicationDoesNotStart() {
        CommonWordList none = new CommonWordList(jdbc, null) {
            @Override
            public Set<String> stored(String listVersion) {
                return Set.of();
            }
        };

        assertThatThrownBy(() -> new TrademarkRulesets(new TrademarkProperties("classpath:ignored.yaml", List.of("ETSY"), "", "catalogs"),
                new TrademarkNoiseProperties(true, TrademarkNoiseProperties.RULESET), none, new DefaultResourceLoader(), null, null))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("catalog common-words");
    }
}
