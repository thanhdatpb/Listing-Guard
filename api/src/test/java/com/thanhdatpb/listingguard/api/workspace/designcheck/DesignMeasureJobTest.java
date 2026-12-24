package com.thanhdatpb.listingguard.api.workspace.designcheck;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import com.thanhdatpb.listingguard.api.ListingGuardApplication;
import com.thanhdatpb.listingguard.image.look.DesignObjects;
import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/** The one-shot job {@code design-measure} as the script starts it, against a small server that answers like the sidecar. Every picture is drawn here. */
@Testcontainers
class DesignMeasureJobTest {

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(DockerImageName.parse("pgvector/pgvector:pg16").asCompatibleSubstituteFor("postgres"));

    @TempDir
    Path dir;
    private HttpServer sidecar;
    private volatile boolean ready = true;

    @BeforeEach
    void start() throws IOException {
        sidecar = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        sidecar.createContext("/health", exchange -> answer(exchange, "{\"ocr\":{\"ready\":" + ready + ",\"model\":\"m\"},\"embed\":{\"ready\":false,\"model\":\"m\"},"
                + "\"look\":{\"ready\":" + ready + ",\"model\":\"m\"}}"));
        // the width of a picture says what it is: a sidecar never learns a file name either
        sidecar.createContext("/internal/ocr", exchange -> {
            String text = switch (width(exchange)) {
                case 61 -> "DARTH VADER";
                case 62 -> "TAYLOR SWIFT";
                default -> null;
            };
            answer(exchange, "{\"model\":\"m\",\"truncated\":false,\"lines\":[" + (text == null ? ""
                    : "{\"text\":\"" + text + "\",\"confidence\":0.99,\"box\":[0,0,50,10]}") + "]}");
        });
        sidecar.createContext("/internal/look", exchange -> {
            double score = width(exchange) == 64 ? 0.9 : 0.01;
            answer(exchange, "{\"model\":\"m\",\"list\":\"" + DesignObjects.VERSION + "\",\"objects\":[" + DesignObjects.load().objects().stream()
                    .map(object -> "{\"code\":\"" + object.code() + "\",\"score\":" + score + ",\"box\":[0,0,5,5]}").collect(Collectors.joining(",")) + "]}");
        });
        sidecar.start();
    }

    @AfterEach
    void stop() {
        sidecar.stop(0);
    }

    private static int width(HttpExchange exchange) throws IOException {
        byte[] body = exchange.getRequestBody().readAllBytes();
        int header = new String(body, StandardCharsets.ISO_8859_1).indexOf("IHDR");
        return (body[header + 6] & 0xff) << 8 | body[header + 7] & 0xff;
    }

    private static void answer(HttpExchange exchange, String json) throws IOException {
        exchange.getRequestBody().readAllBytes();
        byte[] body = json.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(200, body.length);
        exchange.getResponseBody().write(body);
        exchange.close();
    }

    private static void picture(Path folder, String name, int width) throws IOException {
        BufferedImage image = new BufferedImage(width, 40, BufferedImage.TYPE_INT_RGB);
        image.setRGB(3, 3, Color.RED.getRGB());
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(image, "png", out);
        Files.write(folder.resolve(name), out.toByteArray());
    }

    /** Runs the job and returns everything it wrote, its log included. */
    private String run(String... options) {
        String[] all = new String[options.length + 6];
        all[0] = "--spring.datasource.url=" + POSTGRES.getJdbcUrl();
        all[1] = "--spring.datasource.username=" + POSTGRES.getUsername();
        all[2] = "--spring.datasource.password=" + POSTGRES.getPassword();
        all[3] = "--listing-guard.ai.sidecar.base-url=http://127.0.0.1:" + sidecar.getAddress().getPort();
        all[4] = "--listing-guard.trademark.ruleset=classpath:rulesets/trademark-risk-2026-12h.yaml";
        all[5] = "--listing-guard.workspace.assets.directory=" + dir.resolve("assets");
        System.arraycopy(options, 0, all, 6, options.length);
        PrintStream before = System.out;
        ByteArrayOutputStream said = new ByteArrayOutputStream();
        try {
            System.setOut(new PrintStream(said, true, StandardCharsets.UTF_8));
            new SpringApplicationBuilder(ListingGuardApplication.class).web(WebApplicationType.NONE).profiles("design-measure").run(all).close();
        } finally {
            System.setOut(before);
        }
        return said.toString(StandardCharsets.UTF_8);
    }

    @Test
    void printsTotalsAndNeverANameATextOrAMark() throws IOException {
        Path designs = Files.createDirectory(dir.resolve("designs"));
        picture(designs, "secret-one.png", 61);
        picture(designs, "secret-two.png", 62);
        picture(designs, "secret-three.png", 63);
        picture(designs, "secret-four.png", 64);
        Files.writeString(designs.resolve("notes.txt"), "not a picture");
        Path labels = dir.resolve("labels.csv");
        Files.writeString(labels, "file,level\nsecret-one.png,Cần sửa ngay\n\"secret-two.png\",FIX\nsecret-three.png,Ổn\nsecret-four.png,OK\nsecret-gone.png,WATCH\n");

        String said = run("--dir=" + designs, "--labels=" + labels);
        String report = said.substring(said.indexOf(DesignMeasureRunner.BEGIN), said.indexOf(DesignMeasureRunner.END));

        assertThat(report).contains("Ảnh đã kiểm: 4; tệp khác bị bỏ qua: 1", "famous_name", "design_objects")
                .containsPattern("Cần sửa ngay +1 \\(25\\.0%\\)")
                // no catalog is served: a check is never complete, so nothing is "Ổn"
                .contains("catalog: không có", "chưa kiểm xong: 4").containsPattern("Ổn +0 \\(0\\.0%\\)")
                .containsPattern("famous_name +2 ảnh; 1 / 1")
                .contains("nhãn Cần sửa ngay mà máy nói Nên xem 1, nói Ổn 0", "nhãn Ổn mà máy nói Cần sửa ngay 0, nói Nên xem 2", "nhãn không có ảnh: 1")
                .contains("đọc chữ", "kiểm chữ", "tìm vật thể", "cả ảnh");
        assertThat(said.toLowerCase(Locale.ROOT)).doesNotContain("secret", "vader", "swift");
        // nothing was kept: no picture in the store
        try (Stream<Path> kept = Files.walk(dir.resolve("assets"))) {
            assertThat(kept.filter(Files::isRegularFile)).isEmpty();
        }

        assertThatThrownBy(() -> run("--dir=" + dir.resolve("assets"))).hasMessageContaining("no JPEG or PNG");
        assertThatThrownBy(() -> run("--dir=" + designs, "--bogus=1")).hasMessageContaining("Unknown option");
        Files.writeString(labels, "file,level\nsecret-one.png,maybe\n");
        assertThatThrownBy(() -> run("--dir=" + designs, "--labels=" + labels)).hasMessageContaining("Line 2 of the labels")
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain("secret"));
        ready = false;
        assertThatThrownBy(() -> run("--dir=" + designs)).hasMessageContaining("not ready");
    }
}
