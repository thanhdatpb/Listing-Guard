package com.thanhdatpb.listingguard.api.trademark.tsdr;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.thanhdatpb.listingguard.api.trademark.tsdr.FakeTsdrServer.Behaviour;
import com.thanhdatpb.listingguard.api.trademark.tsdr.TsdrStatusStore.CallResult;
import com.thanhdatpb.listingguard.trademark.catalog.uspto.UsptoStatusMap;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;

/**
 * When a {@code 404} of the TSDR is believed (ADR-113): only after a status was read in the same run, or after one probe call to a serial
 * number that exists. A key of another USPTO service is reported to get {@code 404} for everything; the stand-in does the same.
 */
class TsdrCallsTest {

    private static final String KEY = "tsdr-calls-test-key-0123456789";
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-22T09:00:00Z"), ZoneOffset.UTC);

    private final List<Duration> sleeps = new ArrayList<>();
    private FakeTsdrServer server;

    @BeforeEach
    void start() throws IOException {
        server = new FakeTsdrServer();
    }

    @AfterEach
    void stop() {
        server.close();
    }

    private TsdrCalls calls(Map<String, String> extra, TsdrClient.Sleeper sleeper) throws IOException {
        Map<String, String> values = new HashMap<>(Map.of("download.base-url", server.baseUrl(), "download.api-key", KEY));
        values.putAll(extra);
        TsdrProperties properties = FakeTsdrServer.properties(values);
        UsptoStatusMap statusMap = UsptoStatusMap.parse(new ClassPathResource("uspto/uspto-status-map-2026-12.yaml")
                .getContentAsString(StandardCharsets.UTF_8));
        return new TsdrCalls(new TsdrClient(properties.download(), CLOCK, sleeper), new TsdrAnswers(properties.fields(), statusMap, CLOCK));
    }

    private TsdrCalls calls(Map<String, String> extra) throws IOException {
        return calls(extra, sleeps::add);
    }

    @Test
    void aMissingMarkIsBelievedAfterAStatusWasReadWithNoProbe() throws Exception {
        server.serve("90000001", Behaviour.OK).serve("90000002", Behaviour.BACKEND_NOT_FOUND);
        TsdrCalls calls = calls(Map.of());

        assertThat(calls.ask("90000001").row().result()).isEqualTo(CallResult.OK);
        TsdrCalls.Answer missing = calls.ask("90000002");

        assertThat(missing.row().result()).isEqualTo(CallResult.NOT_FOUND);
        assertThat(missing.endsRun()).isFalse();
        assertThat(calls.probes()).isZero();
        assertThat(server.calls(FakeTsdrServer.PROBE)).isZero();
    }

    @Test
    void oneProbeProvesTheKeyForTheWholeRunAndKeepsThePace() throws Exception {
        TsdrCalls calls = calls(Map.of("download.min-interval", "2s"));

        assertThat(calls.ask("90000002").row().result()).isEqualTo(CallResult.NOT_FOUND);
        assertThat(calls.ask("90000003").row().result()).isEqualTo(CallResult.NOT_FOUND);

        assertThat(server.calls(FakeTsdrServer.PROBE)).isEqualTo(1);
        assertThat(calls.probes()).isEqualTo(1);
        // the clock is fixed, so the second and the third call each wait the whole interval
        assertThat(sleeps).containsExactly(Duration.ofSeconds(2), Duration.ofSeconds(2));
    }

    @Test
    void aKeyThatGets404ForEverythingIsRefusedAndTheReasonIsNamed() throws Exception {
        server.keyOfAnotherService();
        TsdrCalls calls = calls(Map.of());

        TsdrCalls.Answer answer = calls.ask("90000002");

        assertThat(answer.refused()).isTrue();
        assertThat(answer.endsRun()).isTrue();
        assertThat(answer.row().result()).isEqualTo(CallResult.REFUSED);
        assertThat(answer.row().httpStatus()).isEqualTo(404);
        assertThat(answer.row().error()).contains("uspto:78787878 ended NOT_FOUND", "not a TSDR API key").doesNotContain(KEY, "BACKEND")
                .hasSizeLessThanOrEqualTo(TsdrStatusStore.MAX_ERROR_CHARS);
        assertThat(server.requests()).hasSize(2);
    }

    @Test
    void anyOtherEndOfTheProbeIsNoProof() throws Exception {
        for (Behaviour ends : List.of(Behaviour.STALL, Behaviour.SERVER_ERROR, Behaviour.REFUSED, Behaviour.GARBAGE, Behaviour.RATE_LIMITED_LONG)) {
            server.serve(FakeTsdrServer.PROBE, ends);
            TsdrCalls.Answer answer = calls(Map.of("download.max-attempts", "1", "download.read-timeout", "200ms")).ask("90000002");

            assertThat(answer.refused()).as(ends.name()).isTrue();
            assertThat(answer.row().error()).as(ends.name()).hasSizeLessThanOrEqualTo(TsdrStatusStore.MAX_ERROR_CHARS);
            assertThat(answer.retryAfter()).as(ends.name()).isEqualTo(ends == Behaviour.RATE_LIMITED_LONG ? Duration.ofSeconds(99999) : null);
        }
    }

    @Test
    void anAnswerAboutAnotherMarkIsNoAnswer() throws Exception {
        server.serve("90000001", Behaviour.OK, FakeTsdrServer.xml("90000009", "700", "REGISTERED", null))
                .serve("90000003", Behaviour.OK, FakeTsdrServer.xml("90/000003", "700", "REGISTERED", null))
                .serve("90000004", Behaviour.OK, FakeTsdrServer.xml("700", "REGISTERED", null));
        TsdrCalls calls = calls(Map.of());

        TsdrStatusStore.Row other = calls.ask("90000001").row();
        assertThat(other.result()).isEqualTo(CallResult.UNPARSEABLE);
        assertThat(other.statusCode()).isNull();
        assertThat(other.error()).contains("another serial number").doesNotContain("90000009");
        assertThat(calls.ask("90000003").row().result()).as("the same number, written another way").isEqualTo(CallResult.OK);
        assertThat(calls.ask("90000004").row().result()).as("a document that does not say").isEqualTo(CallResult.OK);

        // and a probe that is answered about another mark proves nothing
        server.serve(FakeTsdrServer.PROBE, Behaviour.OK, FakeTsdrServer.xml("90000009", "700", "REGISTERED", null));
        assertThat(calls(Map.of()).ask("90000002").refused()).isTrue();
    }

    @Test
    void theProbeItselfIsNotAskedAboutTwice() throws Exception {
        server.serve(FakeTsdrServer.PROBE, Behaviour.NOT_FOUND);

        assertThat(calls(Map.of()).ask(FakeTsdrServer.PROBE).refused()).isTrue();

        assertThat(server.requests()).hasSize(1);
    }

    @Test
    void anotherProbeMayBeSetAndItIsEightDigits() throws Exception {
        server.serve("90000009", Behaviour.OK).serve(FakeTsdrServer.PROBE, Behaviour.NOT_FOUND);

        assertThat(calls(Map.of("download.probe-serial", "90000009")).ask("90000002").row().result()).isEqualTo(CallResult.NOT_FOUND);

        assertThat(server.calls("90000009")).isEqualTo(1);
        assertThatThrownBy(() -> FakeTsdrServer.properties(Map.of("download.probe-serial", "../x"))).hasStackTraceContaining("probe-serial");
    }

    @Test
    void aStopDuringTheProbeIsNotBlamedOnTheKey() throws Exception {
        TsdrCalls calls = calls(Map.of("download.min-interval", "2s"), wait -> {
            throw new InterruptedException();
        });

        TsdrCalls.Answer answer = calls.ask("90000002");

        assertThat(Thread.interrupted()).isTrue();
        assertThat(answer.endsRun()).isTrue();
        assertThat(answer.refused()).isFalse();
        assertThat(answer.row().error()).isEqualTo("Interrupted.");
    }
}
