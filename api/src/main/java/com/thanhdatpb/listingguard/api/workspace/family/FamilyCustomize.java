package com.thanhdatpb.listingguard.api.workspace.family;

import com.thanhdatpb.listingguard.api.workspace.ListingContent;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess.Actor;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccounts;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceListings;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceListings.CustomizationRow;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceListings.CustomizationState;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceListings.CustomizationWrite;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.SellerAccount;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Template;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.TemplateColumn;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.WorkspaceException;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTemplates;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.TemplateKind;
import com.thanhdatpb.listingguard.api.workspace.family.FamilyModels.Family;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The Amazon Custom rows (customize) of a set (ADR-070 §6): what each member has, and "apply the customize of this row to the whole set" or to the children that were chosen.
 * A row is copied as it is with only its SKU cell changed to the SKU of the target, in the template version of the source row; a target that has it already is left alone.
 * Written in one transaction under the lock of the account, through {@link WorkspaceListings#writeCustomizations}, and only for rows the person may change. Nothing is
 * deleted. The export of these rows by scope is the one of {@link FamilyExports} with the kind {@code CUSTOM}.
 */
@Service
@VariationsEnabled
public class FamilyCustomize {

    private static final Logger log = LoggerFactory.getLogger(FamilyCustomize.class);
    /** The columns of a row shown on the page. */
    static final int SUMMARY = 6;

    public record Cell(String header, String value) {
    }

    /** One member: whether it has a customize row and what that row says (the first columns that have a value, not the SKU). */
    public record Row(UUID id, String sku, boolean parent, boolean has, UUID templateId, int templateVersion, List<Cell> cells) {
    }

    public record View(Family family, SellerAccount account, boolean hasTemplate, List<Row> rows, int customized) {
    }

    /** What an application did: rows written, rows that already were what they should be, and rows the source cannot go to. */
    public record Applied(int written, int unchanged) {
    }

    private final WorkspaceAccess access;
    private final WorkspaceAccounts accounts;
    private final WorkspaceTemplates templates;
    private final WorkspaceListings listings;
    private final FamilyService families;

    public FamilyCustomize(WorkspaceAccess access, WorkspaceAccounts accounts, WorkspaceTemplates templates, WorkspaceListings listings, FamilyService families) {
        this.access = access;
        this.accounts = accounts;
        this.templates = templates;
        this.listings = listings;
        this.families = families;
    }

    private Family family(Actor actor, UUID rootId) {
        Family family = families.family(actor, rootId).orElseThrow(() -> new WorkspaceException("listing.unknown"));
        if (family.orphan()) {
            throw new WorkspaceException("family.orphan");
        }
        return family;
    }

    /** The customize rows of the members of the set, by member. */
    public View view(Actor actor, UUID rootId) {
        Family family = family(actor, rootId);
        SellerAccount account = accounts.find(actor.clientId(), family.accountId()).orElseThrow(() -> new WorkspaceException("account.unknown"));
        Map<String, CustomizationRow> rows = listings.customizationRows(actor.clientId(), account.id(), family.members().stream().map(Listing::sku).toList());
        Map<UUID, Template> byTemplate = new HashMap<>();
        List<Row> out = new ArrayList<>();
        int customized = 0;
        for (Listing member : family.members()) {
            CustomizationRow row = rows.get(member.sku());
            boolean parent = family.parent() != null && family.parent().id().equals(member.id());
            if (row == null) {
                out.add(new Row(member.id(), member.sku(), parent, false, null, 0, List.of()));
                continue;
            }
            Template template = byTemplate.computeIfAbsent(row.templateId(), id -> templates.find(actor.clientId(), id).orElse(null));
            List<Cell> cells = new ArrayList<>();
            if (template != null) {
                for (TemplateColumn column : template.columns()) {
                    String value = row.data().get(column.key());
                    if (value != null && !value.isBlank() && !"sku".equals(template.mapping().targets().get(column.key()))) {
                        cells.add(new Cell(column.header().isBlank() ? column.key() : column.header(), value.length() > 80 ? value.substring(0, 77) + "..." : value));
                        if (cells.size() >= SUMMARY) {
                            break;
                        }
                    }
                }
            }
            out.add(new Row(member.id(), member.sku(), parent, true, row.templateId(), template == null ? 0 : template.version(), cells));
            customized++;
        }
        boolean hasTemplate = templates.current(actor.clientId(), account.id(), TemplateKind.AMAZON_CUSTOM).isPresent() || customized > 0;
        return new View(family, account, hasTemplate, out, customized);
    }

    /** Whether the person may change the customize rows of the set at all. */
    public boolean mayApply(Actor actor, Family family) {
        return !family.orphan() && family.members().stream().anyMatch(m -> access.canEdit(actor, m.accountId(), m.ownerAccountId()));
    }

    /**
     * Copies the customize row of {@code sourceId} to every other child (all) or to the children {@code targetIds} (the ones that were chosen); the parent is not a target. Members that already
     * have exactly that row are counted and not written. A member the person may not change is a {@code forbidden}: nothing is written.
     *
     * @throws WorkspaceException {@code customize.source} (the source has no row), {@code customize.none} (nothing to copy it to), {@code customize.template}, {@code forbidden}
     */
    @Transactional
    public Applied apply(Actor actor, UUID rootId, UUID sourceId, boolean all, Set<UUID> targetIds) {
        Family seen = family(actor, rootId);
        listings.lockAccount(seen.accountId());
        Family family = family(actor, rootId);
        Listing source = family.members().stream().filter(m -> m.id().equals(sourceId)).findFirst().orElseThrow(() -> new WorkspaceException("listing.unknown"));
        CustomizationRow row = listings.customizationRows(actor.clientId(), family.accountId(), List.of(source.sku())).get(source.sku());
        if (row == null) {
            throw new WorkspaceException("customize.source");
        }
        Template template = templates.find(actor.clientId(), row.templateId()).orElseThrow(() -> new WorkspaceException("customize.template"));
        String skuKey = template.mapping().targets().entrySet().stream().filter(e -> "sku".equals(e.getValue())).map(Map.Entry::getKey).findFirst()
                .orElseThrow(() -> new WorkspaceException("customize.template"));
        List<Listing> targets = new ArrayList<>();
        for (Listing member : family.children()) {
            // the parent row of a set is not customized with its children: "the whole set" is its children
            if (!member.id().equals(sourceId) && (all || targetIds.contains(member.id()))) {
                targets.add(member);
            }
        }
        if (targets.isEmpty()) {
            throw new WorkspaceException("customize.none");
        }
        for (Listing target : targets) {
            if (!access.canEdit(actor, target.accountId(), target.ownerAccountId())) {
                throw new WorkspaceException("forbidden");
            }
        }
        List<String> skus = targets.stream().map(Listing::sku).toList();
        Map<String, CustomizationState> current = listings.customizations(actor.clientId(), family.accountId(), skus);
        List<CustomizationWrite> writes = new ArrayList<>();
        int unchanged = 0;
        for (Listing target : targets) {
            Map<String, String> data = new LinkedHashMap<>(row.data());
            data.put(skuKey, target.sku());
            String hash = ListingContent.customHash(data);
            CustomizationState now = current.get(target.sku());
            if (now != null && hash.equals(now.contentHash())) {
                unchanged++;
                continue;
            }
            writes.add(new CustomizationWrite(target.sku(), template.id(), data, hash, now));
        }
        listings.writeCustomizations(actor.clientId(), family.accountId(), writes);
        log.info("Customize of one row copied to {} row(s) of a family of account {} of client {} by account {}", writes.size(), family.accountId(), actor.clientId(), actor.accountId());
        return new Applied(writes.size(), unchanged);
    }

    /** The row of a SKU, when the set has one: for the page that shows what a row has. */
    public Optional<Row> rowOf(View view, UUID id) {
        return view.rows().stream().filter(r -> r.id().equals(id)).findFirst();
    }
}
