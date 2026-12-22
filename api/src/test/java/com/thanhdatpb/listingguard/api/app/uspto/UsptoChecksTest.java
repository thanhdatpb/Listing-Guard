package com.thanhdatpb.listingguard.api.app.uspto;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.thanhdatpb.listingguard.api.app.Viewer;
import com.thanhdatpb.listingguard.api.app.uspto.UsptoCheckView.Answer;
import com.thanhdatpb.listingguard.api.app.uspto.UsptoCheckView.Check;
import com.thanhdatpb.listingguard.api.console.ConsoleMessagesTestSupport;
import com.thanhdatpb.listingguard.api.console.ConsoleRole;
import com.thanhdatpb.listingguard.api.trademark.tsdr.TsdrRecheck;
import com.thanhdatpb.listingguard.api.trademark.tsdr.TsdrRecheck.Asked;
import com.thanhdatpb.listingguard.api.trademark.tsdr.TsdrRecheck.Known;
import com.thanhdatpb.listingguard.api.trademark.tsdr.TsdrRecheck.Outcome;
import com.thanhdatpb.listingguard.api.trademark.tsdr.TsdrStatusStore.CallResult;
import com.thanhdatpb.listingguard.api.trademark.tsdr.TsdrStatusStore.Details;
import com.thanhdatpb.listingguard.api.trademark.tsdr.TsdrStatusStore.Latest;
import com.thanhdatpb.listingguard.api.trademark.tsdr.TsdrStatusStore.StatusClass;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.TreeMap;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.i18n.LocaleContextHolder;

/**
 * What a person reads about a filing at the USPTO (ADR-113, part 3): the status, its date and when it was checked, whichever way the last call ended, and what
 * asking again came to. No sentence calls a mark safe or allowed, in either language.
 */
class UsptoChecksTest {

    private static final String SERIAL = "90000001";
    private static final ZoneId ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final Instant CHECKED = Instant.parse("2026-12-22T02:05:40Z");
    private static final String AT = "22/12/2026 09:05 (UTC+7)";
    private static final String FAILED = "Lần kiểm tra gần nhất lúc " + AT + " không thành công.";

    private final TsdrRecheck recheck = mock(TsdrRecheck.class);
    private final UsptoChecks checks = new UsptoChecks(recheck, ConsoleMessagesTestSupport.messages(ZONE));

    @BeforeEach
    void inVietnamese() {
        LocaleContextHolder.setLocale(Locale.forLanguageTag("vi"));
    }

    @AfterEach
    void inTheLanguageOfTheMachine() {
        LocaleContextHolder.resetLocaleContext();
    }

    private Check shown(Latest ok, CallResult last, boolean pending) {
        when(recheck.known(anyCollection())).thenReturn(Map.of(SERIAL, new Known(ok, last, last == null ? null : CHECKED, pending)));
        return checks.of(List.of(SERIAL)).get(SERIAL);
    }

    private static Latest answer(StatusClass statusClass, String description, LocalDate date) {
        return new Latest(SERIAL, "700", description, date, statusClass, CHECKED);
    }

    @Test
    void aFilingNobodyCheckedAgainSaysSo() {
        assertThat(shown(null, null, false)).isEqualTo(new Check(SERIAL, "Chưa kiểm tra lại với USPTO", null, null, false, null, null));
        assertThat(shown(null, null, true)).isEqualTo(new Check(SERIAL, "Chưa kiểm tra lại với USPTO", null, "Đang kiểm tra với USPTO…", true, null, null));
    }

    @Test
    void anAnswerIsShownWithItsStatusItsDateAndWhenItWasChecked() {
        LocalDate date = LocalDate.of(2020, 1, 2);
        assertThat(shown(answer(StatusClass.LIVE, "REGISTERED", date), CallResult.OK, false)).isEqualTo(new Check(SERIAL, "Đơn này còn hiệu lực ở USPTO.",
                "USPTO ghi: REGISTERED · Ngày trạng thái: 02/01/2020 · Kiểm tra lúc " + AT, null, false, null, null));
        assertThat(shown(answer(StatusClass.DEAD, "CANCELLED", date), CallResult.OK, false).status())
                .isEqualTo("Đơn này không còn hiệu lực ở USPTO. Nhãn khác hoặc quyền khác vẫn có thể còn.");
        assertThat(shown(answer(StatusClass.UNKNOWN, null, null), CallResult.OK, false))
                .isEqualTo(new Check(SERIAL, "Chưa xác định được trạng thái", "Kiểm tra lúc " + AT, null, false, null, null));
    }

    @Test
    void aCallThatBroughtNoStatusIsSaidBesideWhatWasKnownBefore() {
        Latest live = answer(StatusClass.LIVE, null, null);
        String known = "Kiểm tra lúc " + AT;
        for (CallResult failed : List.of(CallResult.RATE_LIMITED, CallResult.TIMEOUT, CallResult.REFUSED, CallResult.ERROR)) {
            assertThat(shown(null, failed, false)).as(failed.name()).isEqualTo(new Check(SERIAL, "Chưa kiểm tra lại với USPTO", null, FAILED, false, null, null));
            assertThat(shown(live, failed, false)).as(failed.name()).isEqualTo(new Check(SERIAL, "Đơn này còn hiệu lực ở USPTO.", known, FAILED, false, null, null));
        }
        assertThat(shown(null, CallResult.UNPARSEABLE, false)).isEqualTo(new Check(SERIAL, "Chưa xác định được trạng thái", null, FAILED, false, null, null));
        assertThat(shown(live, CallResult.UNPARSEABLE, false)).isEqualTo(new Check(SERIAL, "Đơn này còn hiệu lực ở USPTO.", known, FAILED, false, null, null));
        // the number is not found now, whatever was said of it before
        assertThat(shown(live, CallResult.NOT_FOUND, false)).isEqualTo(new Check(SERIAL, "Chưa xác định được trạng thái", known,
                "USPTO không tìm thấy số đơn này (kiểm tra lúc " + AT + ").", false, null, null));
        assertThat(shown(live, CallResult.TIMEOUT, true).note()).as("a check is under way").isEqualTo("Đang kiểm tra với USPTO…");
    }

    private Check shown(Details details) {
        when(recheck.known(anyCollection())).thenReturn(Map.of(SERIAL, new Known(answer(StatusClass.LIVE, null, null), CallResult.OK, CHECKED, false, details)));
        return checks.of(List.of(SERIAL)).get(SERIAL);
    }

    @Test
    void theOwnerAndTheGoodsAreShownWithTheClassInTheWordsOfTheApp() {
        Check check = shown(new Details("Synthetic Owner LLC", "7000001", "25: Shirts: short-sleeved\n21: Mugs\nGoods of no class"));

        assertThat(check.owner()).isEqualTo("Synthetic Owner LLC");
        assertThat(check.goods()).containsExactly("Nhóm 25: Shirts: short-sleeved", "Nhóm 21: Mugs", "Goods of no class");
        assertThat(check.toString()).as("whoever prints it prints no name").doesNotContain("Synthetic Owner", "Shirts");
        assertThat(new Known(null, null, null, false, new Details("Synthetic Owner LLC", null, "25: Shirts")).toString()).doesNotContain("Synthetic Owner", "Shirts");
        assertThat(shown(Details.NONE)).extracting(Check::owner, Check::goods).containsOnlyNulls();
    }

    @Test
    void aPageCarriesTheStartOfVeryLongGoods() {
        String goods = String.join("", shown(new Details(null, null, "25: " + "shirts, ".repeat(200) + "\n35: The end of the list")).goods());

        assertThat(goods).startsWith("Nhóm 25: shirts, shirts").endsWith("…").doesNotContain("The end of the list")
                .hasSizeLessThanOrEqualTo(UsptoChecks.MAX_GOODS_CHARS + "Nhóm ".length());
    }

    @Test
    void whatAskingAgainCameToIsSaid() {
        Viewer viewer = new Viewer(UUID.randomUUID(), UUID.randomUUID(), "person@example.test", ConsoleRole.MEMBER, List.of(), Locale.forLanguageTag("vi"), ZONE);
        when(recheck.hourlyLimit()).thenReturn(20);
        for (var said : Map.of(Outcome.QUEUED, "Đã gửi yêu cầu kiểm tra. Kết quả sẽ hiện ở đây.",
                Outcome.PENDING, "Số đơn này đang được kiểm tra.",
                Outcome.FRESH, "Số đơn này vừa được kiểm tra gần đây nên chưa cần hỏi lại USPTO.",
                Outcome.LIMITED, "Mỗi người gửi được 20 yêu cầu kiểm tra trong một giờ. Hãy thử lại sau.",
                Outcome.PAUSED, "Tạm thời chưa hỏi USPTO được. Hãy thử lại sau 22/12/2026 09:06 (UTC+7).").entrySet()) {
            when(recheck.ask(any(), any(), eq(SERIAL))).thenReturn(new Asked(said.getKey(), said.getKey() == Outcome.PAUSED ? CHECKED : null));
            assertThat(checks.ask(viewer, SERIAL)).isEqualTo(new Answer(said.getKey().name(), said.getValue()));
        }
    }

    @Test
    void noSentenceCallsAMarkSafeOrAllowedInEitherLanguage() throws IOException {
        Map<String, String> vietnamese = sentences("messages_vi.properties");
        Map<String, String> english = sentences("messages.properties");

        assertThat(vietnamese).isNotEmpty();
        assertThat(vietnamese.keySet()).isEqualTo(english.keySet());
        assertThat(String.join("\n", vietnamese.values()).toLowerCase(Locale.ROOT)).doesNotContain("an toàn", "được phép", "dùng được", "không rủi ro");
        assertThat(String.join("\n", english.values()).toLowerCase(Locale.ROOT)).doesNotContain("safe", "allowed", "free to use", "no risk", "cleared");
    }

    private static Map<String, String> sentences(String bundle) throws IOException {
        Properties all = new Properties();
        try (Reader reader = new InputStreamReader(UsptoChecksTest.class.getResourceAsStream("/" + bundle), StandardCharsets.UTF_8)) {
            all.load(reader);
        }
        Map<String, String> found = new TreeMap<>();
        all.forEach((key, value) -> {
            if (key.toString().startsWith("app.uspto.")) {
                found.put(key.toString(), value.toString());
            }
        });
        return found;
    }
}
