package com.thanhdatpb.listingguard.api.console.workspace;

import com.thanhdatpb.listingguard.api.console.ConsoleMessages;
import com.thanhdatpb.listingguard.api.console.ConsoleUser;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess.Actor;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.assets.AssetProperties;
import com.thanhdatpb.listingguard.api.workspace.assets.ListingAssets;
import com.thanhdatpb.listingguard.api.workspace.assets.ListingAssets.Asset;
import com.thanhdatpb.listingguard.api.workspace.assets.ListingAssets.AssetException;
import com.thanhdatpb.listingguard.api.workspace.assets.ListingAssets.Kind;
import com.thanhdatpb.listingguard.image.upload.UploadedImage;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/**
 * The mockup and design pictures of a stored listing (ADR-081 §1.4): a page that lists them, the picture itself, the upload and the removal. It exists only
 * while the workspace, the Console and {@code listing-guard.workspace.assets.enabled} are on; otherwise every path below is a 404. Who may look, add and remove
 * is {@link ListingAssets}'s (who may see the listing, and who may edit it): a listing the person may not see, and a picture of another listing, are a 404. A
 * picture is served by the application, never from a public address, {@code no-store}, with the type found in its bytes and {@code nosniff}. The name of the
 * uploaded file is never read, kept or logged. The POSTs carry the CSRF token like every console form.
 */
@Controller
@RequestMapping("/console/workspace/listings/{id}/assets")
@ConditionalOnExpression("${listing-guard.workspace.enabled:false} && ${listing-guard.console.enabled:false} && ${listing-guard.workspace.assets.enabled:false}")
public class ConsoleListingAssetController {

    /** One row of the page. */
    public record AssetRow(UUID id, int number, String kindLabel, String mime, String dimensions, String size, String href) {
    }

    private final WorkspaceAccess access;
    private final ListingAssets assets;
    private final AssetProperties properties;
    private final ConsoleMessages messages;

    public ConsoleListingAssetController(WorkspaceAccess access, ListingAssets assets, AssetProperties properties, ConsoleMessages messages) {
        this.access = access;
        this.assets = assets;
        this.properties = properties;
        this.messages = messages;
    }

    private Actor actor(ConsoleUser user) {
        return access.actor(user).orElseThrow(() -> new ResponseStatusException(HttpStatus.FORBIDDEN));
    }

    private Listing listing(Actor actor, UUID id) {
        return access.listing(actor, id).filter(listing -> listing.deletedAt() == null).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    }

    private boolean canEdit(Actor actor, Listing listing) {
        return access.canEdit(actor, listing.accountId(), listing.ownerAccountId());
    }

    private static void noStore(HttpServletResponse response) {
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
    }

    private static String address(UUID id) {
        return "/console/workspace/listings/" + id + "/assets";
    }

    @GetMapping
    public String page(@AuthenticationPrincipal ConsoleUser user, @PathVariable UUID id, Model model, HttpServletResponse response) {
        noStore(response);
        Actor actor = actor(user);
        fill(model, actor, listing(actor, id));
        return "console/listing-assets";
    }

    @GetMapping("/{assetId}/file")
    public ResponseEntity<byte[]> file(@AuthenticationPrincipal ConsoleUser user, @PathVariable UUID id, @PathVariable UUID assetId) {
        Actor actor = actor(user);
        listing(actor, id);
        ListingAssets.Content content = assets.read(actor, id, assetId).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(content.mime()))
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .header("X-Content-Type-Options", "nosniff")
                .header(HttpHeaders.CONTENT_DISPOSITION, "inline")
                .header("Content-Security-Policy", "default-src 'none'; sandbox")
                .body(content.bytes());
    }

    @PostMapping
    public String upload(@AuthenticationPrincipal ConsoleUser user, @PathVariable UUID id, @RequestParam(name = "file", required = false) MultipartFile file,
                         @RequestParam(name = "kind", defaultValue = "MOCKUP") String kind, Model model, RedirectAttributes redirect,
                         HttpServletResponse response) {
        noStore(response);
        Actor actor = actor(user);
        Listing listing = listing(actor, id);
        if (!canEdit(actor, listing)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        Kind chosen;
        try {
            chosen = Kind.valueOf(kind.strip().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        if (file == null || file.isEmpty()) {
            return refused(model, actor, listing, response, HttpStatus.UNPROCESSABLE_ENTITY, "empty");
        }
        // the size is asked before the bytes are read into memory
        if (file.getSize() > UploadedImage.MAX_BYTES) {
            return refused(model, actor, listing, response, HttpStatus.CONTENT_TOO_LARGE, "too-large");
        }
        try {
            assets.add(actor, id, chosen, file.getBytes());
        } catch (IOException e) {
            return refused(model, actor, listing, response, HttpStatus.UNPROCESSABLE_ENTITY, "empty");
        } catch (AssetException e) {
            return switch (e.reason()) {
                case NOT_FOUND -> throw new ResponseStatusException(HttpStatus.NOT_FOUND);
                case FORBIDDEN -> throw new ResponseStatusException(HttpStatus.FORBIDDEN);
                case NOT_A_PICTURE -> refused(model, actor, listing, response, HttpStatus.UNSUPPORTED_MEDIA_TYPE, "unsupported");
                case TOO_MANY -> refused(model, actor, listing, response, HttpStatus.CONFLICT, "limit-reached");
                case BUSY -> {
                    response.setHeader(HttpHeaders.RETRY_AFTER, "5");
                    yield refused(model, actor, listing, response, HttpStatus.SERVICE_UNAVAILABLE, "busy");
                }
            };
        }
        redirect.addFlashAttribute("notice", messages.get("workspace.asset.uploaded"));
        return "redirect:" + address(id);
    }

    @PostMapping("/{assetId}/delete")
    public String delete(@AuthenticationPrincipal ConsoleUser user, @PathVariable UUID id, @PathVariable UUID assetId, RedirectAttributes redirect,
                         HttpServletResponse response) {
        noStore(response);
        Actor actor = actor(user);
        if (!canEdit(actor, listing(actor, id))) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        if (!assets.remove(actor, id, assetId)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        redirect.addFlashAttribute("notice", messages.get("workspace.asset.deleted"));
        return "redirect:" + address(id);
    }

    private static long megabytes() {
        return UploadedImage.MAX_BYTES / (1024 * 1024);
    }

    private static long megapixels() {
        return UploadedImage.MAX_PIXELS / 1_000_000;
    }

    private String refused(Model model, Actor actor, Listing listing, HttpServletResponse response, HttpStatus status, String reason) {
        response.setStatus(status.value());
        fill(model, actor, listing);
        model.addAttribute("error", messages.get("workspace.asset.error." + reason, Long.toString(megabytes()), Long.toString(megapixels()),
                Integer.toString(properties.maxPerListing())));
        return "console/listing-assets";
    }

    private void fill(Model model, Actor actor, Listing listing) {
        List<Asset> found = assets.list(actor, listing.id());
        List<AssetRow> rows = new ArrayList<>();
        for (Asset asset : found) {
            rows.add(new AssetRow(asset.id(), rows.size() + 1, messages.get("workspace.asset.kind." + asset.kind().name()), asset.mime(),
                    asset.width() + " x " + asset.height(), Long.toString(Math.max(1, asset.bytes() / 1024)), address(listing.id()) + "/" + asset.id() + "/file"));
        }
        boolean canEdit = canEdit(actor, listing);
        model.addAttribute("listing", listing);
        model.addAttribute("rows", rows);
        model.addAttribute("canEdit", canEdit);
        model.addAttribute("canAdd", canEdit && found.size() < properties.maxPerListing());
        model.addAttribute("limitMegabytes", Long.toString(megabytes()));
        model.addAttribute("limitMegapixels", Long.toString(megapixels()));
        model.addAttribute("limitCount", Integer.toString(properties.maxPerListing()));
    }
}
