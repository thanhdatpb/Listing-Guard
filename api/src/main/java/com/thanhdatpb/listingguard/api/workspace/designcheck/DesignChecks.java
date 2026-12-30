package com.thanhdatpb.listingguard.api.workspace.designcheck;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.thanhdatpb.listingguard.api.trademark.TrademarkCheckService;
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
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.Project;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectPermissions.Grant;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectPermissions.Operation;
import com.thanhdatpb.listingguard.image.SmallPicture;
import com.thanhdatpb.listingguard.image.ocr.ImageText;
import com.thanhdatpb.listingguard.image.upload.UploadedImage;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * "Kiểm thiết kế" (ADR-111): a design picture checked before any listing exists. The picture is kept like the pictures of listings (the same store, limits
 * and reading job of ADR-104); the text read from it and the text the person typed go through the trademark path of a listing's {@code image_ocr} and
 * {@code design_text} ({@link ListingAuditor#checkDesign}), with no matcher of its own. Who sees which check is {@link ProjectAccess#designChecks}: every check
 * of the project for an OWNER, an ADMIN and a LEAD, only one's own for a DESIGNER; and a SELLER sees the ones that are with them (ADR-124,
 * {@link DesignHandoffs}). A check the person may not see is "not found". Nothing of a picture or of a text is logged, only ids.
 *
 * <p>A design has versions (ADR-124): "Bản 1" is the first check, a changed picture is a check of its own that names the first one. The lists show the newest;
 * the older ones stay as they were and are only read.
 */
public class DesignChecks implements ReadingQueue {

    /** What a check comes to, in the three words of the app: "Cần sửa ngay", "Nên xem", "Ổn". A check that is not complete is never OK. */
    public enum Level {
        FIX, WATCH, OK
    }

    /**
     * A finding as the check keeps it (JSON in {@code findings}): what the trademark path said, for the text typed or read. {@code start} and {@code end}
     * (exclusive) are where the mark stands in that text (ADR-123), null when that is not known, as for a check made before. {@code about} is the number the row
     * that counts the information findings speaks of (ADR-130), null for any other.
     */
    public record Finding(String pack, String ruleId, String level, String source, String field, String mark, String serial, String catalogVersion,
                          UUID watchlistEntry, String tsdrUrl, String message, String suggestion, Integer start, Integer end, String about) {
    }

    /** Which version of a design a check is: {@code designId} is the id of its first version, that of the check itself for "Bản 1". */
    public record Version(UUID designId, int number, boolean newest) {
    }

    /** Where a version stands with a seller (ADR-124): given and not used yet, kept in a listing, given back with a note, or taken back. */
    public enum Handed {
        GIVEN, USED, RETURNED, TAKEN_BACK;

        /** Whether the seller has it: they see it, and nobody changes it. */
        public boolean away() {
            return this == GIVEN || this == USED;
        }
    }

    /** How a version stands with a seller, with whom ({@code sellerId}, null when that account is gone) and since when. */
    public record Handoff(Handed state, UUID sellerId, Instant at) {
    }

    /**
     * One design, in one of its versions, and what was found in it. {@code ocrStatus} is null until the picture was read; {@code ocrBoxes} says where the lines
     * read stand ({@link PictureBoxes}), null for a picture not read or read before ADR-123. {@code trademarkRan} says whether the trademark part ran in full over
     * the texts there are, null for a check made before ADR-124; {@code complete} is false when it did not, or when the picture was not read in full.
     * {@code handoff} is null for a version that was never given to a seller. {@code products} are the products the person named for the design (ADR-134),
     * product types of the ruleset, empty for none. {@code compared} is what the findings were found with, null for a check made before that was kept.
     */
    public record Check(UUID id, UUID clientId, UUID projectId, UUID uploadedBy, String name, Marketplace marketplace, String mime, long bytes, int width,
                        int height, String sha256, String ocrStatus, String ocrEngine, String ocrText, String ocrBoxes, String typedText, List<String> products,
                        List<Finding> findings,
                        Level level, Boolean trademarkRan, boolean complete, Version version, Handoff handoff, Instant checkedAt, Instant createdAt,
                        Fingerprint compared) {

        public Check {
            // Older rows may have been saved as complete even when OCR returned no confident text.
            if (!ImageText.hasConfidentText(ocrStatus, ocrText)) {
                complete = false;
                if (level == Level.OK) {
                    level = Level.WATCH;
                }
            }
        }

        /** Whether the text on the picture was read, but before the places of its lines were kept. */
        public boolean readWithoutPlaces() {
            return ImageText.Status.DONE.name().equals(ocrStatus) && ocrBoxes == null;
        }

        /** Whether OCR returned usable text for the design check. An empty reading needs human confirmation. */
        public boolean readFull() {
            return ImageText.hasConfidentText(ocrStatus, ocrText);
        }

        public boolean mayReadAgain() {
            return ocrStatus != null && (!readFull() || readWithoutPlaces());
        }

        /** How this version stands with a seller, null when it was never given to one. */
        public Handed handed() {
            return handoff == null ? null : handoff.state();
        }

        /** Whether a seller has this version now. */
        public boolean away() {
            return handoff != null && handoff.state().away();
        }

        /** Whether this person is the seller who has it now. */
        public boolean with(UUID accountId) {
            return away() && accountId.equals(handoff.sellerId());
        }
    }

    /** What a design is compared with: the trademark catalog (null when none is served) and the trademark ruleset. */
    public record Fingerprint(String catalogVersion, String rulesetVersion) {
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
            + "ocr_engine, ocr_text, ocr_boxes::text AS ocr_boxes, typed_text, products, findings::text AS findings, level, trademark_ran, complete, design_id, version, "
            + "newest, handoff, given_to, handoff_at, checked_at, created_at, catalog_version, ruleset_version";
    /** A version that is with a seller now, in a statement. */
    private static final String AWAY = "handoff IN ('GIVEN', 'USED')";

    private final AssetStore store;
    private final ProjectAccess projects;
    private final WorkspaceAccess access;
    private final ListingAssets assets;
    private final ListingAuditor auditor;
    private final AuditContexts contexts;
    private final TrademarkCheckService trademarks;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;
    private final ObjectMapper mapper;
    private final Clock clock;
    private final DesignSteps steps;
    private final Semaphore uploads;
    private final Semaphore smallCopies = new Semaphore(SMALL_AT_A_TIME, true);

    DesignChecks(AssetStore store, ProjectAccess projects, WorkspaceAccess access, ListingAssets assets, ListingAuditor auditor, AuditContexts contexts,
                 TrademarkCheckService trademarks, JdbcTemplate jdbc, TransactionTemplate transactions, ObjectMapper mapper, Clock clock, DesignSteps steps,
                 int concurrentUploads) {
        this.trademarks = trademarks;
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
        this.steps = steps;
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

    /** Whether the person works on this design: it is one of the project's for them, or their own. */
    private static boolean works(Actor actor, Grant grant, UUID uploadedBy) {
        return grant == Grant.YES || grant == Grant.OWN && actor.accountId().equals(uploadedBy);
    }

    /** Who sees a version: whoever works on the design, and the seller who has this version now, while they are a seller of the project. */
    private boolean sees(Actor actor, UUID projectId, UUID uploadedBy, Handoff handoff) {
        return works(actor, projects.designChecks(actor, projectId), uploadedBy)
                || handoff != null && handoff.state().away() && actor.accountId().equals(handoff.sellerId()) && projects.receivesDesigns(actor, projectId);
    }

    /** Whether the person works on this design (a designer, a lead, an owner, an admin), and not only sees it because it was given to them. */
    public boolean works(Actor actor, Check check) {
        return works(actor, projects.designChecks(actor, check.projectId()), check.uploadedBy());
    }

    /** The projects in which designs may be given to the person. */
    public List<Project> receiving(Actor actor) {
        return projects.receivingProjects(actor);
    }

    /**
     * What the person sees, at most {@link #LIST_LIMIT}: the newest version of the designs they work on, by the day it was sent, and the versions that are with them
     * as a seller, by the day they were given; the latest first. Of one project, or of every project ({@code projectId} null). One statement.
     */
    public List<Check> list(Actor actor, UUID projectId) {
        List<UUID> all = new ArrayList<>();
        List<UUID> own = new ArrayList<>();
        for (DesignScope scope : projects.designScopes(actor)) {
            if (projectId == null || projectId.equals(scope.project().id())) {
                (scope.grant() == Grant.YES ? all : own).add(scope.project().id());
            }
        }
        List<UUID> receiving = projects.receivingProjects(actor).stream().map(Project::id).filter(id -> projectId == null || projectId.equals(id)).toList();
        List<Object> args = new ArrayList<>(List.of(actor.clientId()));
        List<String> where = new ArrayList<>();
        if (!all.isEmpty()) {
            where.add("newest AND project_id IN (" + placeholders(all.size()) + ")");
            args.addAll(all);
        }
        if (!own.isEmpty()) {
            where.add("newest AND project_id IN (" + placeholders(own.size()) + ") AND uploaded_by = ?");
            args.addAll(own);
            args.add(actor.accountId());
        }
        if (!receiving.isEmpty()) {
            where.add(AWAY + " AND project_id IN (" + placeholders(receiving.size()) + ") AND given_to = ?");
            args.addAll(receiving);
            args.add(actor.accountId());
        }
        if (where.isEmpty()) {
            return List.of();
        }
        args.add(actor.accountId());
        return jdbc.query("SELECT " + COLUMNS + " FROM workspace_design_check WHERE client_id = ? AND ((" + String.join(") OR (", where) + ")) "
                + "ORDER BY CASE WHEN " + AWAY + " AND given_to = ? THEN handoff_at ELSE created_at END DESC, id LIMIT " + LIST_LIMIT, this::check, args.toArray());
    }

    /**
     * A check the person sees; empty for one of another client, of a project they may not use the check in, another person's when only theirs are, or one that is not
     * with them.
     */
    public Optional<Check> find(Actor actor, UUID id) {
        if (id == null) {
            return Optional.empty();
        }
        return jdbc.query("SELECT " + COLUMNS + " FROM workspace_design_check WHERE client_id = ? AND id = ?", this::check, actor.clientId(), id).stream()
                .findFirst().filter(check -> sees(actor, check.projectId(), check.uploadedBy(), check.handoff()));
    }

    /**
     * The latest designs that were given to the person as a seller and are not used yet, at most {@code limit}, of the projects that are on: in the others nothing can
     * be done with one. One statement.
     */
    public List<Check> given(Actor actor, int limit) {
        List<UUID> receiving = projects.receivingProjects(actor).stream().filter(Project::enabled).map(Project::id).toList();
        if (receiving.isEmpty()) {
            return List.of();
        }
        List<Object> args = new ArrayList<>(List.of(actor.clientId(), actor.accountId()));
        args.addAll(receiving);
        return jdbc.query("SELECT " + COLUMNS + " FROM workspace_design_check WHERE client_id = ? AND given_to = ? AND handoff = 'GIVEN' AND project_id IN ("
                + placeholders(receiving.size()) + ") ORDER BY handoff_at DESC, id LIMIT " + limit, this::check, args.toArray());
    }

    /** One version of a design, for the line that leads to the others. */
    public record Sibling(UUID id, int number, boolean newest, UUID uploadedBy, Handoff handoff, Instant createdAt) {
    }

    /** The versions of the design of a check the person sees, the newest first: every one for whoever works on it, only those that are with a seller for that one. */
    public List<Sibling> versions(Actor actor, Check check) {
        return jdbc.query("SELECT id, version, newest, uploaded_by, handoff, given_to, handoff_at, created_at FROM workspace_design_check WHERE client_id = ? "
                        + "AND (id = ? OR design_id = ?) ORDER BY version DESC", (rs, n) -> new Sibling(rs.getObject("id", UUID.class), rs.getInt("version"),
                        rs.getBoolean("newest"), rs.getObject("uploaded_by", UUID.class), handoff(rs), rs.getTimestamp("created_at").toInstant()),
                check.clientId(), check.version().designId(), check.version().designId()).stream()
                .filter(sibling -> sees(actor, check.projectId(), sibling.uploadedBy(), sibling.handoff())).toList();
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
        jdbc.query("SELECT id, project_id, uploaded_by, handoff, given_to, handoff_at FROM workspace_design_check WHERE client_id = ? AND id IN ("
                + placeholders(ids.size()) + ")", rs -> {
            if (sees(actor, rs.getObject("project_id", UUID.class), rs.getObject("uploaded_by", UUID.class), handoff(rs))) {
                seen.add(rs.getObject("id", UUID.class));
            }
        }, args.toArray());
        return seen;
    }

    Check visible(Actor actor, UUID id) {
        return find(actor, id).orElseThrow(() -> new DesignCheckException(DesignCheckException.Reason.NOT_FOUND));
    }

    /** Whether the person works on this design and its project is on. */
    boolean open(Actor actor, Check check) {
        return scope(actor, check.projectId()).filter(scope -> scope.project().enabled() && works(actor, scope.grant(), check.uploadedBy())).isPresent();
    }

    /**
     * Whether the person may check this design again, have it read again, answer about it or say why something stays: whoever works on it, while its project is on.
     * An older version, and one a seller has, are only read (ADR-124).
     */
    public boolean canChange(Actor actor, Check check) {
        return check.version().newest() && !check.away() && open(actor, check);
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
        return create(actor, projectId, name, marketplace, typedText, List.of(), bytes);
    }

    /**
     * The same for a design whose products the person named (ADR-134): its texts are checked with their Nice classes, in this check and in every later one of this
     * design and of its next versions.
     *
     * @param products product types of the ruleset ({@link #productChoices}); any other is left out
     */
    public Check create(Actor actor, UUID projectId, String name, Marketplace marketplace, String typedText, Collection<String> products, byte[] bytes) {
        DesignScope scope = scope(actor, projectId).orElseThrow(() -> new DesignCheckException(DesignCheckException.Reason.NOT_FOUND));
        if (!scope.project().enabled()) {
            throw new DesignCheckException(DesignCheckException.Reason.PROJECT_OFF);
        }
        return keep(actor, new Draft(projectId, actor.accountId(), name(name), marketplace == null ? Marketplace.AMAZON : marketplace, typed(typedText),
                known(products), null), bytes);
    }

    /** The products a person may name for a design, with their Nice classes, in the ruleset's order; empty while the classes of a product change nothing. */
    public Map<String, List<Integer>> productChoices() {
        return trademarks.designProducts();
    }

    /** Those of these names that are products of the served ruleset, in its order. */
    private List<String> known(Collection<String> products) {
        return products == null ? List.of() : productChoices().keySet().stream().filter(products::contains).toList();
    }

    /**
     * Keeps a changed picture as the next version of a design and checks it (ADR-124). The name, the marketplace and the person the design belongs to stay those of
     * the first version, whoever sends it. The older version stays as it is; the new one starts with nothing answered, no reason written and given to nobody.
     *
     * @param before the version it follows, as the person sees it ({@link #find})
     * @throws DesignCheckException FORBIDDEN when they only have it as a seller or its project is off, NOT_NEWEST, WITH_SELLER while a seller has it and did not use
     *                              it, NOT_FOUND when it went meanwhile, and the refusals of {@link #create}
     */
    public Check revise(Actor actor, Check before, String typedText, byte[] bytes) {
        if (!open(actor, before)) {
            throw new DesignCheckException(DesignCheckException.Reason.FORBIDDEN);
        }
        revisable(before);
        return keep(actor, new Draft(before.projectId(), before.uploadedBy(), before.name(), before.marketplace(), typed(typedText), before.products(), before),
                bytes);
    }

    /** Whether the person may send the next version of this design now. */
    public boolean canRevise(Actor actor, Check check) {
        return check.version().newest() && check.handed() != Handed.GIVEN && open(actor, check);
    }

    private static void revisable(Check check) {
        if (!check.version().newest()) {
            throw new DesignCheckException(DesignCheckException.Reason.NOT_NEWEST);
        }
        if (check.handed() == Handed.GIVEN) {
            throw new DesignCheckException(DesignCheckException.Reason.WITH_SELLER);
        }
    }

    static String typed(String typedText) {
        try {
            return ListingContent.designText(typedText);
        } catch (WorkspaceException e) {
            throw new DesignCheckException(DesignCheckException.Reason.TEXT_TOO_LONG);
        }
    }

    /** What a picture is kept as; {@code before} is the version it follows, null for the first one. */
    private record Draft(UUID projectId, UUID uploadedBy, String name, Marketplace marketplace, String typed, List<String> products, Check before) {
    }

    private Check keep(Actor actor, Draft draft, byte[] bytes) {
        if (bytes == null || bytes.length == 0) {
            throw new DesignCheckException(DesignCheckException.Reason.EMPTY);
        }
        if (bytes.length > UploadedImage.MAX_BYTES) {
            throw new DesignCheckException(DesignCheckException.Reason.TOO_LARGE);
        }
        if (!uploads.tryAcquire()) {
            throw new DesignCheckException(DesignCheckException.Reason.BUSY);
        }
        try {
            UploadedImage image = UploadedImage.inspect(bytes).orElseThrow(() -> new DesignCheckException(DesignCheckException.Reason.NOT_A_PICTURE));
            UUID id = UUID.randomUUID();
            Instant now = clock.instant();
            Verdict verdict = verdict(actor.clientId(), draft.projectId(), draft.marketplace(), draft.typed(), draft.products(), id, null, null);
            AssetStore.Key key = new AssetStore.Key(actor.clientId(), draft.projectId(), id);
            String sha = AssetStore.sha256(bytes);
            Version version = draft.before() == null ? new Version(id, 1, true)
                    : new Version(draft.before().version().designId(), draft.before().version().number() + 1, true);
            Check made = new Check(id, actor.clientId(), draft.projectId(), draft.uploadedBy(), draft.name(), draft.marketplace(), image.mime(), bytes.length,
                    image.width(), image.height(), sha, null, null, null, null, draft.typed(), draft.products(), verdict.findings(), verdict.level(),
                    verdict.trademarkRan(), verdict.complete(), version, null, now, now, verdict.compared());
            boolean[] written = {false};
            try {
                transactions.executeWithoutResult(tx -> {
                    if (draft.before() != null) {
                        lock(draft.before());
                        // somebody else may have sent the next version, or given this one, in the meantime
                        revisable(find(actor, draft.before().id()).orElseThrow(() -> new DesignCheckException(DesignCheckException.Reason.NOT_FOUND)));
                        jdbc.update("UPDATE workspace_design_check SET newest = FALSE WHERE client_id = ? AND id = ?", actor.clientId(), draft.before().id());
                    }
                    jdbc.update("INSERT INTO workspace_design_check (id, client_id, project_id, uploaded_by, name, marketplace, storage, object_key, sha256, mime, "
                                    + "bytes, width, height, typed_text, products, findings, level, trademark_ran, complete, design_id, version, checked_at, created_at, "
                                    + "catalog_version, ruleset_version) "
                                    + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?, ?, ?, ?, ?, ?, ?, ?, ?)", id, made.clientId(), made.projectId(),
                            made.uploadedBy(), made.name(), made.marketplace().name(), store.storage(), key.path(), sha, made.mime(), made.bytes(), made.width(),
                            made.height(), made.typedText(), made.products().isEmpty() ? null : String.join(",", made.products()), json(verdict.findings()),
                            verdict.level().name(), verdict.trademarkRan(), verdict.complete(),
                            draft.before() == null ? null : version.designId(), version.number(), Timestamp.from(now), Timestamp.from(now),
                            verdict.compared().catalogVersion(), verdict.compared().rulesetVersion());
                    if (draft.before() != null) {
                        steps.add(made, DesignSteps.Kind.VERSION, actor.accountId(), null, null, null, null);
                    }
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
            log.info("Design check {} made in project {} by account {}, version {}", id, made.projectId(), actor.accountId(), version.number());
            return made;
        } finally {
            uploads.release();
        }
    }

    /**
     * Holds the design until the end of the transaction, by its first version, and this version with it: one person at a time sends a version of it, gives it, takes it
     * back or uses it, and no check of this version is written in the meantime.
     */
    private void lock(Check check) {
        jdbc.queryForList("SELECT id FROM workspace_design_check WHERE client_id = ? AND id IN (?, ?) ORDER BY id FOR UPDATE", UUID.class, check.clientId(),
                check.version().designId(), check.id());
    }

    /**
     * Does something with a check the person sees while nobody else can do anything with its design.
     *
     * @param act decides by the check as it is then, which may not be what the person saw before the wait
     * @throws DesignCheckException NOT_FOUND when they see it no more
     */
    <T> T hold(Actor actor, Check seen, Function<Check, T> act) {
        return transactions.execute(tx -> {
            lock(seen);
            return act.apply(visible(actor, seen.id()));
        });
    }

    /**
     * {@link #hold} for what changes a design or what is known of it: nobody does that while a seller has it, so it is asked again once the design is held.
     *
     * @throws DesignCheckException NOT_FOUND, FORBIDDEN as {@link #recheck}
     */
    public <T> T change(Actor actor, Check seen, Function<Check, T> act) {
        return hold(actor, seen, check -> {
            if (!canChange(actor, check)) {
                throw new DesignCheckException(DesignCheckException.Reason.FORBIDDEN);
            }
            return act.apply(check);
        });
    }

    /** The bytes of the picture of a check the person sees; empty when there is no such check or its object is gone. */
    public Optional<Picture> picture(Actor actor, UUID id) {
        return find(actor, id).flatMap(check -> store.read(new AssetStore.Key(check.clientId(), check.projectId(), check.id()), check.sha256())
                .map(bytes -> new Picture(check.mime(), bytes)));
    }

    private record Whose(AssetStore.Key key, UUID uploadedBy, Handoff handoff) {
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
        return jdbc.query("SELECT project_id, uploaded_by, handoff, given_to, handoff_at FROM workspace_design_check WHERE client_id = ? AND id = ?",
                        (rs, n) -> new Whose(new AssetStore.Key(actor.clientId(), rs.getObject("project_id", UUID.class), id),
                                rs.getObject("uploaded_by", UUID.class), handoff(rs)), actor.clientId(), id)
                .stream().findFirst().filter(found -> sees(actor, found.key().listingId(), found.uploadedBy(), found.handoff()))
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
        checkAgain(check, check.typedText());
        log.info("Design check {} checked again by account {}", id, actor.accountId());
        return visible(actor, id);
    }

    /**
     * Checks a version with what is served now and with this text as the one typed. Nothing is written when it was read again, or given to a seller, in the meantime.
     *
     * @return whether it was written
     */
    boolean checkAgain(Check check, String typed) {
        Verdict verdict = verdict(check.clientId(), check.projectId(), check.marketplace(), typed, check.products(), check.id(), check.ocrStatus(), check.ocrText());
        return jdbc.update("UPDATE workspace_design_check SET typed_text = ?, findings = ?::jsonb, level = ?, trademark_ran = ?, complete = ?, checked_at = ?, "
                        + "catalog_version = ?, ruleset_version = ? "
                        + "WHERE client_id = ? AND id = ? AND ocr_status IS NOT DISTINCT FROM ? AND ocr_text IS NOT DISTINCT FROM ? AND newest "
                        + "AND (" + AWAY + ") IS NOT TRUE", typed, json(verdict.findings()), verdict.level().name(), verdict.trademarkRan(), verdict.complete(),
                Timestamp.from(clock.instant()), verdict.compared().catalogVersion(), verdict.compared().rulesetVersion(), check.clientId(), check.id(),
                check.ocrStatus(), check.ocrText()) > 0;
    }

    /** What a check made now would be compared with, to tell whether the one kept is still current. */
    public Fingerprint served(Check check) {
        AuditContexts.Context context = contexts.ofDesign(check.clientId(), check.marketplace().name(), check.projectId());
        return new Fingerprint(context.catalogVersion(), context.trademarkRuleset());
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
        if (!check.mayReadAgain()) {
            throw new DesignCheckException(DesignCheckException.Reason.NOTHING_TO_READ);
        }
        Verdict verdict = verdict(check.clientId(), check.projectId(), check.marketplace(), check.typedText(), check.products(), check.id(), null, null);
        jdbc.update("UPDATE workspace_design_check SET ocr_status = NULL, ocr_engine = NULL, ocr_text = NULL, ocr_boxes = NULL, findings = ?::jsonb, level = ?, "
                        + "trademark_ran = ?, complete = ?, checked_at = ?, catalog_version = ?, ruleset_version = ? "
                        + "WHERE client_id = ? AND id = ? AND ocr_status = ? AND ocr_text IS NOT DISTINCT FROM ? "
                        // a reading that arrived meanwhile is newer than what was asked to be read again
                        + "AND ocr_boxes IS NOT DISTINCT FROM ?::jsonb AND newest AND (" + AWAY + ") IS NOT TRUE", json(verdict.findings()), verdict.level().name(),
                verdict.trademarkRan(), verdict.complete(), Timestamp.from(clock.instant()), verdict.compared().catalogVersion(),
                verdict.compared().rulesetVersion(), check.clientId(), check.id(), status, check.ocrText(), check.ocrBoxes());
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
     * The listing a design is to be attached to.
     *
     * @throws DesignCheckException NOT_FOUND for a listing the person does not see, OTHER_PROJECT for one of another project than the design's
     */
    Listing target(Actor actor, Check check, UUID listingId) {
        Listing listing = (listingId == null ? Optional.<Listing>empty() : access.listing(actor, listingId)).filter(found -> found.deletedAt() == null)
                .orElseThrow(() -> new DesignCheckException(DesignCheckException.Reason.NOT_FOUND));
        if (!check.projectId().equals(projects.projectOfAccount(actor, listing.accountId()))) {
            throw new DesignCheckException(DesignCheckException.Reason.OTHER_PROJECT);
        }
        return listing;
    }

    /**
     * Keeps the picture of a check as a DESIGN picture of a listing of the same project, with what was read on it (ADR-111): the reading is copied, not done
     * again, and the listing is audited by itself afterwards, as after any change of its pictures. The findings of the check are not copied. That a seller used the
     * design is kept by {@link DesignHandoffs#attach}, the only way here.
     *
     * @param listing what {@link #target} found
     * @throws DesignCheckException FORBIDDEN for a listing the person may not edit, and the refusals of a picture (LISTING_FULL, BUSY, NOT_A_PICTURE)
     */
    ListingAssets.Attached put(Actor actor, Check check, Listing listing) {
        byte[] bytes = store.read(new AssetStore.Key(check.clientId(), check.projectId(), check.id()), check.sha256())
                .orElseThrow(() -> new DesignCheckException(DesignCheckException.Reason.NOT_FOUND));
        try {
            ListingAssets.Attached attached = assets.attachDesign(actor, listing, bytes, check.ocrStatus(), check.ocrEngine(), check.ocrText(),
                    check.ocrBoxes());
            log.info("Design check {} attached to listing {} as asset {} by account {}", check.id(), listing.id(), attached.asset().id(), actor.accountId());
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
        return jdbc.query("SELECT client_id, project_id, sha256 FROM workspace_design_check WHERE id = ?", (rs, n) -> {
            AssetStore.Key key = new AssetStore.Key(rs.getObject("client_id", UUID.class), rs.getObject("project_id", UUID.class), id);
            return Map.entry(key, rs.getString("sha256"));
        }, id).stream().findFirst().flatMap(asset -> store.read(asset.getKey(), asset.getValue()));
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
            verdict = verdict(check.clientId(), check.projectId(), check.marketplace(), check.typedText(), check.products(), check.id(), read.status().name(), text);
        } catch (RuntimeException e) {
            // the reading is kept all the same, so that the picture does not stand in front of the others; a check that did not run is never OK
            log.warn("Design check {} not checked after its reading ({})", id, e.getClass().getSimpleName());
            verdict = new Verdict(check.findings(), check.level() == Level.FIX ? Level.FIX : Level.WATCH,
                    false, false, new Fingerprint(null, null));
        }
        // a version that is with a seller is read all the same: what the machine finds late is shown to both
        int changed = jdbc.update("UPDATE workspace_design_check SET ocr_status = ?, ocr_engine = ?, ocr_text = ?, ocr_boxes = ?::jsonb, findings = ?::jsonb, "
                        + "level = ?, trademark_ran = ?, complete = ?, checked_at = ?, catalog_version = ?, ruleset_version = ? "
                        + "WHERE client_id = ? AND id = ? AND sha256 = ? AND typed_text IS NOT DISTINCT FROM ? AND ocr_status IS NULL", read.status().name(),
                clip(read.engine(), 255), text, PictureBoxes.json(read.boxes()), json(verdict.findings()), verdict.level().name(), verdict.trademarkRan(),
                verdict.complete(), Timestamp.from(clock.instant()), verdict.compared().catalogVersion(), verdict.compared().rulesetVersion(), check.clientId(),
                check.id(), check.sha256(), check.typedText());
        if (changed > 0) {
            log.info("Reading {} kept for design check {}", read.status(), id);
        }
    }

    // ------------------------------------------------------------------ the verdict

    /** What the trademark path said of a design, and the level it comes to. */
    record Verdict(List<Finding> findings, Level level, boolean trademarkRan, boolean complete, Fingerprint compared) {
    }

    private Verdict verdict(UUID clientId, UUID projectId, Marketplace marketplace, String typed, List<String> products, UUID pictureId, String status, String text) {
        AuditContexts.Context context = contexts.ofDesign(clientId, marketplace.name(), projectId);
        ListingAuditor.Env env = auditor.designEnv(clientId, marketplace, context);
        ListingAuditor.DesignDraft draft = auditor.checkDesign(env, typed, pictureId, status, text, trademarks.chosenClasses(products));
        List<Finding> findings = draft.findings().stream().map(DesignChecks::finding).toList();
        return new Verdict(findings, level(draft.findings(), draft.complete()), draft.trademarkRan(), draft.complete(),
                new Fingerprint(context.catalogVersion(), context.trademarkRuleset()));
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
                f.tsdrUrl(), f.message(), f.suggestion(), f.spanStart(), f.spanEnd(), f.about());
    }

    // ------------------------------------------------------------------ rows

    private Check check(ResultSet rs, int n) throws SQLException {
        return new Check(rs.getObject("id", UUID.class), rs.getObject("client_id", UUID.class), rs.getObject("project_id", UUID.class),
                rs.getObject("uploaded_by", UUID.class), rs.getString("name"), Marketplace.valueOf(rs.getString("marketplace")), rs.getString("mime"),
                rs.getLong("bytes"), rs.getInt("width"), rs.getInt("height"), rs.getString("sha256"), rs.getString("ocr_status"), rs.getString("ocr_engine"),
                rs.getString("ocr_text"), rs.getString("ocr_boxes"), rs.getString("typed_text"), products(rs.getString("products")),
                findings(rs.getString("findings")),
                Level.valueOf(rs.getString("level")), rs.getObject("trademark_ran", Boolean.class), rs.getBoolean("complete"), version(rs), handoff(rs),
                rs.getTimestamp("checked_at").toInstant(), rs.getTimestamp("created_at").toInstant(),
                rs.getString("ruleset_version") == null ? null : new Fingerprint(rs.getString("catalog_version"), rs.getString("ruleset_version")));
    }

    private static List<String> products(String stored) {
        return stored == null ? List.of() : List.of(stored.split(","));
    }

    private static Version version(ResultSet rs) throws SQLException {
        UUID first = rs.getObject("design_id", UUID.class);
        return new Version(first == null ? rs.getObject("id", UUID.class) : first, rs.getInt("version"), rs.getBoolean("newest"));
    }

    private static Handoff handoff(ResultSet rs) throws SQLException {
        String state = rs.getString("handoff");
        return state == null ? null : new Handoff(Handed.valueOf(state), rs.getObject("given_to", UUID.class), rs.getTimestamp("handoff_at").toInstant());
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

}
