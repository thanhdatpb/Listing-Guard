package com.thanhdatpb.listingguard.api.workspace.design;

import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess.Actor;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.WorkspaceException;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectPermissions.Operation;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectSettings;
import java.time.Clock;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Who may say what about a printed design (ADR-107). Declaring that there is no text is for who may edit the listing. Confirming and taking a confirmation
 * back is for who reviews in the project; a project that does not let people approve their own does not let them confirm their own either: their listing,
 * their declaration or their picture.
 */
@Service
@ConditionalOnProperty(prefix = "listing-guard.workspace", name = "enabled", havingValue = "true")
public class DesignReviewService {

    private static final Logger log = LoggerFactory.getLogger(DesignReviewService.class);

    /** Why the person cannot confirm. */
    public enum Refusal {
        NOT_REVIEWER, SELF, NOT_STATED, CONFIRMED
    }

    private final WorkspaceAccess access;
    private final DesignReviews reviews;
    private final Clock clock;

    public DesignReviewService(WorkspaceAccess access, DesignReviews reviews, Clock clock) {
        this.access = access;
        this.reviews = reviews;
        this.clock = clock;
    }

    private Listing visible(Actor actor, UUID listingId) {
        return access.listing(actor, listingId).filter(l -> l.deletedAt() == null)
                .orElseThrow(() -> new WorkspaceException("listing.unknown"));
    }

    private DesignReviews.Design design(Actor actor, Listing listing) {
        return reviews.read(actor.clientId(), List.of(listing)).get(listing.id());
    }

    public boolean mayDeclare(Actor actor, Listing listing) {
        return access.canEdit(actor, listing.accountId(), listing.ownerAccountId());
    }

    /** Whether the person reviews the listings of this account; without projects, whoever may edit them. */
    public boolean reviewer(Actor actor, Listing listing) {
        return access.projects() == null ? mayDeclare(actor, listing) : access.can(actor, Operation.REVIEW, listing.accountId(), null);
    }

    /** Why the person cannot confirm this design; null when they can. */
    public Refusal refusal(Actor actor, Listing listing, DesignReviews.Design design) {
        if (!reviewer(actor, listing)) {
            return Refusal.NOT_REVIEWER;
        }
        if (own(actor, listing, design) && !selfAllowed(actor, listing.accountId())) {
            return Refusal.SELF;
        }
        if (!design.stated()) {
            return Refusal.NOT_STATED;
        }
        return design.state() == DesignReviews.State.CONFIRMED ? Refusal.CONFIRMED : null;
    }

    private static boolean own(Actor actor, Listing listing, DesignReviews.Design design) {
        return Objects.equals(listing.ownerAccountId(), actor.accountId()) || Objects.equals(design.declaredBy(), actor.accountId())
                || design.uploadedBy().contains(actor.accountId());
    }

    private boolean selfAllowed(Actor actor, UUID accountId) {
        var projects = access.projects();
        if (projects == null) {
            return true;
        }
        UUID project = projects.projectOfAccount(actor, accountId);
        return project != null && "true".equals(projects.storedSettings(actor, project).get(ProjectSettings.REVIEW_SELF_APPROVE));
    }

    /** States, or takes back, that the design has no printed text. */
    @Transactional
    public void declareNoText(Actor actor, UUID listingId, boolean declared) {
        if (!mayDeclare(actor, visible(actor, listingId))) {
            throw new WorkspaceException("forbidden");
        }
        reviews.lock(actor.clientId(), listingId);
        Listing listing = visible(actor, listingId);
        if (!declared) {
            reviews.undeclare(actor.clientId(), listingId);
        } else if (listing.designText() != null) {
            throw new WorkspaceException("design.has_text");
        } else {
            reviews.declare(actor.clientId(), listingId, design(actor, listing).pictures(), actor.accountId(), clock.instant());
        }
        log.info("Design no-text declaration client={} listing={} actor={} declared={}", actor.clientId(), listingId, actor.accountId(), declared);
    }

    /** Confirms the design the person saw, named by its identity: anything that changed since makes it stale and writes nothing. */
    @Transactional
    public void confirm(Actor actor, UUID listingId, String seenIdentity) {
        visible(actor, listingId);
        reviews.lock(actor.clientId(), listingId);
        Listing listing = visible(actor, listingId);
        DesignReviews.Design design = design(actor, listing);
        Refusal refusal = refusal(actor, listing, design);
        if (refusal == Refusal.NOT_REVIEWER) {
            throw new WorkspaceException("forbidden");
        }
        if (!design.identity().equals(seenIdentity)) {
            throw new WorkspaceException("design.stale");
        }
        if (refusal == Refusal.CONFIRMED) {
            return;
        }
        if (refusal != null) {
            throw new WorkspaceException(refusal == Refusal.SELF ? "design.self" : "design.not_stated");
        }
        reviews.record(actor.clientId(), listingId, design, "CONFIRMED", actor.accountId(), clock.instant());
        log.info("Design confirmed client={} listing={} actor={}", actor.clientId(), listingId, actor.accountId());
    }

    /** Takes the confirmation back, so that the design is looked at again. The old decision stays in the history. */
    @Transactional
    public void revoke(Actor actor, UUID listingId) {
        if (!reviewer(actor, visible(actor, listingId))) {
            throw new WorkspaceException("forbidden");
        }
        reviews.lock(actor.clientId(), listingId);
        DesignReviews.Design design = design(actor, visible(actor, listingId));
        if (design.state() == DesignReviews.State.NOT_REVIEWED) {
            return;
        }
        reviews.record(actor.clientId(), listingId, design, "REVOKED", actor.accountId(), clock.instant());
        log.info("Design confirmation revoked client={} listing={} actor={}", actor.clientId(), listingId, actor.accountId());
    }
}
