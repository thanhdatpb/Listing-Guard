package com.thanhdatpb.listingguard.api.trademark.tsdr;

import com.thanhdatpb.listingguard.api.trademark.tsdr.TsdrStatusStore.CallResult;
import com.thanhdatpb.listingguard.api.trademark.tsdr.TsdrStatusStore.Details;
import com.thanhdatpb.listingguard.api.trademark.tsdr.TsdrStatusStore.Latest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * "Kiểm tra trạng thái USPTO" (ADR-113): takes a person's request for the status of one mark, and says what is known about marks. The caller has already found
 * that the person may see the finding that names the mark; nothing here decides a right. Asking makes no call: {@link TsdrRecheckWorker} does, later, and what
 * the USPTO says is shown and changes nothing else (no level, gate, export, catalog, alert or fingerprint).
 */
public class TsdrRecheck {

    /** What asking came to. */
    public enum Outcome {
        /** a request was added; the worker asks the USPTO */
        QUEUED,
        /** a request for this serial number is open already */
        PENDING,
        /** the USPTO answered about it so recently that the answer is shown and nobody is asked */
        FRESH,
        /** this person asked too often in the last hour */
        LIMITED,
        /** the USPTO takes no call from us before {@link Asked#until} */
        PAUSED
    }

    /** @param until when to ask again; only for {@link Outcome#PAUSED} */
    public record Asked(Outcome outcome, Instant until) {
    }

    /**
     * What is known about a serial number.
     *
     * @param ok            the last status the USPTO gave, or null
     * @param lastResult    how the last call ended, or null when there was none
     * @param lastCheckedAt when that was
     * @param pending       a request is waiting or being answered
     * @param details       what that last status came with; only to be shown to a person who sees the finding
     */
    public record Known(Latest ok, CallResult lastResult, Instant lastCheckedAt, boolean pending, Details details) {

        public Known(Latest ok, CallResult lastResult, Instant lastCheckedAt, boolean pending) {
            this(ok, lastResult, lastCheckedAt, pending, Details.NONE);
        }
    }

    private static final Pattern SERIAL = Pattern.compile("[0-9]{8}");
    private static final Duration HOUR = Duration.ofHours(1);
    private static final Duration LONGEST_PAUSE = Duration.ofDays(1);

    private final TsdrProperties.Recheck settings;
    private final TsdrRecheckStore requests;
    private final TsdrStatusStore answers;
    private final Clock clock;
    /** Set by the worker of this process; a restart forgets it and the first call finds out again. */
    private volatile Instant pausedUntil = Instant.MIN;

    TsdrRecheck(TsdrProperties.Recheck settings, TsdrRecheckStore requests, TsdrStatusStore answers, Clock clock) {
        this.settings = settings;
        this.requests = requests;
        this.answers = answers;
        this.clock = clock;
    }

    /** Whether this is a serial number the TSDR can be asked about: eight digits. */
    public static boolean isSerial(String serial) {
        return serial != null && SERIAL.matcher(serial).matches();
    }

    /** The most requests one person makes in an hour. */
    public int hourlyLimit() {
        return settings.hourlyLimit();
    }

    /** One person asks about one serial number. Only a request that is added counts against the person's hour. */
    public Asked ask(UUID clientId, UUID accountId, String serial) {
        if (!isSerial(serial)) {
            throw new IllegalArgumentException("A USPTO serial number is eight digits.");
        }
        Instant now = clock.instant();
        if (answers.answeredSince(serial, now.minus(settings.freshFor()))) {
            return new Asked(Outcome.FRESH, null);
        }
        if (requests.open(serial)) {
            return new Asked(Outcome.PENDING, null);
        }
        Instant until = pausedUntil;
        if (until.isAfter(now)) {
            return new Asked(Outcome.PAUSED, until);
        }
        return new Asked(switch (requests.add(clientId, serial, accountId, now, now.minus(HOUR), settings.hourlyLimit())) {
            case ADDED -> Outcome.QUEUED;
            case OPEN -> Outcome.PENDING;
            case LIMITED -> Outcome.LIMITED;
        }, null);
    }

    /** What is known about each of these serial numbers; one that is not eight digits is left out. One statement. */
    public Map<String, Known> known(Collection<String> serials) {
        return requests.known(serials.stream().filter(TsdrRecheck::isSerial).toList());
    }

    /** Whether the USPTO refused or asked us to wait a short while ago, so that nothing is asked now. */
    public boolean paused() {
        return pausedUntil.isAfter(clock.instant());
    }

    /** The USPTO refused the key, or asked us to wait: nothing is asked for {@code pause}, or for as long as it asked (a day at most). */
    void pause(Duration asked) {
        Duration wait = asked != null && asked.compareTo(settings.pause()) > 0 ? asked : settings.pause();
        pausedUntil = clock.instant().plus(wait.compareTo(LONGEST_PAUSE) > 0 ? LONGEST_PAUSE : wait);
    }
}
