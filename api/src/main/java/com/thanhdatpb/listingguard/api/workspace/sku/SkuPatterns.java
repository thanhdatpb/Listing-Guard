package com.thanhdatpb.listingguard.api.workspace.sku;

import com.thanhdatpb.listingguard.api.workspace.ListingImportService;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceListings;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.SellerAccount;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.WorkspaceException;
import com.thanhdatpb.listingguard.api.workspace.family.VariationProperties;
import com.thanhdatpb.listingguard.api.workspace.family.VariationsEnabled;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.Brand;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectSettings;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectStore;
import java.time.Clock;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Makes the SKUs of a project from its patterns (ADR-070 §1, §2): the SKU of a new set, of the sets of a clone and of the children added to a set. The number of a set
 * comes from {@link SkuNumbers} (a counter under a lock), the number of a child from the children the set already has; a SKU that a listing of the account already has
 * is skipped, so a person who typed {@code HP112601} by hand does not make the pattern fail. Nothing is written here but the counter: the callers write the listings,
 * in the same transaction, under the lock of the account, and check the SKUs against the account once more before they do.
 *
 * <p>Without a pattern (the project has none, or the account is in no project) every method here says so ({@link #parentPattern}, {@link #childPattern} are empty) and the
 * callers go on the way they went before. The log carries ids and counts, never a SKU.
 */
@Service
@VariationsEnabled
public class SkuPatterns implements com.thanhdatpb.listingguard.api.workspace.CloneSkuPatterns {

    private static final Logger log = LoggerFactory.getLogger(SkuPatterns.class);
    /** The numbers tested against the account in one query. */
    private static final int BATCH = 100;

    private final ProjectStore projects;
    private final WorkspaceListings listings;
    private final SkuNumbers numbers;
    private final VariationProperties properties;
    private final Clock clock;

    public SkuPatterns(ProjectStore projects, WorkspaceListings listings, SkuNumbers numbers, VariationProperties properties, Clock clock) {
        this.projects = projects;
        this.listings = listings;
        this.numbers = numbers;
        this.properties = properties;
        this.clock = clock;
    }

    // ------------------------------------------------------------------ the patterns of a project

    /** The two patterns a project stores; a pattern that is empty or that no longer parses (it was valid when it was saved) is absent, and the log says it once per call. */
    public record Patterns(SkuPattern parent, SkuPattern child) {

        public boolean any() {
            return parent != null || child != null;
        }
    }

    public Patterns patterns(UUID clientId, UUID projectId) {
        if (projectId == null) {
            return new Patterns(null, null);
        }
        return patterns(projects.settings(clientId, projectId), projectId);
    }

    /** The same from settings the caller has read (a page reads them with its grants). */
    public Patterns patterns(Map<String, String> stored, UUID projectId) {
        return new Patterns(read(stored.get(ProjectSettings.SKU_PARENT_PATTERN), SkuPattern.Kind.PARENT, projectId),
                read(stored.get(ProjectSettings.SKU_CHILD_PATTERN), SkuPattern.Kind.CHILD, projectId));
    }

    private SkuPattern read(String text, SkuPattern.Kind kind, UUID projectId) {
        if (text == null || text.isBlank()) {
            return null;
        }
        SkuPattern.Parsed parsed = SkuPattern.parse(text, kind);
        if (!parsed.valid()) {
            log.warn("The {} SKU pattern of project {} is not valid and is not used", kind, projectId);
            return null;
        }
        return parsed.pattern();
    }

    public Optional<SkuPattern> parentPattern(UUID clientId, SellerAccount account) {
        return Optional.ofNullable(patterns(clientId, account.projectId()).parent());
    }

    public Optional<SkuPattern> childPattern(UUID clientId, SellerAccount account) {
        return Optional.ofNullable(patterns(clientId, account.projectId()).child());
    }

    /** The short code of the brand of an account (ADR-066), or empty when the account has no brand or the brand has no code. */
    public Optional<String> brandCode(UUID clientId, SellerAccount account) {
        if (account.brandId() == null) {
            return Optional.empty();
        }
        return projects.brand(clientId, account.brandId()).map(Brand::code).filter(code -> !code.isBlank());
    }

    /** The month a new set belongs to: now, in the configured zone. */
    public YearMonth month() {
        return YearMonth.now(clock.withZone(properties.zone()));
    }

    // ------------------------------------------------------------------ a parent

    /**
     * The SKUs of {@code count} new sets of an account. With {@code take} the counter of the brand and the month is locked and moved past the numbers used (call it in
     * the transaction that writes the sets, under the lock of the account); without it the counter is only read, so a preview shows the SKUs a write would make now.
     * A number whose SKU a listing of the account has, or that is in {@code alsoTaken}, is skipped.
     *
     * @throws WorkspaceException {@code sku.pattern.none} (the project has no parent pattern), {@code sku.brand.none} (the pattern needs a brand code the account has not),
     *                            {@code sku.too_long}, {@code sku.exhausted}
     */
    public List<String> parents(UUID clientId, SellerAccount account, int count, Collection<String> alsoTaken, boolean take) {
        SkuPattern pattern = parentPattern(clientId, account).orElseThrow(() -> new WorkspaceException("sku.pattern.none"));
        String brand = pattern.usesBrand() ? brandCode(clientId, account).orElseThrow(() -> new WorkspaceException("sku.brand.none")) : null;
        YearMonth month = month();
        UUID brandId = account.brandId();
        if (brandId == null || account.projectId() == null) {
            // the counter is of a brand of a project: an account with neither has nothing to count in
            throw new WorkspaceException("sku.brand.none");
        }
        int next = take ? numbers.lock(clientId, account.projectId(), brandId, month) : numbers.peek(clientId, account.projectId(), brandId, month);
        List<String> made = new ArrayList<>();
        Set<String> avoid = new HashSet<>(alsoTaken);
        int tried = 0;
        while (made.size() < count) {
            if (tried >= properties.seqAttempts() + count) {
                throw new WorkspaceException("sku.exhausted");
            }
            List<String> candidates = new ArrayList<>();
            for (int i = 0; i < BATCH; i++) {
                candidates.add(render(pattern, new SkuPattern.Values(brand, month, next + i, null, 0)));
            }
            Set<String> used = listings.existingSkus(clientId, account.id(), candidates);
            for (String sku : candidates) {
                next++;
                tried++;
                if (!used.contains(sku) && avoid.add(sku)) {
                    made.add(sku);
                    if (made.size() == count) {
                        break;
                    }
                }
            }
        }
        if (take) {
            numbers.advance(clientId, account.projectId(), brandId, month, next);
        }
        log.debug("{} parent SKU(s) made for account {} of client {}", made.size(), account.id(), clientId);
        return made;
    }

    // ------------------------------------------------------------------ a child

    /**
     * The SKUs of {@code count} new children of the set whose parent SKU is {@code parentSku}: the numbers after the highest child number the set already carries (a child
     * whose SKU does not fit the pattern is not counted), skipping SKUs the account has or that are in {@code alsoTaken}. Reads only; the caller writes.
     *
     * @throws WorkspaceException {@code sku.pattern.none}, {@code sku.brand.none}, {@code sku.too_long}, {@code sku.exhausted}
     */
    public List<String> children(UUID clientId, SellerAccount account, String parentSku, Collection<String> existingChildSkus, int count, Collection<String> alsoTaken) {
        SkuPattern pattern = childPattern(clientId, account).orElseThrow(() -> new WorkspaceException("sku.pattern.none"));
        String brand = brandCode(clientId, account).orElse(null);
        int highest = 0;
        for (String sku : existingChildSkus) {
            OptionalInt number = pattern.childNumber(sku, brand, parentSku);
            if (number.isPresent()) {
                highest = Math.max(highest, number.getAsInt());
            }
        }
        List<String> made = new ArrayList<>();
        Set<String> avoid = new HashSet<>(alsoTaken);
        int next = highest + 1;
        int tried = 0;
        while (made.size() < count) {
            if (tried >= properties.seqAttempts() + count) {
                throw new WorkspaceException("sku.exhausted");
            }
            List<String> candidates = new ArrayList<>();
            for (int i = 0; i < BATCH; i++) {
                candidates.add(render(pattern, new SkuPattern.Values(brand, null, 0, parentSku, next + i)));
            }
            Set<String> used = listings.existingSkus(clientId, account.id(), candidates);
            for (String sku : candidates) {
                next++;
                tried++;
                if (!used.contains(sku) && avoid.add(sku)) {
                    made.add(sku);
                    if (made.size() == count) {
                        break;
                    }
                }
            }
        }
        return made;
    }

    private static String render(SkuPattern pattern, SkuPattern.Values values) {
        String sku;
        try {
            sku = pattern.render(values);
        } catch (IllegalArgumentException e) {
            throw new WorkspaceException("sku.brand.none");
        }
        if (sku.codePointCount(0, sku.length()) > ListingImportService.SKU_MAX) {
            throw new WorkspaceException("sku.too_long");
        }
        return sku;
    }


    // ------------------------------------------------------------------ a clone

    @Override
    public boolean available(UUID clientId, SellerAccount target, boolean parents, boolean children) {
        Patterns known = patterns(clientId, target.projectId());
        return (parents || children) && (!parents || known.parent() != null) && (!children || known.child() != null);
    }

    @Override
    public List<String> forClone(com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess.Actor actor, SellerAccount target, List<Listing> sources, boolean take) {
        UUID clientId = actor.clientId();
        Set<String> inClone = new HashSet<>();
        sources.forEach(l -> inClone.add(l.sku()));
        int parentRows = (int) sources.stream().filter(l -> l.parentSku() == null).count();
        Set<String> taken = new HashSet<>();
        List<String> newParents = parentRows == 0 ? List.of() : parents(clientId, target, parentRows, taken, take);
        taken.addAll(newParents);
        // the new SKU of each parent, then the children of each parent in the order they come
        Map<String, String> newParentOf = new java.util.LinkedHashMap<>();
        int next = 0;
        for (Listing source : sources) {
            if (source.parentSku() == null) {
                newParentOf.put(source.sku(), newParents.get(next++));
            }
        }
        Map<String, Integer> childrenOf = new java.util.LinkedHashMap<>();
        for (Listing source : sources) {
            if (source.parentSku() != null) {
                childrenOf.merge(newParentOf.getOrDefault(source.parentSku(), source.parentSku()), 1, Integer::sum);
            }
        }
        Map<String, java.util.Iterator<String>> childSkus = new HashMap<>();
        for (Map.Entry<String, Integer> entry : childrenOf.entrySet()) {
            // a parent that is cloned too starts with no children; a parent that stays has the children it has
            boolean cloned = newParentOf.containsValue(entry.getKey());
            List<String> existing = cloned ? List.of() : listings.childrenWhole(clientId, target.id(), entry.getKey()).stream().map(Listing::sku).toList();
            List<String> made = children(clientId, target, entry.getKey(), existing, entry.getValue(), taken);
            taken.addAll(made);
            childSkus.put(entry.getKey(), made.iterator());
        }
        List<String> out = new ArrayList<>();
        int parentIndex = 0;
        for (Listing source : sources) {
            if (source.parentSku() == null) {
                out.add(newParents.get(parentIndex++));
            } else {
                out.add(childSkus.get(newParentOf.getOrDefault(source.parentSku(), source.parentSku())).next());
            }
        }
        return out;
    }

    // ------------------------------------------------------------------ a new set made by hand

    /**
     * The SKU of a new set that a person asked for without typing one (ADR-070 §2): one number from the counter, taken in the transaction that writes the listing. Called by
     * {@link com.thanhdatpb.listingguard.api.workspace.family.FamilyNew}, which holds that transaction.
     */
    public String nextParent(UUID clientId, SellerAccount account) {
        return parents(clientId, account, 1, List.of(), true).get(0);
    }

    // ------------------------------------------------------------------ the preview of the settings page

    /**
     * What a person sees under the fields of the pattern page (ADR-070 §1): what is wrong with each pattern, and the next SKUs it would make: the next three sets of the
     * brand in this month (the counter is only read) and three children of the first of them. {@code brandMissing} says that a pattern needs a brand code and the brand
     * chosen has none, so no SKU can be shown.
     */
    public record Preview(List<SkuPattern.Problem> parentProblems, List<SkuPattern.Problem> childProblems, List<String> parentSkus, List<String> childSkus,
                          boolean brandMissing, String brandCode, YearMonth month, int nextSeq) {
    }

    public Preview preview(UUID clientId, UUID projectId, String parentText, String childText, UUID brandId) {
        SkuPattern.Parsed parent = SkuPattern.parse(parentText, SkuPattern.Kind.PARENT);
        SkuPattern.Parsed child = SkuPattern.parse(childText, SkuPattern.Kind.CHILD);
        // an empty field is "no pattern", not a problem: the project keeps making SKUs the way it did
        List<SkuPattern.Problem> parentProblems = blank(parentText) ? List.of() : parent.problems();
        List<SkuPattern.Problem> childProblems = blank(childText) ? List.of() : child.problems();
        Brand brand = brandId == null ? null : projects.brand(clientId, brandId).filter(b -> projectId.equals(b.projectId())).orElse(null);
        String code = brand == null || brand.code().isBlank() ? null : brand.code();
        YearMonth month = month();
        int seq = brand == null ? 1 : numbers.peek(clientId, projectId, brand.id(), month);
        boolean missing = false;
        List<String> parents = new ArrayList<>();
        List<String> children = new ArrayList<>();
        String sample = null;
        if (parent.valid()) {
            for (int i = 0; i < 3; i++) {
                try {
                    parents.add(parent.pattern().render(new SkuPattern.Values(code, month, seq + i, null, 0)));
                } catch (IllegalArgumentException e) {
                    missing = true;
                    break;
                }
            }
            sample = parents.isEmpty() ? null : parents.get(0);
        }
        if (child.valid()) {
            String from = sample != null ? sample : "PARENT-SKU";
            for (int i = 1; i <= 3; i++) {
                try {
                    children.add(child.pattern().render(new SkuPattern.Values(code, month, 0, from, i)));
                } catch (IllegalArgumentException e) {
                    missing = true;
                    break;
                }
            }
        }
        return new Preview(parentProblems, childProblems, List.copyOf(parents), List.copyOf(children), missing, code, month, seq);
    }

    private static boolean blank(String text) {
        return text == null || text.isBlank();
    }

    // ------------------------------------------------------------------ does a SKU fit

    /**
     * Whether the SKU of a listing is one the project's pattern could have made (ADR-070 §1): a parent is compared to the parent pattern, a child to the child pattern with
     * its parent's SKU. {@code true} when the project has no pattern for that kind (nothing to disagree with), when the pattern needs a brand code the account has not, or
     * when the listing has no parent SKU it can be compared to. An answer of {@code false} is a piece of information on the family page and never stops anything.
     */
    public static boolean fits(String brand, Listing listing, Patterns patterns) {
        boolean child = listing.parentSku() != null && !listing.parentSku().isBlank();
        SkuPattern pattern = child ? patterns.child() : patterns.parent();
        if (pattern == null) {
            return true;
        }
        if (pattern.usesBrand() && brand == null) {
            return true;
        }
        return pattern.matches(listing.sku(), brand, child ? listing.parentSku() : null);
    }
}
