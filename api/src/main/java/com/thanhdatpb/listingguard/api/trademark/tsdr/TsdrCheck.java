package com.thanhdatpb.listingguard.api.trademark.tsdr;

import com.thanhdatpb.listingguard.api.trademark.tsdr.TsdrStatusStore.CallResult;
import com.thanhdatpb.listingguard.api.trademark.tsdr.TsdrStatusStore.Row;
import com.thanhdatpb.listingguard.trademark.catalog.uspto.UsptoStatusMap;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * {@code tsdr-status --check} (ADR-113): one call about the probe ({@code download.probe-serial}), to see before the first live run
 * whether the key is one of the TSDR and whether the names of the settings are those of the document. It takes the lock and keeps the
 * pace of the job, and it writes nothing: no run, no status, no report. It prints names of settings, a status code and its class, never
 * the key and never the document.
 */
final class TsdrCheck {

    /** @param ok a status was read; else the process ends with a non-zero code */
    record Result(boolean ok, List<String> lines) {
    }

    private final TsdrProperties properties;
    private final UsptoStatusMap statusMap;
    private final TsdrStatusStore store;
    private final TsdrStatusLock lock;
    private final Clock clock;
    private final TsdrClient.Sleeper sleeper;

    TsdrCheck(TsdrProperties properties, UsptoStatusMap statusMap, TsdrStatusStore store, TsdrStatusLock lock, Clock clock,
              TsdrClient.Sleeper sleeper) {
        this.properties = properties;
        this.statusMap = statusMap;
        this.store = store;
        this.lock = lock;
        this.clock = clock;
        this.sleeper = sleeper;
    }

    Result run() {
        Optional<TsdrStatusLock.Held> held = lock.acquire(properties.lockWait());
        if (held.isEmpty()) {
            return new Result(false, List.of("Another tsdr-status run or the on-demand worker holds the lock; nothing was asked."));
        }
        try (var ignored = held.get()) {
            TsdrClient client = new TsdrClient(properties.download().once(), clock, sleeper);
            store.lastCallAt().ifPresent(client::lastCalledAt);
            TsdrClient.Reply reply = client.fetch(client.probeSerial());
            // no row says when this call was made, so the next holder of the lock could not keep its distance from it
            rest();
            return said(client.probeSerial(), reply);
        }
    }

    private void rest() {
        try {
            sleeper.sleep(properties.download().minInterval());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private Result said(String probe, TsdrClient.Reply reply) {
        List<String> lines = new ArrayList<>();
        if (reply instanceof TsdrClient.Failure failure) {
            lines.add("uspto:" + probe + ": " + (failure.httpStatus() == null ? "no HTTP status" : "HTTP " + failure.httpStatus()) + " ("
                    + failure.result() + ")");
            lines.add("key accepted: " + accepted(failure));
            return new Result(false, lines);
        }
        TsdrClient.Body body = (TsdrClient.Body) reply;
        lines.add("uspto:" + probe + ": HTTP 200, " + body.bytes().length + " bytes");
        lines.add("key accepted: yes");
        try {
            TsdrStatusParser.Seen seen = new TsdrStatusParser(properties.fields()).seen(body.bytes());
            seen.names().forEach((setting, names) -> lines.add("fields." + setting + ": "
                    + (names.isEmpty() ? "no value under any configured name" : "value under " + String.join(", ", names))));
            if (seen.owners() > 1) {
                lines.add("owners: " + seen.owners() + " different names; fields.owner-when-several is " + properties.fields().ownerWhenSeveral());
            }
        } catch (TsdrStatusParser.Unparseable e) {
            // the row below says why
        }
        Row row = new TsdrAnswers(properties.fields(), statusMap, clock).row(probe, body);
        if (row.result() != CallResult.OK) {
            lines.add("status: not read. " + row.error());
            return new Result(false, lines);
        }
        lines.add("status: code " + row.statusCode() + ", class " + row.statusClass() + " (status map " + row.statusMapVersion() + ")");
        return new Result(true, lines);
    }

    private static String accepted(TsdrClient.Failure failure) {
        return switch (failure.result()) {
            case REFUSED -> "no. " + failure.message();
            // the text alone proves nothing: a serial number that does not exist may look the same
            case NOT_FOUND -> "not proven. The probe exists, so the likely cause is a key that is not a TSDR API key (a key of the Open "
                    + "Data Portal is reported to get 404 for every serial number). The gateway's text \"BACKEND RESPONSE STATUS: 404\" was "
                    + (failure.gatewayText() ? "" : "not ") + "in the answer.";
            default -> "unknown, the call did not get through. " + failure.message();
        };
    }
}
