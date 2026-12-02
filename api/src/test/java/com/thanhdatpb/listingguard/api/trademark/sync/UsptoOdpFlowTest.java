package com.thanhdatpb.listingguard.api.trademark.sync;

import static com.thanhdatpb.listingguard.api.trademark.sync.UsptoSyncTestFiles.live;
import static com.thanhdatpb.listingguard.api.trademark.sync.UsptoSyncTestFiles.xml;
import static com.thanhdatpb.listingguard.api.trademark.sync.UsptoSyncTestFiles.zip;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import com.thanhdatpb.listingguard.api.trademark.sync.UsptoBulkClient.DownloadException;
import com.thanhdatpb.listingguard.api.trademark.sync.UsptoBulkClient.DownloadException.Reason;
import com.thanhdatpb.listingguard.api.trademark.sync.UsptoBulkClient.RemoteFile;
import com.thanhdatpb.listingguard.trademark.catalog.uspto.UsptoArchive;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.LoggerFactory;
import org.springframework.util.unit.DataSize;

/**
 * {@link UsptoBulkClient} against a stand-in that behaves as the public ODP documentation says (data.uspto.gov/apis, read
 * 2026-12-02), on two loopback ports: the API (key header, listing shaped as {@code bulkDataProductBag/productFileBag/
 * fileDataBag}, a 302 to a signed address for each download) and a storage host that serves the signed address once and
 * refuses it when it is "expired". No real network; every file is synthetic. The stand-in is the documentation, not the real
 * API: it is why {@code uspto odp-check} exists.
 */
class UsptoOdpFlowTest {

    static final String KEY = "odp-flow-test-key-9f8e7d6c5b4a";
    private static final String DAILY = "TRTDXFAP";
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-02T03:00:00Z"), ZoneOffset.UTC);
    private static final Duration MIN_INTERVAL = Duration.ofSeconds(3);

    /** The API and the storage host of the ODP, as the documentation describes them. */
    static final class Odp implements AutoCloseable {
        final HttpServer api;
        final HttpServer storage;
        final Map<String, byte[]> files = new ConcurrentHashMap<>();
        final List<String> apiRequests = Collections.synchronizedList(new ArrayList<>());
        final List<String> storageKeyHeaders = Collections.synchronizedList(new ArrayList<>());
        final AtomicInteger inFlight = new AtomicInteger();
        final AtomicInteger maxInFlight = new AtomicInteger();
        final AtomicInteger expireNext = new AtomicInteger();
        final AtomicInteger rateLimitNext = new AtomicInteger();
        volatile boolean keyValid = true;
        volatile long handlerDelayMillis;

        Odp() throws IOException {
            api = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
            storage = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
            api.createContext("/api/v1/datasets/products/", this::list);
            api.createContext("/api/v1/datasets/products/files/", this::download);
            storage.createContext("/signed/", this::signed);
            api.start();
            storage.start();
        }

        String apiUrl() {
            return "http://127.0.0.1:" + api.getAddress().getPort();
        }

        String storageUrl() {
            return "http://127.0.0.1:" + storage.getAddress().getPort();
        }

        private boolean authorized(HttpExchange exchange) throws IOException {
            String key = exchange.getRequestHeaders().getFirst("X-API-KEY");
            if (keyValid && KEY.equals(key)) {
                return true;
            }
            reply(exchange, 401, "{\"message\":\"Unauthorized\"}".getBytes(StandardCharsets.UTF_8), null);
            return false;
        }

        private void enter() {
            maxInFlight.accumulateAndGet(inFlight.incrementAndGet(), Math::max);
            try {
                Thread.sleep(handlerDelayMillis);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }

        private void list(HttpExchange exchange) throws IOException {
            enter();
            try {
                apiRequests.add("GET " + exchange.getRequestURI().getPath());
                if (!authorized(exchange)) {
                    return;
                }
                StringBuilder bag = new StringBuilder();
                files.forEach((name, bytes) -> bag.append(bag.isEmpty() ? "" : ",").append("{\"fileName\":\"").append(name)
                        .append("\",\"fileSize\":").append(bytes.length).append(",\"fileDataFromDate\":\"2026-11-30\","
                                + "\"fileDataToDate\":\"2026-11-30\",\"fileTypeText\":\"Data\",\"fileReleaseDate\":"
                                + "\"2026-12-01 05:20:00\",\"fileDownloadURI\":\"https://api.uspto.gov/api/v1/datasets/"
                                + "products/files/").append(DAILY).append('/').append(name).append("\"}"));
                String body = "{\"count\":1,\"bulkDataProductBag\":[{\"productIdentifier\":\"" + DAILY
                        + "\",\"productFileBag\":{\"count\":" + files.size() + ",\"fileDataBag\":[" + bag + "]}}]}";
                reply(exchange, 200, body.getBytes(StandardCharsets.UTF_8), null);
            } finally {
                inFlight.decrementAndGet();
            }
        }

        private void download(HttpExchange exchange) throws IOException {
            enter();
            try {
                String path = exchange.getRequestURI().getPath();
                apiRequests.add("GET " + path);
                if (!authorized(exchange)) {
                    return;
                }
                if (rateLimitNext.getAndUpdate(n -> n > 0 ? n - 1 : 0) > 0) {
                    reply(exchange, 429, new byte[0], "1");
                    return;
                }
                String name = path.substring(path.lastIndexOf('/') + 1);
                if (!files.containsKey(name)) {
                    reply(exchange, 404, new byte[0], null);
                    return;
                }
                // the signed address: here the token says whether it has "expired" by the time it is used
                boolean expired = expireNext.getAndUpdate(n -> n > 0 ? n - 1 : 0) > 0;
                exchange.getResponseHeaders().add("Location", storageUrl() + "/signed/" + (expired ? "expired" : "fresh")
                        + "/" + name);
                reply(exchange, 302, new byte[0], null);
            } finally {
                inFlight.decrementAndGet();
            }
        }

        private void signed(HttpExchange exchange) throws IOException {
            enter();
            try {
                storageKeyHeaders.add(String.valueOf(exchange.getRequestHeaders().getFirst("X-API-KEY")));
                String[] parts = exchange.getRequestURI().getPath().split("/");
                if (parts[2].equals("expired")) {
                    reply(exchange, 403, "<Error><Code>AccessDenied</Code><Message>Request has expired</Message></Error>"
                            .getBytes(StandardCharsets.UTF_8), null);
                    return;
                }
                reply(exchange, 200, files.get(parts[3]), null);
            } finally {
                inFlight.decrementAndGet();
            }
        }

        private static void reply(HttpExchange exchange, int status, byte[] body, String retryAfter) throws IOException {
            if (retryAfter != null) {
                exchange.getResponseHeaders().add("Retry-After", retryAfter);
            }
            exchange.sendResponseHeaders(status, body.length == 0 ? -1 : body.length);
            if (body.length > 0) {
                try (OutputStream out = exchange.getResponseBody()) {
                    out.write(body);
                }
            }
            exchange.close();
        }

        @Override
        public void close() {
            api.stop(0);
            storage.stop(0);
        }
    }

    @TempDir
    Path dir;

    private Odp odp;
    private final List<Duration> sleeps = Collections.synchronizedList(new ArrayList<>());
    private ListAppender<ILoggingEvent> logs;

    @BeforeEach
    void start() throws IOException {
        odp = new Odp();
        logs = new ListAppender<>();
        logs.start();
        ((Logger) LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME)).addAppender(logs);
    }

    @AfterEach
    void stop() {
        ((Logger) LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME)).detachAppender(logs);
        odp.close();
    }

    private UsptoSyncProperties.Download settings(String key, Duration maxBackoff) {
        return new UsptoSyncProperties.Download(true, key, "X-API-KEY", odp.apiUrl(),
                "/api/v1/datasets/products/{product}", "/api/v1/datasets/products/files/{product}/{file}", DAILY, "TRTYRAP",
                "fileDataFromDate={from}&fileDataToDate={to}&includeFiles=true", "includeFiles=true", 31,
                "/bulkDataProductBag/0/productFileBag/fileDataBag",
                new UsptoSyncProperties.Fields("fileName", "fileSize", "fileDownloadURI", ""), "SHA-256",
                List.of("127.0.0.1"), 5, MIN_INTERVAL, 4, Duration.ofSeconds(2), maxBackoff, Duration.ofSeconds(5),
                Duration.ofSeconds(5), 60, DataSize.ofMegabytes(10), DataSize.ofKilobytes(64),
                "listing-guard-uspto-sync-test", false, 15, Duration.ofDays(60));
    }

    private UsptoBulkClient client(String key) {
        return new UsptoBulkClient(settings(key, Duration.ofSeconds(30)), CLOCK, sleeps::add);
    }

    private byte[] day(String name) {
        byte[] bytes = zip(name, xml(live("97000001", "20261130", "Zorvex")));
        odp.files.put(name, bytes);
        return bytes;
    }

    private RemoteFile listed(UsptoBulkClient client, String name) throws DownloadException {
        return client.list(DAILY, "fileDataFromDate=2026-11-01&fileDataToDate=2026-12-02&includeFiles=true").files().stream()
                .filter(f -> f.name().equals(name)).findFirst().orElseThrow();
    }

    private static UsptoBulkClient.Verifier zipCheck() {
        return path -> UsptoArchive.inspect(path, UsptoArchive.Limits.defaults());
    }

    @Test
    void theListingIsReadAsTheDocumentationShapesIt() throws Exception {
        byte[] bytes = day("apc261130.zip");

        UsptoBulkClient.Listing listing = client(KEY).list(DAILY, "includeFiles=true");

        assertThat(listing.listPresent()).isTrue();
        RemoteFile file = listing.files().get(0);
        assertThat(file.name()).isEqualTo("apc261130.zip");
        assertThat(file.size()).isEqualTo(bytes.length);
        assertThat(file.checksum()).as("the listing gives no checksum").isNull();
        assertThat(file.dataFrom()).isEqualTo("2026-11-30");
        assertThat(file.dataTo()).isEqualTo("2026-11-30");
        assertThat(file.released()).isEqualTo("2026-12-01 05:20:00");
        assertThat(file.uri()).as("the address in the listing is not kept").isNull();
        assertThat(odp.apiRequests).containsExactly("GET /api/v1/datasets/products/" + DAILY);
    }

    @Test
    void aDownloadFollowsTheSignedAddressAtOnceAndNeverSendsItTheKey() throws Exception {
        byte[] bytes = day("apc261130.zip");
        UsptoBulkClient client = client(KEY);
        RemoteFile file = listed(client, "apc261130.zip");
        sleeps.clear();

        UsptoBulkClient.Downloaded downloaded = client.download(DAILY, file, dir.resolve("apc261130.zip"), zipCheck());

        assertThat(downloaded.sizeBytes()).isEqualTo(bytes.length);
        assertThat(downloaded.attempts()).isEqualTo(1);
        assertThat(odp.apiRequests).last().isEqualTo("GET /api/v1/datasets/products/files/" + DAILY + "/apc261130.zip");
        assertThat(odp.storageKeyHeaders).as("the storage host never sees the key").containsExactly("null");
        assertThat(sleeps).as("the API request waits for min-interval after the listing, the signed address does not")
                .containsExactly(MIN_INTERVAL);
    }

    @Test
    void anExpiredSignedAddressIsAskedForAgainAndCountsAsAnAttempt() throws Exception {
        day("apc261130.zip");
        UsptoBulkClient client = client(KEY);
        RemoteFile file = listed(client, "apc261130.zip");
        odp.expireNext.set(2);

        UsptoBulkClient.Downloaded downloaded = client.download(DAILY, file, dir.resolve("apc261130.zip"), zipCheck());

        assertThat(downloaded.attempts()).as("two signed addresses expired, the third worked").isEqualTo(3);
        assertThat(odp.apiRequests.stream().filter(r -> r.contains("/files/")).count()).isEqualTo(3);
        assertThat(odp.storageKeyHeaders).containsOnly("null");
    }

    @Test
    void aSignedAddressThatKeepsExpiringEndsInAFailureNotInAKeyError() throws Exception {
        day("apc261130.zip");
        UsptoBulkClient client = client(KEY);
        RemoteFile file = listed(client, "apc261130.zip");
        odp.expireNext.set(100);

        assertThatThrownBy(() -> client.download(DAILY, file, dir.resolve("apc261130.zip"), zipCheck()))
                .isInstanceOfSatisfying(DownloadException.class, e -> {
                    assertThat(e.reason()).isEqualTo(Reason.FAILED);
                    assertThat(e.stopsRun()).isFalse();
                    assertThat(e.getMessage()).contains("signed download address").doesNotContain(KEY);
                    assertThat(e.attempts()).isEqualTo(4);
                });
    }

    @Test
    void aRefusedKeyStopsTheRunAtOnceAndTheMessageSaysSoWithoutTheKey() throws Exception {
        day("apc261130.zip");
        UsptoBulkClient client = client(KEY);
        RemoteFile file = listed(client, "apc261130.zip");
        odp.keyValid = false;

        assertThatThrownBy(() -> client.download(DAILY, file, dir.resolve("apc261130.zip"), zipCheck()))
                .isInstanceOfSatisfying(DownloadException.class, e -> {
                    assertThat(e.reason()).isEqualTo(Reason.REFUSED);
                    assertThat(e.stopsRun()).isTrue();
                    assertThat(e.getMessage()).contains("khoá ODP không hợp lệ hoặc hết hạn").contains("HTTP 401")
                            .doesNotContain(KEY);
                });
        assertThat(odp.apiRequests.stream().filter(r -> r.contains("/files/")).count()).as("not tried again").isEqualTo(1);
    }

    @Test
    void aTooManyRequestsAnswerIsWaitedOutByRetryAfterAndThenTried() throws Exception {
        day("apc261130.zip");
        UsptoBulkClient client = client(KEY);
        RemoteFile file = listed(client, "apc261130.zip");
        odp.rateLimitNext.set(1);
        sleeps.clear();

        UsptoBulkClient.Downloaded downloaded = client.download(DAILY, file, dir.resolve("apc261130.zip"), zipCheck());

        assertThat(downloaded.attempts()).isEqualTo(2);
        assertThat(sleeps).contains(Duration.ofSeconds(1));
    }

    @Test
    void aRetryAfterLongerThanMaxBackoffStopsTheRunInsteadOfWaiting() throws Exception {
        day("apc261130.zip");
        UsptoBulkClient client = new UsptoBulkClient(settings(KEY, Duration.ofMillis(500)), CLOCK, sleeps::add);
        RemoteFile file = listed(client, "apc261130.zip");
        odp.rateLimitNext.set(1);

        assertThatThrownBy(() -> client.download(DAILY, file, dir.resolve("apc261130.zip"), zipCheck()))
                .isInstanceOfSatisfying(DownloadException.class, e -> assertThat(e.reason()).isEqualTo(Reason.RATE_LIMITED));
    }

    @Test
    void twoThreadsNeverMakeTwoRequestsAtTheSameTime() throws Exception {
        day("apc261130.zip");
        day("apc261201.zip");
        odp.handlerDelayMillis = 40;
        UsptoBulkClient first = client(KEY);
        UsptoBulkClient second = client(KEY);
        RemoteFile a = listed(first, "apc261130.zip");
        RemoteFile b = listed(second, "apc261201.zip");
        CountDownLatch go = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<?> one = pool.submit(() -> {
                go.await();
                return first.download(DAILY, a, dir.resolve("a.zip"), zipCheck());
            });
            Future<?> two = pool.submit(() -> {
                go.await();
                return second.download(DAILY, b, dir.resolve("b.zip"), zipCheck());
            });
            go.countDown();
            one.get();
            two.get();
        } finally {
            pool.shutdownNow();
        }

        assertThat(odp.maxInFlight.get()).as("the ODP allows one call at a time per key").isEqualTo(1);
    }

    @Test
    void theKeyIsInNoLogLineAndNoMessageWhateverGoesWrong() throws Exception {
        day("apc261130.zip");
        UsptoBulkClient client = client(KEY);
        RemoteFile file = listed(client, "apc261130.zip");
        List<String> texts = new ArrayList<>();
        odp.expireNext.set(100);
        try {
            client.download(DAILY, file, dir.resolve("a.zip"), zipCheck());
        } catch (DownloadException e) {
            texts.add(e.getMessage());
        }
        odp.expireNext.set(0);
        odp.keyValid = false;
        try {
            client.list(DAILY, "includeFiles=true");
        } catch (DownloadException e) {
            texts.add(e.getMessage());
        }
        try {
            client.download(DAILY, file, dir.resolve("b.zip"), zipCheck());
        } catch (DownloadException e) {
            texts.add(e.getMessage());
        }

        assertThat(texts).hasSize(3).noneMatch(text -> text.contains(KEY));
        assertThat(logs.list).noneMatch(event -> event.getFormattedMessage().contains(KEY)
                || (event.getThrowableProxy() != null && event.getThrowableProxy().getMessage() != null
                && event.getThrowableProxy().getMessage().contains(KEY)));
        assertThat(settings(KEY, Duration.ofSeconds(30)).toString()).doesNotContain(KEY);
    }

    @Test
    void aWildcardHostIsForSubDomainsOnlyAndHostsAreCaseInsensitive() {
        List<String> allowed = List.of("api.uspto.gov", "*.amazonaws.com");

        assertThat(UsptoSyncProperties.Download.hostAllowed(allowed, "bucket.s3.amazonaws.com")).isTrue();
        assertThat(UsptoSyncProperties.Download.hostAllowed(allowed, "amazonaws.com")).isFalse();
        assertThat(UsptoSyncProperties.Download.hostAllowed(allowed, "evilamazonaws.com")).isFalse();
        assertThat(UsptoSyncProperties.Download.hostAllowed(allowed, "API.USPTO.GOV")).isTrue();
        assertThat(UsptoSyncProperties.Download.hostAllowed(allowed, "uspto.gov")).isFalse();
    }
}
