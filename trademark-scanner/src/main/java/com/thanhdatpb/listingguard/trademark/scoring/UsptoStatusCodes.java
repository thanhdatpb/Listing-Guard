package com.thanhdatpb.listingguard.trademark.scoring;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.HashSet;
import java.util.Set;

/** Classifies USPTO status codes using the versioned package-B JSON resource. */
public final class UsptoStatusCodes {

    public static final String RESOURCE = "/matching/uspto-status-codes.v1.json";
    private static final ObjectMapper JSON = new ObjectMapper();

    public enum Status {
        LIVE,
        DEAD
    }

    private final Set<String> dead;

    public UsptoStatusCodes() {
        this(readResource());
    }

    public UsptoStatusCodes(String jsonText) {
        try {
            JsonNode root = JSON.readTree(jsonText);
            Set<String> codes = new HashSet<>();
            root.path("dead").forEach(code -> codes.add(code.asText()));
            if (codes.isEmpty()) {
                throw new IllegalArgumentException("dead status code list is empty");
            }
            dead = Set.copyOf(codes);
        } catch (IOException | RuntimeException e) {
            throw new IllegalArgumentException("Invalid USPTO status-code catalog", e);
        }
    }

    /** Unknown and indifferent codes are LIVE for risk, as required by the catalog rule. */
    public Status status(String code) {
        if (code == null) {
            return Status.LIVE;
        }
        String value = code.strip().toUpperCase(java.util.Locale.ROOT);
        if (value.equals("DEAD")) {
            return Status.DEAD;
        }
        if (value.equals("LIVE")) {
            return Status.LIVE;
        }
        return dead.contains(code.strip()) ? Status.DEAD : Status.LIVE;
    }

    public boolean isDead(String code) {
        return status(code) == Status.DEAD;
    }

    private static String readResource() {
        try (InputStream in = UsptoStatusCodes.class.getResourceAsStream(RESOURCE)) {
            if (in == null) {
                throw new IllegalStateException("Missing USPTO status-code resource: " + RESOURCE);
            }
            return new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot read " + RESOURCE, e);
        }
    }
}
