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
            requests.add(exchange.getRequestMethod() + " " + exchange.getRequestURI() + (sent.contains("name=\"image\"") ? " image" : ""));
            answer(exchange, status, body);
        });
        server.createContext("/internal/logo", exchange -> {
            requests.add(exchange.getRequestMethod() + " " + exchange.getRequestURI().getPath());
            exchange.getRequestBody().readAllBytes();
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
    void readsTheVectorOfEveryPartWhenItIsAskedFor() throws IOException {
        body = GOOD.replace("]}]}", "]}],\"dims\":768,\"parts\":[{\"box\":[0,0,32,16],\"vector\":" + vector(1, 768) + "},{\"box\":[0,0,16,16],\"vector\":"
                + vector(-1, 768) + "}]}");
        LookReading reading = looker.lookWithVectors(png());
        assertThat(reading.status()).isEqualTo(LookReading.Status.DONE);
        assertThat(reading.found()).hasSize(1);
        assertThat(reading.vectors()).hasSize(2).allSatisfy(vector -> assertThat(vector).hasSize(768));
        assertThat(reading.vectors().get(1)[0]).isEqualTo(-1f);
        assertThat(requests).containsExactly("POST /internal/look?vectors=true image");

        // a picture is not taken as looked at when its vectors are missing or not of the pinned model's length
        for (String wrong : List.of(GOOD, body.replace("\"dims\":768", "\"dims\":4"), body.replace("[-1,0,", "[0,0,"), body.replace("[-1,0,", "[-1,"))) {
            body = wrong;
            assertThat(looker.lookWithVectors(png()).status()).isEqualTo(LookReading.Status.NOT_READY);
        }
    }

    @Test
    void readsTheVectorOfALogo() throws IOException {
        body = "{\"model\":\"fake@1\",\"dims\":768,\"vector\":" + vector(1, 768) + "}";
        LogoVector logo = looker.logo(png());
        assertThat(logo.status()).isEqualTo(LookReading.Status.DONE);
        assertThat(logo.model()).isEqualTo("fake@1");
        assertThat(logo.vector()).hasSize(768);
        assertThat(requests).containsExactly("POST /internal/logo");

        body = GOOD;
        assertThat(looker.logo(png()).status()).isEqualTo(LookReading.Status.NOT_READY);
        assertThat(looker.logo(new byte[] {1}).status()).isEqualTo(LookReading.Status.REFUSED);
        assertThat(PictureLooker.disabled().logo(png()).status()).isEqualTo(LookReading.Status.NOT_ENABLED);
    }

    private static String vector(int first, int length) {
        return "[" + first + ",0".repeat(length - 1) + "]";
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
