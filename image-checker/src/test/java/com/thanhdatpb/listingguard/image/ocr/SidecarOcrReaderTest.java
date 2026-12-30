package com.thanhdatpb.listingguard.image.ocr;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpServer;
import com.thanhdatpb.listingguard.image.sidecar.SidecarClient;
import com.thanhdatpb.listingguard.image.sidecar.SidecarState;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executors;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Against a fake sidecar on the JDK's HTTP server. Every text and picture is made up. */
class SidecarOcrReaderTest {

    private static final String GOOD = """
            {"engine":"paddleocr","model":"fake@1","truncated":false,
             "lines":[{"text":"MOONLIT OTTER CLUB","confidence":0.91,"box":[1,2,30,12]}]}""";

    private final List<String> requests = new ArrayList<>();
    private HttpServer server;
    private SidecarClient client;
    private volatile int status = 200;
    private volatile String body = GOOD;
    private volatile long delayMillis;

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.setExecutor(Executors.newCachedThreadPool());
        server.createContext("/", exchange -> {
            byte[] sent = exchange.getRequestBody().readAllBytes();
            synchronized (requests) {
                requests.add(exchange.getRequestMethod() + " " + exchange.getRequestURI().getPath() + " "
                        + new String(sent, StandardCharsets.ISO_8859_1));
            }
            byte[] answer = body.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status, answer.length);
            try (OutputStream out = exchange.getResponseBody()) {
                // the headers go first: a slow body must be cut off as well
                if (delayMillis > 0) {
                    Thread.sleep(delayMillis);
                }
                out.write(answer);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        server.start();
        client = new SidecarClient("http://127.0.0.1:" + server.getAddress().getPort() + "/", Duration.ofSeconds(2));
    }

    @AfterEach
    void stop() {
        client.close();
        server.stop(0);
    }

    private OcrReader reader() {
        return new SidecarOcrReader(client, Duration.ofSeconds(2));
    }

    private static byte[] picture(String format, int width, int height) throws IOException {
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(image, format, out);
        return out.toByteArray();
    }

    @Test
    void readsTheLinesAndSendsOnePartWithoutAFileNameOfTheSeller() throws IOException {
        OcrReading reading = reader().read(picture("png", 20, 10));

        assertThat(reading.status()).isEqualTo(OcrReading.Status.DONE);
        assertThat(reading.model()).isEqualTo("fake@1");
        assertThat(reading.lines()).containsExactly(new OcrReading.Line("MOONLIT OTTER CLUB", 0.91, 1, 2, 30, 12));
        assertThat(reading.toString()).doesNotContain("MOONLIT");
        assertThat(requests).hasSize(1).first().asString()
                .startsWith("POST /internal/ocr ")
                .contains("name=\"image\"; filename=\"image\"");
    }

    @Test
    void noLineIsEmptyAndNotDone() throws IOException {
        body = "{\"engine\":\"paddleocr\",\"model\":\"fake@1\",\"lines\":[],\"truncated\":false}";

        assertThat(reader().read(picture("jpg", 20, 10)).status()).isEqualTo(OcrReading.Status.EMPTY);
    }

    @Test
    void whatIsNotAJpegOrPngWithinTheLimitsIsNeverSent() throws IOException {
        for (byte[] refused : List.of(new byte[0], "not a picture".getBytes(StandardCharsets.UTF_8), picture("gif", 5, 5),
                new byte[SidecarOcrReader.MAX_IMAGE_BYTES + 1], picture("png", 5001, 5000))) {
            assertThat(reader().read(refused).status()).isEqualTo(OcrReading.Status.REFUSED);
        }
        assertThat(requests).isEmpty();
    }

    @Test
    void aBusyFailingOrWrongSidecarIsNotReadyAndIsAskedOnce() throws IOException {
        byte[] image = picture("png", 20, 10);
        for (int answered : new int[] {503, 500, 404, 302}) {
            status = answered;
            assertThat(reader().read(image).status()).as("HTTP %s", answered).isEqualTo(OcrReading.Status.NOT_READY);
        }
        status = 200;
        for (String wrong : List.of("", "<html>", "[]", "{}", "{\"model\":\"m\",\"truncated\":false,\"lines\":[{\"text\":1}]}")) {
            body = wrong;
            assertThat(reader().read(image).status()).as(wrong).isEqualTo(OcrReading.Status.NOT_READY);
        }
        assertThat(requests).hasSize(9);
    }

    @Test
    void malformedObservationsAreNotTreatedAsSuccessfulReads() throws IOException {
        byte[] image = picture("png", 40, 20);
        for (String malformed : List.of(
                GOOD.replace("0.91", "1.1"),
                GOOD.replace("[1,2,30,12]", "[1.5,2,30,12]"),
                GOOD.replace("[1,2,30,12]", "[1,2,1,12]"),
                GOOD.replace("[1,2,30,12]", "[1,2,3000000000,12]"),
                GOOD.replace("MOONLIT OTTER CLUB", " "))) {
            body = malformed;
            assertThat(reader().read(image).status()).as(malformed).isEqualTo(OcrReading.Status.NOT_READY);
        }
        body = GOOD.substring(0, GOOD.length() - 2) + ",{\"text\":\"unplaced\",\"confidence\":0.95,\"box\":[0,2,0,12]}]}";
        OcrReading partial = reader().read(image);
        assertThat(partial.lines()).hasSize(1);
        assertThat(ImageText.assemble(partial).status()).isEqualTo(ImageText.Status.INCOMPLETE);
    }

    @Test
    void anInputTheSidecarRefusesIsRefused() throws IOException {
        status = 415;

        assertThat(reader().read(picture("png", 20, 10)).status()).isEqualTo(OcrReading.Status.REFUSED);
    }

    @Test
    void aBodyThatComesTooLateIsNotReady() throws IOException {
        delayMillis = 3_000;
        long started = System.nanoTime();

        OcrReading reading = new SidecarOcrReader(client, Duration.ofMillis(300)).read(picture("png", 20, 10));

        assertThat(reading.status()).isEqualTo(OcrReading.Status.NOT_READY);
        assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(2));
    }

    @Test
    void nothingListeningIsNotReady() throws IOException {
        int port;
        try (ServerSocket socket = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            port = socket.getLocalPort();
        }
        try (SidecarClient dead = new SidecarClient("http://127.0.0.1:" + port, Duration.ofSeconds(1))) {
            OcrReader reader = new SidecarOcrReader(dead, Duration.ofSeconds(1));
            assertThat(reader.state()).isEqualTo(SidecarState.NOT_READY);
            assertThat(reader.read(picture("png", 20, 10)).status()).isEqualTo(OcrReading.Status.NOT_READY);
        }
    }

    @Test
    void theStateFollowsTheHealthOfTheOcrPartOnly() {
        body = "{\"ocr\":{\"ready\":true,\"model\":\"m\"},\"embed\":{\"ready\":false,\"model\":\"m\"}}";
        assertThat(reader().state()).isEqualTo(SidecarState.READY);
        assertThat(client.state("embed")).isEqualTo(SidecarState.NOT_READY);
    }

    @Test
    void anEngineTheSidecarDoesNotLoadIsOffNotLate() {
        body = "{\"ocr\":{\"ready\":true,\"model\":\"m\"},\"look\":{\"ready\":false,\"off\":true,\"model\":\"m\"}}";
        assertThat(client.state("look")).isEqualTo(SidecarState.OFF);
        assertThat(client.state("ocr")).isEqualTo(SidecarState.READY);
    }

    @Test
    void withoutASidecarNothingIsRead() {
        assertThat(OcrReader.disabled().state()).isEqualTo(SidecarState.NOT_ENABLED);
        assertThat(OcrReader.disabled().read(new byte[] {1}).status()).isEqualTo(OcrReading.Status.NOT_ENABLED);
    }

    @Test
    void anAddressThatIsNotPlainHttpIsRefusedWithoutRepeatingIt() {
        for (String wrong : List.of("ai-sidecar:8000", "ftp://ai-sidecar", "http://user:s3cret@ai-sidecar:8000", "http://a?x=1", "not an address")) {
            assertThatThrownBy(() -> new SidecarClient(wrong, Duration.ofSeconds(2)))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("base-url")
                    .hasMessageNotContaining("s3cret");
        }
    }
}
