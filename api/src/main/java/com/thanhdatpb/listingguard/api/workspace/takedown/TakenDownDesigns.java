package com.thanhdatpb.listingguard.api.workspace.takedown;

import com.thanhdatpb.listingguard.api.workspace.WorkspaceEvents;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.Marketplace;
import com.thanhdatpb.listingguard.api.workspace.assets.AssetStore;
import com.thanhdatpb.listingguard.image.likeness.PictureHash;
import java.sql.Date;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.Semaphore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * What a marketplace took down, and the pictures that are the same or look like it (ADR-119): a lead marks a listing or a design check, a job gives every kept
 * picture a hash of 64 bits, and a picture of the same client is compared with those that were taken down. The same bytes are the same picture; a hash that
 * differs in few bits, mirrored or not, is a picture that looks like it.
 *
 * <p>It decides no right: a caller has already asked who may see the listing or the check and who may mark it. Every statement is scoped by the client. Nothing
 * of a picture or of a note is logged, only ids.
 */
public class TakenDownDesigns {

    public enum Reason {
        TRADEMARK, COPYRIGHT, LIKENESS, OTHER
    }

    /** What is marked: one listing or one design check. */
    public record Subject(UUID clientId, UUID listingId, UUID designCheckId) {

        public static Subject listing(UUID clientId, UUID listingId) {
            return new Subject(clientId, listingId, null);
        }

        public static Subject design(UUID clientId, UUID designCheckId) {
            return new Subject(clientId, null, designCheckId);
        }

        private String column() {
            return listingId != null ? "listing_id" : "design_check_id";
        }

        private UUID id() {
            return listingId != null ? listingId : designCheckId;
        }
    }

    /** What a lead says happened. */
    public record Report(Reason reason, LocalDate takenDownOn, Marketplace marketplace, String note) {
    }

    /**
     * One row of the history of a listing or a check; {@code undoneAt} is null while it counts. {@code pictures} is how many are compared with. {@code recordedBy}
     * and {@code undoneBy} are the e-mails of these accounts, null when they are gone: the caller shows them only to a person who may see them.
     */
    public record Entry(UUID id, Reason reason, LocalDate takenDownOn, Marketplace marketplace, String note, int pictures, String recordedBy, Instant recordedAt,
                        String undoneBy, Instant undoneAt) {
    }

    /** What saying it came to; everything but DONE wrote nothing. */
    public enum Recording {
        DONE,
        /** no date, or one that has not come yet */
        DATE,
        NOTE_TOO_LONG,
        /** none of the pictures of the listing was chosen and none is its design, or one was chosen that is not of it */
        PICTURES,
        /** the same thing is already said of it */
        ALREADY
    }

    /** What comparing a picture came to. */
    public enum State {
        /** the same bytes as a picture that was taken down */
        SAME,
        /** looks like one */
        NEAR,
        /** neither: compared with all of them */
        CLEAR,
        /** the job has not come to it yet: only the bytes were compared */
        WAITING,
        /** the picture could not be read: only the bytes were compared */
        FAILED
    }

    /** One picture against everything that was taken down; the date and the subject are those of the likest one, for SAME and NEAR. */
    public record Compared(UUID pictureId, State state, LocalDate takenDownOn, UUID listingId, UUID designCheckId) {
        public boolean alike() {
            return state == State.SAME || state == State.NEAR;
        }

        /** Which takedown it is like, told from any other: what a person wrote about one counts for no other. Null when it is like none. */
        public String entry() {
            return !alike() ? null : (listingId != null ? listingId : designCheckId) + " " + takenDownOn;
        }
    }

    private static final Logger log = LoggerFactory.getLogger(TakenDownDesigns.class);

    /** The longest note (V113). */
    public static final int NOTE_MAX = 300;
    /** How often the store may fail on one picture before it is called unreadable. */
    private static final int ATTEMPTS = 3;
    /** How many other copies of a picture are tried when its own bytes are gone. */
    private static final int COPIES = 20;

    /** The pictures that count as taken down, with their hashes; parameters: the version of the hashes, the client. */
    private static final String DOWN = "WITH down AS MATERIALIZED (SELECT t.id, t.taken_down_on, t.listing_id, t.design_check_id, p.sha256, h.hash, h.mirrored "
            + "FROM workspace_takedown t JOIN workspace_takedown_picture p ON p.takedown_id = t.id AND p.client_id = t.client_id "
            + "LEFT JOIN workspace_picture_hash h ON h.client_id = p.client_id AND h.sha256 = p.sha256 AND h.version = ? AND h.status = 'DONE' "
            + "WHERE t.client_id = ? AND t.undoes IS NULL "
            + "AND NOT EXISTS (SELECT 1 FROM workspace_takedown u WHERE u.undoes = t.id AND u.client_id = t.client_id)) ";

    /** In how many bits picture {@code %1$s} differs from the taken-down hash {@code %2$s} or its mirror {@code %3$s}, as {@link PictureHash#distance}. */
    private static final String DISTANCE = "LEAST(bit_count((%1$s # %2$s)::bit(64)), bit_count((%1$s # %3$s)::bit(64)))";

    /** Every picture that is asked about with the likest one that was taken down; no row at all while nothing is. */
    private static final String COMPARE = DOWN + "SELECT m.id, h.status, d.same, d.taken_down_on, d.listing_id, d.design_check_id FROM %1$s m "
            + "LEFT JOIN workspace_picture_hash h ON h.client_id = m.client_id AND h.sha256 = m.sha256 AND h.version = ? "
            + "LEFT JOIN LATERAL (SELECT o.sha256 = m.sha256 AS same, o.taken_down_on, o.listing_id, o.design_check_id FROM down o "
            + "WHERE o.sha256 = m.sha256 OR " + DISTANCE.formatted("h.hash", "o.hash", "o.mirrored") + " <= ? "
            + "ORDER BY o.sha256 = m.sha256 DESC, " + DISTANCE.formatted("h.hash", "o.hash", "o.mirrored") + ", o.taken_down_on DESC, o.id LIMIT 1) d ON TRUE "
            + "WHERE m.client_id = ? AND EXISTS (SELECT 1 FROM down) AND %2$s ORDER BY m.id";

    private static final String LIVE = " JOIN workspace_listing_asset a ON a.client_id = l.client_id AND a.listing_id = l.id AND a.deleted_at IS NULL ";

    /** The listings with a picture that is, or looks like, one of a takedown. */
    private static final String AROUND_TAKEDOWN = "SELECT DISTINCT l.id, l.account_id FROM workspace_listing l" + LIVE
            + "LEFT JOIN workspace_picture_hash h ON h.client_id = a.client_id AND h.sha256 = a.sha256 AND h.version = ? AND h.status = 'DONE' "
            + "JOIN workspace_takedown_picture p ON p.client_id = l.client_id "
            + "LEFT JOIN workspace_picture_hash o ON o.client_id = p.client_id AND o.sha256 = p.sha256 AND o.version = ? AND o.status = 'DONE' "
            + "WHERE l.client_id = ? AND l.deleted_at IS NULL AND p.takedown_id = ? AND (a.sha256 = p.sha256 OR "
            + DISTANCE.formatted("h.hash", "o.hash", "o.mirrored") + " <= ?)";

    /** The listings a new hash says something about: those with that picture when it looks like one taken down, and those that look like it when it was. */
    private static final String AROUND_HASH = DOWN + "SELECT l.id, l.account_id FROM workspace_listing l" + LIVE
            + "WHERE l.client_id = ? AND l.deleted_at IS NULL AND a.sha256 = ? AND EXISTS (SELECT 1 FROM down d WHERE d.sha256 <> a.sha256 AND "
            + DISTANCE.formatted("?::bigint", "d.hash", "d.mirrored") + " <= ?) "
            + "UNION SELECT l.id, l.account_id FROM workspace_listing l" + LIVE
            + "JOIN workspace_picture_hash h ON h.client_id = a.client_id AND h.sha256 = a.sha256 AND h.version = ? AND h.status = 'DONE' "
            + "WHERE l.client_id = ? AND l.deleted_at IS NULL AND EXISTS (SELECT 1 FROM down d WHERE d.sha256 = ?) AND a.sha256 <> ? AND "
            + DISTANCE.formatted("h.hash", "?::bigint", "?::bigint") + " <= ?";

    /** A picture whose bytes failed before is tried again for a copy kept later. */
    private static final String NOT_HASHED = "NOT EXISTS (SELECT 1 FROM workspace_picture_hash h WHERE h.client_id = p.client_id AND h.sha256 = p.sha256 "
            + "AND h.version = ? AND (h.status <> 'FAILED' OR h.hashed_at >= p.created_at)) ORDER BY p.created_at DESC, p.id LIMIT 1)";

    /** The next picture without a hash, of any client: what was taken down first, then the newest, so that a new picture does not wait for the old ones. */
    private static final String NEXT = "SELECT id, client_id, owner, sha256 FROM ("
            + "(SELECT 0 AS turn, p.id, p.client_id, p.owner, p.sha256, p.created_at FROM (SELECT tp.picture_id AS id, tp.client_id, tp.sha256, "
            + "t.recorded_at AS created_at, COALESCE(t.listing_id, c.project_id) AS owner FROM workspace_takedown_picture tp JOIN workspace_takedown t "
            + "ON t.id = tp.takedown_id AND t.client_id = tp.client_id LEFT JOIN workspace_design_check c ON c.id = t.design_check_id "
            + "AND c.client_id = t.client_id) p WHERE " + NOT_HASHED
            + " UNION ALL (SELECT 1, p.id, p.client_id, p.listing_id, p.sha256, p.created_at FROM workspace_listing_asset p JOIN workspace_listing l "
            + "ON l.id = p.listing_id AND l.client_id = p.client_id WHERE p.deleted_at IS NULL AND l.deleted_at IS NULL AND " + NOT_HASHED
            + " UNION ALL (SELECT 1, p.id, p.client_id, p.project_id, p.sha256, p.created_at FROM workspace_design_check p WHERE " + NOT_HASHED
            + ") waiting ORDER BY turn, created_at DESC, id LIMIT 1";

    /**
     * The audit of the listings {@code %1$s} finds does not hold any more: they are "not checked" until they are audited again. Locked in the order of the ids, so
     * that two of these never wait for each other.
     */
    private static final String UNCHECK = "UPDATE workspace_listing t SET readings_hash = encode(sha256(convert_to(COALESCE(t.readings_hash, '') || ' takedown ' || ?, "
            + "'UTF8')), 'hex') FROM (SELECT x.id FROM workspace_listing x WHERE x.client_id = ? AND x.id IN (SELECT found.id FROM (%1$s) found) ORDER BY x.id FOR UPDATE) l "
            + "WHERE t.client_id = ? AND t.id = l.id RETURNING t.id, t.account_id";

    private static final String THESE = "SELECT l.id FROM workspace_listing l WHERE l.id = ANY (?)";

    private final AssetStore store;
    private final int near;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;
    private final ApplicationEventPublisher events;
    private final Clock clock;
    private final Semaphore one = new Semaphore(1);
    /** The pictures the store failed on, and how often; used only by the thread that holds {@link #one}. */
    private final Map<UUID, Integer> failures = new HashMap<>();

    TakenDownDesigns(AssetStore store, TakedownProperties properties, JdbcTemplate jdbc, TransactionTemplate transactions, ApplicationEventPublisher events, Clock clock) {
        this.store = store;
        this.near = properties.nearDistance();
        this.jdbc = jdbc;
        this.transactions = transactions;
        this.events = events;
        this.clock = clock;
    }

    // ------------------------------------------------------------------ marking

    /** What was said of a listing or a check, newest first, with what was taken back. One statement. */
    public List<Entry> history(Subject subject) {
        return jdbc.query("SELECT t.id, t.reason, t.taken_down_on, t.marketplace, t.note, r.email AS recorded_by, t.recorded_at, b.email AS undone_by, "
                        + "u.recorded_at AS undone_at, (SELECT count(*) FROM workspace_takedown_picture p WHERE p.client_id = t.client_id AND p.takedown_id = t.id) AS pictures "
                        + "FROM workspace_takedown t LEFT JOIN workspace_takedown u ON u.undoes = t.id AND u.client_id = t.client_id "
                        + "LEFT JOIN account r ON r.id = t.recorded_by AND r.client_id = t.client_id LEFT JOIN account b ON b.id = u.recorded_by AND b.client_id = t.client_id "
                        + "WHERE t.client_id = ? AND t." + subject.column() + " = ? AND t.undoes IS NULL ORDER BY t.recorded_at DESC, t.id",
                (rs, n) -> new Entry(rs.getObject("id", UUID.class), Reason.valueOf(rs.getString("reason")), rs.getDate("taken_down_on").toLocalDate(),
                        Marketplace.valueOf(rs.getString("marketplace")), rs.getString("note"), rs.getInt("pictures"), rs.getString("recorded_by"),
                        rs.getTimestamp("recorded_at").toInstant(), rs.getString("undone_by"),
                        rs.getTimestamp("undone_at") == null ? null : rs.getTimestamp("undone_at").toInstant()), subject.clientId(), subject.id());
    }

    /**
     * Keeps that a listing or a design check was taken down, with the pictures it had. The listings of the client that hold such a picture are "not checked" from
     * then on; the job has them audited again ({@link #tellNext}), however many they are.
     *
     * @param pictures the pictures of the listing that were taken down; null for its designs. A listing that keeps pictures but no design is {@link
     *                 Recording#PICTURES} without a choice: one of them can be a size chart that many listings use. Not read for a check, which has one picture
     * @param today    the day it is for the person, so that a date that has not come yet is refused
     */
    public Recording record(Subject subject, Report report, Collection<UUID> pictures, UUID accountId, LocalDate today) {
        if (report.takenDownOn() == null || report.takenDownOn().isAfter(today)) {
            return Recording.DATE;
        }
        String note = report.note() == null ? "" : report.note().replaceAll("\\p{Cntrl}", " ").strip();
        if (note.codePointCount(0, note.length()) > NOTE_MAX) {
            return Recording.NOTE_TOO_LONG;
        }
        UUID id = UUID.randomUUID();
        Recording came = transactions.execute(tx -> {
            Recording inserted = insert(id, subject, report, note.isEmpty() ? null : note, pictures, accountId);
            if (inserted == Recording.DONE) {
                uncheck(subject.clientId(), AROUND_TAKEDOWN, aroundTakedown(subject.clientId(), id));
            }
            return inserted;
        });
        if (came == Recording.DONE) {
            log.info("Takedown {} of {} {} recorded by account {}", id, subject.column(), subject.id(), accountId);
        }
        return came;
    }

    private Recording insert(UUID id, Subject subject, Report report, String note, Collection<UUID> chosen, UUID accountId) {
        boolean listing = subject.listingId() != null;
        // one at a time for a client, so that a second click finds the first; no listing is locked before those that are like it
        jdbc.query("SELECT pg_advisory_xact_lock(hashtextextended(?, 0))", (ResultSet rs) -> null, "workspace-takedown:" + subject.clientId());
        if (history(subject).stream().anyMatch(entry -> entry.undoneAt() == null && entry.reason() == report.reason()
                && entry.takenDownOn().equals(report.takenDownOn()) && entry.marketplace() == report.marketplace())) {
            return Recording.ALREADY;
        }
        record Kept(UUID id, String sha256, boolean design) {
        }
        List<Kept> kept = jdbc.query(listing
                        ? "SELECT id, sha256, kind = 'DESIGN' AS design FROM workspace_listing_asset WHERE client_id = ? AND listing_id = ? AND deleted_at IS NULL"
                        : "SELECT id, sha256, TRUE AS design FROM workspace_design_check WHERE client_id = ? AND id = ?",
                (rs, n) -> new Kept(rs.getObject("id", UUID.class), rs.getString("sha256"), rs.getBoolean("design")), subject.clientId(), subject.id());
        boolean said = listing && chosen != null;
        List<Kept> pictures = kept.stream().filter(picture -> said ? chosen.contains(picture.id()) : picture.design()).toList();
        if (said && pictures.size() != Set.copyOf(chosen).size() || pictures.isEmpty() && !kept.isEmpty()) {
            return Recording.PICTURES;
        }
        jdbc.update("INSERT INTO workspace_takedown (id, client_id, listing_id, design_check_id, reason, taken_down_on, marketplace, note, recorded_by, recorded_at) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)", id, subject.clientId(), subject.listingId(), subject.designCheckId(), report.reason().name(),
                Date.valueOf(report.takenDownOn()), report.marketplace().name(), note, accountId, Timestamp.from(clock.instant()));
        jdbc.update("INSERT INTO workspace_takedown_picture (client_id, takedown_id, picture_id, sha256) SELECT ?, ?, p.id, p.sha256 FROM unnest(?::uuid[], ?::text[]) "
                        + "AS p (id, sha256)", subject.clientId(), id, pictures.stream().map(Kept::id).toArray(UUID[]::new),
                pictures.stream().map(Kept::sha256).toArray(String[]::new));
        return Recording.DONE;
    }

    /** Takes back what was said of a listing or a check, by a row of its own; false when there is no such row, or it was taken back already. */
    public boolean undo(Subject subject, UUID takedownId, UUID accountId) {
        boolean undone = Boolean.TRUE.equals(transactions.execute(tx -> {
            int rows = jdbc.update("INSERT INTO workspace_takedown (id, client_id, listing_id, design_check_id, undoes, recorded_by, recorded_at) "
                            + "SELECT ?, client_id, listing_id, design_check_id, id, ?, ? FROM workspace_takedown "
                            + "WHERE client_id = ? AND id = ? AND " + subject.column() + " = ? AND undoes IS NULL ON CONFLICT (undoes) DO NOTHING", UUID.randomUUID(),
                    accountId, Timestamp.from(clock.instant()), subject.clientId(), takedownId, subject.id());
            if (rows > 0) {
                uncheck(subject.clientId(), AROUND_TAKEDOWN, aroundTakedown(subject.clientId(), takedownId));
            }
            return rows > 0;
        }));
        if (undone) {
            log.info("Takedown {} taken back by account {}", takedownId, accountId);
        }
        return undone;
    }

    /**
     * In how many other listings of the client each picture of a listing is used as well, the same file, by the id of the picture: those a takedown of that picture
     * would hold back too. A picture no other listing has is not in the map. One statement.
     */
    public Map<UUID, Integer> elsewhere(UUID clientId, UUID listingId) {
        Map<UUID, Integer> listings = new HashMap<>();
        jdbc.query("SELECT m.id, count(DISTINCT a.listing_id) AS listings FROM workspace_listing_asset m JOIN workspace_listing_asset a ON a.client_id = m.client_id "
                + "AND a.sha256 = m.sha256 AND a.listing_id <> m.listing_id AND a.deleted_at IS NULL JOIN workspace_listing l ON l.id = a.listing_id "
                + "AND l.client_id = a.client_id AND l.deleted_at IS NULL WHERE m.client_id = ? AND m.listing_id = ? AND m.deleted_at IS NULL GROUP BY m.id",
                rs -> {
                    listings.put(rs.getObject("id", UUID.class), rs.getInt("listings"));
                }, clientId, listingId);
        return listings;
    }

    // ------------------------------------------------------------------ comparing

    /** The pictures of a listing against what was taken down; empty while nothing of the client is. One statement. */
    public List<Compared> ofListing(UUID clientId, UUID listingId) {
        return compare("workspace_listing_asset", "m.listing_id = ? AND m.deleted_at IS NULL", clientId, List.of(listingId));
    }

    /** The pictures of design checks against what was taken down, by the id of the check; empty while nothing of the client is. One statement. */
    public Map<UUID, Compared> ofDesignChecks(UUID clientId, Collection<UUID> ids) {
        Map<UUID, Compared> compared = new LinkedHashMap<>();
        if (!ids.isEmpty()) {
            compare("workspace_design_check", "m.id IN (" + String.join(", ", Collections.nCopies(ids.size(), "?")) + ")", clientId, ids)
                    .forEach(one -> compared.put(one.pictureId(), one));
        }
        return compared;
    }

    private List<Compared> compare(String pictures, String which, UUID clientId, Collection<UUID> ids) {
        List<Object> args = new ArrayList<>(List.of(PictureHash.VERSION, clientId, PictureHash.VERSION, near, clientId));
        args.addAll(ids);
        return jdbc.query(COMPARE.formatted(pictures, which), TakenDownDesigns::compared, args.toArray());
    }

    private static Compared compared(ResultSet rs, int n) throws SQLException {
        String status = rs.getString("status");
        Boolean same = rs.getObject("same", Boolean.class);
        State state = same != null ? same ? State.SAME : State.NEAR : status == null ? State.WAITING : status.equals("FAILED") ? State.FAILED : State.CLEAR;
        return new Compared(rs.getObject("id", UUID.class), state, same == null ? null : rs.getDate("taken_down_on").toLocalDate(),
                rs.getObject("listing_id", UUID.class), rs.getObject("design_check_id", UUID.class));
    }

    // ------------------------------------------------------------------ the listings it changes something for

    private record Ref(UUID id, UUID accountId) {
    }

    private Object[] aroundTakedown(UUID clientId, UUID takedownId) {
        return new Object[] {PictureHash.VERSION, PictureHash.VERSION, clientId, takedownId, near};
    }

    private Object[] aroundHash(UUID clientId, String sha256, PictureHash hash) {
        return new Object[] {PictureHash.VERSION, clientId, clientId, sha256, hash.hash(), hash.hash(), near, PictureHash.VERSION, clientId, sha256, sha256,
                hash.hash(), hash.mirrored(), near};
    }

    private static Ref ref(ResultSet rs, int n) throws SQLException {
        return new Ref(rs.getObject("id", UUID.class), rs.getObject("account_id", UUID.class));
    }

    /** Has the listings that {@code around} finds count as not checked, and answers which. One statement. */
    private List<Ref> uncheck(UUID clientId, String around, Object... args) {
        List<Object> all = new ArrayList<>(List.of(UUID.randomUUID().toString(), clientId));
        all.addAll(List.of(args));
        all.add(clientId);
        return jdbc.query(UNCHECK.formatted(around), TakenDownDesigns::ref, all.toArray());
    }

    /** Asks for a new audit of these listings, a run for each shop; it is put in the queue after the commit. */
    private void audit(UUID clientId, UUID accountId, List<Ref> listings) {
        Map<UUID, List<UUID>> byAccount = new TreeMap<>();
        listings.forEach(listing -> byAccount.computeIfAbsent(listing.accountId(), id -> new ArrayList<>()).add(listing.id()));
        byAccount.forEach((account, ids) -> events.publishEvent(new WorkspaceEvents.ListingsChanged(clientId, account, ids, accountId)));
    }

    /** A line of a takedown nobody was told of yet: {@code takedownId} is the one it says or takes back. */
    private record Untold(UUID id, UUID clientId, UUID takedownId, UUID recordedBy) {
    }

    /**
     * Has the listings with a picture like the next takedown (or the next one taken back) audited again; false when there is none, so the job waits. It looks for
     * them after the commit of the takedown, so a picture that was kept at the same moment is found as well.
     */
    public boolean tellNext() {
        return Boolean.TRUE.equals(transactions.execute(tx -> {
            Optional<Untold> next = jdbc.query("SELECT id, client_id, COALESCE(undoes, id) AS takedown_id, recorded_by FROM workspace_takedown WHERE told_at IS NULL "
                            + "ORDER BY recorded_at, id LIMIT 1 FOR UPDATE SKIP LOCKED",
                    (rs, n) -> new Untold(rs.getObject("id", UUID.class), rs.getObject("client_id", UUID.class), rs.getObject("takedown_id", UUID.class),
                            rs.getObject("recorded_by", UUID.class))).stream().findFirst();
            next.ifPresent(line -> {
                List<Ref> around = jdbc.query(AROUND_TAKEDOWN, TakenDownDesigns::ref, aroundTakedown(line.clientId(), line.takedownId()));
                audit(line.clientId(), line.recordedBy(), around);
                jdbc.update("UPDATE workspace_takedown SET told_at = ? WHERE client_id = ? AND id = ?", Timestamp.from(clock.instant()), line.clientId(), line.id());
                log.info("Takedown {}: {} listings are audited again", line.takedownId(), around.size());
            });
            return next.isPresent();
        }));
    }

    // ------------------------------------------------------------------ the job

    /** A picture without a hash: {@code owner} is its listing or the project of its design check, the middle part of its key in the store. */
    private record Waiting(UUID id, UUID clientId, UUID owner, String sha256) {
    }

    private static Waiting waiting(ResultSet rs, int n) throws SQLException {
        return new Waiting(rs.getObject("id", UUID.class), rs.getObject("client_id", UUID.class), rs.getObject("owner", UUID.class), rs.getString("sha256"));
    }

    /** Hashes the next picture that has no hash; false when there is none, so the job waits. One picture at a time in the process. */
    public boolean hashNext() {
        if (!one.tryAcquire()) {
            return false;
        }
        try {
            Optional<Waiting> next = jdbc.query(NEXT, TakenDownDesigns::waiting, PictureHash.VERSION, PictureHash.VERSION, PictureHash.VERSION).stream().findFirst();
            if (next.isEmpty()) {
                return false;
            }
            Waiting picture = next.get();
            Optional<byte[]> bytes;
            try {
                bytes = bytes(picture);
            } catch (RuntimeException e) {
                if (failures.merge(picture.id(), 1, Integer::sum) < ATTEMPTS) {
                    throw e;
                }
                bytes = Optional.empty();
            }
            failures.remove(picture.id());
            keep(picture, bytes.map(PictureHash::of).orElseGet(() -> new PictureHash.Reading(PictureHash.Status.FAILED, null)));
            return true;
        } finally {
            one.release();
        }
    }

    /** The bytes of a picture, or of another copy of it when its own are gone: a picture that was taken down can be removed from its listing. */
    private Optional<byte[]> bytes(Waiting picture) {
        Optional<byte[]> own = read(picture);
        if (own.isPresent()) {
            return own;
        }
        return jdbc.query("SELECT id, client_id, listing_id AS owner, sha256 FROM workspace_listing_asset WHERE client_id = ? AND sha256 = ? AND deleted_at IS NULL "
                        + "UNION ALL SELECT id, client_id, project_id, sha256 FROM workspace_design_check WHERE client_id = ? AND sha256 = ? LIMIT " + COPIES,
                TakenDownDesigns::waiting, picture.clientId(), picture.sha256(), picture.clientId(), picture.sha256()).stream()
                .map(this::read).flatMap(Optional::stream).findFirst();
    }

    private Optional<byte[]> read(Waiting picture) {
        return store.read(new AssetStore.Key(picture.clientId(), picture.owner(), picture.id()));
    }

    /**
     * Keeps a hash and has the listings audited again that it says something about. A picture that was kept by someone else at the same moment saw nothing of the
     * hash and was not seen: the listings are asked for once more after the commit.
     */
    private void keep(Waiting picture, PictureHash.Reading reading) {
        PictureHash hash = reading.hash();
        Set<UUID> told = new HashSet<>();
        transactions.executeWithoutResult(tx -> {
            jdbc.update("INSERT INTO workspace_picture_hash (client_id, sha256, version, status, hash, mirrored, hashed_at) "
                            + "VALUES (?, ?, ?, ?, ?, ?, ?) ON CONFLICT (client_id, sha256) DO UPDATE SET version = EXCLUDED.version, status = EXCLUDED.status, "
                            + "hash = EXCLUDED.hash, mirrored = EXCLUDED.mirrored, hashed_at = EXCLUDED.hashed_at", picture.clientId(), picture.sha256(), PictureHash.VERSION,
                    reading.status().name(), hash == null ? null : hash.hash(), hash == null ? null : hash.mirrored(), Timestamp.from(clock.instant()));
            if (hash != null) {
                List<Ref> found = uncheck(picture.clientId(), AROUND_HASH, aroundHash(picture.clientId(), picture.sha256(), hash));
                found.forEach(listing -> told.add(listing.id()));
                audit(picture.clientId(), null, found);
            }
        });
        if (hash != null) {
            List<Ref> late = jdbc.query(AROUND_HASH, TakenDownDesigns::ref, aroundHash(picture.clientId(), picture.sha256(), hash)).stream()
                    .filter(listing -> !told.contains(listing.id())).toList();
            if (!late.isEmpty()) {
                Object ids = late.stream().map(Ref::id).toArray(UUID[]::new);
                transactions.executeWithoutResult(tx -> audit(picture.clientId(), null, uncheck(picture.clientId(), THESE, ids)));
            }
        }
        log.info("Picture {} hashed: {}", picture.id(), reading.status());
    }
}
