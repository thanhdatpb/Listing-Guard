package com.thanhdatpb.listingguard.api.console.workspace;

import com.thanhdatpb.listingguard.api.console.ConsoleMessages;
import com.thanhdatpb.listingguard.api.console.ConsoleUser;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess.Actor;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.asset.AssetEnabled;
import com.thanhdatpb.listingguard.api.workspace.asset.AssetModels.Asset;
import com.thanhdatpb.listingguard.api.workspace.asset.AssetModels.AssetException;
import com.thanhdatpb.listingguard.api.workspace.asset.AssetModels.Kind;
import com.thanhdatpb.listingguard.api.workspace.asset.AssetModels.Problem;
import com.thanhdatpb.listingguard.api.workspace.asset.ListingAssets;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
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
 * The mockup and design images of a listing (ADR-081 §1.4): a page that lists them, the image itself, the upload and the removal. It exists only while
 * {@code listing-guard.workspace.assets.enabled} is true (with the workspace and the Console); without it every path below is a 404. Who may look is who
 * may see the listing, and who may add or remove is who may edit it ({@code WorkspaceAccess}, so the projects decide while they are on); a listing of another
 * client or of a project the person may not see, and an image of another listing, are a 404. The image is served by the application, never from a public
 * address, {@code no-store}, with the type the check found and {@code nosniff}. The name of the uploaded file is never read, kept or logged. The POSTs carry
 * the CSRF token like every console form.
 */
@Controller
@RequestMapping("/console/workspace/listings/{id}/assets")
@AssetEnabled
public class ConsoleListingAssetController {

    /** One row of the page. */
    public record AssetRow(UUID id, int number, String kindLabel, String mime, String dimensions, String size, String href) {
    }

    private final WorkspaceAccess access;
    private final ListingAssets assets;
    private final ConsoleMessages messages;

    public ConsoleListingAssetController(WorkspaceAccess access, ListingAssets assets, ConsoleMessages messages) {
        this.access = access;
        this.assets = assets;
        this.messages = messages;
    }

    private Actor actor(ConsoleUser user) {
        return access.actor(user).orElseThrow(() -> new ResponseStatusException(HttpStatus.FORBIDDEN));
    }

    private Listing listing(Actor actor, UUID id) {
        return access.listing(actor, id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    }

    private Listing editable(Actor actor, UUID id) {
        Listing listing = listing(actor, id);
        if (!access.canEdit(actor, listing.accountId(), listing.ownerAccountId())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        return listing;
    }

    private static void noStore(HttpServletResponse response) {
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
    }

    @GetMapping
    public String page(@AuthenticationPrincipal ConsoleUser user, @PathVariable UUID id, Model model, HttpServletResponse response) {
        noStore(response);
        Actor actor = actor(user);
        Listing listing = listing(actor, id);
        fill(model, actor, listing);
        return "console/listing-assets";
    }

    @GetMapping("/{assetId}/file")
    public ResponseEntity<byte[]> file(@AuthenticationPrincipal ConsoleUser user, @PathVariable UUID id, @PathVariable UUID assetId) {
        Actor actor = actor(user);
        listing(actor, id);
        Asset asset = assets.find(actor.clientId(), id, assetId).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        byte[] bytes = assets.read(asset).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(asset.mime()))
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .header("X-Content-Type-Options", "nosniff")
                .header(HttpHeaders.CONTENT_DISPOSITION, "inline")
                .header("Content-Security-Policy", "default-src 'none'; sandbox")
                .body(bytes);
    }

    @PostMapping
    public String upload(@AuthenticationPrincipal ConsoleUser user, @PathVariable UUID id,
                         @RequestParam(name = "file", required = false) MultipartFile file,
                         @RequestParam(name = "kind", defaultValue = "MOCKUP") String kind,
                         Model model, RedirectAttributes redirect, HttpServletResponse response) {
        noStore(response);
        Actor actor = actor(user);
        Listing listing = editable(actor, id);
        Kind chosen;
        try {
            chosen = Kind.valueOf(kind.strip().toUpperCase(java.util.Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        try {
            if (file == null || file.isEmpty()) {
                throw new AssetException(Problem.EMPTY);
            }
            if (file.getSize() > assets.properties().maxBytes().toBytes()) {
                throw new AssetException(Problem.TOO_LARGE);
            }
            byte[] bytes;
            try (InputStream in = file.getInputStream()) {
                bytes = assets.intake().read(in);
            } catch (IOException e) {
                throw new AssetException(Problem.CORRUPT);
            }
            assets.add(actor.clientId(), listing.id(), actor.accountId(), chosen, bytes);
            redirect.addFlashAttribute("notice", messages.get("workspace.asset.uploaded"));
            return "redirect:/console/workspace/listings/" + id + "/assets";
        } catch (AssetException e) {
            response.setStatus(e.problem().status().value());
            if (e.problem().status() == HttpStatus.SERVICE_UNAVAILABLE) {
                response.setHeader(HttpHeaders.RETRY_AFTER, "5");
            }
            fill(model, actor, listing);
            model.addAttribute("error", messages.get("workspace.asset.error." + e.problem().key(),
                    Long.toString(assets.properties().maxBytes().toBytes() / 1024), Long.toString(assets.properties().maxPixels() / 1_000_000),
                    Integer.toString(assets.properties().maxPerListing())));
            return "console/listing-assets";
        }
    }

    @PostMapping("/{assetId}/delete")
    public String delete(@AuthenticationPrincipal ConsoleUser user, @PathVariable UUID id, @PathVariable UUID assetId, RedirectAttributes redirect,
                         HttpServletResponse response) {
        noStore(response);
        Actor actor = actor(user);
        editable(actor, id);
        if (!assets.remove(actor.clientId(), id, assetId)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        redirect.addFlashAttribute("notice", messages.get("workspace.asset.deleted"));
        return "redirect:/console/workspace/listings/" + id + "/assets";
    }

    private void fill(Model model, Actor actor, Listing listing) {
        List<Asset> found = assets.list(actor.clientId(), listing.id());
        List<AssetRow> rows = new ArrayList<>();
        for (Asset asset : found) {
            int number = rows.size() + 1;
            rows.add(new AssetRow(asset.id(), number, messages.get("workspace.asset.kind." + asset.kind().name()), asset.mime(),
                    asset.width() + " x " + asset.height(), Long.toString(Math.max(1, asset.bytes() / 1024)),
                    "/console/workspace/listings/" + listing.id() + "/assets/" + asset.id() + "/file"));
        }
        boolean canEdit = access.canEdit(actor, listing.accountId(), listing.ownerAccountId());
        model.addAttribute("listing", listing);
        model.addAttribute("rows", rows);
        model.addAttribute("canEdit", canEdit);
        model.addAttribute("canAdd", canEdit && found.size() < assets.properties().maxPerListing());
        model.addAttribute("limitKb", Long.toString(assets.properties().maxBytes().toBytes() / 1024));
        model.addAttribute("limitMegapixels", Long.toString(assets.properties().maxPixels() / 1_000_000));
        model.addAttribute("limitCount", Integer.toString(assets.properties().maxPerListing()));
    }
}
