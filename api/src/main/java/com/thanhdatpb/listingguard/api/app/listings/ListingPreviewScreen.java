package com.thanhdatpb.listingguard.api.app.listings;

import com.fasterxml.jackson.databind.JsonNode;
import com.thanhdatpb.listingguard.api.app.AppNavEnabled;
import com.thanhdatpb.listingguard.api.app.Coded;
import com.thanhdatpb.listingguard.api.app.Viewer;
import com.thanhdatpb.listingguard.api.app.listings.ListingPageScreen.Found;
import com.thanhdatpb.listingguard.api.app.listings.ListingPageView.Risk;
import com.thanhdatpb.listingguard.api.app.listings.ListingPreviewView.Check;
import com.thanhdatpb.listingguard.api.app.listings.ListingPreviewView.Issue;
import com.thanhdatpb.listingguard.api.app.listings.ListingPreviewView.Labels;
import com.thanhdatpb.listingguard.api.app.listings.ListingPreviewView.Mark;
import com.thanhdatpb.listingguard.api.app.listings.ListingPreviewView.MissingField;
import com.thanhdatpb.listingguard.api.app.listings.ListingPreviewView.Picture;
import com.thanhdatpb.listingguard.api.app.listings.ListingPreviewView.Product;
import com.thanhdatpb.listingguard.api.app.listings.ListingPreviewView.RowChoice;
import com.thanhdatpb.listingguard.api.console.ConsoleDates;
import com.thanhdatpb.listingguard.api.console.ConsoleMessages;
import com.thanhdatpb.listingguard.api.console.workspace.FindingsPanel;
import com.thanhdatpb.listingguard.api.console.workspace.WorkspaceAuditViews;
import com.thanhdatpb.listingguard.api.workspace.ListingContent;
import com.thanhdatpb.listingguard.api.workspace.ListingStatusService;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceListings;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTemplates;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.Marketplace;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.TemplateKind;
import com.thanhdatpb.listingguard.api.workspace.assets.ListingAssets;
import com.thanhdatpb.listingguard.api.workspace.assets.ListingAssets.Asset;
import com.thanhdatpb.listingguard.api.workspace.assets.ListingAssets.Kind;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditModels.StoredAudit;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditModels.StoredFinding;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditStore;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditTypes.State;
import com.thanhdatpb.listingguard.api.workspace.audit.FieldTexts;
import com.thanhdatpb.listingguard.api.workspace.family.FamilyModels.Family;
import com.thanhdatpb.listingguard.api.workspace.profile.RuleProfiles;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.stereotype.Service;

/**
 * The tab "Xem trước" of a listing, read (ADR-121): the saved listing as its marketplace would draw it. The product is built from the standard fields of the row,
 * not from the columns a set shows, and it holds only what the listing says; the marks are the stored findings, whose places are places in those same fields. The
 * pictures of a set are often kept with its parent, so a child without a mockup of its own is drawn with those of the parent. Who may see it is who may see the
 * page of the listing. Nothing is written.
 */
@Service
@ConditionalOnExpression(AppNavEnabled.EXPRESSION + " && ${listing-guard.workspace.families.enabled:false} && ${listing-guard.workspace.listing-page.enabled:false}"
        + " && ${" + ListingPreviewScreen.FLAG + ":false}")
public class ListingPreviewScreen {

    public static final String FLAG = "listing-guard.workspace.listing-preview.enabled";

    static final String CLOTHING = "CLOTHING";
    static final String HOME_VERTICAL = "HOME_VERTICAL";
    static final String HOME_HORIZONTAL = "HOME_HORIZONTAL";

    /** The words of a product type that is worn; any other named type starts as a thing for the home, and one that is not named as clothing. */
    private static final Set<String> WORN = Set.of("SHIRT", "TSHIRT", "SWEATSHIRT", "HOODIE", "SWEATER", "JACKET", "COAT", "DRESS", "PANTS", "SHORTS", "SKIRT", "SOCKS",
            "HAT", "CAP", "BEANIE", "PAJAMAS", "SLEEPWEAR", "ROBE", "SWIMWEAR", "UNDERWEAR", "LEGGINGS", "SHOES", "SLIPPER", "SANDAL", "GLOVES", "SCARF", "COSTUME",
            "APPAREL", "CLOTHING", "JERSEY", "ONESIE", "OUTFIT", "BLOUSE", "VEST");
    private static final Pattern ITEM = Pattern.compile("(bullet_points|tags)\\[(\\d+)]");
    private static final List<String> AMAZON_FIELDS = List.of("title", "brand", "price", "bullet_points", "description", "product_type");
    private static final List<String> ETSY_FIELDS = List.of("title", "price", "category", "description", "materials", "tags");

    private final ListingPageScreen pages;
    private final ListingContent content;
    private final WorkspaceTemplates templates;
    private final WorkspaceListings listings;
    private final ObjectProvider<ListingAssets> assets;
    private final ObjectProvider<AuditStore> audits;
    private final ObjectProvider<WorkspaceAuditViews> auditViews;
    private final ListingStatusService statusService;
    private final ConsoleMessages messages;

    ListingPreviewScreen(ListingPageScreen pages, ListingContent content, WorkspaceTemplates templates, WorkspaceListings listings, ObjectProvider<ListingAssets> assets,
                         ObjectProvider<AuditStore> audits, ObjectProvider<WorkspaceAuditViews> auditViews, ListingStatusService statusService,
                         ConsoleMessages messages) {
        this.pages = pages;
        this.content = content;
        this.templates = templates;
        this.listings = listings;
        this.assets = assets;
        this.audits = audits;
        this.auditViews = auditViews;
        this.statusService = statusService;
        this.messages = messages;
    }

    /** The findings of a row: the state of the check, what it found and where in the texts. */
    private record Checked(Check check, List<Issue> issues, List<Mark> marks) {
    }

    /**
     * What the gallery is drawn with: the pictures kept with the listing {@code owner}, which is the parent when {@code borrowed}. It is one or the other, never a mix:
     * a child with a mockup of its own has only its own.
     */
    private record Gallery(Listing owner, List<Asset> mockups, Map<String, String> names, boolean borrowed) {
    }

    /**
     * The preview of the listing {@code id}, or of the listing {@code row} of the set it is in. Empty for a listing the person may not see and for a row that is not
     * in the set.
     */
    public Optional<ListingPreviewView> preview(Viewer viewer, UUID id, UUID row) {
        return pages.find(viewer, id).flatMap(found -> {
            UUID wanted = row == null ? opened(found) : row;
            return found.family().members().stream().filter(member -> member.id().equals(wanted)).findFirst().map(listing -> preview(found, listing));
        });
    }

    /** The listing drawn when no row was chosen: the one of the address, and for the address of a whole set its first child, because the parent has no price and is not sold. */
    private static UUID opened(Found found) {
        Family family = found.family();
        return isParent(found, found.listing()) ? family.children().get(0).id() : found.listing().id();
    }

    private static boolean isParent(Found found, Listing listing) {
        Listing parent = found.family().parent();
        return parent != null && !found.single() && listing.id().equals(parent.id());
    }

    private ListingPreviewView preview(Found found, Listing listing) {
        Marketplace marketplace = found.account().marketplace();
        boolean amazon = marketplace == Marketplace.AMAZON;
        // the columns of the row are the source, built as the import builds them; a row whose template is gone keeps the fields it was stored with
        JsonNode fields = templates.find(listing.clientId(), listing.templateId())
                .<JsonNode>map(template -> content.fields(marketplace, template, listing.data())).orElse(listing.fields());
        Map<String, String> texts = FieldTexts.of(fields);
        boolean parent = isParent(found, listing);
        PreviewVariants.Variants variants = PreviewVariants.of(found.family(), listing.id());
        List<RowChoice> rows = found.family().members().stream().map(member -> new RowChoice(member.id().toString(), member.sku(), isParent(found, member),
                variants.names().getOrDefault(member.id(), ""))).toList();
        Boolean customized = amazon ? customized(found, listing, parent) : null;
        Product product = product(found, listing, fields, texts, amazon, customized);
        ListingAssets service = assets.getIfAvailable();
        List<Asset> kept = service == null ? List.of() : service.list(found.actor(), listing);
        Gallery gallery = gallery(service, found, listing, parent, kept);
        Checked checked = checked(found, listing, texts, names(kept), gallery);
        return new ListingPreviewView(found.family().rootId().toString(), marketplace.name(), amazon ? layout(product.productType()) : null,
                amazon ? layouts() : List.of(), listing.id().toString(), rows, product, pictures(gallery), pictureNote(listing, gallery),
                amazon && customized == null ? messages.get("app.preview.customize.unknown") : null,
                variants.groups(), checked.check(), checked.issues(), checked.marks(), missing(fields, amazon, parent), labels());
    }

    // ------------------------------------------------------------------ the product

    private Product product(Found found, Listing listing, JsonNode fields, Map<String, String> texts, boolean amazon, Boolean customized) {
        String type = text(fields, "product_type");
        String category = text(fields, "category");
        List<String> place = amazon ? type == null ? List.of() : List.of(type)
                : category == null ? List.of() : Arrays.stream(category.split(">")).map(String::strip).filter(part -> !part.isEmpty()).toList();
        return new Product(found.account().name(), listing.marketplaceState().itemId(), texts.get("title"), texts.get("brand"), text(fields, "price"),
                text(fields, "quantity"), list(texts, "bullet_points"), texts.get("description"), list(texts, "tags"), list(fields.get("materials")),
                text(fields, "who_made"), text(fields, "when_made"), place, type, texts.get("search_terms"), texts.get("item_highlights"),
                text(fields, "personalization"), customized, PreviewVariants.attributesOf(fields));
    }

    /**
     * Whether the listing has an Amazon Custom row that says more than its SKU; for the parent, whether a listing of its set has one. Null while no Customize file of the
     * account was ever read: a missing row then says nothing.
     */
    private Boolean customized(Found found, Listing listing, boolean parent) {
        List<String> skus = parent ? found.family().members().stream().map(Listing::sku).toList() : List.of(listing.sku());
        UUID account = found.account().id();
        boolean says = listings.customizationRows(listing.clientId(), account, skus).values().stream()
                .anyMatch(row -> row.data().values().stream().filter(cell -> cell != null && !cell.isBlank()).count() > 1);
        if (says) {
            return true;
        }
        return templates.current(listing.clientId(), account, TemplateKind.AMAZON_CUSTOM).isPresent() ? Boolean.FALSE : null;
    }

    private static String text(JsonNode fields, String key) {
        JsonNode node = fields.get(key);
        return node == null || node.isNull() || !node.isValueNode() || node.asText().isBlank() ? null : node.asText();
    }

    /** The entries of a list by the paths of the findings, so that the entry a finding names is the entry drawn. */
    private static List<String> list(Map<String, String> texts, String field) {
        return texts.entrySet().stream().filter(entry -> entry.getKey().startsWith(field + "[")).map(Map.Entry::getValue).toList();
    }

    private static List<String> list(JsonNode node) {
        List<String> found = new ArrayList<>();
        if (node != null && node.isArray()) {
            node.forEach(entry -> found.add(entry.asText()));
        }
        return found;
    }

    private static String layout(String productType) {
        return productType == null || Arrays.stream(productType.toUpperCase(Locale.ROOT).split("[^A-Z]+")).anyMatch(WORN::contains) ? CLOTHING : HOME_VERTICAL;
    }

    private List<Coded> layouts() {
        return List.of(new Coded(CLOTHING, messages.get("app.preview.layout.clothing")), new Coded(HOME_VERTICAL, messages.get("app.preview.layout.home.vertical")),
                new Coded(HOME_HORIZONTAL, messages.get("app.preview.layout.home.horizontal")));
    }

    /** What the marketplace's page shows and the row does not have. The parent of a set is never sold, so it is not asked for a price. */
    private List<MissingField> missing(JsonNode fields, boolean amazon, boolean parent) {
        return (amazon ? AMAZON_FIELDS : ETSY_FIELDS).stream().filter(field -> !(parent && "price".equals(field)))
                .filter(field -> text(fields, field) == null && list(fields.get(field)).isEmpty())
                .map(field -> new MissingField(field, messages.get("workspace.target." + field))).toList();
    }

    // ------------------------------------------------------------------ the pictures

    /** The mockups of the listing, or those of its parent when it is a child without any. A design is never a picture of the product, so it is never here. */
    private Gallery gallery(ListingAssets service, Found found, Listing listing, boolean parent, List<Asset> kept) {
        List<Asset> own = mockups(kept);
        Listing shared = found.family().parent();
        if (service != null && own.isEmpty() && shared != null && !parent && !found.single()) {
            List<Asset> lent = service.list(found.actor(), shared);
            List<Asset> mockups = mockups(lent);
            if (!mockups.isEmpty()) {
                return new Gallery(shared, mockups, names(lent), true);
            }
        }
        return new Gallery(listing, own, Map.of(), false);
    }

    private static List<Asset> mockups(List<Asset> kept) {
        return kept.stream().filter(asset -> asset.kind() == Kind.MOCKUP).toList();
    }

    /** The mockups in the order the seller gave them, each under the address of the listing it is kept with. */
    private static List<Picture> pictures(Gallery gallery) {
        return gallery.mockups().stream().map(asset -> new Picture(asset.id().toString(),
                "/app-api/listings/" + gallery.owner().id() + "/images/" + asset.id() + "/file", asset.width(), asset.height())).toList();
    }

    /** The pictures by the number and the kind the pictures tab gives them, so that a finding of a picture says which one it is about. */
    private Map<String, String> names(List<Asset> kept) {
        Map<String, String> names = new HashMap<>();
        for (Asset asset : kept) {
            names.put(asset.id().toString(), (names.size() + 1) + " · " + messages.get("workspace.asset.kind." + asset.kind().name()));
        }
        return names;
    }

    private String pictureNote(Listing listing, Gallery gallery) {
        if (gallery.mockups().isEmpty()) {
            return assets.getIfAvailable() == null ? messages.get("app.preview.pictures.off") : messages.get("app.preview.pictures.none", listing.sku());
        }
        return gallery.borrowed() ? messages.get("app.preview.pictures.shared", listing.sku()) : null;
    }

    // ------------------------------------------------------------------ the checks

    /** The stored result of the row, and of the pictures it borrows. */
    private Checked checked(Found found, Listing listing, Map<String, String> texts, Map<String, String> pictures, Gallery gallery) {
        AuditStore store = audits.getIfAvailable();
        WorkspaceAuditViews views = auditViews.getIfAvailable();
        if (store == null || views == null) {
            return unchecked("OFF", messages.get("app.preview.check.off"));
        }
        RuleProfiles.View profile = views.profileOf(listing.clientId(), found.account());
        Checked own = own(store, views, profile, found, listing, texts, pictures);
        return gallery.borrowed() ? withShared(own, store, views, profile, found, gallery) : own;
    }

    /**
     * The stored result of the row. A result of an older text says nothing of this one: it is named as out of date and none of its findings is shown, as on the page of
     * the listing. "Ổn" is said only of a full check, and a finding that only takes note is not one of the three levels, so it stays on the page of the listing.
     */
    private Checked own(AuditStore store, WorkspaceAuditViews views, RuleProfiles.View profile, Found found, Listing listing, Map<String, String> texts,
                        Map<String, String> pictures) {
        AuditStore.AuditAndFindings read = store.auditAndFindings(listing.clientId(), listing.id()).orElse(null);
        if (read == null) {
            return unchecked("NONE", messages.get("app.preview.check.none"));
        }
        StoredAudit audit = read.audit();
        ListingStatusService.Verdict verdict = statusService.verdictOf(listing.clientId(), listing, audit, read.findings(), profile == null ? null : profile.version(),
                profile != null);
        String at = ConsoleDates.dateTime(messages, audit.auditedAt());
        if ("STALE".equals(verdict.state())) {
            return unchecked("STALE", messages.get("app.preview.check.stale", at));
        }
        FindingsPanel panel = panel(views, profile, found, listing, audit, read.findings());
        Map<String, String> stored = FieldTexts.of(listing.fields());
        List<Issue> issues = new ArrayList<>();
        List<Mark> marks = new ArrayList<>();
        for (FindingsPanel.Group group : panel.groups()) {
            for (FindingsPanel.Entry entry : group.entries()) {
                FindingsPanel.Item item = entry.primary();
                if ("note".equals(item.severity())) {
                    continue;
                }
                int number = issues.size() + 1;
                Mark mark = mark(number, group.field(), entry, level(item), texts, stored);
                if (mark != null) {
                    marks.add(mark);
                }
                boolean picture = item.image() != null || "image_ocr".equals(group.field()) || "picture".equals(group.field());
                issues.add(new Issue(number, picture ? "IMAGE" : "TEXT", level(item), item.levelLabel(), label(group, item, pictures), item.message(), item.suggestion(),
                        mark != null, picture ? "IMAGES" : "CONTENT", listing.id().toString()));
            }
        }
        boolean partial = audit.state() == State.INCOMPLETE;
        return new Checked(new Check(partial ? "PARTIAL" : "CURRENT", worst(issues, !partial),
                messages.get(partial ? "app.preview.check.partial" : "app.preview.check.at", at), null), issues, marks);
    }

    /**
     * Adds what the stored check of the parent found in the pictures the child is drawn with: each is named as the parent's and is put right among its pictures. What
     * that check found in the texts of the parent is not about this row. The result of a picture counts as long as neither the pictures of the parent nor the rules of the
     * project changed after it; while they were not checked in full a line says so and "Ổn" is not said.
     */
    private Checked withShared(Checked own, AuditStore store, WorkspaceAuditViews views, RuleProfiles.View profile, Found found, Gallery gallery) {
        Listing owner = gallery.owner();
        AuditStore.AuditAndFindings read = store.auditAndFindings(owner.clientId(), owner.id()).orElse(null);
        boolean current = read != null && !read.audit().picturesChanged()
                && (profile == null || Objects.equals(read.audit().ruleProfileVersion(), profile.version()));
        boolean full = current && read.audit().state() != State.INCOMPLETE;
        List<Issue> issues = new ArrayList<>(own.issues());
        if (current) {
            Set<UUID> drawn = gallery.mockups().stream().map(Asset::id).collect(Collectors.toSet());
            List<StoredFinding> findings = read.findings().stream().filter(finding -> finding.assetId() != null && drawn.contains(finding.assetId())).toList();
            for (FindingsPanel.Group group : panel(views, profile, found, owner, read.audit(), findings).groups()) {
                for (FindingsPanel.Entry entry : group.entries()) {
                    FindingsPanel.Item item = entry.primary();
                    if (!"note".equals(item.severity())) {
                        issues.add(new Issue(issues.size() + 1, "IMAGE", level(item), item.levelLabel(),
                                messages.get("app.preview.issue.shared", label(group, item, gallery.names())), item.message(), item.suggestion(), false, "IMAGES",
                                owner.id().toString()));
                    }
                }
            }
        }
        Check check = own.check();
        boolean named = check.state().equals("CURRENT") || check.state().equals("PARTIAL");
        return new Checked(new Check(check.state(), named ? worst(issues, full && check.state().equals("CURRENT")) : null, check.line(),
                full ? null : messages.get("app.preview.check.shared")), issues, own.marks());
    }

    private static FindingsPanel panel(WorkspaceAuditViews views, RuleProfiles.View profile, Found found, Listing listing, StoredAudit audit, List<StoredFinding> findings) {
        return views.panel(listing, found.account(), audit.inputHash(), findings, path -> new FindingsPanel.Binding(path, false), profile, false, false, null,
                views.state(audit.state()), audit.trademarkRan());
    }

    private static String level(FindingsPanel.Item item) {
        return "severe".equals(item.severity()) ? "FIX" : "WATCH";
    }

    /** The field of a finding, and for a picture which one it is about. */
    private static String label(FindingsPanel.Group group, FindingsPanel.Item item, Map<String, String> pictures) {
        String name = item.image() == null ? null : pictures.get(item.image());
        return name == null ? group.label() : group.label() + " · " + name;
    }

    /** The worst of the three levels, and none when nothing was found by a check that was not a full one. */
    private Risk worst(List<Issue> issues, boolean full) {
        if (issues.isEmpty()) {
            return full ? pages.risk("clean") : null;
        }
        return pages.risk(issues.stream().anyMatch(issue -> issue.level().equals("FIX")) ? "error" : "warning");
    }

    private static Checked unchecked(String state, String line) {
        return new Checked(new Check(state, null, line, null), List.of(), List.of());
    }

    /**
     * The place of a finding on the page, or null when it cannot be shown to be right: the finding has no position, its field is not drawn as text, or the text drawn is
     * not the text that was checked. The path of a finding counts the entries of a list after its column was split, which is how the page draws them.
     */
    private static Mark mark(int number, String path, FindingsPanel.Entry entry, String level, Map<String, String> drawn, Map<String, String> checked) {
        String text = drawn.get(path);
        if (!entry.positioned() || text == null || !text.equals(checked.get(path)) || entry.start() < 0 || entry.start() >= entry.end() || entry.end() > text.length()) {
            return null;
        }
        if (path.equals("title") || path.equals("description")) {
            return new Mark(number, path, 0, entry.start(), entry.end(), level);
        }
        Matcher item = ITEM.matcher(path);
        return item.matches() ? new Mark(number, item.group(1).equals("tags") ? "tags" : "bullets", Integer.parseInt(item.group(2)), entry.start(), entry.end(), level)
                : null;
    }

    private Labels labels() {
        return new Labels(messages.get("app.preview.frame.missing"), messages.get("app.preview.frame.picture.none"), messages.get("app.preview.frame.video.none"),
                messages.get("app.preview.frame.aplus.none"), messages.get("app.preview.frame.picture"), messages.get("app.preview.frame.picture.more"),
                messages.get("app.preview.frame.zoom"), messages.get("app.preview.frame.zoom.tap"), messages.get("app.preview.frame.hidden"),
                messages.get("workspace.target.search_terms"), messages.get("workspace.target.item_highlights"), messages.get("workspace.target.product_type"),
                messages.get("workspace.target.category"),
                messages.get("workspace.target.quantity"), messages.get("app.preview.frame.details"));
    }
}
