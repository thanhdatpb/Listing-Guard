package com.thanhdatpb.listingguard.api.workspace.profile;

import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess.Actor;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectAccess;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.ProjectException;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectPermissions.Operation;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Every change of a project's rule profile and what the profile page shows (ADR-067 §8). Each method asks {@link ProjectAccess} first: a project the
 * person may not see is {@code not-found} (a 404), one they see and may not manage is {@code forbidden}. A change needs a reason, is checked against
 * the catalog (the rule exists, is not the scanner's, and the level is one the rule allows), writes its row and its history line and moves the
 * profile's version in one transaction. The log names ids and counts, never a reason, a mark or an e-mail.
 */
@Service
@RuleProfilesEnabled
public class RuleProfileService {

    private static final Logger log = LoggerFactory.getLogger(RuleProfileService.class);
    public static final int REASON_MAX = 300;
    public static final int MARK_MAX = 255;
    private static final int EVENTS = 50;

    /** One line of the table; {@code rate} is null while there is no verdict. */
    public record Row(RuleEntry entry, RuleProfiles.Effective effective, long occurrences, long verdicts, long falsePositives, Double rate, boolean review,
                      long fromWorkspace) {

        /** A row of before ADR-068: no verdict of the workspace's findings is counted. */
        public Row(RuleEntry entry, RuleProfiles.Effective effective, long occurrences, long verdicts, long falsePositives, Double rate, boolean review) {
            this(entry, effective, occurrences, verdicts, falsePositives, rate, review, 0);
        }
    }

    public record Page(UUID projectId, int version, List<Row> rows, List<RuleProfileStore.AllowRow> allowed, List<RuleProfileStore.EventRow> events,
                       int occurrenceDays, int feedbackDays, double threshold, int minVerdicts) {
    }

    private final RuleProfileStore store;
    private final RuleProfiles profiles;
    private final RuleCatalog catalog;
    private final ProjectAccess access;
    private final RuleProfileProperties properties;
    private final Clock clock;
    /** Whether the verdicts on the findings of the workspace are counted (ADR-068): the unified listing page, which gives them, is on. */
    private boolean workspaceVerdicts;

    @org.springframework.beans.factory.annotation.Autowired
    void setWorkspaceVerdicts(org.springframework.beans.factory.ObjectProvider<com.thanhdatpb.listingguard.api.workspace.page.WorkspaceFindingFeedback> feedback) {
        this.workspaceVerdicts = feedback.getIfAvailable() != null;
    }

    public RuleProfileService(RuleProfileStore store, RuleProfiles profiles, RuleCatalog catalog, ProjectAccess access, RuleProfileProperties properties,
                              Clock clock) {
        this.store = store;
        this.profiles = profiles;
        this.catalog = catalog;
        this.access = access;
        this.properties = properties;
        this.clock = clock;
    }

    /** The work queue, told of each change of a level (ADR-073); null while it is off. */
    private org.springframework.beans.factory.ObjectProvider<LevelChangeListener> listeners;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setListeners(org.springframework.beans.factory.ObjectProvider<LevelChangeListener> listeners) {
        this.listeners = listeners;
    }

    private void require(Actor actor, UUID projectId) {
        if (projectId == null || !access.canView(actor, projectId)) {
            throw new ProjectException("not-found");
        }
        if (!access.can(actor, Operation.MANAGE_RULE_PROFILE, projectId, null)) {
            throw new ProjectException("forbidden");
        }
    }

    private static String reason(String text) {
        String value = text == null ? "" : text.strip();
        if (value.isEmpty()) {
            throw new ProjectException("rules.reason.required");
        }
        if (value.codePointCount(0, value.length()) > REASON_MAX) {
            throw new ProjectException("rules.reason.long");
        }
        return value;
    }

    /** The projects whose profile the person may read to copy from: the ones they manage the profile of. */
    public boolean mayManage(Actor actor, UUID projectId) {
        return projectId != null && access.canView(actor, projectId) && access.can(actor, Operation.MANAGE_RULE_PROFILE, projectId, null);
    }

    // ------------------------------------------------------------------ the page

    public Page page(Actor actor, UUID projectId) {
        require(actor, projectId);
        RuleProfiles.View view = profiles.view(actor.clientId(), projectId);
        var now = clock.instant();
        Map<String, Long> occurrences = store.occurrences(actor.clientId(), projectId, now.minus(Duration.ofDays(properties.occurrenceDays())));
        Map<String, long[]> verdicts = store.verdicts(actor.clientId(), now.minus(Duration.ofDays(properties.feedbackDays())));
        // ADR-068 §5: what the people of this project said of the findings in the workspace counts too, beside the client's verdicts of the API and the editor
        Map<String, long[]> fromWorkspace = workspaceVerdicts
                ? store.workspaceVerdicts(actor.clientId(), projectId, now.minus(Duration.ofDays(properties.feedbackDays()))) : Map.of();
        List<Row> rows = new ArrayList<>();
        for (RuleEntry entry : catalog.entries()) {
            RuleProfiles.Effective effective = entry.locked() ? null : view.effective(entry);
            long[] own = verdicts.getOrDefault(entry.key(), new long[] {0, 0});
            long[] shop = fromWorkspace.getOrDefault(entry.key(), new long[] {0, 0});
            long[] verdict = {own[0] + shop[0], own[1] + shop[1]};
            Double rate = verdict[0] == 0 ? null : (double) verdict[1] / verdict[0];
            boolean review = rate != null && verdict[0] >= properties.minVerdicts() && rate > properties.falsePositiveThreshold();
            rows.add(new Row(entry, effective, occurrences.getOrDefault(entry.key(), 0L), verdict[0], verdict[1], rate, review, shop[0]));
        }
        return new Page(projectId, view.version(), List.copyOf(rows), store.allowed(actor.clientId(), projectId, false), store.events(actor.clientId(), projectId, EVENTS),
                properties.occurrenceDays(), properties.feedbackDays(), properties.falsePositiveThreshold(), properties.minVerdicts());
    }

    // ------------------------------------------------------------------ changes

    @Transactional
    public int setLevel(Actor actor, UUID projectId, String ruleKey, String levelText, String reasonText) {
        require(actor, projectId);
        String why = reason(reasonText);
        RuleEntry entry = catalog.find(ruleKey == null ? "" : ruleKey.strip()).orElseThrow(() -> new ProjectException("rules.rule.unknown"));
        if (entry.locked()) {
            throw new ProjectException("rules.rule.locked");
        }
        RuleLevel level = RuleLevel.parse(levelText).filter(entry::allows).orElseThrow(() -> new ProjectException("rules.level.invalid"));
        RuleProfiles.View view = profiles.view(actor.clientId(), projectId);
        RuleLevel from = view.effective(entry).level();
        if (from == level) {
            return view.version();
        }
        RuleLevel base = entry.defaultLevel();
        store.putLevel(actor.clientId(), projectId, entry.key(), level, level == base ? null : why, actor.accountId());
        int version = store.bump(actor.clientId(), projectId, actor.accountId()).orElseThrow(() -> new ProjectException("not-found"));
        store.event(actor.clientId(), projectId, RuleProfileStore.EventKind.LEVEL, entry.key(), null, from, level, why, version, actor.accountId());
        LevelChangeListener listener = listeners == null ? null : listeners.getIfAvailable();
        if (listener != null) {
            listener.levelChanged(actor.clientId(), projectId, entry, version);
        }
        log.info("Rule profile of project {} of client {}: {} {} -> {} by account {} (version {})", projectId, actor.clientId(), entry.key(), from, level,
                actor.accountId(), version);
        return version;
    }

    @Transactional
    public int addAllowed(Actor actor, UUID projectId, String mark, String reasonText) {
        require(actor, projectId);
        String why = reason(reasonText);
        String label = mark == null ? "" : mark.strip();
        String norm = profiles.normalizeMark(label);
        if (label.isEmpty() || norm == null || norm.isBlank()) {
            throw new ProjectException("rules.mark.required");
        }
        if (label.codePointCount(0, label.length()) > MARK_MAX) {
            throw new ProjectException("rules.mark.long");
        }
        profiles.view(actor.clientId(), projectId);
        if (!store.addAllowed(actor.clientId(), projectId, norm, label, why, actor.accountId())) {
            throw new ProjectException("rules.mark.duplicate");
        }
        int version = store.bump(actor.clientId(), projectId, actor.accountId()).orElseThrow(() -> new ProjectException("not-found"));
        store.event(actor.clientId(), projectId, RuleProfileStore.EventKind.ALLOW_ADD, null, label, null, null, why, version, actor.accountId());
        log.info("Allowlist of project {} of client {}: a mark added by account {} (version {})", projectId, actor.clientId(), actor.accountId(), version);
        return version;
    }

    @Transactional
    public int removeAllowed(Actor actor, UUID projectId, UUID entryId, String reasonText) {
        require(actor, projectId);
        String why = reason(reasonText);
        profiles.view(actor.clientId(), projectId);
        String label = store.removeAllowed(actor.clientId(), projectId, entryId, actor.accountId()).orElseThrow(() -> new ProjectException("rules.mark.unknown"));
        int version = store.bump(actor.clientId(), projectId, actor.accountId()).orElseThrow(() -> new ProjectException("not-found"));
        store.event(actor.clientId(), projectId, RuleProfileStore.EventKind.ALLOW_REMOVE, null, label, null, null, why, version, actor.accountId());
        log.info("Allowlist of project {} of client {}: a mark removed by account {} (version {})", projectId, actor.clientId(), actor.accountId(), version);
        return version;
    }

    /**
     * Gives the project the levels of another project's profile (and not its allowlist). The person must manage the profile of both projects. The
     * version moves once; each rule that changed has its history line, and one line says where the levels came from.
     */
    @Transactional
    public int copyFrom(Actor actor, UUID projectId, UUID sourceId, String reasonText) {
        require(actor, projectId);
        String why = reason(reasonText);
        if (projectId.equals(sourceId)) {
            throw new ProjectException("rules.copy.same");
        }
        if (sourceId == null || !access.canView(actor, sourceId)) {
            throw new ProjectException("not-found");
        }
        if (!access.can(actor, Operation.MANAGE_RULE_PROFILE, sourceId, null)) {
            throw new ProjectException("forbidden");
        }
        RuleProfiles.View from = profiles.view(actor.clientId(), sourceId);
        RuleProfiles.View into = profiles.view(actor.clientId(), projectId);
        int version = store.bump(actor.clientId(), projectId, actor.accountId()).orElseThrow(() -> new ProjectException("not-found"));
        int changed = 0;
        for (RuleEntry entry : catalog.entries()) {
            if (entry.locked()) {
                continue;
            }
            RuleProfiles.Effective source = from.effective(entry);
            RuleLevel before = into.effective(entry).level();
            store.putLevel(actor.clientId(), projectId, entry.key(), source.level(),
                    source.level() == entry.defaultLevel() ? null : (source.reason() != null ? source.reason() : why), actor.accountId());
            if (before != source.level()) {
                changed++;
                store.event(actor.clientId(), projectId, RuleProfileStore.EventKind.LEVEL, entry.key(), null, before, source.level(), why, version, actor.accountId());
            }
        }
        store.event(actor.clientId(), projectId, RuleProfileStore.EventKind.COPY, null, null, null, null, why, version, actor.accountId());
        log.info("Rule profile of project {} of client {} copied from project {} by account {}: {} rules changed (version {})", projectId, actor.clientId(),
                sourceId, actor.accountId(), changed, version);
        return version;
    }
}
