package com.thanhdatpb.listingguard.api.workspace.designcheck;

import com.thanhdatpb.listingguard.api.workspace.ListingEditor;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess.Actor;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.WorkspaceException;
import com.thanhdatpb.listingguard.api.workspace.assets.ListingAssets;
import com.thanhdatpb.listingguard.api.workspace.designcheck.DesignCheckException.Reason;
import com.thanhdatpb.listingguard.api.workspace.designcheck.DesignChecks.Check;
import com.thanhdatpb.listingguard.api.workspace.designcheck.DesignChecks.Handed;
import com.thanhdatpb.listingguard.api.workspace.designcheck.DesignSteps.Kind;
import com.thanhdatpb.listingguard.api.workspace.designcheck.DesignSteps.Step;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectAccess;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.Member;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.Project;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectPermissions.Grant;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;

/**
 * Giving a checked design to a seller (ADR-124), with no lead in between: whoever works on the design gives its newest version to one seller of the project, who
 * uses it in a listing or gives it back with a note; it is taken back only while no listing uses it. Whether nothing is left to fix or to answer the caller says,
 * who knows everything a person sees of the design; it is asked while the design is held.
 *
 * <p>Every step begins with the check as the caller has read it ({@link DesignChecks#find}), holds the design until it is written ({@link DesignChecks#hold}), so that
 * two people never do two things to it at once, and decides by what the check is then: NOT_FOUND when the person sees it no more. It is a row of {@link DesignSteps}.
 * Only ids are logged, never a name of a design, a reason or a note.
 */
public class DesignHandoffs {

    /**
     * A design kept in a listing: whether its picture was added or already there, an older or newer version of the design the listing still has, null for none, and
     * what became of the text a person confirmed.
     */
    public record Used(boolean added, Integer otherVersion, Text text) {
    }

    /**
     * What became of the text a person typed and confirmed (ADR-128): there was none, or the listing has the same; it is the listing's now, and a listing that was
     * ready to export is a draft again; or the listing has another text, which stays.
     */
    public enum Text {
        NONE, COPIED, COPIED_DRAFT, OTHER
    }

    private static final Logger log = LoggerFactory.getLogger(DesignHandoffs.class);

    private final DesignChecks checks;
    private final DesignSteps steps;
    private final ProjectAccess projects;
    private final ListingEditor listings;
    private final JdbcTemplate jdbc;
    private final Clock clock;

    DesignHandoffs(DesignChecks checks, DesignSteps steps, ProjectAccess projects, ListingEditor listings, JdbcTemplate jdbc, Clock clock) {
        this.checks = checks;
        this.steps = steps;
        this.projects = projects;
        this.listings = listings;
        this.jdbc = jdbc;
        this.clock = clock;
    }

    // ------------------------------------------------------------------ what is known

    /** Everything that happened to the design of a check the person sees, the oldest first. */
    public List<Step> steps(Check check) {
        return steps.ofDesign(check.clientId(), check.version().designId());
    }

    /** The last reasons and confirmation of these checks, and when they were last given and given back, for a list. */
    public List<Step> latest(UUID clientId, Collection<UUID> checkIds) {
        return steps.latest(clientId, checkIds);
    }

    /** The sellers a design of this project may be given to. */
    public List<Member> sellers(Check check) {
        return projects.sellers(check.clientId(), check.projectId());
    }

    /** Whether a listing of the design's project has this picture now. */
    public boolean used(Check check) {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM workspace_listing_asset s JOIN workspace_listing l ON l.id = s.listing_id "
                        + "AND l.client_id = s.client_id AND l.deleted_at IS NULL JOIN workspace_account a ON a.id = l.account_id AND a.client_id = l.client_id "
                        + "WHERE s.client_id = ? AND s.sha256 = ? AND s.deleted_at IS NULL AND a.project_id = ?)", Boolean.class, check.clientId(), check.sha256(),
                check.projectId()));
    }

    /**
     * The design a picture of a listing came from, as far as it concerns the person who works on the listing (ADR-125).
     *
     * @param checkId the version to open: the one behind the picture, or the newer one they have
     * @param number  the number of that version
     * @param at      when they gave it back, null otherwise
     */
    public record Behind(UUID checkId, String name, int number, Stand stand, Instant at) {
    }

    /**
     * What the person can do about such a design: ask for a new version, since it is with them; wait for one, since they asked already; use the newer version they
     * have; or, because they work on designs of the project themselves, send a new version. The first of these counts when several designs have the picture.
     */
    public enum Stand {
        ASK, NEWER, ASKED, WORKS
    }

    private record Kin(UUID designId, UUID uploadedBy, String name, String sha256, UUID id, int number, boolean newest, Handed handed, UUID givenTo, Instant at) {
    }

    /**
     * The designs behind these pictures of listings of a project, by the digest of the picture; a picture that is of no design, or of one that does not concern the
     * person, has none. One statement, none without a picture.
     */
    public Map<String, Behind> behind(Actor actor, UUID projectId, Collection<String> sha256s) {
        List<String> digests = sha256s.stream().distinct().toList();
        if (projectId == null || digests.isEmpty()) {
            return Map.of();
        }
        List<Object> args = new ArrayList<>(List.of(actor.clientId(), projectId, actor.clientId(), projectId));
        args.addAll(digests);
        Map<UUID, List<Kin>> designs = new LinkedHashMap<>();
        jdbc.query("SELECT COALESCE(design_id, id) AS design, uploaded_by, name, sha256, id, version, newest, handoff, given_to, handoff_at FROM workspace_design_check "
                + "WHERE client_id = ? AND project_id = ? AND COALESCE(design_id, id) IN (SELECT COALESCE(design_id, id) FROM workspace_design_check "
                + "WHERE client_id = ? AND project_id = ? AND sha256 IN (" + String.join(", ", Collections.nCopies(digests.size(), "?")) + ")) ORDER BY version DESC",
                (RowCallbackHandler) rs -> {
                    String handed = rs.getString("handoff");
                    Timestamp at = rs.getTimestamp("handoff_at");
                    Kin kin = new Kin(rs.getObject("design", UUID.class), rs.getObject("uploaded_by", UUID.class), rs.getString("name"), rs.getString("sha256"),
                            rs.getObject("id", UUID.class), rs.getInt("version"), rs.getBoolean("newest"), handed == null ? null : Handed.valueOf(handed),
                            rs.getObject("given_to", UUID.class), at == null ? null : at.toInstant());
                    designs.computeIfAbsent(kin.designId(), id -> new ArrayList<>()).add(kin);
                }, args.toArray());
        boolean receives = projects.receivingProjects(actor).stream().anyMatch(project -> project.id().equals(projectId) && project.enabled());
        Grant grant = projects.designChecks(actor, projectId);
        Map<String, Behind> found = new HashMap<>();
        for (String digest : digests) {
            designs.values().stream().map(versions -> behind(actor, versions, digest, receives, grant)).filter(Objects::nonNull)
                    .min(Comparator.comparing(Behind::stand)).ifPresent(behind -> found.put(digest, behind));
        }
        return found;
    }

    /** What one design, its versions the newest first, is to the person by the picture one of them has. */
    private static Behind behind(Actor actor, List<Kin> versions, String digest, boolean receives, Grant grant) {
        Kin of = versions.stream().filter(version -> version.sha256().equals(digest)).findFirst().orElse(null);
        if (of == null) {
            return null;
        }
        if (receives) {
            Kin newer = versions.stream().filter(version -> version.number() > of.number() && with(actor, version)).findFirst().orElse(null);
            if (newer != null) {
                return new Behind(newer.id(), newer.name(), newer.number(), Stand.NEWER, null);
            }
            if (of.newest() && with(actor, of)) {
                return new Behind(of.id(), of.name(), of.number(), Stand.ASK, null);
            }
            if (of.handed() == Handed.RETURNED && actor.accountId().equals(of.givenTo())) {
                return new Behind(of.id(), of.name(), of.number(), Stand.ASKED, of.at());
            }
        }
        Kin newest = versions.get(0);
        return grant == Grant.YES || grant == Grant.OWN && actor.accountId().equals(newest.uploadedBy())
                ? new Behind(newest.id(), newest.name(), newest.number(), Stand.WORKS, null) : null;
    }

    private static boolean with(Actor actor, Kin version) {
        return version.handed() != null && version.handed().away() && actor.accountId().equals(version.givenTo());
    }

    /** How many designs wait for a person: given to them as a seller and not used yet, and their own that a seller gave back. */
    public record Waiting(int given, int returned) {
    }

    /**
     * What waits for the person, only in the projects where they are still that and that are on: in the others they can do nothing about it. One statement, none for a
     * person who neither works on designs nor gets any.
     */
    public Waiting waiting(Actor actor) {
        List<Object> args = new ArrayList<>(List.of(actor.clientId()));
        List<String> where = new ArrayList<>();
        ids(projects.receivingProjects(actor), "handoff = 'GIVEN' AND given_to = ?", actor, args, where);
        ids(checks.scopes(actor).stream().map(ProjectAccess.DesignScope::project).toList(), "newest AND handoff = 'RETURNED' AND uploaded_by = ?", actor, args, where);
        if (where.isEmpty()) {
            return new Waiting(0, 0);
        }
        return jdbc.queryForObject("SELECT count(*) FILTER (WHERE handoff = 'GIVEN'), count(*) FILTER (WHERE handoff = 'RETURNED') FROM workspace_design_check "
                + "WHERE client_id = ? AND ((" + String.join(") OR (", where) + "))", (rs, n) -> new Waiting(rs.getInt(1), rs.getInt(2)), args.toArray());
    }

    private static void ids(List<Project> of, String condition, Actor actor, List<Object> args, List<String> where) {
        List<UUID> on = of.stream().filter(Project::enabled).map(Project::id).toList();
        if (!on.isEmpty()) {
            where.add(condition + " AND project_id IN (" + String.join(", ", Collections.nCopies(on.size(), "?")) + ")");
            args.add(actor.accountId());
            args.addAll(on);
        }
    }

    // ------------------------------------------------------------------ before it is given

    /**
     * Keeps why something to look at stays on the design. A later reason for the same subject counts instead of the earlier one, which stays in the log.
     *
     * @throws DesignCheckException NOT_FOUND, FORBIDDEN as {@link DesignChecks#recheck}, NOTE_MISSING, NOTE_TOO_LONG
     */
    public void reason(Actor actor, Check seen, String subject, String reason) {
        String kept = note(reason);
        if (subject == null || subject.isBlank() || subject.length() > DesignSteps.SUBJECT_MAX) {
            throw new DesignCheckException(Reason.NOT_FOUND);
        }
        checks.change(actor, seen, check -> {
            steps.add(check, Kind.REASON, actor.accountId(), null, null, subject, kept);
            return null;
        });
    }

    /**
     * Keeps a person's word that this text is all there is on the picture (none: that there is no text on it), when the machine did not read the picture in full or
     * where a person confirms what it read (ADR-133), and checks the design with it. A check of a picture that was not read in full stays not complete: a person
     * vouched, no machine read.
     *
     * @param person whether a person confirms even text the machine read in full
     * @throws DesignCheckException NOT_FOUND, FORBIDDEN as {@link DesignChecks#recheck}, TEXT_TOO_LONG, NOTHING_TO_CONFIRM for a picture that was read in full where
     *                              nobody confirms that, CHANGED when it was read while the person wrote
     */
    public void confirm(Actor actor, Check seen, String typedText, boolean person) {
        String typed = DesignChecks.typed(typedText);
        checks.change(actor, seen, check -> {
            if (check.readFull() && !person) {
                throw new DesignCheckException(Reason.NOTHING_TO_CONFIRM);
            }
            if (!checks.checkAgain(check, typed)) {
                throw new DesignCheckException(Reason.CHANGED);
            }
            steps.add(check, Kind.CONFIRMED, actor.accountId(), null, null, null, null);
            return null;
        });
    }

    // ------------------------------------------------------------------ between the designer and the seller

    /** Whether the person may give this version to a seller, once nothing is left to do: they may change it, and no seller gave this very version back. */
    public boolean canGive(Actor actor, Check check) {
        return checks.canChange(actor, check) && check.handed() != Handed.RETURNED;
    }

    /**
     * Gives the newest version to one seller of the project, unless something is left to do.
     *
     * @param left what is still to fix, to answer or to give a reason for, null when nothing is. It is asked while the design is held, so that nobody answers, checks or
     *             writes anything about it between the question and the giving
     * @return what {@code left} said, and the design was not given; null when it was
     * @throws DesignCheckException NOT_FOUND, FORBIDDEN, NOT_NEWEST, WITH_SELLER, GIVEN_BACK, NO_SELLER
     */
    public String give(Actor actor, Check seen, UUID sellerId, Function<Check, String> left) {
        return checks.hold(actor, seen, check -> {
            if (!checks.open(actor, check)) {
                throw new DesignCheckException(Reason.FORBIDDEN);
            }
            if (!check.version().newest()) {
                throw new DesignCheckException(Reason.NOT_NEWEST);
            }
            if (check.away()) {
                throw new DesignCheckException(Reason.WITH_SELLER);
            }
            if (check.handed() == Handed.RETURNED) {
                throw new DesignCheckException(Reason.GIVEN_BACK);
            }
            String still = left.apply(check);
            if (still != null) {
                return still;
            }
            if (sellerId == null || sellers(check).stream().noneMatch(member -> member.accountId().equals(sellerId))) {
                throw new DesignCheckException(Reason.NO_SELLER);
            }
            move(check, Handed.GIVEN, sellerId);
            steps.add(check, Kind.GIVEN, actor.accountId(), sellerId, null, null, null);
            log.info("Design check {} given to account {} by account {}", check.id(), sellerId, actor.accountId());
            return null;
        });
    }

    /** Whether the person may take this version back from the seller, as long as no listing uses it ({@link #used}). */
    public boolean mayTakeBack(Actor actor, Check check) {
        return check.away() && check.version().newest() && checks.open(actor, check);
    }

    /**
     * Takes the design back from the seller, who then sees it no more; the same version may be given again.
     *
     * @throws DesignCheckException NOT_FOUND, FORBIDDEN for a version that is not with a seller or not the person's to take back, IN_USE when a listing has it
     */
    public void takeBack(Actor actor, Check seen) {
        checks.hold(actor, seen, check -> {
            if (!mayTakeBack(actor, check)) {
                throw new DesignCheckException(Reason.FORBIDDEN);
            }
            if (used(check)) {
                throw new DesignCheckException(Reason.IN_USE);
            }
            UUID seller = check.handoff().sellerId();
            move(check, Handed.TAKEN_BACK, seller);
            steps.add(check, Kind.TAKEN_BACK, actor.accountId(), seller, null, null, null);
            log.info("Design check {} taken back by account {}", check.id(), actor.accountId());
            return null;
        });
    }

    /** Whether the person is the seller who has this version, in a project that is on. */
    public boolean holds(Actor actor, Check check) {
        return check.with(actor.accountId())
                && projects.receivingProjects(actor).stream().anyMatch(project -> project.id().equals(check.projectId()) && project.enabled());
    }

    /** Whether the seller may give this version back: they have it, and no newer one is being made. */
    public boolean canReturn(Actor actor, Check check) {
        return holds(actor, check) && check.version().newest();
    }

    /**
     * The seller gives the design back with a note: it is the designer's again, who sends a new version. The listings that use it keep their picture.
     *
     * @throws DesignCheckException NOT_FOUND, FORBIDDEN for a person who does not have it, NOT_NEWEST, NOTE_MISSING, NOTE_TOO_LONG
     */
    public void giveBack(Actor actor, Check seen, String note) {
        String kept = note(note);
        checks.hold(actor, seen, check -> {
            if (!holds(actor, check)) {
                throw new DesignCheckException(Reason.FORBIDDEN);
            }
            if (!check.version().newest()) {
                throw new DesignCheckException(Reason.NOT_NEWEST);
            }
            move(check, Handed.RETURNED, actor.accountId());
            steps.add(check, Kind.RETURNED, actor.accountId(), actor.accountId(), null, null, kept);
            log.info("Design check {} given back by account {}", check.id(), actor.accountId());
            return null;
        });
    }

    /**
     * Keeps the design as a picture of a listing of its project that the person may edit ({@link DesignChecks#put}); one that is with a seller is then in use. The
     * text a person typed and confirmed ({@link #confirm}) goes with it into the text printed on the product, when the listing has none (ADR-128).
     *
     * @throws DesignCheckException NOT_FOUND for a check or a listing the person does not see, FORBIDDEN for a listing they may not edit, OTHER_PROJECT, and the
     *                              refusals of a picture (LISTING_FULL, BUSY, NOT_A_PICTURE)
     */
    public Used attach(Actor actor, Check seen, UUID listingId) {
        return checks.hold(actor, seen, check -> {
            Listing listing = checks.target(actor, check, listingId);
            Kept kept = kept(check, listing.id());
            if (check.handed() == Handed.GIVEN) {
                move(check, Handed.USED, check.handoff().sellerId());
            }
            if (!kept.there() || check.handed() == Handed.GIVEN) {
                steps.add(check, Kind.USED, actor.accountId(), check.away() ? check.handoff().sellerId() : null, listing.id(), null, null);
            }
            // before the picture, as everybody who changes a listing holds its account first
            Text text = text(actor, check, listing, kept.there());
            // last, because it writes a file: whatever fails before it leaves none behind
            ListingAssets.Attached attached = checks.put(actor, check, listing);
            return new Used(attached.added(), kept.otherVersion(), text);
        });
    }

    /** @param there whether the listing has the picture already: a new picture has the listing checked again, with the text */
    private Text text(Actor actor, Check check, Listing listing, boolean there) {
        String typed = check.typedText();
        if (typed == null || typed.equals(listing.designText())
                || steps.latest(check.clientId(), List.of(check.id())).stream().noneMatch(step -> step.kind() == Kind.CONFIRMED)) {
            return Text.NONE;
        }
        try {
            return listings.fillDesignText(actor, listing, typed, there).map(saved -> saved.readyReverted() ? Text.COPIED_DRAFT : Text.COPIED).orElse(Text.OTHER);
        } catch (WorkspaceException e) {
            throw new DesignCheckException(e.code().equals("forbidden") ? Reason.FORBIDDEN : Reason.NOT_FOUND);
        }
    }

    /** Who vouched that a text is all there is on a picture, and when. */
    public record Vouched(UUID by, Instant at) {
    }

    /**
     * Who typed and confirmed the text printed on this listing as that of one of its pictures (ADR-128): found by the picture and the text, so it is gone as soon as
     * either is another one. Empty for a text nobody confirmed that way. One statement, none for a listing without a text.
     *
     * @param listing one the person was found to see
     */
    public Optional<Vouched> vouched(Listing listing) {
        if (listing.designText() == null) {
            return Optional.empty();
        }
        return jdbc.query("SELECT s.actor_id, s.created_at FROM workspace_listing_asset p JOIN workspace_account a ON a.client_id = p.client_id AND a.id = ? "
                        + "JOIN workspace_design_check c ON c.client_id = p.client_id AND c.project_id = a.project_id AND c.sha256 = p.sha256 AND c.typed_text = ? "
                        + "JOIN workspace_design_step s ON s.client_id = c.client_id AND s.check_id = c.id AND s.kind = 'CONFIRMED' "
                        + "WHERE p.client_id = ? AND p.listing_id = ? AND p.deleted_at IS NULL ORDER BY s.id DESC LIMIT 1",
                (rs, n) -> new Vouched(rs.getObject("actor_id", UUID.class), rs.getTimestamp("created_at").toInstant()), listing.accountId(),
                listing.designText(), listing.clientId(), listing.id()).stream().findFirst();
    }

    private record Kept(boolean there, Integer otherVersion) {
    }

    /** What a listing already has of this design: this version as a design picture, and the newest other version among its pictures. */
    private Kept kept(Check check, UUID listingId) {
        return jdbc.queryForObject("SELECT COALESCE(bool_or(a.kind = 'DESIGN' AND a.sha256 = ?), FALSE) AS there, max(c.version) FILTER (WHERE c.sha256 <> ?) AS other "
                        + "FROM workspace_listing_asset a LEFT JOIN workspace_design_check c ON c.client_id = a.client_id AND c.sha256 = a.sha256 "
                        + "AND (c.id = ? OR c.design_id = ?) WHERE a.client_id = ? AND a.listing_id = ? AND a.deleted_at IS NULL",
                (rs, n) -> new Kept(rs.getBoolean("there"), rs.getObject("other", Integer.class)), check.sha256(), check.sha256(), check.version().designId(),
                check.version().designId(), check.clientId(), listingId);
    }

    private void move(Check check, Handed state, UUID sellerId) {
        jdbc.update("UPDATE workspace_design_check SET handoff = ?, given_to = ?, handoff_at = ? WHERE client_id = ? AND id = ?", state.name(), sellerId,
                Timestamp.from(clock.instant()), check.clientId(), check.id());
    }

    /** The words of a reason or a note as kept: control characters out but line breaks, spaces stripped, at most {@link DesignSteps#NOTE_MAX} characters. */
    static String note(String typed) {
        String note = typed == null ? "" : typed.replace("\r\n", "\n").replaceAll("[\\p{Cntrl}&&[^\n]]", " ").strip();
        if (note.isEmpty()) {
            throw new DesignCheckException(Reason.NOTE_MISSING);
        }
        if (note.codePointCount(0, note.length()) > DesignSteps.NOTE_MAX) {
            throw new DesignCheckException(Reason.NOTE_TOO_LONG);
        }
        return note;
    }
}
