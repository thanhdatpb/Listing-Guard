package com.thanhdatpb.listingguard.api.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import com.thanhdatpb.listingguard.image.sidecar.SidecarClient;
import com.thanhdatpb.listingguard.rag.embedding.EmbeddingException;
import com.thanhdatpb.listingguard.rag.embedding.EmbeddingProvider;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Against a fake sidecar: no model is loaded or downloaded. */
class SidecarEmbeddingProviderTest {

    private static final String SECRET = "moonlit otter mug";

    private final ObjectMapper json = new ObjectMapper();
    private final List<Integer> batches = new ArrayList<>();
    private HttpServer server;
    private SidecarClient client;
    private SidecarEmbeddingProvider provider;
    private volatile String model = SidecarEmbeddingProvider.MODEL;
    private volatile int dimensions = 384;
    private volatile int status = 200;

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/internal/embed", exchange -> {
            int texts = json.readTree(exchange.getRequestBody()).path("texts").size();
            batches.add(texts);
            String vector = "[" + String.join(",", Collections.nCopies(dimensions, "0.5")) + "]";
            byte[] answer = ("{\"model\":\"" + model + "\",\"dims\":" + dimensions + ",\"vectors\":["
                    + String.join(",", Collections.nCopies(texts, vector)) + "]}").getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status, answer.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(answer);
            }
        });
        server.start();
        client = new SidecarClient("http://127.0.0.1:" + server.getAddress().getPort(), Duration.ofSeconds(2));
        provider = new SidecarEmbeddingProvider(client, Duration.ofSeconds(5));
    }

    @AfterEach
    void stop() {
        client.close();
        server.stop(0);
    }

    @Test
    void oneVectorPerTextInBatchesOfSixtyFour() {
        List<String> texts = IntStream.range(0, 70).mapToObj(i -> "made up title " + i).toList();

        List<float[]> vectors = provider.embed(texts, EmbeddingProvider.Kind.DOCUMENT);

        assertThat(vectors).hasSize(70).allSatisfy(vector -> assertThat(vector).hasSize(384));
        assertThat(batches).containsExactly(64, 6);
    }

    @Test
    void theModelIdNamesTheRevisionTheSidecarPins() throws IOException {
        String pinned = Files.readString(Path.of("..", "ai-sidecar", "app", "models.py"));
        String[] repoAndRevision = SidecarEmbeddingProvider.MODEL.split("@");

        assertThat(pinned).contains("repo=\"" + repoAndRevision[0] + "\"").contains("revision=\"" + repoAndRevision[1] + "\"");
        assertThat(provider.modelId()).isEqualTo("sidecar:" + SidecarEmbeddingProvider.MODEL + ":384");
        assertThat(provider.dimensions()).isEqualTo(384);
    }

    @Test
    void anotherModelOtherDimensionsOrAnErrorIsRefusedAfterOneCall() {
        model = "someone/else@main";
        refused();
        model = SidecarEmbeddingProvider.MODEL;
        dimensions = 768;
        refused();
        dimensions = 384;
        status = 503;
        refused();

        assertThat(batches).hasSize(3);
    }

    private void refused() {
        assertThatThrownBy(() -> provider.embed(SECRET, EmbeddingProvider.Kind.QUERY))
                .isInstanceOf(EmbeddingException.class)
                .hasMessageNotContaining(SECRET);
    }

    @Test
    void anEmptyOrOverlongTextIsNeverSent() {
        for (String wrong : List.of("", "  ", "x".repeat(8_001))) {
            assertThatThrownBy(() -> provider.embed(wrong, EmbeddingProvider.Kind.DOCUMENT)).isInstanceOf(EmbeddingException.class);
        }
        assertThat(batches).isEmpty();
    }
}
