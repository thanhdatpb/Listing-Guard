package com.thanhdatpb.listingguard.api.trademark.tsdr;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.entry;

import com.thanhdatpb.listingguard.api.TestcontainersConfig;
import com.thanhdatpb.listingguard.api.plan.PlanTestSupport.MutableClock;
import com.thanhdatpb.listingguard.api.trademark.TrademarkReadyTestConfig;
import com.thanhdatpb.listingguard.api.trademark.judge.JudgeEvidence.TsdrState;
import com.thanhdatpb.listingguard.api.trademark.judge.TsdrJudgeSource;
import com.thanhdatpb.listingguard.api.trademark.tsdr.FakeTsdrServer.Behaviour;
import com.thanhdatpb.listingguard.api.trademark.tsdr.TsdrRecheck.Asked;
import com.thanhdatpb.listingguard.api.trademark.tsdr.TsdrRecheck.Known;
import com.thanhdatpb.listingguard.api.trademark.tsdr.TsdrRecheck.Outcome;
import com.thanhdatpb.listingguard.api.trademark.tsdr.TsdrRecheckStore.Status;
import com.thanhdatpb.listingguard.api.trademark.tsdr.TsdrStatusStore.CallResult;
import com.thanhdatpb.listingguard.api.trademark.tsdr.TsdrStatusStore.Details;
import com.thanhdatpb.listingguard.api.trademark.tsdr.TsdrStatusStore.Latest;
import com.thanhdatpb.listingguard.api.trademark.tsdr.TsdrStatusStore.Row;
import com.thanhdatpb.listingguard.api.trademark.tsdr.TsdrStatusStore.Source;
import com.thanhdatpb.listingguard.api.trademark.tsdr.TsdrStatusStore.StatusClass;
import com.thanhdatpb.listingguard.api.workspace.alerts.AlertStore;
import com.thanhdatpb.listingguard.trademark.catalog.uspto.UsptoStatusMap;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Import;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The on-demand USPTO check (ADR-113, part 2) below its screens, against a real PostgreSQL and a stand-in TSDR on the loopback address: one open request and one
 * call for each serial number whoever asks, the limit of a person's hour, a limit of the USPTO, a timeout, "not found", an unreadable answer and a refused key, a
 * worker that is gone, the lock and the pace it shares with the {@code tsdr-status} job, and that its answers are shown and decide nothing. Every serial number
 * and document is synthetic and nothing talks to the real TSDR.
 */
@SpringBootTest
@Import({TestcontainersConfig.class, TrademarkReadyTestConfig.class})
@ExtendWith(OutputCaptureExtension.class)
class TsdrRecheckWorkerIntegrationTest {

    private static final String KEY = "tsdr-recheck-test-key-0123456789";
    private static final Instant NOW = Instant.parse("2026-12-22T09:00:00Z");

    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    TsdrStatusStore store;
    @Autowired
    TsdrStatusLock lock;
    @Autowired
    TransactionTemplate transactions;

    private final MutableClock clock = new MutableClock(NOW);
    /** What the client waited, in order; the clock moves by it. */
    private final List<Duration> waits = new CopyOnWriteArrayList<>();
    private FakeTsdrServer server;
    private UsptoStatusMap statusMap;
    private String liveCode;
    private String deadCode;
    private TsdrRecheckStore requests;
    private TsdrRecheck recheck;
    private TsdrRecheckWorker worker;
    private UUID client;
    private UUID person;

    @BeforeEach
    void seed() throws IOException {
        server = new FakeTsdrServer();
        jdbc.execute("TRUNCATE tsdr_status, tsdr_status_run, workspace_tsdr_request");
        statusMap = UsptoStatusMap.parse(new ClassPathResource("uspto/uspto-status-map-2026-12.yaml").getContentAsString(StandardCharsets.UTF_8));
        liveCode = codeOf(UsptoStatusMap.Target.REGISTERED);
        deadCode = codeOf(UsptoStatusMap.Target.CANCELLED);
        client = newClient();
        person = newPerson(client);
        process(Map.of());
    }

    @AfterEach
    void stop() {
        server.close();
        // the database is shared: no other worker may find what a test left open
        jdbc.execute("TRUNCATE workspace_tsdr_request");
    }

    private String codeOf(UsptoStatusMap.Target target) {
        return statusMap.entries().entrySet().stream().filter(entry -> entry.getValue().target() == target).map(Map.Entry::getKey).sorted().findFirst()
                .orElseThrow();
    }

    private UUID newClient() {
        return jdbc.queryForObject("INSERT INTO client (name) VALUES (?) RETURNING id", UUID.class, "recheck-" + UUID.randomUUID().toString().substring(0, 8));
    }

    private UUID newPerson(UUID of) {
        return jdbc.queryForObject("INSERT INTO account (email, client_id) VALUES (?, ?) RETURNING id", UUID.class, UUID.randomUUID() + "@example.test", of);
    }

    private TsdrProperties settings(Map<String, String> extra) {
        Map<String, String> values = new HashMap<>(Map.of("download.enabled", "true", "download.base-url", server.baseUrl(), "download.api-key", KEY));
        values.putAll(extra);
        return FakeTsdrServer.properties(values);
    }

    /** An API process with these settings: what it remembers (a pause, its last call) starts empty. */
    private void process(Map<String, String> extra) {
        TsdrProperties properties = settings(extra);
        requests = new TsdrRecheckStore(jdbc, transactions);
        recheck = new TsdrRecheck(properties.recheck(), requests, store, clock);
        TsdrClient calls = new TsdrClient(properties.download().within(properties.recheck()), clock, wait -> {
            waits.add(wait);
            clock.set(clock.instant().plus(wait));
        });
        worker = new TsdrRecheckWorker(properties.recheck(), recheck, requests, store, lock, calls, new TsdrAnswers(properties.fields(), statusMap, clock),
                transactions, clock);
    }

    private void after(Duration time) {
        clock.set(clock.instant().plus(time));
    }

    private Outcome ask(String serial) {
        return ask(person, serial);
    }

    private Outcome ask(UUID by, String serial) {
        return recheck.ask(client, by, serial).outcome();
    }

    private Known known(String serial) {
        return recheck.known(List.of(serial)).get(serial);
    }

    /** The last request for this serial number. */
    private Map<String, Object> request(String serial) {
        return jdbc.queryForMap("SELECT * FROM workspace_tsdr_request WHERE serial_number = ? ORDER BY id DESC LIMIT 1", serial);
    }

    private List<String> answers(String serial) {
        return jdbc.queryForList("SELECT call_result FROM tsdr_status WHERE serial_number = ? ORDER BY id", String.class, serial);
    }

    /** The runs of the worker, oldest first: how each ended, and how many it asked and failed. */
    private List<String> runs() {
        return jdbc.queryForList("SELECT status || ' ' || recorded || '/' || failed FROM tsdr_status_run WHERE requested ORDER BY id", String.class);
    }

    /** An answer of the {@code tsdr-status} job, which chose the mark itself. */
    private void answerOfTheJob(String serial, String code, LocalDate statusDate, Instant at) {
        long run = jdbc.queryForObject("INSERT INTO tsdr_status_run (started_at, mode, status) VALUES (?, 'LIVE', 'DONE') RETURNING id", Long.class,
                Timestamp.from(at));
        store.insert(run, new Row(serial, Source.API, CallResult.OK, 200, 1, code, "FROM THE JOB", statusDate,
                new TsdrAnswers(settings(Map.of()).fields(), statusMap, clock).classify(code), statusMap.version(), null, at, null));
    }

    // --- one request, one call ---

    @Test
    void oneRequestAndOneCallServeEverybodyUntilTheAnswerIsADayOld() {
        server.serve("90000001", Behaviour.OK, FakeTsdrServer.xml(liveCode, "REGISTERED", "2020-01-02"));
        UUID elsewhere = newClient();
        UUID stranger = newPerson(elsewhere);
        assertThat(worker.runOnce()).as("nothing to do").isFalse();

        assertThat(ask("90000001")).isEqualTo(Outcome.QUEUED);
        assertThat(recheck.ask(elsewhere, stranger, "90000001")).as("one open request for a serial number").isEqualTo(new Asked(Outcome.PENDING, null));
        assertThat(known("90000001")).isEqualTo(new Known(null, null, null, true));
        assertThat(server.requests()).as("asking makes no call").isEmpty();

        assertThat(worker.runOnce()).isTrue();

        // the serial number is all that leaves the server
        assertThat(server.requests()).extracting(FakeTsdrServer.Request::path).containsExactly("/ts/cd/casestatus/sn90000001/info.xml");
        assertThat(known("90000001")).isEqualTo(new Known(new Latest("90000001", liveCode, "REGISTERED", LocalDate.of(2020, 1, 2), StatusClass.LIVE, NOW),
                CallResult.OK, NOW, false));
        assertThat(request("90000001")).containsEntry("status", "DONE").containsEntry("attempts", 1).containsEntry("client_id", client)
                .containsEntry("requested_by", person).containsEntry("lease_until", null);
        assertThat(jdbc.queryForList("SELECT mode, status, requested, catalog_version_id, selected, recorded, failed FROM tsdr_status_run")).singleElement()
                .satisfies(run -> assertThat(run).containsEntry("mode", "LIVE").containsEntry("status", "DONE").containsEntry("requested", true)
                        .containsEntry("catalog_version_id", null).containsEntry("recorded", 1).containsEntry("failed", 0));

        after(Duration.ofHours(24));
        assertThat(recheck.ask(elsewhere, stranger, "90000001").outcome()).as("shown at once").isEqualTo(Outcome.FRESH);
        assertThat(worker.runOnce()).isFalse();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM workspace_tsdr_request", Integer.class)).isEqualTo(1);
        after(Duration.ofSeconds(1));
        assertThat(ask("90000001")).isEqualTo(Outcome.QUEUED);
        assertThat(worker.runOnce()).isTrue();
        assertThat(server.calls("90000001")).isEqualTo(2);
        assertThat(runs()).as("a batch that asked nothing leaves no run").containsExactly("DONE 1/0", "DONE 1/0");
    }

    @Test
    void anAnswerTheJobStoredMeanwhileIsNotAskedForAgain() {
        ask("90000002");
        answerOfTheJob("90000002", liveCode, null, NOW);

        assertThat(worker.runOnce()).isTrue();

        assertThat(request("90000002")).containsEntry("status", "DONE");
        assertThat(server.requests()).isEmpty();
        assertThat(runs()).isEmpty();
    }

    @Test
    void onlyEightDigitsAreEverAskedAbout() {
        for (String serial : new String[] {null, "", "9000000", "900000011", "9000000a", "uspto:90000001", "../90000001"}) {
            assertThatThrownBy(() -> ask(serial)).as(String.valueOf(serial)).isInstanceOf(IllegalArgumentException.class);
        }
        List<String> odd = new ArrayList<>(List.of("abc", "12"));
        odd.add(null);
        assertThat(recheck.known(odd)).isEmpty();
    }

    // --- the hour of a person ---

    @Test
    void onlyARequestThatIsAddedCountsAgainstThePersonsHour() {
        process(Map.of("recheck.hourly-limit", "2"));
        UUID colleague = newPerson(client);

        assertThat(ask("90000011")).isEqualTo(Outcome.QUEUED);
        assertThat(ask("90000011")).isEqualTo(Outcome.PENDING);
        assertThat(ask("90000012")).isEqualTo(Outcome.QUEUED);
        assertThat(ask("90000013")).isEqualTo(Outcome.LIMITED);
        assertThat(ask("90000012")).as("what is open is still said").isEqualTo(Outcome.PENDING);
        assertThat(ask(colleague, "90000013")).as("the hour is one person's").isEqualTo(Outcome.QUEUED);
        after(Duration.ofMinutes(59));
        assertThat(ask("90000014")).isEqualTo(Outcome.LIMITED);
        after(Duration.ofMinutes(1));
        assertThat(ask("90000014")).isEqualTo(Outcome.QUEUED);
    }

    @Test
    void askingAtTheSameMomentAddsOneRequestForASerialNumberAndNeverPassesTheHour() throws Exception {
        process(Map.of("recheck.hourly-limit", "3"));
        List<Callable<Outcome>> sameSerial = new ArrayList<>();
        List<Callable<Outcome>> samePerson = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            UUID colleague = newPerson(client);
            String serial = "9000002" + (i + 1);
            sameSerial.add(() -> ask(colleague, "90000020"));
            samePerson.add(() -> ask(serial));
        }

        assertThat(together(sameSerial)).containsOnlyOnce(Outcome.QUEUED).containsOnly(Outcome.QUEUED, Outcome.PENDING);
        List<Outcome> asked = together(samePerson);

        assertThat(asked).containsOnly(Outcome.QUEUED, Outcome.LIMITED);
        assertThat(asked.stream().filter(outcome -> outcome == Outcome.QUEUED)).hasSize(3);
    }

    private static List<Outcome> together(List<Callable<Outcome>> asks) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(asks.size());
        try {
            CountDownLatch go = new CountDownLatch(1);
            List<Future<Outcome>> asked = new ArrayList<>();
            for (Callable<Outcome> ask : asks) {
                asked.add(pool.submit(() -> {
                    go.await();
                    return ask.call();
                }));
            }
            go.countDown();
            List<Outcome> outcomes = new ArrayList<>();
            for (Future<Outcome> future : asked) {
                outcomes.add(future.get(30, TimeUnit.SECONDS));
            }
            return outcomes;
        } finally {
            pool.shutdownNow();
        }
    }

    // --- what the USPTO may answer ---

    @Test
    void aLimitThatPassesIsWaitedOutAndOneThatLastsClosesWhatWaitsUntilThePauseEnds() {
        server.serve("90000031", Behaviour.RATE_LIMITED_ONCE).serve("90000032", Behaviour.RATE_LIMITED_ALWAYS).serve("90000033", Behaviour.OK);
        ask("90000031");
        ask("90000032");
        ask("90000033");

        assertThat(worker.runOnce()).isTrue();

        assertThat(answers("90000031")).containsExactly("OK");
        assertThat(server.calls("90000031")).isEqualTo(2);
        assertThat(answers("90000032")).containsExactly("RATE_LIMITED");
        assertThat(server.calls("90000032")).as("call-attempts, fewer than the tries of the job").isEqualTo(2);
        assertThat(server.calls("90000033")).isZero();
        assertThat(request("90000033")).as("nobody is left looking at a check that is not coming").containsEntry("status", "FAILED");
        assertThat(runs()).containsExactly("STOPPED 2/1");
        assertThat(recheck.ask(client, person, "90000033")).isEqualTo(new Asked(Outcome.PAUSED, NOW.plus(Duration.ofMinutes(5))));
        assertThat(known("90000032")).isEqualTo(new Known(null, CallResult.RATE_LIMITED, NOW, false));

        after(Duration.ofMinutes(5));
        assertThat(ask("90000033")).isEqualTo(Outcome.QUEUED);
        assertThat(worker.runOnce()).isTrue();
        assertThat(answers("90000033")).containsExactly("OK");
    }

    @Test
    void aLongRetryAfterIsKeptForADayAtMost() {
        server.serve("90000034", Behaviour.RATE_LIMITED_LONG);
        ask("90000034");

        worker.runOnce();

        assertThat(server.calls("90000034")).isEqualTo(1);
        assertThat(recheck.ask(client, person, "90000034")).isEqualTo(new Asked(Outcome.PAUSED, NOW.plus(Duration.ofDays(1))));
    }

    @Test
    void aCallThatDoesNotGetThroughEndsTheBatchAndTheNextBatchGoesOn() {
        server.serve("90000041", Behaviour.STALL).serve("90000042", Behaviour.SERVER_ERROR).serve("90000043", Behaviour.OK);
        ask("90000041");
        ask("90000042");
        ask("90000043");

        worker.runOnce();
        assertThat(answers("90000041")).containsExactly("TIMEOUT");
        assertThat(server.calls("90000042")).as("a TSDR that does not answer never keeps the lock long").isZero();
        assertThat(request("90000042")).containsEntry("status", "QUEUED");
        worker.runOnce();
        assertThat(answers("90000042")).containsExactly("ERROR");
        worker.runOnce();
        assertThat(answers("90000043")).containsExactly("OK");

        assertThat(runs()).containsExactly("INCOMPLETE 1/1", "INCOMPLETE 1/1", "DONE 1/0");
        assertThat(request("90000041")).containsEntry("status", "FAILED");
        assertThat(known("90000041")).isEqualTo(new Known(null, CallResult.TIMEOUT, NOW, false));
        assertThat(ask("90000041")).as("a person may ask again").isEqualTo(Outcome.QUEUED);
    }

    @Test
    void aSerialNumberTheUsptoDoesNotKnowIsAnsweredAndAnUnreadableAnswerIsNot() {
        server.serve("90000051", Behaviour.NOT_FOUND).serve("90000052", Behaviour.GARBAGE);
        ask("90000051");
        ask("90000052");

        worker.runOnce();

        assertThat(request("90000051")).containsEntry("status", "DONE");
        assertThat(known("90000051")).isEqualTo(new Known(null, CallResult.NOT_FOUND, NOW, false));
        assertThat(ask("90000051")).isEqualTo(Outcome.FRESH);
        assertThat(request("90000052")).containsEntry("status", "FAILED");
        assertThat(known("90000052")).isEqualTo(new Known(null, CallResult.UNPARSEABLE, NOW, false));
        assertThat(ask("90000052")).isEqualTo(Outcome.QUEUED);
        assertThat(server.calls(FakeTsdrServer.PROBE)).as("one probe made the 404 believable").isEqualTo(1);
        assertThat(answers(FakeTsdrServer.PROBE)).as("and it is not an answer of its own").isEmpty();
    }

    @Test
    void aKeyOfAnotherServiceClosesWhatWaitsAndNothingIsStoredAsNotFound(CapturedOutput output) {
        server.keyOfAnotherService();
        ask("90000053");
        ask("90000054");

        worker.runOnce();

        assertThat(server.requests()).extracting(FakeTsdrServer.Request::path).containsExactly("/ts/cd/casestatus/sn90000053/info.xml",
                "/ts/cd/casestatus/sn" + FakeTsdrServer.PROBE + "/info.xml");
        assertThat(answers("90000053")).containsExactly("REFUSED");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM tsdr_status", Integer.class)).isEqualTo(1);
        assertThat(request("90000053")).containsEntry("status", "FAILED");
        assertThat(request("90000054")).containsEntry("status", "FAILED");
        assertThat(ask("90000054")).isEqualTo(Outcome.PAUSED);
        assertThat(runs()).containsExactly("REFUSED 1/1");
        assertThat(jdbc.queryForObject("SELECT message FROM tsdr_status_run", String.class)).contains("not a TSDR API key").doesNotContain("BACKEND RESPONSE");
        assertThat(output.getAll()).contains("not a TSDR API key").doesNotContain(KEY, "BACKEND RESPONSE");
    }

    @Test
    void aProbeThatDoesNotAnswerIsNoProof() {
        server.serve("90000055", Behaviour.BACKEND_NOT_FOUND).serve(FakeTsdrServer.PROBE, Behaviour.STALL);
        ask("90000055");

        worker.runOnce();

        assertThat(answers("90000055")).containsExactly("REFUSED");
        assertThat(known("90000055")).isEqualTo(new Known(null, CallResult.REFUSED, NOW, false));
        assertThat(runs()).containsExactly("REFUSED 1/1");
    }

    @Test
    void aRefusedKeyClosesWhatWaitsAndTheKeyIsNowhere(CapturedOutput output) {
        server.requireKey("a-different-key-0123456789").serve("90000061", Behaviour.OK).serve("90000062", Behaviour.OK);
        ask("90000061");
        ask("90000062");

        worker.runOnce();

        assertThat(server.requests()).hasSize(1);
        assertThat(answers("90000061")).containsExactly("REFUSED");
        assertThat(request("90000062")).containsEntry("status", "FAILED");
        assertThat(ask("90000062")).isEqualTo(Outcome.PAUSED);
        assertThat(runs()).containsExactly("REFUSED 1/1");
        String stored = jdbc.queryForObject("SELECT (SELECT string_agg(t::text, ' ') FROM tsdr_status t) || (SELECT string_agg(r::text, ' ') FROM tsdr_status_run r)"
                + " || (SELECT string_agg(q::text, ' ') FROM workspace_tsdr_request q)", String.class);
        assertThat(stored).contains("90000061").doesNotContain(KEY);
        // the log names the serial number and the result, never the key, the person or the client
        assertThat(output.getAll()).contains("tsdr-recheck: uspto:90000061 REFUSED").doesNotContain(KEY, person.toString(), client.toString());
    }

    // --- a worker that is gone ---

    @Test
    void aRequestOfAWorkerThatIsGoneIsTakenAgainWhenItsLeaseEndsAndNotForever() {
        server.serve("90000071", Behaviour.OK).serve("90000072", Behaviour.OK);
        ask("90000071");
        Duration lease = Duration.ofMinutes(5);
        assertThat(requests.claim(NOW, NOW.plus(lease))).isPresent();

        assertThat(worker.runOnce()).as("somebody has it").isFalse();
        assertThat(ask("90000071")).isEqualTo(Outcome.PENDING);
        after(lease);
        assertThat(worker.runOnce()).isTrue();

        assertThat(request("90000071")).containsEntry("status", "DONE").containsEntry("attempts", 2);
        assertThat(server.calls("90000071")).isEqualTo(1);

        // one that ends every worker that takes it is given up after max-attempts
        ask("90000072");
        for (int i = 0; i < 3; i++) {
            assertThat(requests.claim(clock.instant(), clock.instant())).isPresent();
        }
        assertThat(worker.runOnce()).isTrue();
        assertThat(request("90000072")).containsEntry("status", "FAILED");
        assertThat(server.calls("90000072")).isZero();
        assertThat(ask("90000072")).isEqualTo(Outcome.QUEUED);
    }

    @Test
    void theThreadAnswersWhatIsAskedAndAStopLeavesTheRequestToTheNextWorker() throws Exception {
        process(Map.of("recheck.poll-interval", "20ms", "download.read-timeout", "10s"));
        CountDownLatch asked = new CountDownLatch(1);
        server.serve("90000073", Behaviour.OK).serve("90000074", Behaviour.OK).whileAsked("90000074", () -> {
            if (asked.getCount() > 0) {
                asked.countDown();
                pause(500);
            }
        });
        worker.start();
        try {
            ask("90000073");
            for (int i = 0; i < 500 && !"DONE".equals(request("90000073").get("status")); i++) {
                pause(20);
            }
            assertThat(request("90000073")).containsEntry("status", "DONE");
            ask("90000074");
            assertThat(asked.await(10, TimeUnit.SECONDS)).isTrue();
        } finally {
            worker.stop();
        }

        assertThat(worker.isRunning()).isFalse();
        assertThat(request("90000074")).as("neither answered nor lost").containsEntry("status", "RUNNING");
        assertThat(answers("90000074")).isEmpty();
        lock.tryAcquire().orElseThrow().close();

        after(Duration.ofMinutes(5));
        process(Map.of());
        assertThat(worker.runOnce()).isTrue();
        assertThat(answers("90000074")).containsExactly("OK");
    }

    private static void pause(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    // --- beside the job ---

    @Test
    void theJobStaysOutAndNoTransactionIsOpenWhileTheUsptoIsAsked() {
        process(Map.of("download.read-timeout", "30s"));
        List<Object> seen = new CopyOnWriteArrayList<>();
        server.serve("90000081", Behaviour.OK).whileAsked("90000081", () -> {
            seen.add(jdbc.queryForObject("SELECT count(*) FROM pg_stat_activity WHERE datname = current_database() AND state LIKE 'idle in transaction%'",
                    Integer.class));
            seen.add(request("90000081").get("status"));
            seen.add(lock.tryAcquire().isPresent());
        });
        ask("90000081");

        worker.runOnce();

        assertThat(seen).as("open transactions, the request, whether the job could start").containsExactly(0, "RUNNING", false);
        lock.tryAcquire().orElseThrow().close();
    }

    @Test
    void whileTheJobHoldsTheLockTheRequestWaitsAndNothingIsAsked() {
        server.serve("90000082", Behaviour.OK);
        ask("90000082");

        try (var job = lock.tryAcquire().orElseThrow()) {
            assertThat(job).isNotNull();
            assertThat(worker.runOnce()).isFalse();
            assertThat(server.requests()).isEmpty();
            assertThat(request("90000082")).containsEntry("status", "QUEUED").containsEntry("attempts", 0);
        }

        assertThat(worker.runOnce()).isTrue();
        assertThat(answers("90000082")).containsExactly("OK");
    }

    @Test
    void theFirstCallKeepsItsDistanceFromTheLastCallOfTheJobAndEachCallFromTheOneBefore() {
        process(Map.of("download.min-interval", "2s"));
        answerOfTheJob("90000099", liveCode, null, NOW.minusMillis(500));
        server.serve("90000083", Behaviour.OK).serve("90000084", Behaviour.OK);
        ask("90000083");
        ask("90000084");

        worker.runOnce();

        assertThat(waits).containsExactly(Duration.ofMillis(1500), Duration.ofSeconds(2));
    }

    // --- an answer is shown and decides nothing ---

    @Test
    void anAnswerAPersonAskedForIsShownAndIsNotReadByTheJudgeOrTheAlerts() {
        answerOfTheJob("90000091", liveCode, LocalDate.of(2020, 1, 2), NOW.minus(Duration.ofDays(10)));
        server.serve("90000091", Behaviour.OK, FakeTsdrServer.xml(deadCode, "CANCELLED", "2026-11-30"))
                .serve("90000092", Behaviour.OK, FakeTsdrServer.xml(deadCode, "CANCELLED", "2026-11-30"));
        ask("90000091");
        ask("90000092");
        worker.runOnce();

        assertThat(known("90000091").ok().statusClass()).isEqualTo(StatusClass.DEAD);
        assertThat(store.latestOk(List.of("90000091")).get("90000091").statusClass()).as("shown beside a finding").isEqualTo(StatusClass.DEAD);
        TsdrJudgeSource judge = new TsdrJudgeSource(settings(Map.of("finding-status.enabled", "true")), store, clock);
        assertThat(judge.latest(List.of("uspto:90000091"))).contains(new TsdrState("LIVE", 10));
        assertThat(judge.latest(List.of("uspto:90000092"))).isEmpty();
        assertThat(new AlertStore(jdbc).tsdrStatusDates(List.of("90000091", "90000092"))).containsExactly(entry("90000091", LocalDate.of(2020, 1, 2)));
    }

    @Test
    void theAgeOfAnAllDeadStatusUsesTheOldestRecordCheck() {
        String older = "uspto:90000094";
        String recent = "uspto:90000095";
        answerOfTheJob("90000094", deadCode, null, NOW.minus(Duration.ofDays(60)));
        answerOfTheJob("90000095", deadCode, null, NOW.minus(Duration.ofDays(2)));
        TsdrJudgeSource judge = new TsdrJudgeSource(settings(Map.of("finding-status.enabled", "true")), store, clock);

        assertThat(judge.latest(List.of(older, recent))).contains(new TsdrState("DEAD", 60));
        assertThat(judge.latest(List.of(older, recent, "uspto:90000096")))
                .contains(new TsdrState("UNKNOWN", 2));
    }

    @Test
    void theOwnerAndTheGoodsAreKnownForTheScreensAndAreInNoLog(CapturedOutput output) {
        server.serve("90000093", Behaviour.OK, FakeTsdrServer.registered("90000093", liveCode, "7000001", List.of("Synthetic Owner LLC"), "025", "Shirts"));
        ask("90000093");

        worker.runOnce();

        assertThat(known("90000093").details()).isEqualTo(new Details("Synthetic Owner LLC", "7000001", "25: Shirts"));
        server.serve("90000093", Behaviour.STALL);
        after(Duration.ofDays(2));
        ask("90000093");
        worker.runOnce();
        assertThat(known("90000093").lastResult()).isEqualTo(CallResult.TIMEOUT);
        assertThat(known("90000093").details().ownerName()).as("with the last status, until another answer").isEqualTo("Synthetic Owner LLC");
        assertThat(output.getAll()).doesNotContain("Synthetic Owner").doesNotContain(FakeTsdrServer.PRIVATE.toArray(CharSequence[]::new));
        assertThat(jdbc.queryForList("SELECT s::text FROM tsdr_status s", String.class).toString()).doesNotContain(FakeTsdrServer.PRIVATE.toArray(CharSequence[]::new));
    }

    // --- what is kept ---

    @Test
    void whoAskedForWhatIsForgottenAfterThirtyDaysAndAnOpenRequestIsNot() {
        server.serve("90000101", Behaviour.OK);
        ask("90000101");
        worker.runOnce();
        after(Duration.ofDays(30));
        worker.runOnce();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM workspace_tsdr_request", Integer.class)).isEqualTo(1);

        ask("90000102");
        jdbc.update("UPDATE workspace_tsdr_request SET created_at = ? WHERE serial_number = '90000102'", Timestamp.from(NOW));
        after(Duration.ofDays(1));
        try (var job = lock.tryAcquire().orElseThrow()) {
            assertThat(job).isNotNull();
            worker.runOnce();
        }

        assertThat(jdbc.queryForList("SELECT serial_number FROM workspace_tsdr_request", String.class)).containsExactly("90000102");
        assertThat(answers("90000101")).as("the answer of the USPTO stays").containsExactly("OK");
    }

    @Test
    void theStatusesAreTheConstraintOfTheTableAndOneRequestIsOpenForASerialNumber() {
        String insert = "INSERT INTO workspace_tsdr_request (client_id, serial_number, status, lease_until, created_at) VALUES (?, ?, ?, CASE WHEN ? = 'RUNNING' "
                + "THEN now() END, now())";
        for (Status status : Status.values()) {
            jdbc.update(insert, client, "9000011" + status.ordinal(), status.name(), status.name());
        }
        assertThatThrownBy(() -> jdbc.update(insert, client, "90000119", "OTHER", "OTHER")).isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> jdbc.update(insert, client, "9000011", "QUEUED", "QUEUED")).isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> jdbc.update(insert, client, "9000011" + Status.RUNNING.ordinal(), "QUEUED", "QUEUED")).isInstanceOf(DataAccessException.class);
    }
}
