package com.thanhdatpb.listingguard.api.app.settings;

import static org.assertj.core.api.Assertions.assertThat;

import com.thanhdatpb.listingguard.api.app.settings.AdminChecks.Check;
import com.thanhdatpb.listingguard.api.app.settings.AdminChecks.Part;
import com.thanhdatpb.listingguard.api.app.settings.AdminChecks.Register;
import com.thanhdatpb.listingguard.api.app.settings.AdminChecks.Running;
import com.thanhdatpb.listingguard.api.app.settings.AdminChecks.State;
import com.thanhdatpb.listingguard.api.workspace.look.PictureLooks.LogoSearch;
import com.thanhdatpb.listingguard.image.sidecar.SidecarState;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;

/** The rows of "Hệ thống đang kiểm được gì" (ADR-126) for every state a part of the application can be in, and their sentences in both languages. */
class AdminChecksTest {

    private static final LocalDate DAY = LocalDate.of(2026, 12, 1);

    /** What a test changes about an application in which everything runs. */
    private static final class Given {
        private Part listings = Part.READY;
        private boolean plan = true;
        private Register register = new Register(Part.READY, true, DAY);
        private boolean names = true;
        private boolean phrases = true;
        private boolean watchlist = true;
        private boolean template = true;
        private boolean leftover = true;
        private Part text = Part.READY;
        private Part objects = Part.READY;
        private LogoSearch logos = LogoSearch.ON;
        private boolean takedowns = true;
        private boolean titles = true;
        private Part contents = Part.READY;
        private boolean designs = true;
        private boolean keywords = true;
        private Part uspto = Part.READY;
        private boolean ads = true;

        private Map<String, Check> rows() {
            return list().stream().collect(Collectors.toMap(Check::code, check -> check));
        }

        private List<Check> list() {
            return AdminChecks.of(new Running(listings, plan, register, names, phrases, watchlist, template, leftover, text, objects, logos, takedowns, titles,
                    contents, designs, keywords, uspto, ads));
        }
    }

    private static Given nothing() {
        Given given = new Given();
        given.listings = given.text = given.objects = given.contents = given.uspto = Part.OFF;
        given.register = new Register(Part.OFF, false, null);
        given.names = given.phrases = given.watchlist = given.template = given.leftover = given.takedowns = given.titles = false;
        given.designs = given.keywords = given.ads = false;
        given.logos = LogoSearch.OFF;
        return given;
    }

    private static Given broken() {
        Given given = new Given();
        given.listings = given.text = given.objects = given.contents = given.uspto = Part.FAILING;
        given.register = new Register(Part.FAILING, true, null);
        return given;
    }

    @Test
    void everyPartHasOneRowInEveryState() {
        assertThat(new Given().list()).extracting(Check::state).containsOnly(State.ON);
        assertThat(nothing().list()).extracting(Check::state).containsOnly(State.OFF);
        List<String> codes = new Given().list().stream().map(Check::code).toList();
        assertThat(codes).doesNotHaveDuplicates().hasSize(15).startsWith("listing", "register", "names", "watchlist");
        assertThat(nothing().list()).extracting(Check::code).containsExactlyElementsOf(codes);
        assertThat(broken().list()).extracting(Check::code).containsExactlyInAnyOrderElementsOf(codes);
    }

    @Test
    void whatFailsStandsFirstAndTheRestKeepsItsOrder() {
        List<Check> rows = broken().list();
        assertThat(rows.stream().filter(row -> row.state() == State.FAILING).map(Check::code))
                .containsExactly("listing", "register", "template", "leftover", "text", "objects", "logos", "duplicates", "uspto");
        assertThat(rows.subList(0, 9)).extracting(Check::state).containsOnly(State.FAILING);
        assertThat(rows.subList(9, rows.size())).extracting(Check::code).containsExactly("names", "watchlist", "takedowns", "design", "keywords", "ads");
    }

    /** The page that says what is broken opens whatever a part answers, and a part that is off is not asked. */
    @Test
    void aPartThatAnswersNothingOrBreaksIsAFailingPart() {
        assertThat(AdminChecks.ask(true, () -> SidecarState.READY).join()).isEqualTo(Part.READY);
        assertThat(AdminChecks.ask(true, () -> SidecarState.NOT_READY).join()).isEqualTo(Part.FAILING);
        assertThat(AdminChecks.ask(true, () -> SidecarState.OFF).join()).as("left out on purpose (ADR-133)").isEqualTo(Part.OFF);
        assertThat(AdminChecks.ask(true, () -> {
            throw new IllegalStateException("synthetic");
        }).join()).isEqualTo(Part.FAILING);
        assertThat(AdminChecks.ask(false, () -> {
            throw new AssertionError("a part that is off was asked");
        }).join()).isEqualTo(Part.OFF);
    }

    @Test
    void whatRunsOnlyInsideTheCheckOfAListingIsOffWithoutItAndWaitsWithIt() {
        Given given = new Given();
        given.listings = Part.OFF;
        assertThat(given.rows().get("template").state()).isEqualTo(State.OFF);
        assertThat(given.rows().get("leftover").state()).isEqualTo(State.OFF);
        given.listings = Part.FAILING;
        assertThat(given.rows().get("template").sentence()).isEqualTo("admin.checks.waiting");
        given.template = false;
        assertThat(given.rows().get("template").state()).as("switched off is off, whatever the rest does").isEqualTo(State.OFF);
    }

    @Test
    void aPlanWithoutTheTrademarkChecksSaysSoForAllOfThem() {
        Given given = new Given();
        given.plan = false;
        for (String code : List.of("register", "names", "watchlist", "keywords")) {
            assertThat(given.rows().get(code)).as(code).satisfies(row -> {
                assertThat(row.state()).isEqualTo(State.OFF);
                assertThat(row.sentence()).isEqualTo("admin.checks.plan");
            });
        }
        given.keywords = false;
        assertThat(given.rows().get("keywords").sentence()).isEqualTo("admin.check.keywords.off");
    }

    @Test
    void whatRunsInPartSaysWhichPart() {
        Given given = new Given();
        assertThat(given.rows().get("register")).satisfies(row -> {
            assertThat(row.sentence()).isEqualTo("admin.check.register.day");
            assertThat(row.day()).isEqualTo(DAY);
        });
        given.register = new Register(Part.READY, true, null);
        assertThat(given.rows().get("register").sentence()).isEqualTo("admin.check.register.on");
        given.phrases = false;
        assertThat(given.rows().get("names")).satisfies(row -> {
            assertThat(row.state()).isEqualTo(State.ON);
            assertThat(row.sentence()).isEqualTo("admin.check.names.some");
        });
        given.contents = Part.OFF;
        assertThat(given.rows().get("duplicates").sentence()).isEqualTo("admin.check.duplicates.titles");
        given.contents = Part.FAILING;
        assertThat(given.rows().get("duplicates").state()).isEqualTo(State.FAILING);
        given.titles = false;
        assertThat(given.rows().get("duplicates").state()).as("without the search for near copies its second half is not asked for").isEqualTo(State.OFF);
    }

    @Test
    void logosNeedAPictureThatIsLookedAtAndALogoToCompareWith() {
        Given given = new Given();
        given.logos = LogoSearch.EMPTY;
        assertThat(given.rows().get("logos").sentence()).isEqualTo("admin.check.logos.empty");
        assertThat(given.rows().get("logos").state()).isEqualTo(State.FAILING);
        given.logos = LogoSearch.ON;
        given.objects = Part.FAILING;
        assertThat(given.rows().get("logos").sentence()).isEqualTo("admin.check.logos.failing");
    }

    /** Every name and every sentence exists in both languages, the sentence is one sentence, and none of them says that something is safe or allowed. */
    @Test
    void everyRowIsWrittenInBothLanguagesInOneSentence() throws IOException {
        List<Check> all = new ArrayList<>();
        for (Given given : List.of(new Given(), nothing(), broken())) {
            all.addAll(given.list());
        }
        Given some = new Given();
        some.phrases = false;
        some.register = new Register(Part.READY, true, null);
        some.contents = Part.OFF;
        some.logos = LogoSearch.EMPTY;
        all.addAll(some.list());
        some.plan = false;
        all.addAll(some.list());
        for (String name : List.of("messages.properties", "messages_vi.properties")) {
            Properties messages = new Properties();
            try (var reader = new InputStreamReader(new ClassPathResource(name).getInputStream(), StandardCharsets.UTF_8)) {
                messages.load(reader);
            }
            for (Check check : all) {
                assertThat(messages.getProperty(check.name())).as(name + " " + check.name()).isNotBlank();
                assertThat(messages.getProperty(check.sentence())).as(name + " " + check.sentence()).isNotBlank().endsWith(".").doesNotContain(". ");
            }
            messages.stringPropertyNames().stream().filter(key -> key.startsWith("admin.")).forEach(key ->
                    assertThat(messages.getProperty(key).toLowerCase(Locale.ROOT)).as(name + " " + key)
                            .doesNotContain("an toàn", "được phép", "hợp lệ", "safe", "allowed", "listing-guard.", "http", "sidecar", "api_key"));
        }
    }
}
