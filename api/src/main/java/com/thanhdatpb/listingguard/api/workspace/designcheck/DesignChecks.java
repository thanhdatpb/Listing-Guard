package com.thanhdatpb.listingguard.api.workspace.designcheck;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.thanhdatpb.listingguard.api.workspace.ListingContent;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess.Actor;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.WorkspaceException;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.Marketplace;
import com.thanhdatpb.listingguard.api.workspace.assets.AssetStore;
import com.thanhdatpb.listingguard.api.workspace.assets.ListingAssets;
import com.thanhdatpb.listingguard.api.workspace.assets.PictureBoxes;
import com.thanhdatpb.listingguard.api.workspace.assets.ReadingQueue;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditContexts;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditModels.NewFinding;
import com.thanhdatpb.listingguard.api.workspace.audit.ListingAuditor;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectAccess;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectAccess.DesignScope;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectPermissions.Grant;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectPermissions.Operation;
import com.thanhdatpb.listingguard.image.SmallPicture;
import com.thanhdatpb.listingguard.image.ocr.ImageText;
import com.thanhdatpb.listingguard.image.upload.UploadedImage;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * "Kiểm thiết kế" (ADR-111): a design picture checked before any listing exists. The picture is kept like the pictures of listings (the same store, limits
 * and reading job of ADR-104); the text read from it and the text the person typed go through the trademark path of a listing's {@code image_ocr} and
 * {@code design_text} ({@link ListingAuditor#checkDesign}), with no matcher of its own. Who sees which check is {@link ProjectAccess#designChecks}: every check
 * of the project for an OWNER, an ADMIN and a LEAD, only one's own for a DESIGNER; a check the person may not see is "not found". Nothing of a picture or of a
 * text is logged, only ids.
 */
public class DesignChecks implements ReadingQueue {

    /** What a check comes to, in the three words of the app: "Cần sửa ngay", "Nên xem", "Ổn". A check that is not complete is never OK. */
    public enum Level {
        FIX, WATCH, OK
    }

    /**
     * A finding as the check keeps it (JSON in {@code findings}): what the trademark path said, for the text typed or read. {@code start} and {@code end}
     * (exclusive) are where the mark stands in that text (ADR-123), null when that is not known, as for a check made before.
     */
    public record Finding(String pack, String ruleId, String level, String source, String field, String mark, String serial, String catalogVersion,
                          UUID watchlistEntry, String tsdrUrl, String message, String suggestion, Integer start, Integer end) {
    }

    /**
     * One design and what was found in it. {@code ocrStatus} is null until the picture was read; {@code ocrBoxes} says where the lines read stand
     * ({@link PictureBoxes}), null for a picture not read or read before ADR-123; {@code complete} is false when the trademark part did not run in full or the
     * picture was not read in full.
     */
    public record Check(UUID id, UUID clientId, UUID projectId, UUID uploadedBy, String name, Marketplace marketplace, String mime, long bytes, int width,
                        int height, String sha256, String ocrStatus, String ocrEngine, String ocrText, String ocrBoxes, String typedText, List<Finding> findings,
                        Level level, boolean complete, Instant checkedAt, Instant createdAt) {

        /** Whether the text on the picture was read in full, but before the places of its lines were kept: it has no marks until it is read again. */
        public boolean readWithoutPlaces() {
            return ImageText.Status.DONE.name().equals(ocrStatus) && ocrBoxes == null;
        }
    }

    /** The bytes of a picture and the type found in them. */
    public record Picture(String mime, byte[] bytes) {
    }

    /** A listing of the project of a check that the person may edit, which the design can be attached to. */
    public record Candidate(UUID listingId, String sku, String accountName, Marketplace marketplace) {
    }

    private static final Logger log = LoggerFactory.getLogger(DesignChecks.class);

    /** The most checks a list shows, newest first. */
    public static final int LIST_LIMIT = 200;
    /** The longest name of a check (V108). */
    public static final int NAME_MAX = 120;
    /** The most listings offered for one SKU. */
    private static final int CANDIDATES_MAX = 20;
    /** The longer side of the small copy of a picture, in pixels: about twice what the list draws, for a sharp screen. */
    static final int SMALL_SIDE = 320;
    /** How many small copies are made at a time (a picture may have 40 million points), and how long a request waits for its turn. */
    private static final int SMALL_AT_A_TIME = 2;
    private static final long SMALL_WAIT_SECONDS = 10;

    private static final TypeReference<List<Finding>> FINDINGS = new TypeReference<>() {
    };

    private static final String COLUMNS = "id, client_id, project_id, uploaded_by, name, marketplace, mime, bytes, width, height, sha256, ocr_status, "
            + "ocr_engine, ocr_text, ocr_boxes::text AS ocr_boxes, typed_text, findings::text AS findings, level, complete, checked_at, created_at";

    private final AssetStore store;
    private final ProjectAccess projects;
    private final WorkspaceAccess access;
    private final ListingAssets assets;
    private final ListingAuditor auditor;
    private final AuditContexts contexts;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;
    private final ObjectMapper mapper;
    private final Clock clock;
    private final Semaphore uploads;
    private final Semaphore smallCopies = new Semaphore(SMALL_AT_A_TIME, true);

    DesignChecks(AssetStore store, ProjectAccess projects, WorkspaceAccess access, ListingAssets assets, ListingAuditor auditor, AuditContexts contexts,
                 JdbcTemplate jdbc, TransactionTemplate transactions, ObjectMapper mapper, Clock clock, int concurrentUploads) {
        this.store = store;
        this.projects = projects;
        this.access = access;
        this.assets = assets;
        this.auditor = auditor;
        this.contexts = contexts;
        this.jdbc = jdbc;
        this.transactions = transactions;
        this.mapper = mapper;
        this.clock = clock;
        this.uploads = new Semaphore(concurrentUploads);
    }

    // ------------------------------------------------------------------ who sees what

    /** The projects in which the person may use the design check, with what they see in each. */
    public List<DesignScope> scopes(Actor actor) {
        return projects.designScopes(actor);
    }

    private Optional<DesignScope> scope(Actor actor, UUID projectId) {
        return projectId == null ? Optional.empty()
                : projects.designScopes(actor).stream().filter(scope -> scope.project().id().equals(projectId)).findFirst();
    }

    private static boolean sees(Actor actor, Grant grant, UUID uploadedBy) {
        return grant == Grant.YES || grant == Grant.OWN && actor.accountId().equals(uploadedBy);
    }

    /**
     * The checks the person sees, newest first, at most {@link #LIST_LIMIT}: of one project, or of every project they may use the check in ({@code projectId}
     * null). One statement.
     */
    public List<Check> list(Actor actor, UUID projectId) {
        List<UUID> all = new ArrayList<>();
        List<UUID> own = new ArrayList<>();
        for (DesignScope scope : projects.designScopes(actor)) {
            if (projectId != null && !projectId.equals(scope.project().id())) {
                continue;
            }
            (scope.grant() == Grant.YES ? all : own).add(scope.project().id());
        }
        if (all.isEmpty() && own.isEmpty()) {
            return List.of();
        }
        List<Object> args = new ArrayList<>();
        args.add(actor.clientId());
        StringBuilder where = new StringBuilder();
        if (!all.isEmpty()) {
            where.append("project_id IN (").append(placeholders(all.size())).append(')');
            args.addAll(all);
        }
        if (!own.isEmpty()) {
            where.append(where.isEmpty() ? "" : " OR ").append("(project_id IN (").append(placeholders(own.size())).append(") AND uploaded_by = ?)");
            args.addAll(own);
            args.add(actor.accountId());
        }
        return jdbc.query("SELECT " + COLUMNS + " FROM workspace_design_check WHERE client_id = ? AND (" + where + ") ORDER BY created_at DESC, id LIMIT "
                + LIST_LIMIT, this::check, args.toArray());
    }

    /** A check the person sees; empty for one of another client, of a project they may not use the check in, or another person's when only theirs are. */
    public Optional<Check> find(Actor actor, UUID id) {
        if (id == null) {
            return Optional.empty();
        }
        return jdbc.query("SELECT " + COLUMNS + " FROM workspace_design_check WHERE client_id = ? AND id = ?", this::check, actor.clientId(), id).stream()
                .findFirst().filter(check -> sees(actor, projects.designChecks(actor, check.projectId()), check.uploadedBy()));
    }

    /** Which of these checks the person sees, as {@link #find}. One statement. */
    public Set<UUID> seen(Actor actor, Collection<UUID> ids) {
        if (ids.isEmpty()) {
            return Set.of();
        }
        List<Object> args = new ArrayList<>();
        args.add(actor.clientId());
        args.addAll(ids);
        Set<UUID> seen = new HashSet<>();
        jdbc.query("SELECT id, project_id, uploaded_by FROM workspace_design_check WHERE client_id = ? AND id IN (" + placeholders(ids.size()) + ")", rs -> {
            if (sees(actor, projects.designChecks(actor, rs.getObject("project_id", UUID.class)), rs.getObject("uploaded_by", UUID.class))) {
                seen.add(rs.getObject("id", UUID.class));
            }
        }, args.toArray());
        return seen;
    }

    private Check visible(Actor actor, UUID id) {
        return find(actor, id).orElseThrow(() -> new DesignCheckException(DesignCheckException.Reason.NOT_FOUND));
    }

    /** Whether the person may check this design again or have it read again: whoever sees it, while its project is on. */
    public boolean canChange(Actor actor, Check check) {
        return scope(actor, check.projectId()).filter(scope -> scope.project().enabled() && sees(actor, scope.grant(), check.uploadedBy())).isPresent();
    }

    /** Whether the person may attach a design to a listing at all: they may edit listings of its project, which a designer never may. */
    public boolean canAttach(Actor actor, Check check) {
        return projects.can(actor, Operation.EDIT, check.projectId(), actor.accountId());
    }

    // ------------------------------------------------------------------ making and checking

    /**
     * Keeps a design and checks it: its picture (PNG or JPEG, within the limits of a listing's picture), the text the person says is printed on it (optional) and
     * the marketplace it is for. The picture is read by the job afterwards, and checked again then; until then the check says the picture was not read.
     *
     * @throws DesignCheckException the project is not one the person may use the check in, is switched off, or what was sent is not acceptable
     */
    public Check create(Actor actor, UUID projectId, String name, Marketplace marketplace, String typedText, byte[] bytes) {
        DesignScope scope = scope(actor, projectId).orElseThrow(() -> new DesignCheckException(DesignCheckException.Reason.NOT_FOUND));
        if (!scope.project().enabled()) {
            throw new DesignCheckException(DesignCheckException.Reason.PROJECT_OFF);
        }
        String kept = name(name);
        String typed;
        try {
            typed = ListingContent.designText(typedText);
        } catch (WorkspaceException e) {
            throw new DesignCheckException(DesignCheckException.Reason.TEXT_TOO_LONG);
        }
        if (bytes == null || bytes.length == 0) {
            throw new DesignCheckException(DesignCheckException.Reason.EMPTY);
        }
        if (bytes.length > UploadedImage.MAX_BYTES) {
            throw new DesignCheckException(DesignCheckException.Reason.TOO_LARGE);
        }
        Marketplace chosen = marketplace == null ? Marketplace.AMAZON : marketplace;
        if (!uploads.tryAcquire()) {
            throw new DesignCheckException(DesignCheckException.Reason.BUSY);
        }
        try {
            UploadedImage image = UploadedImage.inspect(bytes).orElseThrow(() -> new DesignCheckException(DesignCheckException.Reason.NOT_A_PICTURE));
            UUID id = UUID.randomUUID();
            Instant now = clock.instant();
            Verdict verdict = verdict(actor.clientId(), projectId, chosen, typed, id, null, null);
            AssetStore.Key key = new AssetStore.Key(actor.clientId(), projectId, id);
            String sha = sha256(bytes);
            boolean[] written = {false};
            try {
                transactions.executeWithoutResult(tx -> {
                    jdbc.update("INSERT INTO workspace_design_check (id, client_id, project_id, uploaded_by, name, marketplace, storage, object_key, sha256, mime, "
                                    + "bytes, width, height, typed_text, findings, level, complete, checked_at, created_at) "
                                    + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?, ?, ?, ?)", id, actor.clientId(), projectId, actor.accountId(),
                            kept, chosen.name(), store.storage(), key.path(), sha, image.mime(), (long) bytes.length, image.width(), image.height(), typed,
                            json(verdict.findings()), verdict.level().name(), verdict.complete(), Timestamp.from(now), Timestamp.from(now));
                    store.put(key, bytes);
                    written[0] = true;
                });
            } catch (RuntimeException e) {
                // the row did not stay: neither does the object
                if (written[0]) {
                    store.delete(key);
                }
                throw e;
            }
            log.info("Design check {} made in project {} by account {}", id, projectId, actor.accountId());
            return new Check(id, actor.clientId(), projectId, actor.accountId(), kept, chosen, image.mime(), bytes.length, image.width(), image.height(), sha,
                    null, null, null, null, typed, verdict.findings(), verdict.level(), verdict.complete(), now, now);
        } finally {
            uploads.release();
        }
    }

    /** The bytes of the picture of a check the person sees; empty when there is no such check or its object is gone. */
    public Optional<Picture> picture(Actor actor, UUID id) {
        return find(actor, id).flatMap(check -> store.read(new AssetStore.Key(check.clientId(), check.projectId(), check.id()))
                .map(bytes -> new Picture(check.mime(), bytes)));
    }

    private record Whose(AssetStore.Key key, UUID uploadedBy) {
    }

    /**
     * A small copy of the picture of a check the person sees, by the rule of {@link #find}: for the list, which shows many (ADR-123). It is made when it is first
     * asked for, a few at a time, and kept beside the picture. Empty when there is no such check or its object is gone or cannot be drawn.
     *
     * @throws DesignCheckException BUSY when too many others are being made
     */
    public Optional<Picture> small(Actor actor, UUID id) {
        if (id == null) {
            return Optional.empty();
        }
        return jdbc.query("SELECT project_id, uploaded_by FROM workspace_design_check WHERE client_id = ? AND id = ?", (rs, n) -> new Whose(
                        new AssetStore.Key(actor.clientId(), rs.getObject("project_id", UUID.class), id), rs.getObject("uploaded_by", UUID.class)), actor.clientId(), id)
                .stream().findFirst().filter(found -> sees(actor, projects.designChecks(actor, found.key().listingId()), found.uploadedBy()))
                .flatMap(found -> store.readSmall(found.key()).or(() -> makeSmall(found.key()))).map(bytes -> new Picture(SmallPicture.mime(bytes), bytes));
    }

    private Optional<byte[]> makeSmall(AssetStore.Key key) {
        try {
            if (!smallCopies.tryAcquire(SMALL_WAIT_SECONDS, TimeUnit.SECONDS)) {
                throw new DesignCheckException(DesignCheckException.Reason.BUSY);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new DesignCheckException(DesignCheckException.Reason.BUSY);
        }
        try {
            Optional<byte[]> meanwhile = store.readSmall(key);
            if (meanwhile.isPresent()) {
                return meanwhile;
            }
            Optional<byte[]> made = store.read(key).flatMap(picture -> SmallPicture.of(picture, SMALL_SIDE));
            made.ifPresent(bytes -> {
                try {
                    store.putSmall(key, bytes);
                } catch (RuntimeException e) {
                    // it is shown all the same, and made again the next time
                    log.warn("The small copy of design check {} was not kept ({})", key.assetId(), e.getClass().getSimpleName());
                }
            });
            return made;
        } finally {
            smallCopies.release();
        }
    }

    /**
     * Checks a design again with what is read and served now (the catalog, the watchlists and the allowlist may have changed since). A reading that arrives
     * meanwhile wins: its own check is the one kept.
     *
     * @throws DesignCheckException NOT_FOUND for a check the person does not see, FORBIDDEN when its project is switched off
     */
    public Check recheck(Actor actor, UUID id) {
        Check check = visible(actor, id);
        if (!canChange(actor, check)) {
            throw new DesignCheckException(DesignCheckException.Reason.FORBIDDEN);
        }
        Verdict verdict = verdict(check.clientId(), check.projectId(), check.marketplace(), check.typedText(), check.id(), check.ocrStatus(), check.ocrText());
        jdbc.update("UPDATE workspace_design_check SET findings = ?::jsonb, level = ?, complete = ?, checked_at = ? WHERE client_id = ? AND id = ? "
                        + "AND ocr_status IS NOT DISTINCT FROM ? AND ocr_text IS NOT DISTINCT FROM ?", json(verdict.findings()), verdict.level().name(),
                verdict.complete(), Timestamp.from(clock.instant()), check.clientId(), check.id(), check.ocrStatus(), check.ocrText());
        log.info("Design check {} checked again by account {}", id, actor.accountId());
        return visible(actor, id);
    }

    /**
     * Puts a picture that was not read in full (FAILED, INCOMPLETE), held no text (EMPTY) or was read before the places of its lines were kept back in front of the
     * reading job, which reads it and checks the design again. Any other picture read in full, or one still waiting, has nothing to read again.
     *
     * @throws DesignCheckException NOT_FOUND, FORBIDDEN as {@link #recheck}, NOTHING_TO_READ
     */
    public Check readAgain(Actor actor, UUID id) {
        Check check = visible(actor, id);
        if (!canChange(actor, check)) {
            throw new DesignCheckException(DesignCheckException.Reason.FORBIDDEN);
        }
        String status = check.ocrStatus();
        if (status == null || status.equals(ImageText.Status.DONE.name()) && !check.readWithoutPlaces()) {
            throw new DesignCheckException(DesignCheckException.Reason.NOTHING_TO_READ);
        }
        Verdict verdict = verdict(check.clientId(), check.projectId(), check.marketplace(), check.typedText(), check.id(), null, null);
        jdbc.update("UPDATE workspace_design_check SET ocr_status = NULL, ocr_engine = NULL, ocr_text = NULL, ocr_boxes = NULL, findings = ?::jsonb, level = ?, "
                        + "complete = ?, checked_at = ? WHERE client_id = ? AND id = ? AND ocr_status = ? AND ocr_text IS NOT DISTINCT FROM ? "
                        // a reading that arrived meanwhile is newer than what was asked to be read again
                        + "AND ocr_boxes IS NOT DISTINCT FROM ?::jsonb", json(verdict.findings()), verdict.level().name(), verdict.complete(),
                Timestamp.from(clock.instant()), check.clientId(), check.id(), status, check.ocrText(), check.ocrBoxes());
        log.info("Design check {} put back to be read by account {}", id, actor.accountId());
        return visible(actor, id);
    }

    // ------------------------------------------------------------------ attaching to a listing

    /**
     * The listings of the check's project with this SKU (exactly) that the person may edit, at most twenty: where the design can be attached. Empty for a person
     * who may edit no listing of the project, a designer among them.
     *
     * @throws DesignCheckException NOT_FOUND for a check the person does not see
     */
    public List<Candidate> candidates(Actor actor, UUID id, String sku) {
        Check check = visible(actor, id);
        String wanted = sku == null ? "" : sku.strip();
        if (wanted.isEmpty() || wanted.length() > 200 || !canAttach(actor, check)) {
            return List.of();
        }
        // one statement, read through the unique index of (account, SKU)
        return jdbc.query("SELECT l.id, l.sku, l.owner_account_id, a.id AS account_id, a.name, a.marketplace FROM workspace_account a JOIN workspace_listing l "
                                + "ON l.account_id = a.id AND l.client_id = a.client_id WHERE a.client_id = ? AND a.project_id = ? AND l.sku = ? AND l.deleted_at IS NULL "
                                + "ORDER BY lower(a.name), l.id LIMIT " + CANDIDATES_MAX,
                        (rs, n) -> new Row(new Candidate(rs.getObject("id", UUID.class), rs.getString("sku"), rs.getString("name"),
                                Marketplace.valueOf(rs.getString("marketplace"))), rs.getObject("account_id", UUID.class), rs.getObject("owner_account_id", UUID.class)),
                        check.clientId(), check.projectId(), wanted).stream()
                .filter(row -> access.canEdit(actor, row.accountId(), row.owner()))
                .map(Row::candidate).toList();
    }

    private record Row(Candidate candidate, UUID accountId, UUID owner) {
    }

    /**
     * Keeps the picture of a check as a DESIGN picture of a listing of the same project, with what was read on it (ADR-111): the reading is copied, not done
     * again, and the listing is audited by itself afterwards, as after any change of its pictures. The findings of the check are not copied.
     *
     * @throws DesignCheckException NOT_FOUND for a check or a listing the person does not see, FORBIDDEN for a listing they may not edit, OTHER_PROJECT, and
     *                              the refusals of a picture (LISTING_FULL, BUSY, NOT_A_PICTURE)
     */
    public ListingAssets.Attached attach(Actor actor, UUID id, UUID listingId) {
        Check check = visible(actor, id);
        Listing listing = (listingId == null ? Optional.<Listing>empty() : access.listing(actor, listingId)).filter(found -> found.deletedAt() == null)
                .orElseThrow(() -> new DesignCheckException(DesignCheckException.Reason.NOT_FOUND));
        if (!check.projectId().equals(projects.projectOfAccount(actor, listing.accountId()))) {
            throw new DesignCheckException(DesignCheckException.Reason.OTHER_PROJECT);
        }
        byte[] bytes = store.read(new AssetStore.Key(check.clientId(), check.projectId(), check.id()))
                .orElseThrow(() -> new DesignCheckException(DesignCheckException.Reason.NOT_FOUND));
        try {
            ListingAssets.Attached attached = assets.attachDesign(actor, listing.id(), bytes, check.ocrStatus(), check.ocrEngine(), check.ocrText(),
                    check.ocrBoxes());
            log.info("Design check {} attached to listing {} as asset {} by account {}", id, listing.id(), attached.asset().id(), actor.accountId());
            return attached;
        } catch (ListingAssets.AssetException e) {
            throw new DesignCheckException(switch (e.reason()) {
                case NOT_FOUND -> DesignCheckException.Reason.NOT_FOUND;
                case FORBIDDEN -> DesignCheckException.Reason.FORBIDDEN;
                case NOT_A_PICTURE -> DesignCheckException.Reason.NOT_A_PICTURE;
                case TOO_MANY -> DesignCheckException.Reason.LISTING_FULL;
                case BUSY -> DesignCheckException.Reason.BUSY;
            });
        }
    }

    // ------------------------------------------------------------------ the reading job (ADR-104)

    @Override
    public Optional<Waiting> nextUnread() {
        return jdbc.query("SELECT id, created_at FROM workspace_design_check WHERE ocr_status IS NULL ORDER BY created_at, id LIMIT 1",
                (rs, n) -> new Waiting(rs.getObject("id", UUID.class), rs.getTimestamp("created_at").toInstant())).stream().findFirst();
    }

    @Override
    public Optional<byte[]> bytes(UUID id) {
        return jdbc.query("SELECT client_id, project_id FROM workspace_design_check WHERE id = ?",
                        (rs, n) -> new AssetStore.Key(rs.getObject("client_id", UUID.class), rs.getObject("project_id", UUID.class), id), id).stream().findFirst()
                .flatMap(store::read);
    }

    /** Keeps what the job read and checks the design again with it; a check read meanwhile (or removed) is left as it is. */
    @Override
    public void keepRead(UUID id, ImageText.Assembled read) {
        Optional<Check> found = jdbc.query("SELECT " + COLUMNS + " FROM workspace_design_check WHERE id = ? AND ocr_status IS NULL", this::check, id).stream()
                .findFirst();
        if (found.isEmpty()) {
            return;
        }
        Check check = found.get();
        String text = clip(read.text(), ImageText.MAX_CHARS);
        Verdict verdict;
        try {
            verdict = verdict(check.clientId(), check.projectId(), check.marketplace(), check.typedText(), check.id(), read.status().name(), text);
        } catch (RuntimeException e) {
            // the reading is kept all the same, so that the picture does not stand in front of the others; a check that did not run is never OK
            log.warn("Design check {} not checked after its reading ({})", id, e.getClass().getSimpleName());
            verdict = new Verdict(List.of(), Level.WATCH, false);
        }
        int changed = jdbc.update("UPDATE workspace_design_check SET ocr_status = ?, ocr_engine = ?, ocr_text = ?, ocr_boxes = ?::jsonb, findings = ?::jsonb, "
                        + "level = ?, complete = ?, checked_at = ? WHERE client_id = ? AND id = ? AND ocr_status IS NULL", read.status().name(),
                clip(read.engine(), 255), text, PictureBoxes.json(read.boxes()), json(verdict.findings()), verdict.level().name(), verdict.complete(),
                Timestamp.from(clock.instant()), check.clientId(), check.id());
        if (changed > 0) {
            log.info("Reading {} kept for design check {}", read.status(), id);
        }
    }

    // ------------------------------------------------------------------ the verdict

    /** What the trademark path said of a design, and the level it comes to. */
    record Verdict(List<Finding> findings, Level level, boolean complete) {
    }

    private Verdict verdict(UUID clientId, UUID projectId, Marketplace marketplace, String typed, UUID pictureId, String status, String text) {
        ListingAuditor.Env env = auditor.designEnv(clientId, marketplace, contexts.of(clientId, marketplace.name(), projectId));
        ListingAuditor.DesignDraft draft = auditor.checkDesign(env, typed, pictureId, status, text);
        List<Finding> findings = draft.findings().stream().map(DesignChecks::finding).toList();
        return new Verdict(findings, level(draft.findings(), draft.complete()), draft.complete());
    }

    /** FIX for a finding that needs fixing first (error, high), WATCH for a warning or a check that is not complete, OK only for a complete check with neither. */
    static Level level(List<NewFinding> findings, boolean complete) {
        int worst = findings.stream().mapToInt(f -> f.level().weight()).max().orElse(0);
        if (worst >= 3) {
            return Level.FIX;
        }
        return worst == 2 || !complete ? Level.WATCH : Level.OK;
    }

    private static Finding finding(NewFinding f) {
        return new Finding(f.pack(), f.ruleId(), f.level().code(), f.source().name(), f.field(), f.mark(), f.serial(), f.catalogVersion(), f.watchlistEntry(),
                f.tsdrUrl(), f.message(), f.suggestion(), f.spanStart(), f.spanEnd());
    }

    // ------------------------------------------------------------------ rows

    private Check check(ResultSet rs, int n) throws SQLException {
        return new Check(rs.getObject("id", UUID.class), rs.getObject("client_id", UUID.class), rs.getObject("project_id", UUID.class),
                rs.getObject("uploaded_by", UUID.class), rs.getString("name"), Marketplace.valueOf(rs.getString("marketplace")), rs.getString("mime"),
                rs.getLong("bytes"), rs.getInt("width"), rs.getInt("height"), rs.getString("sha256"), rs.getString("ocr_status"), rs.getString("ocr_engine"),
                rs.getString("ocr_text"), rs.getString("ocr_boxes"), rs.getString("typed_text"), findings(rs.getString("findings")),
                Level.valueOf(rs.getString("level")), rs.getBoolean("complete"), rs.getTimestamp("checked_at").toInstant(),
                rs.getTimestamp("created_at").toInstant());
    }

    private List<Finding> findings(String json) {
        try {
            return json == null ? List.of() : List.copyOf(mapper.readValue(json, FINDINGS));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("The findings of a design check could not be read.", e);
        }
    }

    private String json(List<Finding> findings) {
        try {
            return mapper.writeValueAsString(findings);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("The findings of a design check could not be written.", e);
        }
    }

    /** The name as kept: control characters out, spaces stripped, at most {@link #NAME_MAX} characters. */
    static String name(String typed) {
        String name = typed == null ? "" : typed.replaceAll("\\p{Cntrl}", " ").strip();
        if (name.isEmpty()) {
            throw new DesignCheckException(DesignCheckException.Reason.NAME_MISSING);
        }
        if (name.codePointCount(0, name.length()) > NAME_MAX) {
            throw new DesignCheckException(DesignCheckException.Reason.NAME_TOO_LONG);
        }
        return name;
    }

    private static String placeholders(int count) {
        return String.join(", ", Collections.nCopies(count, "?"));
    }

    private static String clip(String text, int max) {
        return text == null || text.length() <= max ? text : text.substring(0, max);
    }

    private static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
