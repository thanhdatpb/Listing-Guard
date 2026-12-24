package com.thanhdatpb.listingguard.api.workspace.duplicates;

import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess.Actor;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.SellerAccount;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectAccess;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.Project;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The listings of the same client and marketplace that look like a stored listing (ADR-082 §3.3), for the people who may see them, and one yes-or-no for the
 * ones they may not.
 *
 * <ul>
 *   <li><b>Meaning</b>: the cosine similarity of the stored vectors is at least {@code threshold}; the listing itself and the other members of its own family
 *       (same account, same parent) do not count, and a family of other listings takes one line.</li>
 *   <li><b>Near copy</b>: the title is the same text up to {@code title-similarity} (pg_trgm, the index of V62). It works without a vector, and is put first.</li>
 *   <li><b>Permission</b>: only the accounts of the projects the person may see are listed, with the rules of {@link ProjectAccess}. A listing anywhere else
 *       adds only {@link Result#similarElsewhere()}: no project, no SKU, no number, no score. Counts of the progress are of the listings the person sees.</li>
 *   <li><b>Only stored text</b>: the text of the page being typed is never compared; the question is about the vector of a stored listing.</li>
 * </ul>
 *
 * A listing whose vector is not made yet, or the sidecar being off, is said as such ({@link State}); "nothing found" is never said while the index is not
 * complete. The text of a listing and its vector are never logged.
 */
public class DuplicateFinder {

    /**
     * {@code NOT_ENABLED}: no sidecar, only near copies of the title are looked for. {@code INCOMPLETE}: the vector of this listing or of some listing seen is
     * not made yet. {@code NO_TEXT}: this listing has no title, tag or text on a picture to compare by meaning.
     */
    public enum State {
        NOT_ENABLED, INCOMPLETE, NO_TEXT, COMPARED
    }

    public enum Basis {
        MEANING, TITLE, BOTH
    }

    /**
     * One line. {@code similarity} is the cosine similarity of the vectors and {@code titleSimilarity} the pg_trgm one; each is null when that comparison did not
     * find the listing.
     */
    public record Match(UUID listingId, String sku, String title, UUID accountId, String accountName, UUID projectId, Basis basis, Double similarity,
                        Double titleSimilarity) {
    }

    /**
     * @param indexed the listings the person sees (same marketplace) whose vector is made and current
     * @param total   those that have text to embed
     */
    public record Result(State state, long indexed, long total, List<Match> matches, boolean similarElsewhere) {
    }

    private record Row(UUID id, UUID accountId, String accountName, UUID projectId, String sku, String parentSku, String title, Double meaning, Double title2) {

        String family() {
            return accountId + "/" + (parentSku == null ? sku : parentSku);
        }
    }

    /** From this version of pgvector the filtered search can go on until it has enough rows (hnsw.iterative_scan). */
    private static final int[] ITERATIVE_FROM = {0, 8, 0};
    private static final int RAW_LIMIT_PER_LINE = 20;

    private final JdbcTemplate jdbc;
    private final TransactionTemplate transaction;
    private final WorkspaceAccess access;
    private final DuplicateProperties properties;
    private final DuplicateIndex index;
    private final AtomicReference<Boolean> iterative = new AtomicReference<>();

    /** @param index null while there is no AI sidecar: only the near copies of titles are looked for */
    public DuplicateFinder(JdbcTemplate jdbc, TransactionTemplate transaction, WorkspaceAccess access, DuplicateProperties properties, DuplicateIndex index) {
        this.jdbc = jdbc;
        this.transaction = transaction;
        this.access = access;
        this.properties = properties;
        this.index = index;
    }

    /** Whether contents are compared too, and not titles only. */
    public boolean comparesContents() {
        return index != null;
    }

    /** Empty when the person may not see the listing (the caller answers 404, as for any listing of another project). */
    public Optional<Result> find(Actor actor, UUID listingId) {
        Optional<Listing> found = access.listing(actor, listingId);
        if (found.isEmpty()) {
            return Optional.empty();
        }
        Listing listing = found.get();
        Optional<SellerAccount> account = access.account(actor, listing.accountId());
        if (account.isEmpty()) {
            return Optional.empty();
        }
        String marketplace = account.get().marketplace().name();
        ProjectAccess rules = access.projects();
        // null: the projects are off and the person sees the whole client
        UUID[] visible = rules == null ? null
                : rules.visibleProjects(actor).stream().filter(project -> rules.canView(actor, project.id())).map(Project::id).toArray(UUID[]::new);
        return Optional.of(transaction.execute(status -> search(actor.clientId(), listing, marketplace, visible)));
    }

    private Result search(UUID clientId, Listing listing, String marketplace, UUID[] visible) {
        jdbc.queryForObject("SELECT set_config('pg_trgm.similarity_threshold', ?, true)", String.class, Double.toString(properties.titleSimilarity()));
        String scope = visible == null ? "" : " AND a.project_id = ANY (?)";
        String family = listing.parentSku() == null ? listing.sku() : listing.parentSku();
        List<Row> rows = new ArrayList<>();
        State state = State.NOT_ENABLED;
        long indexed = 0;
        long total = 0;
        String vector = null;
        if (index != null) {
            state = State.INCOMPLETE;
            Source source = source(clientId, listing.id());
            vector = source.vector();
            long[] progress = progress(clientId, marketplace, visible, scope);
            indexed = progress[0];
            total = progress[1];
            if (source.noText()) {
                state = State.NO_TEXT;
            } else if (vector != null) {
                tune();
                rows.addAll(meaning(clientId, listing, family, marketplace, visible, scope, vector));
                if (indexed >= total) {
                    state = State.COMPARED;
                }
            }
        }
        String title = listing.title();
        if (title != null && !title.isBlank()) {
            rows.addAll(nearCopies(clientId, listing, family, marketplace, visible, scope, title));
        }
        return new Result(state, indexed, total, merge(rows), elsewhere(clientId, marketplace, visible, vector, title));
    }

    // ------------------------------------------------------------------ the three questions

    /** @param vector the vector as text; null when there is none, when it is of another model or when the listing changed since it was made */
    private record Source(String vector, boolean noText) {
    }

    private Source source(UUID clientId, UUID listingId) {
        List<Source> found = jdbc.query("SELECT CASE WHEN content_embedding IS NOT NULL AND embedding_model = ? AND embedding_source_hash = content_hash "
                        + "THEN content_embedding::text END, COALESCE(embedding_input_hash = ? AND embedding_source_hash = content_hash, false) "
                        + "FROM workspace_listing WHERE id = ? AND client_id = ? AND deleted_at IS NULL",
                (rs, n) -> new Source(rs.getString(1), rs.getBoolean(2)), index.model(), DuplicateText.EMPTY_HASH, listingId, clientId);
        return found.isEmpty() ? new Source(null, false) : found.get(0);
    }

    /** What the person sees of the index: how many of the listings that have text have a current vector. */
    private long[] progress(UUID clientId, String marketplace, UUID[] visible, String scope) {
        List<Object> args = new ArrayList<>(List.of(index.model(), DuplicateText.EMPTY_HASH, clientId, marketplace));
        if (visible != null) {
            args.add(visible);
        }
        return jdbc.queryForObject("SELECT count(*) FILTER (WHERE l.content_embedding IS NOT NULL AND l.embedding_model = ? AND l.embedding_source_hash = l.content_hash), "
                + "count(*) FILTER (WHERE NOT COALESCE(l.embedding_input_hash = ? AND l.embedding_source_hash = l.content_hash, false)) "
                + "FROM workspace_listing l JOIN workspace_account a ON a.id = l.account_id AND a.client_id = l.client_id "
                + "WHERE l.client_id = ? AND l.deleted_at IS NULL AND a.marketplace = ?" + scope,
                (rs, n) -> new long[]{rs.getLong(1), rs.getLong(2)}, args.toArray());
    }

    private List<Row> meaning(UUID clientId, Listing listing, String family, String marketplace, UUID[] visible, String scope, String vector) {
        List<Object> args = new ArrayList<>();
        args.add(vector);
        args.add(clientId);
        args.add(index.model());
        args.add(marketplace);
        args.add(listing.id());
        args.add(listing.accountId());
        args.add(family);
        args.add(vector);
        args.add(1 - properties.threshold());
        if (visible != null) {
            args.add(visible);
        }
        args.add(vector);
        args.add(properties.limit() * RAW_LIMIT_PER_LINE);
        return jdbc.query("SELECT l.id, l.account_id, a.name, a.project_id, l.sku, l.parent_sku, l.title, 1 - (l.content_embedding <=> ?::vector) AS meaning "
                + "FROM workspace_listing l JOIN workspace_account a ON a.id = l.account_id AND a.client_id = l.client_id "
                + "WHERE l.client_id = ? AND l.deleted_at IS NULL AND l.content_embedding IS NOT NULL AND l.embedding_model = ? AND a.marketplace = ? "
                + "AND l.id <> ? AND NOT (l.account_id = ? AND COALESCE(l.parent_sku, l.sku) = ?) "
                + "AND (l.content_embedding <=> ?::vector) <= ?::double precision" + scope + " ORDER BY l.content_embedding <=> ?::vector LIMIT ?",
                (rs, n) -> new Row(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getString(3), rs.getObject(4, UUID.class), rs.getString(5),
                        rs.getString(6), rs.getString(7), rs.getDouble(8), null), args.toArray());
    }

    private List<Row> nearCopies(UUID clientId, Listing listing, String family, String marketplace, UUID[] visible, String scope, String title) {
        List<Object> args = new ArrayList<>(List.of(title, clientId, marketplace, listing.id(), listing.accountId(), family, title));
        if (visible != null) {
            args.add(visible);
        }
        args.add(properties.limit() * RAW_LIMIT_PER_LINE);
        return jdbc.query("SELECT l.id, l.account_id, a.name, a.project_id, l.sku, l.parent_sku, l.title, similarity(l.title, ?) AS near "
                + "FROM workspace_listing l JOIN workspace_account a ON a.id = l.account_id AND a.client_id = l.client_id "
                + "WHERE l.client_id = ? AND l.deleted_at IS NULL AND a.marketplace = ? AND l.id <> ? "
                + "AND NOT (l.account_id = ? AND COALESCE(l.parent_sku, l.sku) = ?) AND l.title % ?" + scope + " ORDER BY near DESC, l.id LIMIT ?",
                (rs, n) -> new Row(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getString(3), rs.getObject(4, UUID.class), rs.getString(5),
                        rs.getString(6), rs.getString(7), null, rs.getDouble(8)), args.toArray());
    }

    /**
     * Whether a listing the person may not see is as close, by the same two measures, and nothing more. Not asked while the projects are off or when the
     * person sees every project: then there is nowhere else.
     */
    private boolean elsewhere(UUID clientId, String marketplace, UUID[] visible, String vector, String title) {
        if (visible == null || !someProjectIsHidden(clientId, visible)) {
            return false;
        }
        String outside = " AND (a.project_id IS NULL OR NOT (a.project_id = ANY (?)))";
        if (vector != null) {
            tune();
            List<Integer> meaning = jdbc.queryForList("SELECT 1 FROM workspace_listing l JOIN workspace_account a ON a.id = l.account_id AND a.client_id = l.client_id "
                            + "WHERE l.client_id = ? AND l.deleted_at IS NULL AND l.content_embedding IS NOT NULL AND l.embedding_model = ? AND a.marketplace = ? "
                            + "AND (l.content_embedding <=> ?::vector) <= ?::double precision" + outside + " ORDER BY l.content_embedding <=> ?::vector LIMIT 1",
                    Integer.class, clientId, index.model(), marketplace, vector, 1 - properties.threshold(), visible, vector);
            if (!meaning.isEmpty()) {
                return true;
            }
        }
        if (title != null && !title.isBlank()) {
            return !jdbc.queryForList("SELECT 1 FROM workspace_listing l JOIN workspace_account a ON a.id = l.account_id AND a.client_id = l.client_id "
                    + "WHERE l.client_id = ? AND l.deleted_at IS NULL AND a.marketplace = ? AND l.title % ?" + outside + " LIMIT 1",
                    Integer.class, clientId, marketplace, title, visible).isEmpty();
        }
        return false;
    }

    private boolean someProjectIsHidden(UUID clientId, UUID[] visible) {
        // an account without a project is never seen with the projects on, so "hidden" is true whenever the client has any
        Integer hidden = jdbc.queryForObject("SELECT count(*) FROM workspace_account a WHERE a.client_id = ? AND (a.project_id IS NULL OR NOT (a.project_id = ANY (?)))",
                Integer.class, clientId, visible);
        return hidden != null && hidden > 0;
    }

    // ------------------------------------------------------------------ the answer

    /** One line for a family, the near copies first, then by similarity; at most {@code limit} lines. */
    private List<Match> merge(List<Row> rows) {
        Map<UUID, Match> byListing = new LinkedHashMap<>();
        Map<UUID, Row> sources = new LinkedHashMap<>();
        for (Row row : rows) {
            Match before = byListing.get(row.id());
            Double meaning = row.meaning() != null ? row.meaning() : before == null ? null : before.similarity();
            Double near = row.title2() != null ? row.title2() : before == null ? null : before.titleSimilarity();
            Basis basis = meaning != null && near != null ? Basis.BOTH : meaning != null ? Basis.MEANING : Basis.TITLE;
            byListing.put(row.id(), new Match(row.id(), row.sku(), row.title(), row.accountId(), row.accountName(), row.projectId(), basis, meaning, near));
            sources.put(row.id(), row);
        }
        Comparator<Match> order = Comparator.comparing((Match m) -> m.titleSimilarity() == null).thenComparing(m -> -(m.similarity() == null ? 0 : m.similarity()))
                .thenComparing(m -> -(m.titleSimilarity() == null ? 0 : m.titleSimilarity())).thenComparing(Match::listingId);
        Map<String, Match> families = new LinkedHashMap<>();
        byListing.values().stream().sorted(order).forEach(match -> families.putIfAbsent(sources.get(match.listingId()).family(), match));
        return families.values().stream().limit(properties.limit()).toList();
    }

    /**
     * Before the filtered search: with pgvector 0.8 or later the scan goes on until it has the rows the filters keep; before it, the list of candidates of the
     * index is made as long as it can be (and a search for a rare neighbour in a large client can then miss one: docs/ocr-and-embedding-measurement.md).
     */
    private void tune() {
        if (iterative.get() == null) {
            String version = jdbc.queryForObject("SELECT extversion FROM pg_extension WHERE extname = 'vector'", String.class);
            iterative.set(atLeast(version));
        }
        if (iterative.get()) {
            jdbc.execute("SET LOCAL hnsw.iterative_scan = relaxed_order");
            jdbc.execute("SET LOCAL hnsw.max_scan_tuples = 20000");
        } else {
            jdbc.execute("SET LOCAL hnsw.ef_search = 1000");
        }
    }

    static boolean atLeast(String version) {
        String[] parts = version == null ? new String[0] : version.split("\\.");
        for (int i = 0; i < ITERATIVE_FROM.length; i++) {
            int number;
            try {
                number = i < parts.length ? Integer.parseInt(parts[i].replaceAll("\\D.*$", "")) : 0;
            } catch (NumberFormatException e) {
                return false;
            }
            if (number != ITERATIVE_FROM[i]) {
                return number > ITERATIVE_FROM[i];
            }
        }
        return true;
    }
}
