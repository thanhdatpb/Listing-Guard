package com.thanhdatpb.listingguard.api.trademark.tsdr;

import com.thanhdatpb.listingguard.api.trademark.tsdr.TsdrStatusStore.CallResult;
import com.thanhdatpb.listingguard.api.trademark.tsdr.TsdrStatusStore.Row;
import com.thanhdatpb.listingguard.api.trademark.tsdr.TsdrStatusStore.Source;
import com.thanhdatpb.listingguard.api.trademark.tsdr.TsdrStatusStore.StatusClass;
import com.thanhdatpb.listingguard.trademark.catalog.uspto.UsptoStatusMap;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.util.HexFormat;

/**
 * The row a TSDR reply is stored as (ADR-009, "TSDR status check"), for the job and for the worker of the on-demand check
 * (ADR-113): the same parser, and a status class that comes from the status map and nothing else.
 */
final class TsdrAnswers {

    private final TsdrStatusParser parser;
    private final UsptoStatusMap statusMap;
    private final Clock clock;

    TsdrAnswers(TsdrProperties.Fields fields, UsptoStatusMap statusMap, Clock clock) {
        this.parser = new TsdrStatusParser(fields);
        this.statusMap = statusMap;
        this.clock = clock;
    }

    /** The row of one call: the status of a document, or what went wrong. */
    Row row(String serial, TsdrClient.Reply reply) {
        if (reply instanceof TsdrClient.Body body) {
            return read(serial, Source.API, body.bytes(), 200, body.attempts());
        }
        TsdrClient.Failure failure = (TsdrClient.Failure) reply;
        return new Row(serial, Source.API, failure.result(), failure.httpStatus(), failure.attempts(), null, null, null, null, null,
                null, clock.instant(), failure.message());
    }

    /**
     * A document, parsed: {@code OK} with its status, or {@code UNPARSEABLE}, also when it says it is about another serial number; only
     * its SHA-256 is kept of it.
     */
    Row read(String serial, Source source, byte[] bytes, Integer httpStatus, Integer attempts) {
        String sha = sha256(bytes);
        Instant at = clock.instant();
        try {
            TsdrStatusParser.Parsed parsed = parser.parse(bytes);
            if (parsed.serial() != null && !number(parsed.serial()).equals(number(serial))) {
                throw new TsdrStatusParser.Unparseable("The answer is about another serial number than the one asked for "
                        + "(listing-guard.trademark.tsdr.fields.serial-number-names).");
            }
            return new Row(serial, source, CallResult.OK, httpStatus, attempts, parsed.code(), parsed.description(), parsed.date(),
                    classify(parsed.code()), statusMap.version(), sha, at, null, parsed.details());
        } catch (TsdrStatusParser.Unparseable e) {
            return new Row(serial, source, CallResult.UNPARSEABLE, httpStatus, attempts, null, null, null, null, null, sha, at,
                    e.getMessage());
        }
    }

    /** The digits of a serial number however a document writes it: with a slash, or as a number without its leading zeros. */
    private static String number(String serial) {
        return serial.replaceAll("[^0-9]", "").replaceFirst("^0+", "");
    }

    String statusMapVersion() {
        return statusMap.version();
    }

    /** What a status code says of a mark: its class, and for a live one whether it is registered yet. */
    enum MarkState {
        PENDING(StatusClass.LIVE), REGISTERED(StatusClass.LIVE), DEAD(StatusClass.DEAD), UNKNOWN(StatusClass.UNKNOWN);

        private final StatusClass statusClass;

        MarkState(StatusClass statusClass) {
            this.statusClass = statusClass;
        }

        StatusClass statusClass() {
            return statusClass;
        }
    }

    /** The class of a status code, from the status map and nothing else; a code the map does not settle is UNKNOWN. */
    StatusClass classify(String code) {
        return state(code).statusClass();
    }

    /** The state of a status code, from the status map and nothing else. */
    MarkState state(String code) {
        String normalized = code.matches("[0-9]{1,2}") ? "0".repeat(3 - code.length()) + code : code;
        if (statusMap.outcome(normalized) instanceof UsptoStatusMap.Mapped mapped) {
            return switch (mapped.status()) {
                case PENDING -> MarkState.PENDING;
                case REGISTERED -> MarkState.REGISTERED;
                case EXPIRED, CANCELLED -> MarkState.DEAD;
            };
        }
        return MarkState.UNKNOWN;
    }

    static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
