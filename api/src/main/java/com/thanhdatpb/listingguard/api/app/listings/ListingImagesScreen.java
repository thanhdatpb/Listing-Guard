package com.thanhdatpb.listingguard.api.app.listings;

import com.thanhdatpb.listingguard.api.aidisclosure.AiDisclosure;
import com.thanhdatpb.listingguard.api.app.AppNavEnabled;
import com.thanhdatpb.listingguard.api.app.Viewer;
import com.thanhdatpb.listingguard.api.app.listings.ListingImagesView.Image;
import com.thanhdatpb.listingguard.api.app.listings.ListingImagesView.ImageAiFinding;
import com.thanhdatpb.listingguard.api.app.listings.ListingImagesView.ImageAnswer;
import com.thanhdatpb.listingguard.api.app.listings.ListingImagesView.ImageText;
import com.thanhdatpb.listingguard.api.app.listings.ListingImagesView.ReadFinding;
import com.thanhdatpb.listingguard.api.app.listings.ListingImagesView.ReadLine;
import com.thanhdatpb.listingguard.api.app.listings.ListingImagesView.Images;
import com.thanhdatpb.listingguard.api.app.listings.ListingPageScreen.Found;
import com.thanhdatpb.listingguard.api.app.listings.ListingPageScreen.FoundListing;
import com.thanhdatpb.listingguard.api.app.look.PictureMark;
import com.thanhdatpb.listingguard.api.app.look.PictureObjectsScreen;
import com.thanhdatpb.listingguard.api.app.look.PictureObjectsView.SeenObject;
import com.thanhdatpb.listingguard.api.app.takedown.TakedownScreen;
import com.thanhdatpb.listingguard.api.app.takedown.TakedownView;
import com.thanhdatpb.listingguard.api.console.ConsoleMessages;
import com.thanhdatpb.listingguard.api.console.workspace.WorkspaceAuditViews;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess.Actor;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.assets.AssetProperties;
import com.thanhdatpb.listingguard.api.workspace.assets.PictureBoxes;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditModels.StoredFinding;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditStore;
import com.thanhdatpb.listingguard.api.workspace.audit.ListingAuditor;
import com.thanhdatpb.listingguard.api.workspace.assets.ImageTextReader;
import com.thanhdatpb.listingguard.api.workspace.assets.ListingAssets;
import com.thanhdatpb.listingguard.api.workspace.assets.ListingAssets.Asset;
import com.thanhdatpb.listingguard.api.workspace.assets.ListingAssets.AssetException;
import com.thanhdatpb.listingguard.api.workspace.assets.ListingAssets.Content;
import com.thanhdatpb.listingguard.api.workspace.assets.ListingAssets.Kind;
import com.thanhdatpb.listingguard.api.workspace.look.PictureLooks;
import com.thanhdatpb.listingguard.api.workspace.takedown.TakenDownDesigns.Subject;
import com.thanhdatpb.listingguard.image.ocr.ImageText.Box;
import com.thanhdatpb.listingguard.image.ocr.ImageText.Part;
import com.thanhdatpb.listingguard.image.upload.UploadedImage;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BiFunction;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

/**
 * "Ảnh" of a listing (ADR-094, step 7e): the mockups and designs kept with it, adding one and removing one. Every rule is the Console's, which this replaces
 * ({@link ListingAssets}): who may see the listing may look, who may edit it adds and removes, a picture is judged by what it contains and not by its name, and
 * a listing keeps a bounded number of them. A refusal a person can act on is an answer; a listing or a picture they may not see is a 404 and one they may not
 * change a 403. The page needs {@code listing-guard.workspace.assets.enabled}: without it every call is a 404.
 */
@Service
@ConditionalOnExpression(AppNavEnabled.EXPRESSION + " && ${listing-guard.workspace.families.enabled:false} && ${listing-guard.workspace.listing-page.enabled:false}")
public class ListingImagesScreen {

    private final ListingPageScreen pages;
    private final ObjectProvider<ListingAssets> assets;
    private final ObjectProvider<AssetProperties> properties;
    private final WorkspaceAccess access;
    private final ConsoleMessages messages;
    private final AiDisclosure disclosure;
    private final ObjectProvider<ImageTextReader> reader;
    private final ObjectProvider<AuditStore> audits;
    private final ObjectProvider<WorkspaceAuditViews> auditViews;
    private final ObjectProvider<PictureObjectsScreen> pictureObjects;
    private final ObjectProvider<PictureLooks> looks;
    private final ObjectProvider<TakedownScreen> takedowns;

    ListingImagesScreen(ListingPageScreen pages, ObjectProvider<ListingAssets> assets, ObjectProvider<AssetProperties> properties, WorkspaceAccess access,
                        ConsoleMessages messages, AiDisclosure disclosure, ObjectProvider<ImageTextReader> reader, ObjectProvider<AuditStore> audits,
                        ObjectProvider<WorkspaceAuditViews> auditViews, ObjectProvider<PictureObjectsScreen> pictureObjects, ObjectProvider<PictureLooks> looks,
                        ObjectProvider<TakedownScreen> takedowns) {
        this.takedowns = takedowns;
        this.pictureObjects = pictureObjects;
        this.looks = looks;
        this.audits = audits;
        this.auditViews = auditViews;
        this.reader = reader;
        this.disclosure = disclosure;
        this.pages = pages;
        this.assets = assets;
        this.properties = properties;
        this.access = access;
        this.messages = messages;
    }

    /** Whether the pictures of listings are kept at all: the page shows the way in only then. */
    public boolean available() {
        return assets.getIfAvailable() != null;
    }

    private ListingAssets service() {
        ListingAssets found = assets.getIfAvailable();
        if (found == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        return found;
    }

    private static long megabytes() {
        return UploadedImage.MAX_BYTES / (1024 * 1024);
    }

    private static long megapixels() {
        return UploadedImage.MAX_PIXELS / 1_000_000;
    }

    private boolean canEdit(Actor actor, Listing listing) {
        return access.canEdit(actor, listing.accountId(), listing.ownerAccountId());
    }

    /** The pictures of the listing; empty for a listing the person may not see. */
    public Optional<Images> read(Viewer viewer, UUID id) {
        ListingAssets service = service();
        Optional<FoundListing> found = pages.findListing(viewer, id);
        if (found.isEmpty()) {
            return Optional.empty();
        }
        Actor actor = found.get().actor();
        Listing listing = found.get().listing();
        List<Asset> kept = service.list(actor, listing);
        int max = properties.getObject().maxPerListing();
        boolean edit = canEdit(actor, listing);
        // the disclosure is a rule of Amazon US: other marketplaces are neither asked nor judged
        boolean amazon = found.get().account().marketplace().name().equals("AMAZON");
        Map<UUID, Read> texts = texts(service, actor, listing, edit);
        // the screen asks again while a picture is still to be read or its text still to be checked
        PictureObjectsScreen seen = pictureObjects.getIfAvailable();
        Map<UUID, PictureObjectsScreen.Shown> objects = seen == null ? Map.of()
                : seen.pictures(listing.clientId(), kept.stream().map(Asset::id).toList(), edit);
        boolean pending = texts.values().stream().map(Read::text).anyMatch(text -> text.status().equals("UNREAD") || !text.checked())
                || objects.values().stream().anyMatch(shown -> shown.picture().pending());
        TakedownScreen down = takedowns.getIfAvailable();
        Map<UUID, TakedownView.Match> takenDown = down == null ? Map.of() : down.ofListing(actor, listing.id());
        boolean record = down != null && down.canRecord(actor, listing);
        Map<UUID, String> elsewhere = record ? down.elsewhere(listing) : Map.of();
        return Optional.of(new Images(listing.id().toString(), listing.sku(), edit, edit && kept.size() < max, max, megabytes(), megapixels(), amazon, pending,
                kept.stream().map(asset -> {
                    Read read = texts.get(asset.id());
                    List<PictureMark> marks = new ArrayList<>(read == null ? List.of() : read.marks());
                    // the objects of the picture go on with the numbers of its text
                    PictureObjectsScreen.Shown shown = objects.get(asset.id());
                    if (shown != null) {
                        shown = shown.numbered(marks.stream().mapToInt(PictureMark::number).max().orElse(0) + 1);
                        for (SeenObject object : shown.picture().objects()) {
                            if (object.number() != null) {
                                marks.addAll(PictureMark.of(object.number(), object.level(), marked(object.number(), object.name(), object.levelLabel()),
                                        shown.places().get(object.code())));
                            }
                        }
                    }
                    return new Image(asset.id().toString(), asset.kind().name(), messages.get("workspace.asset.kind." + asset.kind().name()),
                            asset.mime(), asset.width(), asset.height(), Math.max(1, asset.bytes() / 1024), amazon ? asset.containsAiPerson() : null,
                            amazon ? aiFinding(asset) : null, read == null ? null : read.text(), shown == null ? null : shown.picture(),
                            takenDown.get(asset.id()), elsewhere.get(asset.id()), marks);
                }).toList(),
                down == null ? null : down.takedowns(Subject.listing(actor.clientId(), listing.id()), found.get().account().marketplace(), record)));
    }

    private String marked(int number, String what, String level) {
        return messages.get("app.picture.mark", Integer.toString(number), what, level);
    }

    /** What was read on one picture and found in it, and the places of what was found. */
    private record Read(ImageText text, List<PictureMark> marks) {
    }

    private Map<UUID, Read> texts(ListingAssets service, Actor actor, Listing listing, boolean edit) {
        AuditStore store = audits.getIfAvailable();
        WorkspaceAuditViews views = auditViews.getIfAvailable();
        Optional<AuditStore.AuditAndFindings> audit = store == null || views == null ? Optional.empty() : store.auditAndFindings(actor.clientId(), listing.id());
        boolean checked = audit.isPresent() && !audit.get().audit().picturesChanged();
        boolean on = reader.getIfAvailable() != null;
        Map<UUID, Read> texts = new HashMap<>();
        for (ListingAssets.Reading reading : service.readings(actor, listing)) {
            String status = reading.status() != null ? reading.status() : on ? "UNREAD" : "OFF";
            List<Box> lines = PictureBoxes.of(reading.boxes());
            List<PictureMark> marks = new ArrayList<>();
            List<ReadFinding> findings = new ArrayList<>();
            boolean unplaced = false;
            int next = 1;
            for (StoredFinding f : checked ? audit.get().findings() : List.<StoredFinding>of()) {
                if (!reading.assetId().equals(f.assetId()) || ListingAuditor.PICTURE_PACK.equals(f.pack())) {
                    continue;
                }
                WorkspaceAuditViews.PictureLine line = views.pictureLine(f);
                // what is only noted has no mark, and neither has what is said of the whole picture
                List<PictureMark> placed = f.level().weight() < 2 || !ListingAuditor.IMAGE_OCR_FIELD.equals(f.field()) ? List.of()
                        : PictureMark.of(next, f.level().weight() >= 3 ? "FIX" : "WATCH", marked(next, f.mark() == null ? line.source() : f.mark(), line.level()),
                                com.thanhdatpb.listingguard.image.ocr.ImageText.places(reading.text(), lines,
                                        f.hasSpan() ? new Part(f.spanStart(), f.spanEnd()) : null, f.mark()));
                findings.add(new ReadFinding(line.severity(), line.level(), line.message(), line.source(), line.mark(), placed.isEmpty() ? null : next));
                if (!placed.isEmpty()) {
                    marks.addAll(placed);
                    next++;
                }
                unplaced |= f.level().weight() >= 2 && ListingAuditor.IMAGE_OCR_FIELD.equals(f.field());
            }
            texts.put(reading.assetId(), new Read(new ImageText(status, messages.get("workspace.image.status." + status.toLowerCase(Locale.ROOT)), edit && on,
                    com.thanhdatpb.listingguard.image.ocr.ImageText.lines(reading.text()).stream().map(line -> new ReadLine(line.text(), line.unsure())).toList(),
                    checked, findings, unplaced && lines == null && edit && on ? messages.get("app.picture.unplaced") : null), marks));
        }
        return texts;
    }

    private ImageAiFinding aiFinding(Asset asset) {
        if (asset.facts() == null) {
            return null;
        }
        return disclosure.judge(asset.containsAiPerson(), asset.facts()).map(result -> new ImageAiFinding(result.reason(), result.severity(),
                messages.get("bulk.level." + result.severity().toLowerCase(Locale.ROOT)), messages.get("ai.disclosure." + result.reason()))).orElse(null);
    }

    /** Keeps the statement about an AI-generated person in one picture; null takes it back. */
    public Optional<ImageAnswer> declare(Viewer viewer, UUID id, UUID assetId, Boolean containsAiPerson) {
        ListingAssets service = service();
        Optional<Found> found = pages.find(viewer, id);
        if (found.isEmpty()) {
            return Optional.empty();
        }
        if (!canEdit(found.get().actor(), found.get().listing())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        try {
            service.declare(found.get().actor(), found.get().listing().id(), assetId, containsAiPerson);
        } catch (AssetException e) {
            throw new ResponseStatusException(e.reason() == AssetException.Reason.FORBIDDEN ? HttpStatus.FORBIDDEN : HttpStatus.NOT_FOUND);
        }
        return Optional.of(new ImageAnswer("DONE", messages.get("workspace.asset.ai.saved")));
    }

    /** The bytes of one picture of a listing the person sees; empty when there is no such picture. */
    public Optional<Content> file(Viewer viewer, UUID id, UUID assetId) {
        ListingAssets service = service();
        Optional<Found> found = pages.find(viewer, id);
        if (found.isEmpty()) {
            return Optional.empty();
        }
        return service.read(found.get().actor(), found.get().listing(), assetId);
    }

    /**
     * Keeps a picture with the listing. {@code size} is the size the request says, asked before the bytes are read into memory; {@code bytes} is null when the
     * file could not be read.
     */
    public Optional<ImageAnswer> add(Viewer viewer, UUID id, String kind, long size, byte[] bytes, Boolean containsAiPerson) {
        ListingAssets service = service();
        Optional<Found> found = pages.find(viewer, id);
        if (found.isEmpty()) {
            return Optional.empty();
        }
        Kind chosen;
        try {
            chosen = Kind.valueOf(kind == null ? "MOCKUP" : kind.strip().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        Actor actor = found.get().actor();
        if (!canEdit(actor, found.get().listing())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        if (bytes == null || size <= 0) {
            return Optional.of(refused("empty"));
        }
        if (size > UploadedImage.MAX_BYTES) {
            return Optional.of(refused("too-large"));
        }
        try {
            service.add(actor, found.get().listing().id(), chosen, bytes, containsAiPerson);
        } catch (AssetException e) {
            return Optional.of(switch (e.reason()) {
                case NOT_FOUND -> throw new ResponseStatusException(HttpStatus.NOT_FOUND);
                case FORBIDDEN -> throw new ResponseStatusException(HttpStatus.FORBIDDEN);
                case NOT_A_PICTURE -> refused("unsupported");
                case TOO_MANY -> refused("limit-reached");
                case BUSY -> refused("busy");
            });
        }
        return Optional.of(new ImageAnswer("DONE", messages.get("workspace.asset.uploaded")));
    }

    /** Removes one picture. */
    public Optional<ImageAnswer> remove(Viewer viewer, UUID id, UUID assetId) {
        ListingAssets service = service();
        Optional<Found> found = pages.find(viewer, id);
        if (found.isEmpty()) {
            return Optional.empty();
        }
        if (!canEdit(found.get().actor(), found.get().listing())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        try {
            if (!service.remove(found.get().actor(), found.get().listing().id(), assetId)) {
                throw new ResponseStatusException(HttpStatus.NOT_FOUND);
            }
        } catch (AssetException e) {
            throw new ResponseStatusException(e.reason() == AssetException.Reason.FORBIDDEN ? HttpStatus.FORBIDDEN : HttpStatus.NOT_FOUND);
        }
        return Optional.of(new ImageAnswer("DONE", messages.get("workspace.asset.deleted")));
    }

    /** What asking to read a picture again came to: an {@code answer} to show, or else {@code retryAfter} seconds to wait, {@code busy} or asked too often. */
    public record Reread(ImageAnswer answer, long retryAfter, boolean busy) {
    }

    /** Reads the text on one picture again (ADR-104), with the rights of adding one. */
    public Optional<Reread> readAgain(Viewer viewer, UUID id, UUID assetId) {
        service();
        Optional<Found> found = pages.find(viewer, id);
        if (found.isEmpty()) {
            return Optional.empty();
        }
        if (!canEdit(found.get().actor(), found.get().listing())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        ImageTextReader text = reader.getIfAvailable();
        if (text == null) {
            return Optional.of(new Reread(new ImageAnswer("REJECTED", messages.get("workspace.asset.read.off")), 0, false));
        }
        ImageTextReader.Answer answer;
        try {
            answer = text.readAgain(found.get().actor(), found.get().listing(), assetId);
        } catch (AssetException e) {
            throw new ResponseStatusException(e.reason() == AssetException.Reason.FORBIDDEN ? HttpStatus.FORBIDDEN : HttpStatus.NOT_FOUND);
        }
        return Optional.of(switch (answer.outcome()) {
            case READ -> new Reread(new ImageAnswer("DONE", messages.get("workspace.asset.read.done")), 0, false);
            case NOT_READY -> new Reread(new ImageAnswer("REJECTED", messages.get("workspace.asset.read.not-ready")), 0, false);
            case BUSY -> new Reread(null, answer.retryAfter(), true);
            case LIMITED -> new Reread(null, answer.retryAfter(), false);
        });
    }

    /** Keeps the person's answers about an object of one picture (ADR-112), with the rights of adding one; empty for a listing they do not see. */
    public Optional<ImageAnswer> answerObject(Viewer viewer, UUID id, UUID assetId, String code, Map<String, Boolean> answers) {
        return onPicture(viewer, id, assetId, (actor, kept) -> switch (kept.answer(actor.clientId(), assetId, code, answers, actor.accountId())) {
            case KEPT -> new ImageAnswer("DONE", messages.get("app.objects.done.answer"));
            case NOT_SEEN -> new ImageAnswer("REJECTED", messages.get("app.objects.error.not_seen"));
            case INCOMPLETE -> new ImageAnswer("REJECTED", messages.get("app.objects.error.incomplete"));
        });
    }

    /** Puts a picture that could not be looked at back in front of the job; empty for a listing the person does not see. */
    public Optional<ImageAnswer> lookAgain(Viewer viewer, UUID id, UUID assetId) {
        return onPicture(viewer, id, assetId, (actor, kept) -> kept.lookAgain(actor.clientId(), assetId)
                ? new ImageAnswer("DONE", messages.get("app.objects.done.look"))
                : new ImageAnswer("REJECTED", messages.get("app.objects.error.not_failed")));
    }

    /** Keeps that the listing was taken down (ADR-119); empty for a listing the person does not see. */
    public Optional<ImageAnswer> recordTakedown(Viewer viewer, UUID id, TakedownView.Report report) {
        return onTakedowns(viewer, id, (found, down) -> down.record(Subject.listing(found.actor().clientId(), found.listing().id()), found.account().marketplace(), report,
                found.actor().accountId()));
    }

    /** Takes back that the listing was taken down; empty for a listing the person does not see. */
    public Optional<ImageAnswer> undoTakedown(Viewer viewer, UUID id, UUID takedownId) {
        return onTakedowns(viewer, id, (found, down) -> down.undo(Subject.listing(found.actor().clientId(), found.listing().id()), takedownId, found.actor().accountId()));
    }

    private Optional<ImageAnswer> onTakedowns(Viewer viewer, UUID id, BiFunction<Found, TakedownScreen, TakedownScreen.Said> act) {
        service();
        TakedownScreen down = takedowns.getIfAvailable();
        if (down == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        Optional<Found> found = pages.find(viewer, id);
        if (found.isEmpty()) {
            return Optional.empty();
        }
        if (!down.canRecord(found.get().actor(), found.get().listing())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        TakedownScreen.Said said = act.apply(found.get(), down);
        return Optional.of(new ImageAnswer(said.done() ? "DONE" : "REJECTED", said.notice()));
    }

    /** One picture of a listing the person may edit; 404 for no such picture of this listing, 403 without the right. */
    private Optional<ImageAnswer> onPicture(Viewer viewer, UUID id, UUID assetId, BiFunction<Actor, PictureLooks, ImageAnswer> act) {
        ListingAssets service = service();
        PictureLooks kept = looks.getIfAvailable();
        if (kept == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        Optional<Found> found = pages.find(viewer, id);
        if (found.isEmpty()) {
            return Optional.empty();
        }
        Actor actor = found.get().actor();
        if (!canEdit(actor, found.get().listing())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        if (service.readings(actor, found.get().listing()).stream().noneMatch(picture -> picture.assetId().equals(assetId))) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        return Optional.of(act.apply(actor, kept));
    }

    private ImageAnswer refused(String reason) {
        return new ImageAnswer("REJECTED", messages.get("workspace.asset.error." + reason, Long.toString(megabytes()), Long.toString(megapixels()),
                Integer.toString(properties.getObject().maxPerListing())));
    }
}
