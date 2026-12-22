package com.thanhdatpb.listingguard.api.app.uspto;

import com.thanhdatpb.listingguard.api.app.Viewer;
import com.thanhdatpb.listingguard.api.app.uspto.UsptoCheckView.Answer;
import com.thanhdatpb.listingguard.api.app.uspto.UsptoCheckView.Check;
import com.thanhdatpb.listingguard.api.console.ConsoleDates;
import com.thanhdatpb.listingguard.api.console.ConsoleMessages;
import com.thanhdatpb.listingguard.api.trademark.tsdr.TsdrRecheck;
import com.thanhdatpb.listingguard.api.trademark.tsdr.TsdrRecheck.Asked;
import com.thanhdatpb.listingguard.api.trademark.tsdr.TsdrRecheck.Known;
import com.thanhdatpb.listingguard.api.trademark.tsdr.TsdrRecheckEnabled;
import com.thanhdatpb.listingguard.api.trademark.tsdr.TsdrStatusStore.CallResult;
import com.thanhdatpb.listingguard.api.trademark.tsdr.TsdrStatusStore.Latest;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

/**
 * Says in the person's words what is known at the USPTO of the filing a finding names, and takes a request to check it again (ADR-113). The caller has already
 * found that the person sees the finding. The words never call a mark safe or allowed, and nothing here is read by a level, a gate or an export.
 */
@Component
@TsdrRecheckEnabled
public class UsptoChecks {

    /** A line of the stored goods that names its class ({@code TsdrStatusStore.Details}). */
    private static final Pattern CLASSED = Pattern.compile("([0-9]{1,3}|[A-Z]): (.+)");
    /** How much of the goods a page carries: it can name one filing beside many findings, and stays under 150 KB. */
    static final int MAX_GOODS_CHARS = 1000;

    private final TsdrRecheck recheck;
    private final ConsoleMessages messages;

    UsptoChecks(TsdrRecheck recheck, ConsoleMessages messages) {
        this.recheck = recheck;
        this.messages = messages;
    }

    /** What to show beside each of these serial numbers; null and anything that is not eight digits are left out. One statement for all of them. */
    public Map<String, Check> of(Collection<String> serials) {
        Map<String, Check> checks = new LinkedHashMap<>();
        recheck.known(serials).forEach((serial, known) -> checks.put(serial, check(serial, known)));
        return checks;
    }

    /** Asks for a new check of a filing whose finding the person sees. */
    public Answer ask(Viewer viewer, String serial) {
        Asked asked = recheck.ask(viewer.clientId(), viewer.accountId(), serial);
        return new Answer(asked.outcome().name(), switch (asked.outcome()) {
            case QUEUED -> messages.get("app.uspto.done.queued");
            case PENDING -> messages.get("app.uspto.done.pending");
            case FRESH -> messages.get("app.uspto.done.fresh");
            case LIMITED -> messages.get("app.uspto.done.limited", recheck.hourlyLimit());
            // the minute after, because the seconds are not printed
            case PAUSED -> messages.get("app.uspto.done.paused", at(asked.until().truncatedTo(ChronoUnit.MINUTES).plus(1, ChronoUnit.MINUTES)));
        });
    }

    private Check check(String serial, Known known) {
        return new Check(serial, status(known.ok(), known.lastResult()), known.ok() == null ? null : detail(known.ok()), note(known, known.lastResult()),
                known.pending(), known.details().ownerName(), goods(known.details().goodsServices()));
    }

    /** One line for each class: "Nhóm 25: ..."; the text stays in the words of the USPTO. */
    private List<String> goods(String stored) {
        if (stored == null) {
            return null;
        }
        String text = stored.codePointCount(0, stored.length()) <= MAX_GOODS_CHARS ? stored
                : stored.substring(0, stored.offsetByCodePoints(0, MAX_GOODS_CHARS - 1)).stripTrailing() + "…";
        return text.lines().map(line -> {
            Matcher classed = CLASSED.matcher(line);
            return classed.matches() ? messages.get("app.uspto.class", classed.group(1), classed.group(2)) : line;
        }).toList();
    }

    private String status(Latest answer, CallResult last) {
        // the USPTO does not find the number now, whatever it said of it before
        if (last == CallResult.NOT_FOUND) {
            return messages.get("app.uspto.unknown");
        }
        if (answer == null) {
            // an answer nobody could read leaves the status unknown; a call that did not get through leaves it unchecked
            return messages.get(last == CallResult.UNPARSEABLE ? "app.uspto.unknown" : "app.uspto.unchecked");
        }
        return messages.get(switch (answer.statusClass()) {
            case LIVE -> "app.uspto.live";
            case DEAD -> "app.uspto.dead";
            case UNKNOWN -> "app.uspto.unknown";
        });
    }

    private String detail(Latest answer) {
        List<String> parts = new ArrayList<>();
        if (answer.statusDescription() != null && !answer.statusDescription().isBlank()) {
            parts.add(messages.get("app.uspto.said", answer.statusDescription()));
        }
        if (answer.statusDate() != null) {
            parts.add(messages.get("app.uspto.statusdate", messages.date(answer.statusDate().atStartOfDay(messages.zone()).toInstant())));
        }
        parts.add(messages.get("app.uspto.checkedat", at(answer.checkedAt())));
        return String.join(" · ", parts);
    }

    private String note(Known known, CallResult last) {
        if (known.pending()) {
            return messages.get("app.uspto.pending");
        }
        if (last == null || last == CallResult.OK) {
            return null;
        }
        return messages.get(last == CallResult.NOT_FOUND ? "app.uspto.notfound" : "app.uspto.failed", at(known.lastCheckedAt()));
    }

    private String at(Instant time) {
        return ConsoleDates.dateTime(messages, time);
    }
}
