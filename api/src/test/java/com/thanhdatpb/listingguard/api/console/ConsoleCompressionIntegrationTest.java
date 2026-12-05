package com.thanhdatpb.listingguard.api.console;

import static org.assertj.core.api.Assertions.assertThat;

import com.thanhdatpb.listingguard.api.TestcontainersConfig;
import com.thanhdatpb.listingguard.api.brand.BrandAssets;
import java.io.ByteArrayInputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.zip.GZIPInputStream;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/**
 * The server compresses the text of the console (ADR-065) and, since ADR-083, JSON: a real server on a random port, a real client that asks for gzip and does not unpack it, so the header
 * and the bytes are the ones a browser would get. A page, the base sheets and a JSON answer are compressed and give back the same text; a client that does not ask gets the plain bytes.
 * Cloudflare compresses at the edge too; this holds the server's own setting.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "listing-guard.console.enabled=true",
        "listing-guard.console.base-url=https://console.example.test",
        "listing-guard.console.mail-from=noreply@example.test",
        "spring.mail.host=mail.example.test"
})
@ActiveProfiles("test")
@Import(TestcontainersConfig.class)
class ConsoleCompressionIntegrationTest {

    @LocalServerPort
    int port;
    @Autowired
    BrandAssets assets;
    @MockitoBean
    JavaMailSender mailSender;

    private HttpResponse<byte[]> get(String path, String acceptEncoding) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path));
        if (acceptEncoding != null) {
            request.header("Accept-Encoding", acceptEncoding);
        }
        return HttpClient.newHttpClient().send(request.build(), HttpResponse.BodyHandlers.ofByteArray());
    }

    private static String unzip(byte[] body) throws Exception {
        try (GZIPInputStream in = new GZIPInputStream(new ByteArrayInputStream(body))) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    @Test
    void aPageIsCompressedAndGivesBackAPage() throws Exception {
        HttpResponse<byte[]> plain = get("/login", null);
        HttpResponse<byte[]> packed = get("/login", "gzip");
        assertThat(plain.statusCode()).isEqualTo(200);
        assertThat(plain.headers().firstValue("Content-Encoding")).isEmpty();
        assertThat(packed.headers().firstValue("Content-Encoding")).hasValue("gzip");
        assertThat(packed.headers().allValues("Vary")).anyMatch(value -> value.toLowerCase().contains("accept-encoding"));
        assertThat(packed.body().length).isLessThan(plain.body().length);
        // the page carries a token of its own at each request, so the two are not equal text: both are the sign-in page
        assertThat(unzip(packed.body())).startsWith("<!DOCTYPE html>").contains("<form").contains("name=\"_csrf\"");
    }

    @Test
    void theBaseSheetsAreCompressedAndGiveBackTheSameText() throws Exception {
        for (String path : new String[] {"/brand/app.css?v=" + assets.version(), "/brand/tokens.css?v=" + assets.version()}) {
            HttpResponse<byte[]> plain = get(path, null);
            HttpResponse<byte[]> packed = get(path, "gzip");
            assertThat(plain.statusCode()).as(path).isEqualTo(200);
            assertThat(plain.headers().firstValue("Content-Encoding")).as(path + " without a request for it").isEmpty();
            assertThat(packed.headers().firstValue("Content-Encoding")).as(path).hasValue("gzip");
            assertThat(packed.headers().allValues("Vary")).as(path).anyMatch(value -> value.toLowerCase().contains("accept-encoding"));
            assertThat(packed.body().length).as(path + " is smaller packed").isLessThan(plain.body().length);
            assertThat(unzip(packed.body())).as(path).isEqualTo(new String(plain.body(), StandardCharsets.UTF_8));
        }
    }

    @Test
    void theCacheHeaderOfACompressedFileIsTheSameAsOfThePlainOne() throws Exception {
        String path = "/brand/app.css?v=" + assets.version();
        assertThat(get(path, "gzip").headers().firstValue("Cache-Control")).isEqualTo(get(path, null).headers().firstValue("Cache-Control"));
        assertThat(get(path, "gzip").headers().firstValue("Cache-Control").orElseThrow()).contains("immutable");
    }

    /** The 1 KB minimum holds only for an answer whose length is known; a JSON answer is written without one, so even a small one is packed. */
    @Test
    void aJsonAnswerIsCompressedOnlyWhenAskedForAndGivesBackTheSameText() throws Exception {
        HttpResponse<byte[]> plain = get("/health", null);
        HttpResponse<byte[]> packed = get("/health", "gzip");
        assertThat(plain.statusCode()).isEqualTo(200);
        assertThat(plain.headers().firstValue("Content-Encoding")).isEmpty();
        assertThat(packed.headers().firstValue("Content-Encoding")).hasValue("gzip");
        assertThat(unzip(packed.body())).isEqualTo(new String(plain.body(), StandardCharsets.UTF_8));
    }
}
