package com.thanhdatpb.listingguard.api.workspace.family;

import com.thanhdatpb.listingguard.api.workspace.ListingContent;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess.Actor;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceListings;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceListings.Marks;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceListings.Past;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Template;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.TemplateColumn;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.WorkspaceException;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTemplates;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ListingRole;
import com.thanhdatpb.listingguard.api.workspace.family.FamilyChanges.RowChange;
import com.thanhdatpb.listingguard.api.workspace.family.FamilyModels.Family;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;

/**
 * What each row of a set changed since the export it was last in (ADR-070 §5). The version a row had when it was exported is not stored as a copy: it is found in the
 * kept history of the row as the version whose content has the hash of that export ({@code exported_hash}). A row whose history no longer holds such a version says so
 * ("no version from the export"); it is never guessed from a neighbour, from the time or from the last export entry, which can be a later export of other content. A new row
 * has no version from an export by definition, and a stopped row is said to be stopped. Nothing is written.
 */
@Service
@VariationsEnabled
public class FamilyDiffs {

    /** One column that is not what it was when the row was exported. */
    public record Change(String header, String before, String after) {
    }

    /** What the row shows: {@code kind} is {@code changed}, {@code new} or {@code stopped}; {@code found} is false when the version of the export is not in the history any more. */
    public record RowDiff(UUID id, String sku, boolean parent, String kind, boolean found, Long version, List<Change> changes) {
    }

    private final WorkspaceAccess access;
    private final WorkspaceListings listings;
    private final WorkspaceTemplates templates;
    private final FamilyService families;

    public FamilyDiffs(WorkspaceAccess access, WorkspaceListings listings, WorkspaceTemplates templates, FamilyService families) {
        this.access = access;
        this.listings = listings;
        this.templates = templates;
        this.families = families;
    }

    /**
     * The rows of the set of {@code memberId} with something not exported yet, in the order of the set (the parent first). The person must see the set (otherwise
     * {@code listing.unknown}).
     */
    public List<RowDiff> diff(Actor actor, UUID memberId) {
        Optional<Family> family = families.family(actor, memberId);
        if (family.isPresent()) {
            return diff(actor, family.get());
        }
        // a listing that is not in a set (an Etsy listing, an Amazon listing that stands alone) is a set of one
        Listing single = access.listing(actor, memberId).orElseThrow(() -> new WorkspaceException("listing.unknown"));
        return rows(actor, List.of(single), null);
    }

    public List<RowDiff> diff(Actor actor, Family family) {
        return rows(actor, family.members(), family.parent());
    }

    private List<RowDiff> rows(Actor actor, List<Listing> members, Listing parentRow) {
        List<UUID> ids = members.stream().map(Listing::id).toList();
        Map<UUID, Marks> marks = listings.marks(actor.clientId(), ids);
        boolean exported = members.stream().anyMatch(m -> FamilyChanges.exportedBefore(marks.get(m.id())));
        List<Listing> pending = new ArrayList<>();
        Map<UUID, RowChange> kinds = new HashMap<>();
        for (Listing member : members) {
            RowChange change = FamilyChanges.classify(marks.get(member.id()));
            if (change != null && (change != RowChange.NEW || exported)) {
                pending.add(member);
                kinds.put(member.id(), change);
            }
        }
        Map<UUID, List<Past>> pasts = listings.pasts(actor.clientId(), pending.stream().filter(m -> kinds.get(m.id()) == RowChange.CHANGED).map(Listing::id).toList());
        Map<UUID, Template> templateOf = new HashMap<>();
        List<RowDiff> out = new ArrayList<>();
        for (Listing row : pending) {
            RowChange change = kinds.get(row.id());
            boolean parent = parentRow != null && parentRow.id().equals(row.id());
            if (change != RowChange.CHANGED) {
                out.add(new RowDiff(row.id(), row.sku(), parent, change.name().toLowerCase(java.util.Locale.ROOT), false, null, List.of()));
                continue;
            }
            Template template = templateOf.computeIfAbsent(row.templateId(), id -> templates.find(actor.clientId(), id).orElse(null));
            Past exportedVersion = find(pasts.getOrDefault(row.id(), List.of()), marks.get(row.id()).exportedHash(), row.role());
            if (exportedVersion == null || template == null) {
                out.add(new RowDiff(row.id(), row.sku(), parent, "changed", false, null, List.of()));
                continue;
            }
            out.add(new RowDiff(row.id(), row.sku(), parent, "changed", true, exportedVersion.version(), columns(template, exportedVersion.data(), row.data())));
        }
        return out;
    }

    /** The newest kept version whose content has this hash. The role is part of the hash and the history does not keep it, so the role of the row and then the others are tried. */
    static Past find(List<Past> kept, String hash, ListingRole role) {
        if (hash == null) {
            return null;
        }
        List<ListingRole> roles = new ArrayList<>();
        roles.add(role);
        for (ListingRole other : ListingRole.values()) {
            if (other != role) {
                roles.add(other);
            }
        }
        for (Past past : kept) {
            for (ListingRole candidate : roles) {
                if (hash.equals(ListingContent.hash(past.data(), candidate, past.designText()))) {
                    return past;
                }
            }
        }
        return null;
    }

    private static List<Change> columns(Template template, Map<String, String> before, Map<String, String> after) {
        List<Change> changes = new ArrayList<>();
        List<String> done = new ArrayList<>();
        for (TemplateColumn column : template.columns()) {
            done.add(column.key());
            add(changes, column.header().isBlank() ? column.key() : column.header(), before.get(column.key()), after.get(column.key()));
        }
        // columns the template does not list (the fixed fields of an Etsy listing, extras)
        for (String key : after.keySet()) {
            if (!done.contains(key)) {
                done.add(key);
                add(changes, key, before.get(key), after.get(key));
            }
        }
        for (String key : before.keySet()) {
            if (!done.contains(key)) {
                add(changes, key, before.get(key), after.get(key));
            }
        }
        return changes;
    }

    private static void add(List<Change> changes, String header, String before, String after) {
        String a = before == null ? "" : before.replace("\r\n", "\n");
        String b = after == null ? "" : after.replace("\r\n", "\n");
        if (!a.equals(b)) {
            changes.add(new Change(header, a, b));
        }
    }

    /** Whether the person may see the set at all (the screen asks before it lists). */
    public boolean mayView(Actor actor, UUID memberId) {
        return access.listing(actor, memberId).isPresent();
    }

    public Optional<Family> family(Actor actor, UUID memberId) {
        return families.family(actor, memberId);
    }
}
