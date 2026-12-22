package com.thanhdatpb.listingguard.image.look;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import com.thanhdatpb.listingguard.image.sidecar.SidecarClient;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class SidecarPictureLookerTest {

    private static final String LIST = "\"model\":\"fake@1\",\"list\":\"design-objects-2026-12b\"";
    private static final String GOOD = "{" + LIST + ",\"objects\":[{\"code\":\"smartphone\",\"score\":0.42,\"box\":[1,2,30,12]}]}";

    private final List<String> requests = new ArrayList<>();
    private volatile String body = GOOD;
    private volatile int status = 200;
    private HttpServer server;
    private PictureLooker looker;

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/health", exchange -> answer(exchange, 200, "{\"look\":{\"ready\":true}}"));
        server.createContext("/internal/look", exchange -> {
            String sent = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.ISO_8859_1);
            requests.add(exchange.getRequestMethod() + " " + exchange.getRequestURI().getPath() + (sent.contains("name=\"image\"") ? " image" : ""));
            answer(exchange, status, body);
        });
        server.start();
        String address = ("http://" + server.getAddress().getHostString() + ":" + server.getAddress().getPort());
        looker = new SidecarPictureLooker(new SidecarClient(address, Duration.ofSeconds(2)), Duration.ofSeconds(5));
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    @Test
    void readsWhatWasSeen() throws IOException {
        LookReading reading = looker.look(png());
        assertThat(reading.status()).isEqualTo(LookReading.Status.DONE);
        assertThat(reading.model()).isEqualTo("fake@1");
        assertThat(reading.found()).containsExactly(new LookReading.Found("smartphone", 0.42, 1, 2, 30, 12));
        assertThat(requests).containsExactly("POST /internal/look image");
    }

    @Test
    void anAnswerThatIsNotTheExpectedOneIsNotAResult() throws IOException {
        for (String wrong : List.of(GOOD.replace("2026-12", "1999-01"), "{" + LIST + ",\"objects\":[]}", GOOD.replace("0.42", "7"),
                GOOD.replace("[1,2,30,12]", "[1,2]"), "[]")) {
            body = wrong;
            assertThat(looker.look(png()).status()).as(wrong).isEqualTo(LookReading.Status.NOT_READY);
        }
    }

    @Test
    void aBusySidecarIsNotReadyAndARefusedPictureIsRefused() throws IOException {
        status = 503;
        assertThat(looker.look(png()).status()).isEqualTo(LookReading.Status.NOT_READY);
        status = 413;
        assertThat(looker.look(png()).status()).isEqualTo(LookReading.Status.REFUSED);
    }

    @Test
    void whatIsNoPictureIsNotSent() {
        assertThat(looker.look("text".getBytes(StandardCharsets.UTF_8)).status()).isEqualTo(LookReading.Status.REFUSED);
        assertThat(requests).isEmpty();
    }

    @Test
    void withoutASidecarNothingIsSeen() throws IOException {
        assertThat(PictureLooker.disabled().look(png()).status()).isEqualTo(LookReading.Status.NOT_ENABLED);
    }

    private static void answer(HttpExchange exchange, int code, String text) throws IOException {
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(code, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }

    private static byte[] png() throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(32, 16, BufferedImage.TYPE_INT_RGB), "png", out);
        return out.toByteArray();
    }
}
