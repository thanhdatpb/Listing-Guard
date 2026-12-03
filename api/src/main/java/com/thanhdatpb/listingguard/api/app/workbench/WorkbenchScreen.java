package com.thanhdatpb.listingguard.api.app.workbench;

import com.thanhdatpb.listingguard.api.app.Coded;
import com.thanhdatpb.listingguard.api.console.ConsoleMessages;
import com.thanhdatpb.listingguard.api.workspace.ListingEditor;
import com.thanhdatpb.listingguard.api.workspace.ListingStatusService;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess.Actor;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceListings;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.ListingFilter;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.SellerAccount;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Template;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTemplates;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ListingRole;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.Marketplace;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditModels.StoredAudit;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditModels.StoredFinding;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditStore;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;

/**
 * The questions the workbench asks (ADR-081 §2.5; ADR-080 rule 1: the logic is here, the answers are records). A listing the viewer does not see is empty,
 * so that a controller answers 404 and tells nothing. Nothing is written: the workbench reads the stored audit and never starts one.
 */
@Service
@WorkbenchEnabled
public class WorkbenchScreen {

    /** The listings shown on each side of the open one. */
    static final int WINDOW = 25;
    private static final int TITLE_CHARS = 80;

    private final WorkspaceAccess access;
    private final WorkspaceListings listings;
    private final WorkspaceTemplates templates;
    private final ListingEditor editor;
    private final AuditStore audits;
    private final ListingStatusService statuses;
    private final ConsoleMessages messages;

    public WorkbenchScreen(WorkspaceAccess access, WorkspaceListings listings, WorkspaceTemplates templates, ListingEditor editor, AuditStore audits,
                           ListingStatusService statuses, ConsoleMessages messages) {
        this.access = access;
        this.listings = listings;
        this.templates = templates;
        this.editor = editor;
        this.audits = audits;
        this.statuses = statuses;
        this.messages = messages;
    }

    private record Seen(Listing listing, SellerAccount account) {
    }

    private Optional<Seen> seen(Actor actor, UUID listingId) {
        return access.listing(actor, listingId).filter(listing -> listing.deletedAt() == null)
                .flatMap(listing -> access.account(actor, listing.accountId()).map(account -> new Seen(listing, account)));
    }

    /** The open listing: its columns and the stored result of its audit. */
    public Optional<WorkbenchView> screen(Actor actor, UUID listingId) {
        return seen(actor, listingId).map(seen -> {
            Listing listing = seen.listing();
            SellerAccount account = seen.account();
            Template template = templates.find(actor.clientId(), listing.templateId()).orElseThrow();
            List<WorkbenchView.Block> columns = editor.layout(template, account, listing.data(), false).all().stream()
                    .map(field -> new WorkbenchView.Block(field.key(), field.header(), field.target(), field.kind() == null ? null : field.kind().name(),
                            field.value(), field.readOnly(), field.multiline()))
                    .toList();
            WorkbenchView.Header header = new WorkbenchView.Header(listing.id(), listing.sku(), listing.title(), listing.version(),
                    coded(listing.status().name(), "workspace.status."), coded(account.marketplace().name(), "workspace.marketplace."), account.id(),
                    account.name(), familyRoot(listing, account) != null);
            return new WorkbenchView(header, columns, panel(actor, listing),
                    new WorkbenchView.Can(access.canEdit(actor, listing.accountId(), listing.ownerAccountId())));
        });
    }

    /**
     * The listings around the open one: the rows of its set for a parent or child of an Amazon set, otherwise the listings of its account under what the
     * person filtered the list by. The account, marketplace and projects of {@code from} are not taken over: the column never leaves the open listing's
     * account, which the viewer sees.
     */
    public Optional<SidebarView> sidebar(Actor actor, UUID listingId, ListingFilter from, String check) {
        return seen(actor, listingId).map(seen -> {
            Listing listing = seen.listing();
            String root = familyRoot(listing, seen.account());
            ListingFilter filter = root != null ? new ListingFilter(listing.accountId(), null, null, null, false, "")
                    : new ListingFilter(listing.accountId(), null, from.status(), from.owner(), from.noOwner(), from.query());
            WorkspaceListings.Window window = listings.window(actor.clientId(), filter, root != null ? null : check, listing, seen.account(), root, WINDOW);
            List<SidebarView.Row> rows = new ArrayList<>();
            window.before().forEach(row -> rows.add(row(row, false)));
            rows.add(row(window.current(), true));
            window.after().forEach(row -> rows.add(row(row, false)));
            String scope = root != null ? "family" : "list";
            return new SidebarView(new Coded(scope, messages.get("workbench.scope." + scope)), rows, window.moreBefore(), window.moreAfter());
        });
    }

    /** The SKU of the parent of the listing's set; null for a listing that is in no set. */
    private static String familyRoot(Listing listing, SellerAccount account) {
        if (account.marketplace() != Marketplace.AMAZON) {
            return null;
        }
        if (listing.parentSku() != null) {
            return listing.parentSku();
        }
        return listing.role() == ListingRole.PARENT ? listing.sku() : null;
    }

    private SidebarView.Row row(WorkspaceListings.WindowRow row, boolean current) {
        return new SidebarView.Row(row.id(), row.sku(), shortened(row.title()), state(row.auditState()), current);
    }

    static String shortened(String title) {
        if (title == null || title.codePointCount(0, title.length()) <= TITLE_CHARS) {
            return title;
        }
        return title.substring(0, title.offsetByCodePoints(0, TITLE_CHARS)) + "…";
    }

    private Coded state(String stored) {
        return stored == null ? new Coded("none", messages.get("workspace.check.none")) : coded(stored, "workspace.audit.state.");
    }

    private Coded coded(String name, String prefix) {
        String code = name.toLowerCase(Locale.ROOT);
        return new Coded(code, messages.get(prefix + code));
    }

    private WorkbenchView.AuditPanelView panel(Actor actor, Listing listing) {
        Optional<AuditStore.AuditAndFindings> read = audits.auditAndFindings(actor.clientId(), listing.id());
        if (read.isEmpty()) {
            return new WorkbenchView.AuditPanelView(state(null), false, false, null, List.of());
        }
        StoredAudit audit = read.get().audit();
        boolean stale = !audit.inputHash().equals(statuses.inputHash(actor.clientId(), listing));
        List<WorkbenchView.FindingView> findings = read.get().findings().stream()
                .sorted(Comparator.<StoredFinding>comparingInt(f -> -f.level().weight()).thenComparingInt(StoredFinding::position))
                .map(f -> new WorkbenchView.FindingView(f.id(), f.pack(), f.ruleId(), coded(f.level().code(), "reaudit.level."), f.source().name(), f.field(),
                        f.mark(), f.message(), f.suggestion(), f.isNew()))
                .toList();
        return new WorkbenchView.AuditPanelView(state(audit.state().name()), stale, audit.trademarkRan(), audit.auditedAt(), findings);
    }
}
