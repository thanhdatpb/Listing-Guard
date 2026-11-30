package com.thanhdatpb.listingguard.api.workspace.page;

import com.thanhdatpb.listingguard.api.workspace.ListingEditor;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess.Actor;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.SellerAccount;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Template;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.WorkspaceException;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTemplates;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditContexts;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditModels.NewFinding;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditTypes.State;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditTypes.TrademarkReason;
import com.thanhdatpb.listingguard.api.workspace.audit.ListingAuditor;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * The test of text that is not saved (ADR-068 §4a), for one listing or for up to {@link #MAX_LISTINGS} at once (the parent and the children of a set). The content of each
 * listing is built from the typed columns by {@link ListingEditor#draftOf} (the editor's own merge and {@code ListingContent}), then run through the
 * path of the background audit ({@link ListingAuditor#evaluate}) with the {@link ListingAuditor.Env} of the listing's account: the rule levels of its
 * project, its allowlist, the watchlist of the client and the project, the content scope of its template.
 *
 * <p>**Nothing is written**: no check result, no trademark result, no audit, finding, history entry or event, and no quota is used. The person must see
 * the listing ({@link WorkspaceAccess#listing}: a listing of another client or of a project they do not see is {@code listing.unknown}, a 404 of the
 * page), and the number of tests per person per minute is bounded ({@link DraftCheckLimiter}). Nothing of the text is logged.
 */
@Service
@ListingPageAuditEnabled
public class DraftChecker {

    /** The most listings one test takes: the 66 of a set (a parent and up to 65 children: ADR-068 counted 64, the seller's figure is 65, ADR-069 §6). */
    public static final int MAX_LISTINGS = 66;

    private static final Logger log = LoggerFactory.getLogger(DraftChecker.class);

    /** The typed content of one listing, by the key of the template's column ({@code v.<key>} of the form). */
    public record Draft(UUID listingId, Map<String, String> data) {
    }

    /**
     * What the test says of one listing. {@code valid} is false when the typed text cannot be a listing (a cell too long): {@code errorCode} then says why
     * and there are no findings.
     */
    public record Item(UUID listingId, boolean valid, String errorCode, List<NewFinding> findings, boolean trademarkRan, TrademarkReason trademarkReason,
                       State state, Map<String, String> texts, Listing listing) {
    }

    public record Result(List<Item> items) {
    }

    private final WorkspaceAccess access;
    private final WorkspaceTemplates templates;
    private final ListingEditor editor;
    private final ListingAuditor auditor;
    private final AuditContexts contexts;
    private final DraftCheckLimiter limiter;

    public DraftChecker(WorkspaceAccess access, WorkspaceTemplates templates, ListingEditor editor, ListingAuditor auditor, AuditContexts contexts,
                        DraftCheckLimiter limiter) {
        this.access = access;
        this.templates = templates;
        this.editor = editor;
        this.auditor = auditor;
        this.contexts = contexts;
        this.limiter = limiter;
    }

    /**
     * Tests the typed content of these listings. Counts as one test for the limit of the person.
     *
     * @throws DraftCheckLimiter.Limited the person tested too often
     * @throws WorkspaceException {@code check.empty}, {@code check.too_many}, or {@code listing.unknown} when a listing is not one the person sees
     */
    public Result check(Actor actor, List<Draft> drafts) {
        if (drafts == null || drafts.isEmpty()) {
            throw new WorkspaceException("check.empty");
        }
        if (drafts.size() > MAX_LISTINGS) {
            throw new WorkspaceException("check.too_many");
        }
        limiter.take(actor.accountId());
        Map<UUID, Listing> found = access.listings(actor, drafts.stream().map(Draft::listingId).toList());
        Map<UUID, SellerAccount> accounts = new HashMap<>();
        Map<UUID, Template> templateOf = new HashMap<>();
        List<Prepared> prepared = new ArrayList<>();
        for (Draft draft : drafts) {
            Listing stored = found.get(draft.listingId());
            if (stored == null) {
                throw new WorkspaceException("listing.unknown");
            }
            SellerAccount account = accounts.computeIfAbsent(stored.accountId(),
                    id -> access.account(actor, id).orElseThrow(() -> new WorkspaceException("listing.unknown")));
            Template template = templateOf.computeIfAbsent(stored.templateId(),
                    id -> templates.find(actor.clientId(), id).orElseThrow(() -> new WorkspaceException("template.none")));
            prepared.add(new Prepared(stored, account, template, draft.data() == null ? Map.of() : draft.data()));
        }
        List<Item> items = evaluate(actor.clientId(), prepared, new Envs());
        log.debug("Draft test of {} listing(s) of client {}", items.size(), actor.clientId());
        return new Result(items);
    }

    /** One listing the caller has read and has asked who may see, with the columns to put over it. */
    public record Prepared(Listing stored, SellerAccount account, Template template, Map<String, String> typed) {
    }

    /** The environments of a run of tests, one for each account and template, kept from one batch to the next. */
    public static final class Envs {
        private final Map<String, ListingAuditor.Env> byAccountAndTemplate = new HashMap<>();
    }

    /** The environment the test and the audit of this account's listings of this template run in: the project's levels, allowlist and watchlist. */
    public ListingAuditor.Env env(UUID clientId, SellerAccount account, Template template, Envs envs) {
        return envs.byAccountAndTemplate.computeIfAbsent(account.id() + ":" + template.id(), key -> auditor.env(clientId, account.id(), account.marketplace(),
                template, contexts.of(clientId, account.marketplace().name(), account.projectId()), java.util.Collections::emptyMap));
    }

    /**
     * The test itself, for a caller that has read the listings and asked who may see them: the preview of a bulk change (ADR-073 §5), which has its own limits (one
     * preview of a person at a time, a most number of listings) and so is not counted by the limit of the test button. At most {@link #MAX_LISTINGS} at a time.
     * Nothing is written, as in {@link #check}.
     */
    public List<Item> evaluate(UUID clientId, List<Prepared> listings, Envs envs) {
        if (listings.size() > MAX_LISTINGS) {
            throw new WorkspaceException("check.too_many");
        }
        List<Item> items = new ArrayList<>();
        for (Prepared one : listings) {
            Listing stored = one.stored();
            Listing built;
            try {
                built = editor.draftOf(stored, one.template(), one.account(), one.typed());
            } catch (WorkspaceException e) {
                items.add(new Item(stored.id(), false, e.code(), List.of(), false, null, null, Map.of(), stored));
                continue;
            }
            ListingAuditor.Draft result = auditor.evaluate(env(clientId, one.account(), one.template(), envs), built);
            items.add(new Item(stored.id(), true, null, result.findings(), result.trademarkRan(), result.trademarkReason(), result.state(), result.texts(), built));
        }
        return List.copyOf(items);
    }

    /**
     * Tests listings that do not exist yet (ADR-070 §3 step 3: the children an "add children" would create), built by {@link ListingEditor#childOf}. Everything is as in
     * {@link #check}: the rule levels, allowlist, watchlist and content scope of the account and its project, no write of any kind, one test for the limit of the person.
     * The person must see the account of each (a 404 of the page otherwise).
     */
    public Result checkNew(Actor actor, List<Listing> candidates) {
        if (candidates == null || candidates.isEmpty()) {
            throw new WorkspaceException("check.empty");
        }
        if (candidates.size() > MAX_LISTINGS) {
            throw new WorkspaceException("check.too_many");
        }
        limiter.take(actor.accountId());
        Map<UUID, SellerAccount> accounts = new HashMap<>();
        Map<UUID, Template> templateOf = new HashMap<>();
        Map<String, ListingAuditor.Env> envs = new HashMap<>();
        List<Item> items = new ArrayList<>();
        for (Listing candidate : candidates) {
            SellerAccount account = accounts.computeIfAbsent(candidate.accountId(),
                    id -> access.account(actor, id).orElseThrow(() -> new WorkspaceException("listing.unknown")));
            Template template = templateOf.computeIfAbsent(candidate.templateId(),
                    id -> templates.find(actor.clientId(), id).orElseThrow(() -> new WorkspaceException("template.none")));
            ListingAuditor.Env env = envs.computeIfAbsent(account.id() + ":" + template.id(), key -> auditor.env(actor.clientId(), account.id(),
                    account.marketplace(), template, contexts.of(actor.clientId(), account.marketplace().name(), account.projectId()),
                    java.util.Collections::emptyMap));
            ListingAuditor.Draft result = auditor.evaluate(env, candidate);
            items.add(new Item(candidate.id(), true, null, result.findings(), result.trademarkRan(), result.trademarkReason(), result.state(), result.texts(), candidate));
        }
        log.debug("Draft test of {} new listing(s) of client {}", items.size(), actor.clientId());
        return new Result(List.copyOf(items));
    }

    /** The typed columns of a form: the parameters {@code v.<key>}. */
    public static Map<String, String> posted(Map<String, String> params) {
        Map<String, String> posted = new LinkedHashMap<>();
        params.forEach((name, value) -> {
            if (name.startsWith("v.") && name.length() > 2 && value != null) {
                posted.put(name.substring(2), value);
            }
        });
        return posted;
    }
}
