package com.thanhdatpb.listingguard.api.llm;

import com.thanhdatpb.listingguard.rag.llm.LlmRequest;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * A bounded, expiring, in-memory cache for callers that own a public fixture or other non-private input.
 * The API does not wire this cache because it has no authorization scope.
 * It holds answers, never prompts: the key is a hash. A hit costs no request and no quota.
 */
public final class LlmCache {

    /** Not called {@code Entry}: inside the anonymous {@code LinkedHashMap} below that name is the inherited {@code Map.Entry}. */
    private record CachedAnswer(String answer, Instant expires) {
    }

    private final int maxEntries;
    private final Duration ttl;
    private final Clock clock;
    private final Map<String, CachedAnswer> entries;

    public LlmCache(int maxEntries, Duration ttl, Clock clock) {
        this.maxEntries = Math.max(1, maxEntries);
        this.ttl = ttl;
        this.clock = clock;
        this.entries = new LinkedHashMap<>(16, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<String, CachedAnswer> eldest) {
                return size() > LlmCache.this.maxEntries;
            }
        };
    }

    /** SHA-256 of the model id and every part of the request that can change the answer. */
    public static String key(String modelId, LlmRequest request) {
        return key(modelId, request, null, "", Set.of());
    }

    static String key(String modelId, LlmRequest request, UUID tenant, String purpose, Set<LlmDataClass> data) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            for (String part : new String[] {modelId, String.valueOf(tenant), purpose, data.stream().sorted().toList().toString(),
                    request.system(), request.user(), request.jsonSchema(),
                    String.valueOf(request.maxOutputTokens())}) {
                byte[] bytes = part.getBytes(StandardCharsets.UTF_8);
                digest.update(Integer.toString(bytes.length).getBytes(StandardCharsets.UTF_8));
                digest.update((byte) ':');
                digest.update(bytes);
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 not available", e);
        }
    }

    public synchronized Optional<String> get(String key) {
        CachedAnswer entry = entries.get(key);
        if (entry == null) {
            return Optional.empty();
        }
        if (!entry.expires().isAfter(clock.instant())) {
            entries.remove(key);
            return Optional.empty();
        }
        return Optional.of(entry.answer());
    }

    public synchronized void put(String key, String answer) {
        entries.put(key, new CachedAnswer(answer, clock.instant().plus(ttl)));
    }

    public synchronized int size() {
        return entries.size();
    }
}
