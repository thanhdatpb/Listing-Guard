package com.thanhdatpb.listingguard.api.workspace.family;

import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess.Actor;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.util.Base64;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * The file of the last exports of a person, kept in memory for a short time (ADR-070 §4): after an export the page says how many rows left and offers the file again, for
 * the person whose download did not start. Nothing is written to a disk or a log; a file is for the person who made it (their client and their console account), is
 * forgotten after {@code download-keep} (0 keeps nothing, and then the export answers with the file itself), and only a few are held at a time. The token is 128 random
 * bits. The bytes are the file of the export, which holds the text of listings: they are a copy of what the export already sent, for the same person, for minutes.
 */
@Component
@VariationsEnabled
public class ExportDownloads {

    private static final int MAX_FILES = 50;
    private static final long MAX_BYTES = 64L << 20;

    /** One export that can be fetched again. {@code bytes} is the file (null for text to paste), {@code text} the text to paste. */
    public record Kept(UUID clientId, UUID consoleAccountId, String name, String contentType, byte[] bytes, String text, int rows, int held, int untrademarked, int uncatalogued,
                       int warnings, int replaced, int conflicts, boolean custom, String accountName, Instant expires) {
    }

    private final Map<String, Kept> kept = new LinkedHashMap<>();
    private final SecureRandom random = new SecureRandom();
    private final VariationProperties properties;
    private final Clock clock;
    private long total;

    public ExportDownloads(VariationProperties properties, Clock clock) {
        this.properties = properties;
        this.clock = clock;
    }

    /** Whether files are kept at all. */
    public boolean keeps() {
        return !properties.downloadKeep().isZero();
    }

    /** Keeps an export for its person and gives the token, or null when nothing is kept. */
    public synchronized String keep(Actor actor, Kept template) {
        if (!keeps()) {
            return null;
        }
        sweep();
        byte[] bytes = new byte[16];
        random.nextBytes(bytes);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        Kept entry = new Kept(actor.clientId(), actor.accountId(), template.name(), template.contentType(), template.bytes(), template.text(), template.rows(), template.held(),
                template.untrademarked(), template.uncatalogued(), template.warnings(), template.replaced(), template.conflicts(), template.custom(), template.accountName(),
                clock.instant().plus(properties.downloadKeep()));
        kept.put(token, entry);
        total += size(entry);
        while (kept.size() > MAX_FILES || total > MAX_BYTES) {
            Iterator<Map.Entry<String, Kept>> oldest = kept.entrySet().iterator();
            Map.Entry<String, Kept> first = oldest.next();
            total -= size(first.getValue());
            oldest.remove();
        }
        return token;
    }

    /** The export of a token, for the person who made it and only while it is kept. */
    public synchronized Optional<Kept> get(Actor actor, String token) {
        sweep();
        Kept entry = kept.get(token);
        if (entry == null || !entry.clientId().equals(actor.clientId()) || !entry.consoleAccountId().equals(actor.accountId())) {
            return Optional.empty();
        }
        return Optional.of(entry);
    }

    private void sweep() {
        Instant now = clock.instant();
        Iterator<Map.Entry<String, Kept>> it = kept.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<String, Kept> entry = it.next();
            if (entry.getValue().expires().isBefore(now)) {
                total -= size(entry.getValue());
                it.remove();
            }
        }
    }

    private static long size(Kept entry) {
        return (entry.bytes() == null ? 0 : entry.bytes().length) + (entry.text() == null ? 0 : (long) entry.text().length() * 2);
    }
}
