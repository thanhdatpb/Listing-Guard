package com.thanhdatpb.listingguard.api.workspace.project;

import com.thanhdatpb.listingguard.api.console.ConsoleAccount;
import com.thanhdatpb.listingguard.api.console.ConsoleAccountRepository;
import com.thanhdatpb.listingguard.api.console.ConsoleRole;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess.Actor;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccounts;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceListings;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.SellerAccount;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.Marketplace;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.Brand;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.Member;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.Project;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.ProjectException;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.ProjectRole;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectPermissions.Operation;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Every change of projects, brands, settings, members and accounts' places (ADR-066). Each method asks {@link ProjectAccess} first and refuses
 * with a {@link ProjectException} whose code the console says in its language; a project or brand the person may not see is {@code not-found}.
 * The log names ids and counts, never an e-mail or a listing's text.
 */
@Service
@ProjectsEnabled
public class ProjectService {

    private static final Logger log = LoggerFactory.getLogger(ProjectService.class);

    private final ProjectStore store;
    private final ProjectAccess access;
    private final WorkspaceAccounts accounts;
    private final WorkspaceListings listings;
    private final ConsoleAccountRepository console;
    private final TransactionTemplate transactions;

    public ProjectService(ProjectStore store, ProjectAccess access, WorkspaceAccounts accounts, WorkspaceListings listings,
                          ConsoleAccountRepository console, TransactionTemplate transactions) {
        this.store = store;
        this.access = access;
        this.accounts = accounts;
        this.listings = listings;
        this.console = console;
        this.transactions = transactions;
    }

    // ------------------------------------------------------------------ projects

    private static String clean(String text, int max, String requiredCode, String longCode) {
        String value = text == null ? "" : text.strip();
        if (value.isEmpty() && requiredCode != null) {
            throw new ProjectException(requiredCode);
        }
        if (value.codePointCount(0, value.length()) > max) {
            throw new ProjectException(longCode);
        }
        return value;
    }

    private static String code(String text) {
        String value = text == null ? "" : text.strip();
        if (!ProjectCodes.valid(value)) {
            throw new ProjectException("code.invalid");
        }
        return value;
    }

    /** Whether the person may create a project or look at the list of all of them: an OWNER or an ADMIN. */
    public static boolean mayCreate(Actor actor) {
        return actor.role() == ConsoleRole.OWNER || actor.role() == ConsoleRole.ADMIN;
    }

    public Project createProject(Actor actor, String name, String code, String description) {
        if (!mayCreate(actor)) {
            throw new ProjectException("forbidden");
        }
        String cleanName = clean(name, ProjectStore.NAME_MAX, "project.name.required", "project.name.long");
        String cleanDescription = clean(description, ProjectStore.DESCRIPTION_MAX, null, "project.description.long");
        Set<String> taken = new HashSet<>();
        store.projects(actor.clientId()).forEach(p -> taken.add(p.code().toLowerCase(Locale.ROOT)));
        String cleanCode = code == null || code.isBlank() ? ProjectCodes.suggest(cleanName, taken) : code(code);
        Project created = store.createProject(actor.clientId(), cleanName, cleanCode, cleanDescription.isEmpty() ? null : cleanDescription);
        log.info("Project {} of client {} created by account {}", created.id(), actor.clientId(), actor.accountId());
        return created;
    }

    public void updateProject(Actor actor, UUID id, String name, String code, String description, boolean enabled) {
        Project project = store.project(actor.clientId(), id).filter(p -> access.canView(actor, p.id())).orElseThrow(() -> new ProjectException("not-found"));
        if (!access.canManageProject(actor, project.id())) {
            throw new ProjectException("forbidden");
        }
        String cleanName = clean(name, ProjectStore.NAME_MAX, "project.name.required", "project.name.long");
        String cleanDescription = clean(description, ProjectStore.DESCRIPTION_MAX, null, "project.description.long");
        store.updateProject(actor.clientId(), id, cleanName, code(code), cleanDescription.isEmpty() ? null : cleanDescription, enabled);
        log.info("Project {} of client {} changed by account {}{}", id, actor.clientId(), actor.accountId(),
                project.enabled() != enabled ? (enabled ? " (switched on)" : " (switched off)") : "");
    }

    public Optional<Project> project(Actor actor, UUID id) {
        return store.project(actor.clientId(), id).filter(p -> access.canView(actor, p.id()));
    }

    /** The review (ADR-072); null while it is off. */
    private org.springframework.beans.factory.ObjectProvider<com.thanhdatpb.listingguard.api.workspace.review.ReviewTransitions> reviewProvider;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setReview(org.springframework.beans.factory.ObjectProvider<com.thanhdatpb.listingguard.api.workspace.review.ReviewTransitions> review) {
        this.reviewProvider = review;
    }

    private com.thanhdatpb.listingguard.api.workspace.review.ReviewTransitions review() {
        return reviewProvider == null ? null : reviewProvider.getIfAvailable();
    }

    // ------------------------------------------------------------------ settings

    /** The setting values of a project: the ones that were set, the defaults for the rest, in the order of {@link ProjectSettings#all()}. */
    public Map<String, String> settings(Actor actor, UUID projectId) {
        requireView(actor, projectId);
        Map<String, String> set = store.settings(actor.clientId(), projectId);
        Map<String, String> values = new java.util.LinkedHashMap<>();
        ProjectSettings.all().forEach(definition -> values.put(definition.key(), set.getOrDefault(definition.key(), definition.defaultValue())));
        values.put(ProjectSettings.REVIEW_REQUIRED, set.getOrDefault(ProjectSettings.REVIEW_REQUIRED, ProjectSettings.REVIEW_REQUIRED_DEFINITION.defaultValue()));
        return values;
    }

    /** The two SKU patterns of a project as they are stored (ADR-070), empty when there is none; the person must see the project. */
    public Map<String, String> skuPatterns(Actor actor, UUID projectId) {
        requireView(actor, projectId);
        Map<String, String> set = store.settings(actor.clientId(), projectId);
        Map<String, String> values = new java.util.LinkedHashMap<>();
        values.put(ProjectSettings.SKU_PARENT_PATTERN, set.getOrDefault(ProjectSettings.SKU_PARENT_PATTERN, ""));
        values.put(ProjectSettings.SKU_CHILD_PATTERN, set.getOrDefault(ProjectSettings.SKU_CHILD_PATTERN, ""));
        return values;
    }

    @org.springframework.transaction.annotation.Transactional
    public void putSetting(Actor actor, UUID projectId, String key, String value) {
        requireView(actor, projectId);
        if (!access.canManageProject(actor, projectId)) {
            throw new ProjectException("forbidden");
        }
        ProjectSettings.Definition definition = ProjectSettings.find(key).orElseThrow(() -> new ProjectException("setting.unknown"));
        String normalized = ProjectSettings.normalize(definition, value).orElseThrow(() -> new ProjectException("setting.invalid"));
        if (!normalized.isEmpty() && (ProjectSettings.SKU_PARENT_PATTERN.equals(key) || ProjectSettings.SKU_CHILD_PATTERN.equals(key))
                && !com.thanhdatpb.listingguard.api.workspace.sku.SkuPattern.parse(normalized,
                ProjectSettings.SKU_PARENT_PATTERN.equals(key) ? com.thanhdatpb.listingguard.api.workspace.sku.SkuPattern.Kind.PARENT
                        : com.thanhdatpb.listingguard.api.workspace.sku.SkuPattern.Kind.CHILD).valid()) {
            throw new ProjectException("setting.sku-pattern");
        }
        if (ProjectSettings.TRADEMARK_VERIFICATION.equals(key) || ProjectSettings.DESIGN_REVIEW.equals(key)) {
            store.lockSettings(actor.clientId(), projectId);
            String previous = store.settings(actor.clientId(), projectId).getOrDefault(key, definition.defaultValue());
            if (previous.equals(normalized)) {
                return;
            }
            store.putSetting(actor.clientId(), projectId, definition, normalized, actor.accountId());
            log.info("Publication policy changed key={} client={} project={} actor={} previous={} current={}",
                    key, actor.clientId(), projectId, actor.accountId(), previous, normalized);
            return;
        }
        store.putSetting(actor.clientId(), projectId, definition, normalized, actor.accountId());
        log.info("Setting {} of project {} changed by account {}", key, projectId, actor.accountId());
        if (ProjectSettings.REVIEW_REQUIRED.equals(key) && "false".equals(normalized) && review() != null) {
            review().release(actor, projectId, null, false);
        }
    }

    /** The project's default Nice classes as stored (ADR-082); empty when none are set. */
    public String defaultNiceClasses(Actor actor, UUID projectId) {
        requireView(actor, projectId);
        return store.settings(actor.clientId(), projectId).getOrDefault(ProjectSettings.DEFAULT_NICE_CLASSES, "");
    }

    /** Whether the person may change them: whoever manages the project's rule profile (its OWNER and its leads), while the project is on. */
    public boolean maySetNiceClasses(Actor actor, UUID projectId) {
        return requireView(actor, projectId).enabled() && access.can(actor, Operation.MANAGE_RULE_PROFILE, projectId, null);
    }

    /**
     * Stores the project's default Nice classes. Every change is one line of the application log with the project, the old and the new value and
     * who made it; the background audit then sees another context and audits the project's accounts again.
     */
    @org.springframework.transaction.annotation.Transactional
    public void putDefaultNiceClasses(Actor actor, UUID projectId, String value) {
        if (!maySetNiceClasses(actor, projectId)) {
            throw new ProjectException("forbidden");
        }
        String next = ProjectSettings.niceClasses(value).orElseThrow(() -> new ProjectException("setting.invalid"))
                .stream().map(String::valueOf).collect(java.util.stream.Collectors.joining(","));
        String old = store.settings(actor.clientId(), projectId).getOrDefault(ProjectSettings.DEFAULT_NICE_CLASSES, "");
        if (old.equals(next)) {
            return;
        }
        store.putSetting(actor.clientId(), projectId, ProjectSettings.DEFAULT_NICE_CLASSES_DEFINITION, next, actor.accountId());
        log.info("Setting {} of project {} changed from '{}' to '{}' by account {}", ProjectSettings.DEFAULT_NICE_CLASSES, projectId, old, next,
                actor.accountId());
    }

    private Project requireView(Actor actor, UUID projectId) {
        return store.project(actor.clientId(), projectId).filter(p -> access.canView(actor, p.id())).orElseThrow(() -> new ProjectException("not-found"));
    }

    // ------------------------------------------------------------------ brands

    public List<Brand> brands(Actor actor, UUID projectId) {
        requireView(actor, projectId);
        return store.brands(actor.clientId(), projectId);
    }

    private void requireBrands(Actor actor, UUID projectId) {
        requireView(actor, projectId);
        if (!access.can(actor, Operation.MANAGE_BRANDS, projectId, null)) {
            throw new ProjectException("forbidden");
        }
    }

    public Brand createBrand(Actor actor, UUID projectId, String name, String code) {
        requireBrands(actor, projectId);
        String cleanName = clean(name, ProjectStore.NAME_MAX, "brand.name.required", "brand.name.long");
        Set<String> taken = new HashSet<>();
        store.brands(actor.clientId(), projectId).forEach(b -> taken.add(b.code().toLowerCase(Locale.ROOT)));
        String cleanCode = code == null || code.isBlank() ? ProjectCodes.suggest(cleanName, taken) : code(code);
        Brand created = store.createBrand(actor.clientId(), projectId, cleanName, cleanCode);
        log.info("Brand {} of project {} created by account {}", created.id(), projectId, actor.accountId());
        return created;
    }

    public void updateBrand(Actor actor, UUID brandId, String name, String code, boolean enabled) {
        Brand brand = store.brand(actor.clientId(), brandId).orElseThrow(() -> new ProjectException("not-found"));
        requireBrands(actor, brand.projectId());
        store.updateBrand(actor.clientId(), brandId, clean(name, ProjectStore.NAME_MAX, "brand.name.required", "brand.name.long"), code(code), enabled);
        log.info("Brand {} of project {} changed by account {}", brandId, brand.projectId(), actor.accountId());
    }

    /** The brand of the project with this name or short code, ignoring case and surrounding space (what a person typed in the brand field of an account). */
    public Optional<Brand> findBrand(Actor actor, UUID projectId, String text) {
        requireView(actor, projectId);
        String wanted = text == null ? "" : text.strip().toLowerCase(Locale.ROOT);
        if (wanted.isEmpty()) {
            return Optional.empty();
        }
        return store.brands(actor.clientId(), projectId).stream()
                .filter(b -> b.name().strip().toLowerCase(Locale.ROOT).equals(wanted) || b.code().toLowerCase(Locale.ROOT).equals(wanted)).findFirst();
    }

    /**
     * {@link #assignAccount} with the brand given as the text of a form field: a name or a short code of a brand of the target project, ignoring case; an empty text is
     * no brand. A text that names no brand of the project is refused, unless the account is moving to another project (then it simply has none yet).
     */
    public void assignAccountByBrandName(Actor actor, UUID accountId, UUID projectId, String brandText) {
        SellerAccount account = accounts.find(actor.clientId(), accountId).orElseThrow(() -> new ProjectException("not-found"));
        UUID target = projectId == null ? account.projectId() : projectId;
        if (target == null) {
            throw new ProjectException("not-found");
        }
        Optional<Brand> typed = findBrand(actor, target, brandText);
        if (typed.isEmpty() && brandText != null && !brandText.isBlank() && target.equals(account.projectId())) {
            throw new ProjectException("brand.unknown");
        }
        assignAccount(actor, accountId, target, typed.map(Brand::id).orElse(null));
    }

    /** The Amazon accounts of the project that have no brand yet: what a lead still has to assign (ADR-066 §2). */
    public List<SellerAccount> accountsWithoutBrand(Actor actor, UUID projectId) {
        requireView(actor, projectId);
        return accounts.list(actor.clientId(), List.of(projectId)).stream().filter(a -> a.marketplace() == Marketplace.AMAZON && a.brandId() == null).toList();
    }

    /**
     * Creates a seller account inside a project (ADR-066): an Amazon account with exactly one brand of that project, an Etsy shop with one or none. The
     * account and its brand are written together.
     */
    public SellerAccount createAccount(Actor actor, Marketplace marketplace, String name, com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ExportFormat format,
                                       UUID projectId, UUID brandId) {
        requireView(actor, projectId);
        if (!access.can(actor, Operation.MANAGE_ACCOUNTS, projectId, null)) {
            throw new ProjectException("forbidden");
        }
        Brand brand = null;
        if (brandId != null) {
            brand = store.brand(actor.clientId(), brandId).filter(b -> b.projectId().equals(projectId) && b.enabled())
                    .orElseThrow(() -> new ProjectException("brand.unknown"));
        }
        if (brand == null && marketplace == Marketplace.AMAZON) {
            throw new ProjectException("brand.required");
        }
        Brand chosen = brand;
        SellerAccount created = transactions.execute(status -> accounts.create(actor.clientId(), marketplace, name, chosen == null ? null : chosen.name(), format,
                projectId, chosen == null ? null : chosen.id()));
        log.info("Account {} of client {} created in project {} by account {}", created.id(), actor.clientId(), projectId, actor.accountId());
        return created;
    }

    /**
     * Puts an account in a project with a brand. An Amazon account needs exactly one brand of that project; an Etsy shop may have none. Moving an
     * account to another project asks for both projects' accounts to be the person's to manage, and leaves an Amazon account without a brand when none
     * of the new project is given: it is then listed for the lead of the new project to assign. The brand's name is copied to the old free-text
     * column, so a file or an export that reads it says what the brand says.
     */
    @org.springframework.transaction.annotation.Transactional
    public void assignAccount(Actor actor, UUID accountId, UUID projectId, UUID brandId) {
        SellerAccount account = accounts.find(actor.clientId(), accountId).orElseThrow(() -> new ProjectException("not-found"));
        UUID currentProject = account.projectId();
        if (currentProject == null || !access.canView(actor, currentProject)) {
            throw new ProjectException("not-found");
        }
        UUID target = projectId == null ? currentProject : projectId;
        requireView(actor, target);
        boolean moving = !target.equals(currentProject);
        if (!access.can(actor, moving ? Operation.MANAGE_ACCOUNTS : Operation.MANAGE_BRANDS, currentProject, null)
                || (moving && !access.can(actor, Operation.MANAGE_ACCOUNTS, target, null))) {
            throw new ProjectException("forbidden");
        }
        Brand brand = null;
        if (brandId != null) {
            Optional<Brand> chosen = store.brand(actor.clientId(), brandId).filter(b -> b.projectId().equals(target));
            if (chosen.isEmpty() && !moving) {
                throw new ProjectException("brand.unknown");
            }
            // moving to another project: a brand of the old project cannot go with the account; it has none until the lead of the new one gives it one
            brand = chosen.orElse(null);
            if (brand != null && !brand.enabled() && !brandId.equals(account.brandId())) {
                throw new ProjectException("brand.disabled");
            }
        }
        if (brand == null && account.marketplace() == Marketplace.AMAZON && !moving) {
            throw new ProjectException("brand.required");
        }
        if (moving && review() != null) {
            // who reviews changes with the project: nothing stays waiting, and a project without a review takes no status of it (ADR-072 §3)
            review().release(actor, null, accountId, com.thanhdatpb.listingguard.api.workspace.review.ReviewTransitions.requiredBy(store.settings(actor.clientId(), target)));
        }
        accounts.assign(actor.clientId(), accountId, target, brand == null ? null : brand.id(), brand == null ? null : brand.name());
        log.info("Account {} of client {} placed in project {} by account {}", accountId, actor.clientId(), target, actor.accountId());
    }

    // ------------------------------------------------------------------ members

    public List<Member> members(Actor actor, UUID projectId) {
        requireView(actor, projectId);
        return store.members(actor.clientId(), projectId);
    }

    private void requireMembers(Actor actor, UUID projectId) {
        requireView(actor, projectId);
        if (!access.can(actor, Operation.MANAGE_MEMBERS, projectId, null)) {
            throw new ProjectException("forbidden");
        }
    }

    /** Adds a person of the client (by e-mail) to the project with a role, or changes the role of one who is in it. */
    public Member putMember(Actor actor, UUID projectId, String email, ProjectRole role) {
        requireMembers(actor, projectId);
        String normalized = email == null ? "" : email.strip().toLowerCase(Locale.ROOT);
        ConsoleAccount person = console.findByEmail(normalized).filter(a -> a.getClientId().equals(actor.clientId()))
                .orElseThrow(() -> new ProjectException("member.unknown"));
        if (access.roleIn(actor, projectId).orElse(null) == ProjectRole.LEAD && actor.role() == ConsoleRole.MEMBER && person.getId().equals(actor.accountId())
                && role != ProjectRole.LEAD) {
            // a lead does not take their own lead away; an OWNER or an ADMIN can
            throw new ProjectException("member.self");
        }
        if (person.getRole() == ConsoleRole.TRADEMARK_REVIEWER && role != ProjectRole.REVIEWER) {
            throw new ProjectException("member.trademark-role");
        }
        store.putMember(actor.clientId(), projectId, person.getId(), role, actor.accountId());
        log.info("Account {} is {} in project {} (set by account {})", person.getId(), role, projectId, actor.accountId());
        return store.members(actor.clientId(), projectId).stream().filter(m -> m.accountId().equals(person.getId())).findFirst().orElseThrow();
    }

    public void setMemberEnabled(Actor actor, UUID projectId, UUID accountId, boolean enabled) {
        requireMembers(actor, projectId);
        if (actor.role() == ConsoleRole.MEMBER && accountId.equals(actor.accountId())) {
            throw new ProjectException("member.self");
        }
        if (!store.setMemberEnabled(actor.clientId(), projectId, accountId, enabled)) {
            throw new ProjectException("not-found");
        }
        log.info("Account {} membership in project {} enabled={} (set by account {})", accountId, projectId, enabled, actor.accountId());
    }

    public void removeMember(Actor actor, UUID projectId, UUID accountId) {
        requireMembers(actor, projectId);
        if (actor.role() == ConsoleRole.MEMBER && accountId.equals(actor.accountId())) {
            throw new ProjectException("member.self");
        }
        if (!store.removeMember(actor.clientId(), projectId, accountId)) {
            throw new ProjectException("not-found");
        }
        log.info("Account {} left project {} (removed by account {})", accountId, projectId, actor.accountId());
    }

    // ------------------------------------------------------------------ moving a person's listings

    /** What a transfer would do: how many listings, from whom to whom. Nothing is written. */
    public record TransferPreview(UUID from, UUID to, long listings) {
    }

    private void requireTransfer(Actor actor, UUID projectId, UUID from, UUID to) {
        requireView(actor, projectId);
        if (!access.can(actor, Operation.CHANGE_OWNER, projectId, null) || !access.can(actor, Operation.MANAGE_MEMBERS, projectId, null)) {
            throw new ProjectException("forbidden");
        }
        if (from == null || to == null || from.equals(to)) {
            throw new ProjectException("transfer.same");
        }
        Map<UUID, ConsoleAccount> byId = new java.util.HashMap<>();
        console.findByClientIdOrderByEmail(actor.clientId()).forEach(a -> byId.put(a.getId(), a));
        if (!byId.containsKey(from) || !byId.containsKey(to)) {
            throw new ProjectException("member.unknown");
        }
        // the receiver must be someone who can be responsible for a listing of the project
        ConsoleRole role = byId.get(to).getRole();
        ProjectRole membership = store.memberships(actor.clientId(), to).get(projectId);
        boolean receives = role == ConsoleRole.OWNER || role != ConsoleRole.TRADEMARK_REVIEWER
                && (membership == ProjectRole.SELLER || membership == ProjectRole.LEAD);
        if (!receives) {
            throw new ProjectException("transfer.receiver");
        }
    }

    public TransferPreview previewTransfer(Actor actor, UUID projectId, UUID from, UUID to) {
        requireTransfer(actor, projectId, from, to);
        return new TransferPreview(from, to, listings.countOwned(actor.clientId(), projectId, from));
    }

    /** Moves every live listing of the project that {@code from} is responsible for to {@code to}, in one transaction, and records the move. */
    public int transfer(Actor actor, UUID projectId, UUID from, UUID to) {
        requireTransfer(actor, projectId, from, to);
        Integer moved = transactions.execute(status -> {
            int count = listings.reassign(actor.clientId(), projectId, from, to, actor.accountId());
            store.recordTransfer(actor.clientId(), projectId, from, to, actor.accountId(), count);
            return count;
        });
        log.info("{} listings of project {} moved from account {} to account {} by account {}", moved, projectId, from, to, actor.accountId());
        return moved == null ? 0 : moved;
    }

    public List<ProjectModels.Transfer> transfers(Actor actor, UUID projectId) {
        requireView(actor, projectId);
        return store.transfers(actor.clientId(), projectId, 50);
    }
}
