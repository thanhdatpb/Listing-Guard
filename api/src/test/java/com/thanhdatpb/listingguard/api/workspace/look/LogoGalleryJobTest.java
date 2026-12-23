package com.thanhdatpb.listingguard.api.workspace.look;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import com.thanhdatpb.listingguard.api.ListingGuardApplication;
import com.thanhdatpb.listingguard.api.trademark.tsdr.FakeTsdrServer;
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
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/** The one-shot job {@code logo-gallery} (ADR-118) against small servers that answer like the sidecar and the TSDR. Every logo and serial number is invented. */
@Testcontainers
class LogoGalleryJobTest {

    private static final String KEY = "synthetic-key";
    private static final String OWNER = "Invented Private Person";

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(DockerImageName.parse("pgvector/pgvector:pg16").asCompatibleSubstituteFor("postgres"));

    @TempDir
    Path catalogs;
    private Path folder;
    private HttpServer sidecar;
    private FakeTsdrServer tsdr;
    private JdbcTemplate jdbc;
    private final AtomicInteger vectors = new AtomicInteger();
    private volatile String model = "fake@1";

    @BeforeEach
    void start() throws IOException {
        folder = Files.createDirectories(catalogs.resolve("raw/logos"));
        sidecar = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        sidecar.createContext("/health", exchange -> answer(exchange, "{\"look\":{\"ready\":true,\"model\":\"m\"}}"));
        sidecar.createContext("/internal/logo", exchange -> {
            vectors.incrementAndGet();
            answer(exchange, "{\"model\":\"" + model + "\",\"dims\":768,\"vector\":[1" + ",0".repeat(767) + "]}");
        });
        sidecar.start();
        tsdr = new FakeTsdrServer().requireKey(KEY);
        jdbc = new JdbcTemplate(new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword()));
    }

    @AfterEach
    void stop() {
        sidecar.stop(0);
        tsdr.close();
        jdbc.update("DELETE FROM logo_gallery");
    }

    private static void answer(HttpExchange exchange, String json) throws IOException {
        exchange.getRequestBody().readAllBytes();
        byte[] body = json.getBytes(StandardCharsets.UTF_8);
        exchange.sendResponseHeaders(200, body.length);
        exchange.getResponseBody().write(body);
        exchange.close();
    }

    private static byte[] drawing(Color color) throws IOException {
        BufferedImage image = new BufferedImage(40, 30, BufferedImage.TYPE_INT_RGB);
        image.setRGB(3, 3, color.getRGB());
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(image, "png", out);
        return out.toByteArray();
    }

    private void logos(String... lines) throws IOException {
        Files.writeString(folder.resolve("logos.csv"), "serial,label,owner,classes,status\n" + String.join("\n", lines) + "\n");
    }

    /** Runs the job and returns everything it wrote, its log included. */
    private String run(String... options) {
        String prefix = "--listing-guard.trademark.tsdr.download.";
        String[] all = Stream.concat(Stream.of("--spring.datasource.url=" + POSTGRES.getJdbcUrl(), "--spring.datasource.username=" + POSTGRES.getUsername(),
                "--spring.datasource.password=" + POSTGRES.getPassword(), "--listing-guard.ai.sidecar.base-url=http://127.0.0.1:" + sidecar.getAddress().getPort(),
                "--listing-guard.trademark.catalogs-dir=" + catalogs, prefix + "enabled=true", prefix + "api-key=" + KEY, prefix + "base-url=" + tsdr.baseUrl(),
                prefix + "allowed-hosts=127.0.0.1", prefix + "min-interval=0s", prefix + "initial-backoff=0s"), Stream.of(options)).toArray(String[]::new);
        PrintStream before = System.out;
        ByteArrayOutputStream said = new ByteArrayOutputStream();
        try {
            System.setOut(new PrintStream(said, true, StandardCharsets.UTF_8));
            new SpringApplicationBuilder(ListingGuardApplication.class).web(WebApplicationType.NONE).profiles("logo-gallery").run(all).close();
        } finally {
            System.setOut(before);
            String text = said.toString(StandardCharsets.UTF_8);
            assertThat(text).as("never an owner or the key").doesNotContain(OWNER).doesNotContain(KEY);
        }
        return said.toString(StandardCharsets.UTF_8);
    }

    private List<Map<String, Object>> kept() {
        return jdbc.queryForList("SELECT serial, label, classes, source, model FROM logo_gallery ORDER BY serial");
    }

    @Test
    void addsTheLogosOfTheFolderOnceAndAsksTheUsptoOnlyWhenTold() throws IOException {
        logos("90000401,Zorvexa," + OWNER + ",25 9,REGISTERED", "90000402,Quillmont," + OWNER + ",25,PENDING", "90000403,Tarnhelm," + OWNER + ",,PENDING");
        Files.write(folder.resolve("90000401.png"), drawing(Color.RED));

        assertThat(run("--dry-run")).contains("nothing was asked or written");
        assertThat(kept()).isEmpty();

        assertThat(run()).contains("1 logos added or changed, 1 in the gallery now, 2 still without a picture");
        assertThat(kept()).containsExactly(Map.of("serial", "90000401", "label", "Zorvexa", "classes", "25 9", "source", "FILE", "model", "fake@1"));
        assertThat(tsdr.requests()).as("no network without --live").isEmpty();

        // the drawing of one is there, the other is missing; the 404 is believed because a drawing was read before
        tsdr.drawing("90000402", drawing(Color.BLUE));
        assertThat(run("--live")).contains("1 drawings received", "no drawing of [90000403]", "2 in the gallery now, 1 still without a picture");
        assertThat(tsdr.requests()).extracting(FakeTsdrServer.Request::path).containsExactly("/ts/cd/rawImage/90000402", "/ts/cd/rawImage/90000403");
        assertThat(kept()).extracting(row -> row.get("serial") + " " + row.get("source")).containsExactly("90000401 FILE", "90000402 TSDR");

        // again: no vector is made twice, and another label is taken from the file
        int made = vectors.get();
        logos("90000401,Zorvexa Star," + OWNER + ",25 9,REGISTERED", "90000402,Quillmont," + OWNER + ",25,PENDING");
        run();
        assertThat(vectors.get()).isEqualTo(made);
        assertThat(kept().get(0).get("label")).isEqualTo("Zorvexa Star");

        run("--remove=90000402");
        assertThat(kept()).hasSize(1);
        run("--clear");
        assertThat(kept()).isEmpty();
    }

    @Test
    void aKeyOfAnotherServiceEndsTheRunAndNoLogoIsCalledMissing() throws IOException {
        logos("90000401,Zorvexa,,25,", "90000402,Quillmont,,25,");
        tsdr.keyOfAnotherService();
        assertThatThrownBy(() -> run("--live")).hasStackTraceContaining("stopped early").hasStackTraceContaining("the key is not proven");
        assertThat(tsdr.requests()).extracting(FakeTsdrServer.Request::path)
                .containsExactly("/ts/cd/rawImage/90000401", "/ts/cd/casestatus/sn" + FakeTsdrServer.PROBE + "/info.xml");
        assertThat(kept()).isEmpty();
    }

    @Test
    void anotherImageModelIsRefusedAndTheUsptoIsAskedForAtMostSoMany() throws IOException {
        logos("90000401,Zorvexa,,25,", "90000402,Quillmont,,25,", "90000403,Tarnhelm,,25,");
        tsdr.drawing("90000401", drawing(Color.RED)).drawing("90000402", "GIF89a no png".getBytes(StandardCharsets.UTF_8)).drawing("90000403", drawing(Color.BLUE));
        assertThat(run("--live", "--max=2")).contains("not a JPEG or PNG within the limits: [90000402]", "1 in the gallery now");
        assertThat(tsdr.requests()).hasSize(2);

        model = "other@2";
        Files.write(folder.resolve("90000403.png"), drawing(Color.BLUE));
        assertThatThrownBy(this::run).hasStackTraceContaining("another image model");
        assertThat(kept()).hasSize(1);
    }

    @Test
    void aMistakeInTheFileIsSaidByItsLineOnly() throws IOException {
        logos("90000401,Zorvexa,,25,", "9000,Secret Label,,25,");
        assertThatThrownBy(this::run).hasStackTraceContaining("Logo 2 of logos.csv").satisfies(e -> assertThat(String.valueOf(e.getMessage())).doesNotContain("Secret"));
        logos("90000401,Zorvexa,,25,", "90000401,Zorvexa,,25,");
        assertThatThrownBy(this::run).hasStackTraceContaining("Logo 2 of logos.csv");
        assertThatThrownBy(() -> run("--unknown")).hasStackTraceContaining("logo-gallery takes --live");
    }
}
