package com.thanhdatpb.listingguard.api.workspace.review;

import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Page;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.Marketplace;
import com.thanhdatpb.listingguard.api.workspace.review.ReviewModels.Comment;
import com.thanhdatpb.listingguard.api.workspace.review.ReviewModels.Notice;
import com.thanhdatpb.listingguard.api.workspace.review.ReviewModels.NoticeKind;
import com.thanhdatpb.listingguard.api.workspace.review.ReviewModels.Outcome;
import com.thanhdatpb.listingguard.api.workspace.review.ReviewModels.Preference;
import com.thanhdatpb.listingguard.api.workspace.review.ReviewModels.QueueRow;
import com.thanhdatpb.listingguard.api.workspace.review.ReviewModels.Round;
import com.thanhdatpb.listingguard.api.workspace.review.ReviewModels.RowState;
import com.thanhdatpb.listingguard.api.workspace.review.ReviewModels.Template;
import com.thanhdatpb.listingguard.api.workspace.review.ReviewModels.UnitCounts;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

/**
 * What the review keeps (V69, ADR-072): what each row was approved with, the rounds, the comments, the sentences of a project, what people are told and what they
 * chose about e-mails. Every statement starts from {@code client_id = ?}. The only free text here is what people wrote as a comment or as a sentence of a project;
 * nothing of it is ever written to a log. The status of a listing is not written here: {@link ReviewTransitions} writes it through {@code WorkspaceListings}.
 */
@Repository
@ReviewEnabled
public class ReviewStore {

    private final JdbcTemplate jdbc;
    private final Clock clock;

    public ReviewStore(JdbcTemplate jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    private Timestamp now() {
        return Timestamp.from(clock.instant());
    }

    private static Instant instant(OffsetDateTime time) {
        return time == null ? null : time.toInstant();
    }

    private static UUID[] array(Collection<UUID> ids) {
        return ids.toArray(UUID[]::new);
    }

    // ------------------------------------------------------------------ what was approved

    /** What the review keeps of these listings, by id; a listing of another client or a deleted one is absent. */
    public Map<UUID, RowState> states(UUID clientId, Collection<UUID> ids) {
        Map<UUID, RowState> found = new HashMap<>();
        if (ids.isEmpty()) {
            return found;
        }
        jdbc.query("SELECT id, approved_hash, approved_at, approved_by, added_at, discontinued_at FROM workspace_listing WHERE client_id = ? AND id = ANY (?) "
                + "AND deleted_at IS NULL", (RowCallbackHandler) rs -> found.put(rs.getObject("id", UUID.class), new RowState(rs.getObject("id", UUID.class),
                rs.getString("approved_hash"), instant(rs.getObject("approved_at", OffsetDateTime.class)), rs.getObject("approved_by", UUID.class),
                instant(rs.getObject("added_at", OffsetDateTime.class)), instant(rs.getObject("discontinued_at", OffsetDateTime.class)))), clientId, array(ids));
        return found;
    }

    /** What the page of a set or of a listing reads of its rows in one statement. {@code commented} holds the ids a comment of the unit hangs on. */
    public record PageRows(Map<UUID, com.thanhdatpb.listingguard.api.workspace.WorkspaceListings.Marks> marks, Map<UUID, RowState> states, java.util.Set<UUID> commented) {
    }

    public PageRows pageRows(UUID clientId, Collection<UUID> ids) {
        Map<UUID, com.thanhdatpb.listingguard.api.workspace.WorkspaceListings.Marks> marks = new HashMap<>();
        Map<UUID, RowState> states = new HashMap<>();
        java.util.Set<UUID> commented = new java.util.HashSet<>();
        jdbc.query("SELECT l.id, l.added_at, l.discontinued_at, l.exported_at, l.exported_hash, l.content_hash, l.status, l.approved_hash, l.approved_at, l.approved_by, "
                + "EXISTS (SELECT 1 FROM workspace_review_comment c WHERE c.client_id = l.client_id AND c.root_listing_id = l.id) AS commented FROM workspace_listing l "
                + "WHERE l.client_id = ? AND l.id = ANY (?) AND l.deleted_at IS NULL", (RowCallbackHandler) rs -> {
            UUID id = rs.getObject("id", UUID.class);
            Instant added = instant(rs.getObject("added_at", OffsetDateTime.class));
            Instant stopped = instant(rs.getObject("discontinued_at", OffsetDateTime.class));
            marks.put(id, new com.thanhdatpb.listingguard.api.workspace.WorkspaceListings.Marks(id, added, stopped, instant(rs.getObject("exported_at", OffsetDateTime.class)),
                    rs.getString("exported_hash"), rs.getString("content_hash"),
                    com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ListingStatus.valueOf(rs.getString("status"))));
            states.put(id, new RowState(id, rs.getString("approved_hash"), instant(rs.getObject("approved_at", OffsetDateTime.class)),
                    rs.getObject("approved_by", UUID.class), added, stopped));
            if (rs.getBoolean("commented")) {
                commented.add(id);
            }
        }, clientId, array(ids));
        return new PageRows(marks, states, commented);
    }

    /** Approves a row as it was seen: only while its content is still that content. False when it changed meanwhile or is gone. The version of the row does not move. */
    public boolean approve(UUID clientId, UUID listingId, String seenHash, UUID by) {
        return jdbc.update("UPDATE workspace_listing SET approved_hash = content_hash, approved_at = ?, approved_by = ? WHERE id = ? AND client_id = ? "
                + "AND content_hash = ? AND deleted_at IS NULL", now(), by, listingId, clientId, seenHash) == 1;
    }

    /** Clears the current approval while keeping the review rounds and published history. */
    int revokeApprovals(UUID clientId, UUID accountId, Collection<UUID> ids) {
        return jdbc.update("UPDATE workspace_listing SET approved_hash = NULL, approved_at = NULL, approved_by = NULL "
                        + "WHERE client_id = ? AND account_id = ? AND id = ANY (?) AND approved_hash IS NOT NULL AND deleted_at IS NULL",
                clientId, accountId, array(ids));
    }

    /**
     * For each of these sets (by account and key, as the list by family names them), how many of its rows that are not stopped are approved as they are and how many
     * are not. A set is the row whose SKU is the key and, in an Amazon account, the rows that name it as their parent. One statement.
     */
    public Map<String, UnitCounts> counts(UUID clientId, List<UUID> accountIds, List<String> keys) {
        Map<String, UnitCounts> found = new HashMap<>();
        if (keys.isEmpty()) {
            return found;
        }
        // two branches, each answered by its index (the row of the key, and the rows that name it as their parent): one join with an OR reads the account for each set
        String rows = "SELECT k.account_id, k.fam, l.approved_hash, l.content_hash FROM unnest(?::uuid[], ?::text[]) AS k(account_id, fam) "
                + "JOIN workspace_account a ON a.id = k.account_id AND a.client_id = ? JOIN workspace_listing l ON l.account_id = a.id AND l.client_id = a.client_id "
                + "AND l.deleted_at IS NULL AND l.discontinued_at IS NULL AND ";
        UUID[] accounts = accountIds.toArray(UUID[]::new);
        String[] wanted = keys.toArray(String[]::new);
        jdbc.query("SELECT account_id, fam, count(*) FILTER (WHERE approved_hash = content_hash) AS approved, count(*) FILTER (WHERE approved_hash IS DISTINCT FROM content_hash) "
                + "AS unapproved FROM (" + rows + "l.sku = k.fam UNION ALL " + rows + "l.parent_sku = k.fam AND l.sku <> k.fam AND a.marketplace = 'AMAZON') u GROUP BY account_id, fam",
                (RowCallbackHandler) rs -> found.put(rs.getObject("account_id", UUID.class) + "|" + rs.getString("fam"),
                        new UnitCounts(rs.getInt("approved"), rs.getInt("unapproved"))), accounts, wanted, clientId, accounts, wanted, clientId);
        return found;
    }

    /** One listing id for each set of the accounts of a project (or of one account) that has a row in one of these statuses. */
    public List<UUID> listingsIn(UUID clientId, UUID projectId, UUID accountId, Collection<String> statuses) {
        List<Object> args = new ArrayList<>();
        args.add(clientId);
        args.add(statuses.toArray(String[]::new));
        String where = "";
        if (projectId != null) {
            where += " AND a.project_id = ?";
            args.add(projectId);
        }
        if (accountId != null) {
            where += " AND a.id = ?";
            args.add(accountId);
        }
        return jdbc.query("SELECT DISTINCT ON (l.account_id, COALESCE(l.parent_sku, l.sku)) l.id FROM workspace_listing l JOIN workspace_account a "
                + "ON a.id = l.account_id AND a.client_id = l.client_id WHERE l.client_id = ? AND l.status = ANY (?) AND l.deleted_at IS NULL" + where
                + " ORDER BY l.account_id, COALESCE(l.parent_sku, l.sku), (l.parent_sku IS NOT NULL), l.sku", (rs, n) -> rs.getObject(1, UUID.class), args.toArray());
    }

    // ------------------------------------------------------------------ rounds

    private static final RowMapper<Round> ROUND = (rs, n) -> new Round(rs.getObject("id", UUID.class), rs.getObject("project_id", UUID.class),
            rs.getObject("account_id", UUID.class), rs.getObject("root_listing_id", UUID.class), rs.getString("from_status"),
            rs.getObject("submitted_by", UUID.class), instant(rs.getObject("submitted_at", OffsetDateTime.class)), rs.getInt("rows_new"), rs.getInt("rows_changed"),
            Outcome.valueOf(rs.getString("outcome")), rs.getObject("decided_by", UUID.class), instant(rs.getObject("decided_at", OffsetDateTime.class)),
            rs.getInt("rows_approved"), rs.getInt("comment_count"), rs.getBoolean("bulk"));

    public UUID startRound(UUID clientId, UUID projectId, UUID accountId, UUID rootId, String fromStatus, UUID submittedBy, int rowsNew, int rowsChanged) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO workspace_review (id, client_id, project_id, account_id, root_listing_id, from_status, submitted_by, submitted_at, rows_new, "
                + "rows_changed) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)", id, clientId, projectId, accountId, rootId, fromStatus, submittedBy, now(), rowsNew, rowsChanged);
        return id;
    }

    /** The newest round of a unit, whatever its outcome. */
    public Optional<Round> latest(UUID clientId, UUID rootId) {
        return jdbc.query("SELECT * FROM workspace_review WHERE client_id = ? AND root_listing_id = ? ORDER BY submitted_at DESC, id DESC LIMIT 1", ROUND, clientId,
                rootId).stream().findFirst();
    }

    public Optional<Round> pending(UUID clientId, UUID rootId) {
        return jdbc.query("SELECT * FROM workspace_review WHERE client_id = ? AND root_listing_id = ? AND outcome = 'PENDING'", ROUND, clientId, rootId).stream()
                .findFirst();
    }

    /** Ends a round that waits. False when it does not wait any more. */
    public boolean decide(UUID clientId, UUID roundId, Outcome outcome, UUID by, int rowsApproved, boolean bulk) {
        return jdbc.update("UPDATE workspace_review r SET outcome = ?, decided_by = ?, decided_at = ?, rows_approved = ?, bulk = ?, comment_count = "
                + "(SELECT count(*) FROM workspace_review_comment c WHERE c.client_id = r.client_id AND c.review_id = r.id AND c.reply_to IS NULL) "
                + "WHERE r.id = ? AND r.client_id = ? AND r.outcome = 'PENDING'", outcome.name(), by, now(), rowsApproved, bulk, roundId, clientId) == 1;
    }

    /**
     * The units that wait, the oldest first, of these projects (an empty set: none), narrowed by account, brand and the person who sent them. One statement: the
     * figures of each unit are of its rows now, counted beside the round.
     */
    public Page<QueueRow> queue(UUID clientId, Set<UUID> projectIds, UUID accountId, UUID brandId, UUID submittedBy, int page, int size) {
        if (projectIds.isEmpty()) {
            return new Page<>(List.of(), 0, page, size);
        }
        List<Object> args = new ArrayList<>();
        args.add(clientId);
        StringBuilder where = new StringBuilder("r.client_id = ? AND r.outcome = 'PENDING' AND r.project_id IN (")
                .append(String.join(", ", java.util.Collections.nCopies(projectIds.size(), "?"))).append(')');
        args.addAll(projectIds);
        if (accountId != null) {
            where.append(" AND r.account_id = ?");
            args.add(accountId);
        }
        if (brandId != null) {
            where.append(" AND a.brand_id = ?");
            args.add(brandId);
        }
        if (submittedBy != null) {
            where.append(" AND r.submitted_by = ?");
            args.add(submittedBy);
        }
        String from = " FROM workspace_review r JOIN workspace_listing root ON root.id = r.root_listing_id AND root.client_id = r.client_id AND root.deleted_at IS NULL "
                + "JOIN workspace_account a ON a.id = root.account_id AND a.client_id = root.client_id WHERE " + where;
        List<Object> pageArgs = new ArrayList<>();
        pageArgs.addAll(args);
        pageArgs.add(size);
        pageArgs.add((long) Math.max(0, page) * size);
        long[] total = {0};
        List<QueueRow> rows = jdbc.query("SELECT q.*, m.children, m.rows_new_now, m.rows_changed_now, m.errors, m.warnings, m.dirty, m.fingerprint, "
                + "(SELECT count(*) FROM workspace_review_comment c WHERE c.client_id = q.client_id AND c.root_listing_id = q.root_id AND c.resolved_at IS NULL "
                + "AND c.reply_to IS NULL) AS open_comments FROM (SELECT r.client_id, r.id AS round_id, r.project_id, root.id AS root_id, root.sku, root.title, "
                + "a.id AS account_id, a.name AS account_name, a.marketplace, a.brand, root.owner_account_id, r.submitted_by, r.submitted_at, count(*) OVER () AS total"
                + from + " ORDER BY r.submitted_at, r.id LIMIT ? OFFSET ?) q CROSS JOIN LATERAL (SELECT count(*) FILTER (WHERE x.id <> q.root_id) AS children, "
                + "count(*) FILTER (WHERE u.waits AND x.approved_hash IS NULL) AS rows_new_now, count(*) FILTER (WHERE u.waits AND x.approved_hash IS NOT NULL) AS rows_changed_now, "
                + "COALESCE(sum(au.error_count) FILTER (WHERE u.waits), 0) AS errors, COALESCE(sum(au.warning_count) FILTER (WHERE u.waits), 0) AS warnings, "
                + "count(*) FILTER (WHERE u.waits AND (au.listing_id IS NULL OR au.error_count + au.warning_count + au.new_count > 0)) > 0 AS dirty, "
                + "md5(COALESCE(string_agg(x.id::text || ':' || x.content_hash, ',' ORDER BY x.id::text) FILTER (WHERE u.waits), '')) AS fingerprint "
                + "FROM workspace_listing x CROSS JOIN LATERAL (SELECT x.discontinued_at IS NULL AND x.approved_hash IS DISTINCT FROM x.content_hash AS waits) u "
                + "LEFT JOIN workspace_listing_audit au ON au.listing_id = x.id AND au.client_id = x.client_id "
                + "WHERE x.client_id = q.client_id AND x.account_id = q.account_id AND x.deleted_at IS NULL "
                + "AND (x.id = q.root_id OR (q.marketplace = 'AMAZON' AND x.parent_sku = q.sku))) m ORDER BY q.submitted_at, q.round_id", (rs, n) -> {
            total[0] = rs.getLong("total");
            int openComments = rs.getInt("open_comments");
            return new QueueRow(rs.getObject("round_id", UUID.class), rs.getObject("project_id", UUID.class), rs.getObject("root_id", UUID.class), rs.getString("sku"),
                    rs.getString("title"), rs.getObject("account_id", UUID.class), rs.getString("account_name"), Marketplace.valueOf(rs.getString("marketplace")),
                    rs.getString("brand"), rs.getObject("owner_account_id", UUID.class), rs.getObject("submitted_by", UUID.class),
                    instant(rs.getObject("submitted_at", OffsetDateTime.class)), rs.getInt("children"), rs.getInt("rows_new_now"), rs.getInt("rows_changed_now"),
                    rs.getInt("errors"), rs.getInt("warnings"), rs.getBoolean("dirty") || openComments > 0, openComments, rs.getString("fingerprint"));
        }, pageArgs.toArray());
        if (rows.isEmpty() && page > 0) {
            total[0] = jdbc.queryForObject("SELECT count(*)" + from, Long.class, args.toArray());
        }
        return new Page<>(rows, total[0], Math.max(0, page), size);
    }

    /** The people who sent the units that wait in these projects, for the filter of the queue. */
    public List<UUID> submitters(UUID clientId, Set<UUID> projectIds) {
        if (projectIds.isEmpty()) {
            return List.of();
        }
        List<Object> args = new ArrayList<>();
        args.add(clientId);
        args.addAll(projectIds);
        return jdbc.query("SELECT DISTINCT submitted_by FROM workspace_review WHERE client_id = ? AND outcome = 'PENDING' AND submitted_by IS NOT NULL AND project_id IN ("
                + String.join(", ", java.util.Collections.nCopies(projectIds.size(), "?")) + ")", (rs, n) -> rs.getObject(1, UUID.class), args.toArray());
    }

    /**
     * The root of the unit that waits next after this one in the order of the queue, going round to the oldest; empty when no other waits. "After" is the place of
     * the round in that order, time and then id: two sets can be sent within one tick of the clock, and the time alone would send the reader back and forth between
     * them. One statement.
     */
    public Optional<UUID> next(UUID clientId, Set<UUID> projectIds, UUID rootId, Round after) {
        if (projectIds.isEmpty()) {
            return Optional.empty();
        }
        List<Object> args = new ArrayList<>();
        args.add(after == null ? null : Timestamp.from(after.submittedAt()));
        args.add(after == null ? null : after.id());
        args.add(clientId);
        args.add(rootId);
        args.addAll(projectIds);
        return jdbc.query("SELECT root_listing_id FROM workspace_review r, (SELECT ?::timestamptz AS here, ?::uuid AS here_id) h "
                + "WHERE r.client_id = ? AND r.outcome = 'PENDING' AND r.root_listing_id <> ? AND r.project_id IN ("
                + String.join(", ", java.util.Collections.nCopies(projectIds.size(), "?")) + ") "
                + "ORDER BY (h.here IS NOT NULL AND (r.submitted_at, r.id) < (h.here, h.here_id)), r.submitted_at, r.id LIMIT 1",
                (rs, n) -> rs.getObject(1, UUID.class), args.toArray()).stream().findFirst();
    }

    // ------------------------------------------------------------------ comments

    private static final RowMapper<Comment> COMMENT = (rs, n) -> new Comment(rs.getObject("id", UUID.class), rs.getObject("project_id", UUID.class),
            rs.getObject("root_listing_id", UUID.class), rs.getObject("listing_id", UUID.class), rs.getString("column_key"), rs.getObject("review_id", UUID.class),
            rs.getObject("reply_to", UUID.class), rs.getObject("author_id", UUID.class), rs.getString("body"), rs.getObject("listing_version", Long.class),
            instant(rs.getObject("created_at", OffsetDateTime.class)), instant(rs.getObject("resolved_at", OffsetDateTime.class)), rs.getObject("resolved_by", UUID.class));

    public UUID addComment(UUID clientId, UUID projectId, UUID rootId, UUID listingId, String columnKey, UUID reviewId, UUID replyTo, UUID author, String body,
                           Long listingVersion) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO workspace_review_comment (id, client_id, project_id, root_listing_id, listing_id, column_key, review_id, reply_to, author_id, body, "
                + "listing_version, created_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)", id, clientId, projectId, rootId, listingId, columnKey, reviewId, replyTo,
                author, body, listingVersion, now());
        return id;
    }

    /** Every comment and answer of a unit, the oldest first. */
    public List<Comment> comments(UUID clientId, UUID rootId) {
        return jdbc.query("SELECT * FROM workspace_review_comment WHERE client_id = ? AND root_listing_id = ? ORDER BY created_at, id", COMMENT, clientId, rootId);
    }

    public Optional<Comment> comment(UUID clientId, UUID id) {
        return jdbc.query("SELECT * FROM workspace_review_comment WHERE client_id = ? AND id = ?", COMMENT, clientId, id).stream().findFirst();
    }

    public int openComments(UUID clientId, UUID rootId) {
        return jdbc.queryForObject("SELECT count(*) FROM workspace_review_comment WHERE client_id = ? AND root_listing_id = ? AND resolved_at IS NULL AND reply_to IS NULL",
                Integer.class, clientId, rootId);
    }

    public int openCommentsOfRound(UUID clientId, UUID roundId) {
        return jdbc.queryForObject("SELECT count(*) FROM workspace_review_comment WHERE client_id = ? AND review_id = ? AND resolved_at IS NULL AND reply_to IS NULL",
                Integer.class, clientId, roundId);
    }

    public boolean resolve(UUID clientId, UUID commentId, boolean resolved, UUID by) {
        return jdbc.update("UPDATE workspace_review_comment SET resolved_at = ?, resolved_by = ? WHERE id = ? AND client_id = ? AND reply_to IS NULL",
                resolved ? now() : null, resolved ? by : null, commentId, clientId) == 1;
    }

    /** An approval answers every comment still open on the unit. */
    public int resolveAll(UUID clientId, UUID rootId, UUID by) {
        return jdbc.update("UPDATE workspace_review_comment SET resolved_at = ?, resolved_by = ? WHERE client_id = ? AND root_listing_id = ? AND resolved_at IS NULL "
                + "AND reply_to IS NULL", now(), by, clientId, rootId);
    }

    // ------------------------------------------------------------------ the sentences of a project

    private static final RowMapper<Template> TEMPLATE = (rs, n) -> new Template(rs.getObject("id", UUID.class), rs.getObject("project_id", UUID.class),
            rs.getString("body"), rs.getObject("created_by", UUID.class), instant(rs.getObject("created_at", OffsetDateTime.class)));

    public List<Template> templates(UUID clientId, UUID projectId) {
        return jdbc.query("SELECT * FROM workspace_review_template WHERE client_id = ? AND project_id = ? ORDER BY created_at, id", TEMPLATE, clientId, projectId);
    }

    public Optional<Template> template(UUID clientId, UUID id) {
        return jdbc.query("SELECT * FROM workspace_review_template WHERE client_id = ? AND id = ?", TEMPLATE, clientId, id).stream().findFirst();
    }

    public UUID addTemplate(UUID clientId, UUID projectId, String body, UUID by) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO workspace_review_template (id, client_id, project_id, body, created_by, created_at, updated_at) VALUES (?, ?, ?, ?, ?, ?, ?)",
                id, clientId, projectId, body, by, now(), now());
        return id;
    }

    public boolean updateTemplate(UUID clientId, UUID id, String body) {
        return jdbc.update("UPDATE workspace_review_template SET body = ?, updated_at = ? WHERE id = ? AND client_id = ?", body, now(), id, clientId) == 1;
    }

    public boolean deleteTemplate(UUID clientId, UUID id) {
        return jdbc.update("DELETE FROM workspace_review_template WHERE id = ? AND client_id = ?", id, clientId) == 1;
    }

    // ------------------------------------------------------------------ what people are told

    public void notify(UUID clientId, Collection<UUID> recipients, UUID projectId, UUID rootId, NoticeKind kind, UUID actorId, int rows, int comments) {
        for (UUID recipient : recipients) {
            jdbc.update("INSERT INTO workspace_notification (client_id, recipient_id, project_id, root_listing_id, kind, actor_id, row_count, comment_count, created_at) "
                    + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)", clientId, recipient, projectId, rootId, kind.name(), actorId, rows, comments, now());
        }
    }

    private static final String NOTICE = "SELECT n.id, n.project_id, n.root_listing_id, l.sku, a.name AS account_name, n.kind, n.actor_id, n.row_count, "
            + "n.comment_count, n.created_at, n.read_at FROM workspace_notification n JOIN workspace_listing l ON l.id = n.root_listing_id AND l.client_id = n.client_id "
            + "JOIN workspace_account a ON a.id = l.account_id AND a.client_id = l.client_id ";

    private static final RowMapper<Notice> NOTICE_ROW = (rs, n) -> new Notice(rs.getLong("id"), rs.getObject("project_id", UUID.class),
            rs.getObject("root_listing_id", UUID.class), rs.getString("sku"), rs.getString("account_name"), NoticeKind.valueOf(rs.getString("kind")),
            rs.getObject("actor_id", UUID.class), rs.getInt("row_count"), rs.getInt("comment_count"), instant(rs.getObject("created_at", OffsetDateTime.class)),
            instant(rs.getObject("read_at", OffsetDateTime.class)));

    /** What a person was told in the projects they may see, the newest first. */
    public List<Notice> notices(UUID clientId, UUID person, Set<UUID> projectIds, int limit) {
        if (projectIds.isEmpty()) {
            return List.of();
        }
        List<Object> args = new ArrayList<>();
        args.add(clientId);
        args.add(person);
        args.addAll(projectIds);
        args.add(limit);
        return jdbc.query(NOTICE + "WHERE n.client_id = ? AND n.recipient_id = ? AND n.project_id IN ("
                + String.join(", ", java.util.Collections.nCopies(projectIds.size(), "?")) + ") ORDER BY n.created_at DESC, n.id DESC LIMIT ?", NOTICE_ROW, args.toArray());
    }

    public int markRead(UUID clientId, UUID person) {
        return jdbc.update("UPDATE workspace_notification SET read_at = ? WHERE client_id = ? AND recipient_id = ? AND read_at IS NULL", now(), clientId, person);
    }

    /** A person who has something to be told by e-mail, in one client. */
    public record Unsent(UUID clientId, UUID recipientId) {
    }

    /** The people with something told in the Console and not yet by e-mail, whose oldest is older than {@code before}: the e-mail waits so that it can be one. */
    public List<Unsent> unsent(Instant before) {
        return jdbc.query("SELECT client_id, recipient_id FROM workspace_notification WHERE emailed_at IS NULL GROUP BY client_id, recipient_id "
                + "HAVING min(created_at) <= ?", (rs, n) -> new Unsent(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class)), Timestamp.from(before));
    }

    public List<Notice> unsentOf(UUID clientId, UUID person) {
        return jdbc.query(NOTICE + "WHERE n.client_id = ? AND n.recipient_id = ? AND n.emailed_at IS NULL ORDER BY n.created_at, n.id", NOTICE_ROW, clientId, person);
    }

    /** These notices need no e-mail any more: it was sent, or the person does not want it. */
    public void markEmailed(UUID clientId, Collection<Long> ids) {
        if (!ids.isEmpty()) {
            jdbc.update("UPDATE workspace_notification SET emailed_at = ? WHERE client_id = ? AND id = ANY (?)", now(), clientId, ids.toArray(Long[]::new));
        }
    }

    // ------------------------------------------------------------------ what a person chose

    public Preference preference(UUID clientId, UUID person) {
        return jdbc.query("SELECT email_enabled, daily_digest FROM workspace_review_pref WHERE client_id = ? AND account_id = ?",
                (rs, n) -> new Preference(rs.getBoolean(1), rs.getBoolean(2)), clientId, person).stream().findFirst().orElse(Preference.defaults());
    }

    public void putPreference(UUID clientId, UUID person, Preference preference) {
        jdbc.update("INSERT INTO workspace_review_pref (account_id, client_id, email_enabled, daily_digest, updated_at) VALUES (?, ?, ?, ?, ?) "
                + "ON CONFLICT (account_id) DO UPDATE SET email_enabled = EXCLUDED.email_enabled, daily_digest = EXCLUDED.daily_digest, updated_at = EXCLUDED.updated_at",
                person, clientId, preference.email(), preference.dailyDigest(), now());
    }

    /** The people who asked for the daily summary and did not get it today. */
    public List<Unsent> digestWanted(LocalDate today) {
        return jdbc.query("SELECT client_id, account_id FROM workspace_review_pref WHERE daily_digest AND (digest_sent_on IS NULL OR digest_sent_on < ?)",
                (rs, n) -> new Unsent(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class)), java.sql.Date.valueOf(today));
    }

    public void digestSent(UUID clientId, UUID person, LocalDate today) {
        jdbc.update("UPDATE workspace_review_pref SET digest_sent_on = ? WHERE client_id = ? AND account_id = ?", java.sql.Date.valueOf(today), clientId, person);
    }

    /** How many units wait in each of these projects, and since when the oldest does. */
    public Map<UUID, Waiting> waiting(UUID clientId, Set<UUID> projectIds) {
        Map<UUID, Waiting> found = new LinkedHashMap<>();
        if (projectIds.isEmpty()) {
            return found;
        }
        List<Object> args = new ArrayList<>();
        args.add(clientId);
        args.addAll(projectIds);
        jdbc.query("SELECT project_id, count(*), min(submitted_at) AS oldest FROM workspace_review WHERE client_id = ? AND outcome = 'PENDING' AND project_id IN ("
                + String.join(", ", java.util.Collections.nCopies(projectIds.size(), "?")) + ") GROUP BY project_id", (RowCallbackHandler) rs -> found.put(
                rs.getObject(1, UUID.class), new Waiting(rs.getInt(2), instant(rs.getObject("oldest", OffsetDateTime.class)))), args.toArray());
        return found;
    }

    public record Waiting(int units, Instant oldest) {
    }
}
