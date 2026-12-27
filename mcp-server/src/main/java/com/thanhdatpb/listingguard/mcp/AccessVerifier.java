package com.thanhdatpb.listingguard.mcp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.ByteArrayInputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.PublicKey;
import java.security.Signature;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;

/**
 * Verifies a Cloudflare Access assertion before any claim of it is used (ADR-145). The rules are those of the API's
 * {@code CloudflareAccessJwtVerifier} (ADR-031), repeated here because this module may depend on the client SDK only: RS256,
 * a key the team's certs address names, loaded again for an unknown key id and after an hour, the team as issuer, the audience
 * of this application, an expiry and a not-before with 30 seconds of clock skew, and an e-mail address.
 */
final class AccessVerifier {

    private static final Duration CLOCK_SKEW = Duration.ofSeconds(30);
    private static final Duration KEY_CACHE = Duration.ofHours(1);

    private final ObjectMapper mapper = new ObjectMapper();
    private final String issuer;
    private final String audience;
    private final Clock clock;
    private final Supplier<Map<String, PublicKey>> keyLoader;
    private Map<String, PublicKey> keys = Map.of();
    private Instant keysLoadedAt = Instant.EPOCH;

    AccessVerifier(McpServerConfig.Access access) {
        this(access.issuer(), access.audience(), Clock.systemUTC(), () -> load(access.certsUrl()));
    }

    AccessVerifier(String issuer, String audience, Clock clock, Supplier<Map<String, PublicKey>> keyLoader) {
        this.issuer = issuer;
        this.audience = audience;
        this.clock = clock;
        this.keyLoader = keyLoader;
    }

    /** The e-mail address of a good assertion, in lower case; empty for anything else. */
    Optional<String> email(String assertion) {
        try {
            String[] parts = assertion.split("\\.", -1);
            if (parts.length != 3) {
                return Optional.empty();
            }
            JsonNode header = mapper.readTree(Base64.getUrlDecoder().decode(parts[0]));
            String kid = header.path("kid").asText();
            if (!"RS256".equals(header.path("alg").asText()) || kid.isBlank()) {
                return Optional.empty();
            }
            PublicKey key = key(kid, false);
            if (key == null) {
                key = key(kid, true);
            }
            if (key == null) {
                return Optional.empty();
            }
            Signature signature = Signature.getInstance("SHA256withRSA");
            signature.initVerify(key);
            signature.update((parts[0] + "." + parts[1]).getBytes(StandardCharsets.US_ASCII));
            if (!signature.verify(Base64.getUrlDecoder().decode(parts[2]))) {
                return Optional.empty();
            }
            JsonNode claims = mapper.readTree(Base64.getUrlDecoder().decode(parts[1]));
            Instant now = clock.instant();
            if (!issuer.equals(claims.path("iss").asText()) || !hasAudience(claims.path("aud"))
                    || claims.path("exp").isMissingNode() || now.minus(CLOCK_SKEW).getEpochSecond() >= claims.path("exp").asLong()
                    || claims.has("nbf") && now.plus(CLOCK_SKEW).getEpochSecond() < claims.path("nbf").asLong()) {
                return Optional.empty();
            }
            String email = claims.path("email").asText("").strip().toLowerCase(Locale.ROOT);
            return email.isBlank() || email.length() > 254 ? Optional.empty() : Optional.of(email);
        } catch (Exception e) {
            return Optional.empty();
        }
    }

    private synchronized PublicKey key(String kid, boolean forceRefresh) {
        if (forceRefresh || keys.isEmpty() || !clock.instant().isBefore(keysLoadedAt.plus(KEY_CACHE))) {
            try {
                keys = Map.copyOf(keyLoader.get());
                keysLoadedAt = clock.instant();
            } catch (RuntimeException e) {
                if (forceRefresh || keys.isEmpty() || !clock.instant().isBefore(keysLoadedAt.plus(KEY_CACHE))) {
                    return null;
                }
            }
        }
        return keys.get(kid);
    }

    private boolean hasAudience(JsonNode aud) {
        if (aud.isTextual()) {
            return audience.equals(aud.asText());
        }
        for (JsonNode value : aud) {
            if (audience.equals(value.asText())) {
                return true;
            }
        }
        return false;
    }

    private static Map<String, PublicKey> load(URI url) {
        try (HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build()) {
            HttpResponse<String> response = client.send(HttpRequest.newBuilder(url).timeout(Duration.ofSeconds(5)).GET().build(),
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() != 200) {
                throw new IllegalStateException("The certs address answered HTTP " + response.statusCode());
            }
            CertificateFactory factory = CertificateFactory.getInstance("X.509");
            Map<String, PublicKey> loaded = new HashMap<>();
            for (JsonNode cert : new ObjectMapper().readTree(response.body()).path("public_certs")) {
                String kid = cert.path("kid").asText();
                String pem = cert.path("cert").asText();
                if (!kid.isBlank() && !pem.isBlank()) {
                    X509Certificate parsed = (X509Certificate) factory.generateCertificate(
                            new ByteArrayInputStream(pem.getBytes(StandardCharsets.US_ASCII)));
                    loaded.put(kid, parsed.getPublicKey());
                }
            }
            if (loaded.isEmpty()) {
                throw new IllegalStateException("The certs address gave no key.");
            }
            return loaded;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while loading the Access signing keys.", e);
        } catch (Exception e) {
            throw new IllegalStateException("Could not load the Access signing keys.", e);
        }
    }
}
