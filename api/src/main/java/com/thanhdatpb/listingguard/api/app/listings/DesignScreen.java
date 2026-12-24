package com.thanhdatpb.listingguard.api.app.listings;

import com.thanhdatpb.listingguard.api.app.AppNavEnabled;
import com.thanhdatpb.listingguard.api.app.Coded;
import com.thanhdatpb.listingguard.api.app.Viewer;
import com.thanhdatpb.listingguard.api.console.ConsoleAccountRoles;
import com.thanhdatpb.listingguard.api.console.ConsoleDates;
import com.thanhdatpb.listingguard.api.console.ConsoleMessages;
import com.thanhdatpb.listingguard.api.workspace.ListingContent;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceListings;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess.Actor;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.WorkspaceException;
import com.thanhdatpb.listingguard.api.workspace.assets.ListingAssets;
import com.thanhdatpb.listingguard.api.workspace.design.DesignReviewService;
import com.thanhdatpb.listingguard.api.workspace.design.DesignReviews;
import com.thanhdatpb.listingguard.api.workspace.designcheck.DesignHandoffs;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectAccess;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectSettings;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

/**
 * "Thiết kế" of a listing (ADR-107): who may see the listing sees the design, its history and what changed; who may edit it states that there is no text; who
 * reviews in the project confirms it. A listing the person may not see is a 404.
 */
@Service
@ConditionalOnExpression(AppNavEnabled.EXPRESSION + " && ${listing-guard.workspace.families.enabled:false} && ${listing-guard.workspace.listing-page.enabled:false}")
public class DesignScreen {

    private static final int HISTORY = 10;

    private final ListingPageScreen pages;
    private final DesignReviews reviews;
    private final DesignReviewService service;
    private final WorkspaceListings listings;
    private final WorkspaceAccess access;
    private final ConsoleAccountRoles roles;
    private final ConsoleMessages messages;
    private final ObjectProvider<ListingAssets> assets;
    private final ObjectProvider<DesignHandoffs> handoffs;

    DesignScreen(ListingPageScreen pages, DesignReviews reviews, DesignReviewService service, WorkspaceListings listings, WorkspaceAccess access,
                 ConsoleAccountRoles roles, ConsoleMessages messages, ObjectProvider<ListingAssets> assets, ObjectProvider<DesignHandoffs> handoffs) {
        this.pages = pages;
        this.reviews = reviews;
        this.service = service;
        this.listings = listings;
        this.access = access;
        this.roles = roles;
        this.messages = messages;
        this.assets = assets;
        this.handoffs = handoffs;
    }

    /** The design of {@code row}, one of the listings reviewed with {@code id} ({@code id} itself when null); empty when the person may not see it. */
    public Optional<DesignView.Design> read(Viewer viewer, UUID id, UUID row) {
        Optional<ListingPageScreen.Found> found = pages.find(viewer, id);
        if (found.isEmpty()) {
            return Optional.empty();
        }
        Actor actor = found.get().actor();
        List<Listing> unit = new ArrayList<>();
        if (found.get().single()) {
            unit.add(found.get().listing());
        } else {
            if (found.get().family().parent() != null) {
                unit.add(found.get().family().parent());
            }
            unit.addAll(found.get().family().children());
        }
        UUID wanted = row == null ? id : row;
        Listing listing = unit.stream().filter(l -> l.id().equals(wanted)).findFirst().orElse(null);
        if (listing == null) {
            return Optional.empty();
        }
        Map<UUID, DesignReviews.Design> designs = reviews.read(actor.clientId(), unit);
        List<DesignView.Row> rows = unit.stream()
                .map(l -> new DesignView.Row(l.id().toString(), l.sku(), coded("state", designs.get(l.id()).state().name()))).toList();
        return Optional.of(new DesignView.Design(required(actor, listing), rows, detail(actor, listing, designs.get(listing.id()))));
    }

    private boolean required(Actor actor, Listing listing) {
        ProjectAccess projects = access.projects();
        if (projects == null) {
            return false;
        }
        UUID project = projects.projectOfAccount(actor, listing.accountId());
        return project != null && ProjectSettings.DesignReview.REQUIRE_CONFIRMATION.name()
                .equals(projects.storedSettings(actor, project).get(ProjectSettings.DESIGN_REVIEW));
    }

    private DesignView.Detail detail(Actor actor, Listing listing, DesignReviews.Design design) {
        Optional<DesignReviews.Approved> approved = reviews.approved(actor.clientId(), listing.id());
        boolean known = false;
        String previous = null;
        if (approved.isPresent()) {
            if (approved.get().contentHash().equals(listing.contentHash())) {
                known = true;
                previous = listing.designText();
            } else {
                for (WorkspaceListings.Past past : listings.pasts(actor.clientId(), List.of(listing.id())).getOrDefault(listing.id(), List.of())) {
                    if (ListingContent.matches(past, listing.role(), approved.get().contentHash())) {
                        known = true;
                        previous = past.designText();
                        break;
                    }
                }
            }
        }
        List<DesignReviews.PictureLife> lives = reviews.pictureLives(actor.clientId(), listing.id());
        List<String> addedSinceApproval = new ArrayList<>();
        int removedSinceApproval = 0;
        if (approved.isPresent()) {
            var at = approved.get().at();
            addedSinceApproval = lives.stream().filter(p -> p.removed() == null && p.added().isAfter(at)).map(p -> p.id().toString()).toList();
            removedSinceApproval = (int) lives.stream().filter(p -> p.removed() != null && p.removed().isAfter(at) && !p.added().isAfter(at)).count();
        }
        Set<String> live = design.pictures().stream().map(DesignScreen::pictureId).collect(Collectors.toSet());
        Set<String> reviewed = design.latest() == null ? Set.of() : images(design.latest().images()).map(DesignScreen::pictureId).collect(Collectors.toSet());
        List<String> addedSinceReview = design.latest() == null ? List.of() : live.stream().filter(p -> !reviewed.contains(p)).sorted().toList();
        int removedSinceReview = (int) reviewed.stream().filter(p -> !live.contains(p)).count();
        DesignReviewService.Refusal refusal = service.refusal(actor, listing, design);
        String whyNot = refusal == null || refusal == DesignReviewService.Refusal.CONFIRMED ? null
                : messages.get("workspace.design.refusal." + refusal.name());
        Map<UUID, String> emails = roles.emails(actor.clientId());
        List<DesignView.Decision> history = reviews.history(actor.clientId(), listing.id(), HISTORY).stream()
                .map(d -> new DesignView.Decision(coded("outcome", d.outcome()), emails.getOrDefault(d.by(), ""), ConsoleDates.dateTime(messages, d.at()),
                        d.designText(), d.noText(), (int) images(d.images()).count()))
                .toList();
        String textState = listing.designText() != null ? "ENTERED" : design.noText() ? "NO_TEXT" : "NOT_PROVIDED";
        return new DesignView.Detail(listing.id().toString(), listing.sku(), coded("text", textState), coded("state", design.state().name()),
                listing.designText(), textConfirmed(listing, emails), design.noText(), approved.isPresent(),
                approved.map(a -> ConsoleDates.dateTime(messages, a.at())).orElse(null), known, previous,
                diff(known ? previous : listing.designText(), listing.designText()),
                new DesignView.Pictures(live.size(), addedSinceApproval, removedSinceApproval, addedSinceReview, removedSinceReview),
                warnings(actor, listing, design), service.mayDeclare(actor, listing) && listing.designText() == null, refusal == null,
                design.state() != DesignReviews.State.NOT_REVIEWED && service.reviewer(actor, listing), whyNot, design.identity(), history);
    }

    /** Who typed the text and confirmed it as all there is on the picture, in "Kiểm thiết kế" (ADR-128); null for a text nobody confirmed. */
    private String textConfirmed(Listing listing, Map<UUID, String> emails) {
        DesignHandoffs designs = handoffs.getIfAvailable();
        return designs == null ? null : designs.vouched(listing).map(vouched -> messages.get("workspace.design.vouched",
                emails.getOrDefault(vouched.by(), "—"), ConsoleDates.dateTime(messages, vouched.at()))).orElse(null);
    }

    /** What is missing to look at the design. None of them is a judgement: a picture with no text read is not thereby safe. */
    private List<Coded> warnings(Actor actor, Listing listing, DesignReviews.Design design) {
        List<String> codes = new ArrayList<>();
        if (!design.stated()) {
            codes.add("NO_STATEMENT");
        }
        ListingAssets kept = assets.getIfAvailable();
        if (design.pictures().isEmpty()) {
            codes.add("NO_PICTURE");
        } else if (kept != null) {
            List<String> statuses = kept.readings(actor, listing).stream().map(r -> r.status() == null ? "UNREAD" : r.status()).toList();
            if (statuses.stream().anyMatch(s -> s.equals("UNREAD") || s.equals("FAILED"))) {
                codes.add("PICTURE_NOT_READ");
            }
            if (statuses.contains("INCOMPLETE")) {
                codes.add("PICTURE_INCOMPLETE");
            }
            if (statuses.contains("EMPTY")) {
                codes.add("PICTURE_NO_TEXT");
            }
        }
        return codes.stream().map(code -> coded("warning", code)).toList();
    }

    /** States or takes back that the design has no printed text. */
    public Optional<DesignView.Answer> declareNoText(Viewer viewer, UUID id, boolean declared) {
        return act(viewer, id, declared ? "declared" : "undeclared", actor -> service.declareNoText(actor, id, declared));
    }

    /** Confirms the design the person saw. */
    public Optional<DesignView.Answer> confirm(Viewer viewer, UUID id, String identity) {
        return act(viewer, id, "confirmed", actor -> service.confirm(actor, id, identity));
    }

    public Optional<DesignView.Answer> revoke(Viewer viewer, UUID id) {
        return act(viewer, id, "revoked", actor -> service.revoke(actor, id));
    }

    private Optional<DesignView.Answer> act(Viewer viewer, UUID id, String done, java.util.function.Consumer<Actor> action) {
        Actor actor = viewer.actor();
        if (access.listing(actor, id).isEmpty()) {
            return Optional.empty();
        }
        try {
            action.accept(actor);
        } catch (WorkspaceException e) {
            if (e.code().equals(WorkspaceException.UNKNOWN_LISTING)) {
                return Optional.empty();
            }
            if (e.code().equals("forbidden")) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN);
            }
            return Optional.of(new DesignView.Answer("REJECTED", messages.get("workspace.error." + e.code())));
        }
        return Optional.of(new DesignView.Answer("DONE", messages.get("workspace.design.done." + done)));
    }

    private Coded coded(String group, String code) {
        return new Coded(code, messages.get("workspace.design." + group + "." + code.toUpperCase(Locale.ROOT)));
    }

    private static String pictureId(String picture) {
        return picture.substring(0, picture.indexOf(':'));
    }

    private static java.util.stream.Stream<String> images(String joined) {
        return joined == null || joined.isEmpty() ? java.util.stream.Stream.empty() : Arrays.stream(joined.split(","));
    }

    /** The lines of the two texts as one list: the longest run of lines in both stays, the rest is removed or added. */
    static List<DesignView.Line> diff(String before, String after) {
        String[] a = before == null ? new String[0] : before.split("\\R");
        String[] b = after == null ? new String[0] : after.split("\\R");
        int[][] same = new int[a.length + 1][b.length + 1];
        for (int i = a.length - 1; i >= 0; i--) {
            for (int j = b.length - 1; j >= 0; j--) {
                same[i][j] = a[i].equals(b[j]) ? same[i + 1][j + 1] + 1 : Math.max(same[i + 1][j], same[i][j + 1]);
            }
        }
        List<DesignView.Line> lines = new ArrayList<>();
        int i = 0;
        int j = 0;
        while (i < a.length || j < b.length) {
            if (i < a.length && j < b.length && a[i].equals(b[j])) {
                lines.add(new DesignView.Line("SAME", a[i]));
                i++;
                j++;
            } else if (i < a.length && (j == b.length || same[i + 1][j] >= same[i][j + 1])) {
                lines.add(new DesignView.Line("REMOVED", a[i++]));
            } else {
                lines.add(new DesignView.Line("ADDED", b[j++]));
            }
        }
        return lines;
    }
}
