package com.thanhdatpb.listingguard.api.app.listings;

import com.thanhdatpb.listingguard.api.console.bulk.BulkResult;
import com.thanhdatpb.listingguard.api.console.bulk.RowCheckService;
import com.thanhdatpb.listingguard.api.feedback.FeedbackTarget;
import com.thanhdatpb.listingguard.api.app.listings.ListingCheckView.Fix;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Bounded in-memory scan results scoped to the requesting client, account and browser session. */
@Component
@ConditionalOnProperty(prefix = "listing-guard.console", name = "enabled", havingValue = "true")
public class ListingCheckResults {

    static final Duration TTL = Duration.ofMinutes(59);
    static final int MAX_RESULTS = 16;

    public record Owner(UUID client, UUID account, String session) {
    }

    public record Entry(UUID id, Owner owner, String marketplace, String productType, RowCheckService.Prepared input,
                        BulkResult result, List<RewriteOption> rewrites, Instant expires) {
        public Entry {
            rewrites = List.copyOf(rewrites);
        }
    }

    public record RewriteOption(int row, Fix view, ObjectNode listing) {
        public RewriteOption {
            listing = listing.deepCopy();
        }
    }

    private final Clock clock;
    private final LinkedHashMap<UUID, Entry> entries = new LinkedHashMap<>();

    public ListingCheckResults(Clock clock) {
        this.clock = clock;
    }

    public synchronized Entry store(Owner owner, String marketplace, String productType, RowCheckService.Prepared input,
                                   BulkResult result, List<RewriteOption> rewrites) {
        expire();
        entries.values().removeIf(entry -> entry.owner().equals(owner));
        Entry entry = new Entry(UUID.randomUUID(), owner, marketplace, productType, input, result, rewrites,
                clock.instant().plus(TTL));
        if (entries.size() == MAX_RESULTS) {
            entries.remove(entries.keySet().iterator().next());
        }
        entries.put(entry.id(), entry);
        return entry;
    }

    public synchronized Optional<Entry> find(Owner owner, UUID id) {
        expire();
        return Optional.ofNullable(entries.get(id)).filter(entry -> entry.owner().equals(owner));
    }

    synchronized boolean saveRewrites(Owner owner, UUID id, int row, List<RewriteOption> options) {
        Entry entry = find(owner, id).orElse(null);
        if (entry == null) {
            return false;
        }
        List<RewriteOption> merged = new ArrayList<>(entry.rewrites().stream().filter(option -> option.row() != row).toList());
        merged.addAll(options);
        entries.put(id, new Entry(id, owner, entry.marketplace(), entry.productType(), entry.input(), entry.result(), merged, entry.expires()));
        return true;
    }

    public synchronized Optional<FeedbackTarget> target(Owner owner, UUID id, int position) {
        if (position < 0) {
            return Optional.empty();
        }
        return find(owner, id).flatMap(entry -> targets(entry.result()).stream().skip(position).findFirst());
    }

    private static List<FeedbackTarget> targets(BulkResult result) {
        List<FeedbackTarget> targets = new ArrayList<>();
        for (BulkResult.Row row : result.rows()) {
            if (row.detail() == null) {
                continue;
            }
            java.util.stream.Stream.of(row.detail().rules().items(), row.detail().trademark().items(),
                            row.detail().variation().items())
                    .flatMap(List::stream).map(BulkResult.Item::target).filter(java.util.Objects::nonNull).forEach(targets::add);
        }
        return targets;
    }

    @Scheduled(fixedDelay = 30_000)
    public synchronized void expire() {
        Instant now = clock.instant();
        entries.values().removeIf(entry -> !entry.expires().isAfter(now));
    }
}
