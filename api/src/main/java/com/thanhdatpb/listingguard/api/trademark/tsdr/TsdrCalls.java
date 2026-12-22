package com.thanhdatpb.listingguard.api.trademark.tsdr;

import com.thanhdatpb.listingguard.api.trademark.tsdr.TsdrStatusStore.CallResult;
import com.thanhdatpb.listingguard.api.trademark.tsdr.TsdrStatusStore.Row;
import java.time.Duration;

/**
 * The calls of one run of the {@code tsdr-status} job, or of one batch of the on-demand worker (ADR-113), and when a {@code 404} may be
 * believed. The TSDR is reported to have a key of its own: a key of another USPTO service passes the gateway and then gets {@code 404}
 * for every serial number, which looks like a mark that does not exist. So "not found" is an answer only once the key is proven in the
 * same run or batch, by a status that was read or by one probe call to a serial number that exists ({@code download.probe-serial}).
 * Otherwise the call counts as refused, and it ends the run.
 */
final class TsdrCalls {

    /**
     * One serial number, asked about.
     *
     * @param row        what to store
     * @param endsRun    nothing more may be asked in this run or batch
     * @param retryAfter how long the TSDR asked to wait, when that ends the run; else null
     */
    record Answer(Row row, boolean endsRun, Duration retryAfter) {

        /** The key was refused, or it is not proven: whoever asks next gets no further. */
        boolean refused() {
            return endsRun && row.result() == CallResult.REFUSED;
        }
    }

    private final TsdrClient client;
    private final TsdrAnswers answers;
    private boolean proven;
    private int probes;

    TsdrCalls(TsdrClient client, TsdrAnswers answers) {
        this.client = client;
        this.answers = answers;
    }

    /** Asks about one serial number, and about the probe when a {@code 404} comes before the key is proven. */
    Answer ask(String serial) {
        TsdrClient.Reply reply = client.fetch(serial);
        Row row = answers.row(serial, reply);
        if (row.result() == CallResult.OK) {
            proven = true;
        } else if (row.result() == CallResult.NOT_FOUND && !proven) {
            reply = believed(serial, (TsdrClient.Failure) reply);
            // made again: its time is that of the last call, which the next holder of the lock keeps its distance from
            row = answers.row(serial, reply);
        }
        return reply instanceof TsdrClient.Failure failure ? new Answer(row, failure.stopsRun(), failure.retryAfter())
                : new Answer(row, false, null);
    }

    /**
     * The drawing of a serial number, or why there is none.
     *
     * @param bytes   as the TSDR sent them; null when there is no drawing
     * @param message what went wrong, else null
     * @param endsRun nothing more may be asked in this run
     */
    record Drawing(byte[] bytes, CallResult result, String message, boolean endsRun) {
    }

    /** Asks for the drawing of a serial number; a {@code 404} is believed on the same proof as that of a status. */
    Drawing drawing(String serial) {
        TsdrClient.Reply reply = client.drawing(serial);
        if (reply instanceof TsdrClient.Body body) {
            proven = true;
            return new Drawing(body.bytes(), CallResult.OK, null, false);
        }
        TsdrClient.Failure failure = (TsdrClient.Failure) reply;
        if (failure.result() == CallResult.NOT_FOUND && !proven) {
            failure = believed(serial, failure);
        }
        return new Drawing(null, failure.result(), failure.message(), failure.stopsRun());
    }

    /** The probe calls made: none, or one. */
    int probes() {
        return probes;
    }

    /** The {@code 404} as it was when the probe proves the key; else a refusal that says why. */
    private TsdrClient.Failure believed(String serial, TsdrClient.Failure missing) {
        String probe = client.probeSerial();
        CallResult said = CallResult.NOT_FOUND;
        Duration retryAfter = null;
        if (!probe.equals(serial)) {
            probes++;
            TsdrClient.Reply reply = client.fetch(probe);
            said = answers.row(probe, reply).result();
            if (said == CallResult.OK) {
                proven = true;
                return missing;
            }
            if (Thread.currentThread().isInterrupted()) {
                return new TsdrClient.Failure(CallResult.ERROR, null, missing.attempts(), "Interrupted.", true);
            }
            retryAfter = reply instanceof TsdrClient.Failure failure ? failure.retryAfter() : null;
        }
        return new TsdrClient.Failure(CallResult.REFUSED, missing.httpStatus(), missing.attempts(), "HTTP " + missing.httpStatus()
                + " is not believed, because the key is not proven: the probe uspto:" + probe + " ended " + said + ". Likely cause: "
                + "LISTING_GUARD_TSDR_API_KEY is not a TSDR API key (a key of the Open Data Portal is reported to get 404 for every "
                + "serial number)." + (said == CallResult.UNPARSEABLE ? " Or the names in listing-guard.trademark.tsdr.fields are wrong."
                : ""), true, retryAfter);
    }
}
