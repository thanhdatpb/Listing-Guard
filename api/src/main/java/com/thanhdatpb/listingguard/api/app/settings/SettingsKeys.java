package com.thanhdatpb.listingguard.api.app.settings;

import com.thanhdatpb.listingguard.api.app.AppNavEnabled;
import com.thanhdatpb.listingguard.api.app.ScreenAccess;
import com.thanhdatpb.listingguard.api.app.ScreenId;
import com.thanhdatpb.listingguard.api.app.Viewer;
import com.thanhdatpb.listingguard.api.app.settings.SettingsViews.Block;
import com.thanhdatpb.listingguard.api.app.settings.SettingsViews.Done;
import com.thanhdatpb.listingguard.api.app.settings.SettingsViews.Field;
import com.thanhdatpb.listingguard.api.app.settings.SettingsViews.Form;
import com.thanhdatpb.listingguard.api.app.settings.SettingsViews.Item;
import com.thanhdatpb.listingguard.api.app.settings.SettingsViews.Page;
import com.thanhdatpb.listingguard.api.client.ApiKey;
import com.thanhdatpb.listingguard.api.client.ClientProvisioning;
import com.thanhdatpb.listingguard.api.client.ClientProvisioning.DemoKeyForbiddenException;
import com.thanhdatpb.listingguard.api.client.ClientProvisioning.IssuedKey;
import com.thanhdatpb.listingguard.api.client.ClientProvisioning.KeyLimitReachedException;
import com.thanhdatpb.listingguard.api.client.ClientProvisioning.KeyNotFoundException;
import com.thanhdatpb.listingguard.api.client.ClientProvisioning.RevokeOutcome;
import com.thanhdatpb.listingguard.api.console.ConsoleMessages;
import com.thanhdatpb.listingguard.api.console.ConsoleProperties;
import com.thanhdatpb.listingguard.api.console.workspace.BoardViews.Figure;
import com.thanhdatpb.listingguard.api.demo.DemoWorkspaceRegistry;
import com.thanhdatpb.listingguard.api.plan.PlanService;
import com.thanhdatpb.listingguard.api.plan.Usage;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;
import org.springframework.stereotype.Service;

/**
 * The API keys of the client and its plan with the month's use (ADR-014, ADR-013): the last page of "Cài đặt" that led to the Console. A key made here is the key the
 * admin job makes, through {@link ClientProvisioning}, with the same audit lines and the same limit.
 *
 * <p>The secret of a new key is in the answer of the action that made it and nowhere else: not in a redirect, the session, an address or a log, and every answer of
 * {@code /app-api} is {@code no-store}. The page that is read again lists the key by its id, never by its secret.
 *
 * <p>Who may open the page is {@link ScreenAccess}'s rule for {@link ScreenId#API_KEYS}; a key of another client is simply not found.
 */
@Service
@AppNavEnabled
public class SettingsKeys {

    private static final Pattern CONTROL = Pattern.compile("\\p{Cntrl}");

    private final ScreenAccess screens;
    private final ClientProvisioning provisioning;
    private final PlanService plans;
    private final DemoWorkspaceRegistry demo;
    private final ConsoleProperties properties;
    private final ConsoleMessages messages;
    private final SettingsScreen settings;

    SettingsKeys(ScreenAccess screens, ClientProvisioning provisioning, PlanService plans, DemoWorkspaceRegistry demo, ConsoleProperties properties,
                 ConsoleMessages messages, SettingsScreen settings) {
        this.screens = screens;
        this.provisioning = provisioning;
        this.plans = plans;
        this.demo = demo;
        this.properties = properties;
        this.messages = messages;
        this.settings = settings;
    }

    /** Whether a form of this page is one of the forms of this class. */
    public static boolean handles(String page) {
        return "keys".equals(page);
    }

    /** The active keys of the client, the form that makes another, and the plan with the use of the month where plans are on. */
    public Optional<Page> page(Viewer viewer) {
        if (!screens.open(viewer, ScreenId.API_KEYS)) {
            return Optional.empty();
        }
        List<ApiKey> keys = provisioning.activeKeys(viewer.clientId());
        int limit = properties.maxActiveKeys();
        boolean marked = demo.enabled() && demo.marked(viewer.clientId());
        List<Block> blocks = new ArrayList<>();

        List<Item> items = new ArrayList<>();
        for (ApiKey key : keys) {
            String label = key.getLabel() == null ? messages.get("keys.nolabel") : key.getLabel();
            String used = key.getLastUsedAt() == null ? messages.get("keys.never") : messages.dateTime(key.getLastUsedAt());
            items.add(new Item("key-" + key.getKeyId(), key.getKeyId() + " · " + label,
                    messages.get("keys.col.created") + ": " + messages.dateTime(key.getCreatedAt()) + " · " + messages.get("keys.col.lastused") + ": " + used,
                    List.of(new Form("key-revoke-" + key.getKeyId(), "keys/revoke", null, messages.get("keys.revoke"), messages.get("revoke.warning"),
                            List.of(Field.hidden("keyId", key.getKeyId()))))));
        }
        blocks.add(Block.of("keys", messages.get("keys.active.heading") + " " + messages.get("keys.count", String.valueOf(keys.size()), String.valueOf(limit)),
                keys.isEmpty() ? messages.get("keys.none") + (!marked ? " " + messages.get("keys.none.next") : "") : null).items(items));

        if (marked) {
            blocks.add(Block.of("create", messages.get("keys.create.heading"), messages.get("demo.workspace.keys")));
        } else if (keys.size() >= limit) {
            blocks.add(Block.of("create", messages.get("keys.create.heading"), messages.get("keys.limit.message", String.valueOf(limit))));
        } else {
            blocks.add(Block.of("create", messages.get("keys.create.heading"), null).forms(List.of(new Form("key-create", "keys/create", null,
                    messages.get("keys.create.submit"), null, List.of(Field.text("label", messages.get("keys.label.label") + " " + messages.get("keys.label.optional",
                            String.valueOf(ClientProvisioning.MAX_LABEL_LENGTH)), "", messages.get("keys.label.hint"), ClientProvisioning.MAX_LABEL_LENGTH, false))))));
        }

        Usage usage = plans.usage(viewer.clientId());
        if (usage.enforced()) {
            List<Figure> figures = new ArrayList<>();
            figures.add(figure("plan", messages.get("app.settings.plan.name"), usage.plan()));
            figures.add(figure("used", messages.get("app.settings.plan.used"), String.valueOf(usage.used())));
            figures.add(figure("quota", messages.get("app.settings.plan.quota"),
                    usage.monthlyQuota() == null ? messages.get("app.settings.plan.unlimited") : String.valueOf(usage.monthlyQuota())));
            if (usage.remaining() != null) {
                figures.add(figure("remaining", messages.get("app.settings.plan.remaining"), String.valueOf(usage.remaining())));
            }
            figures.add(figure("reset", messages.get("app.settings.plan.reset"), messages.utcDate(usage.resetAt())));
            blocks.add(Block.of("plan", messages.get("dashboard.plan.heading"), null).figures(figures));
        }

        return Optional.of(new Page(messages.get("keys.heading"), messages.get("keys.intro.before") + " X-API-Key " + messages.get("keys.intro.after"),
                settings.tabs(viewer, ScreenId.API_KEYS), null, List.of(), List.of(), blocks));
    }

    /** What a form of this page asks: {@code create} (shows the secret once) and {@code revoke}. */
    public Done act(Viewer viewer, String action, Map<String, String> values) {
        if (!screens.open(viewer, ScreenId.API_KEYS)) {
            return new Done("missing", null, null, null);
        }
        return switch (action) {
            case "create" -> create(viewer, values.getOrDefault("label", ""));
            case "revoke" -> revoke(viewer, values.getOrDefault("keyId", ""));
            default -> new Done("missing", null, null, null);
        };
    }

    private Done create(Viewer viewer, String label) {
        String cleaned = label.strip();
        if (cleaned.length() > ClientProvisioning.MAX_LABEL_LENGTH) {
            return Done.refused(messages.get("keys.error.labeltoolong", ClientProvisioning.MAX_LABEL_LENGTH));
        }
        if (CONTROL.matcher(cleaned).find()) {
            return Done.refused(messages.get("keys.error.labelcontrol"));
        }
        try {
            IssuedKey issued = provisioning.createKey(viewer.clientId(), cleaned.isEmpty() ? null : cleaned, properties.maxActiveKeys());
            return Done.shown(List.of(Block.of("issued", messages.get("keys.new.heading"), messages.get("keys.new.warning") + " " + messages.get("keys.new.keyid") + " "
                    + issued.keyId() + messages.get("keys.new.keyid.after")).forms(List.of(new Form("key-issued", "keys/create", null, "", null,
                    List.of(Field.secret("secret", messages.get("keys.new.label"), issued.secret(), null)))))));
        } catch (DemoKeyForbiddenException e) {
            return Done.refused(messages.get("demo.workspace.keys"));
        } catch (KeyLimitReachedException e) {
            return Done.refused(messages.get("keys.error.limit", e.limit()));
        }
    }

    private Done revoke(Viewer viewer, String keyId) {
        try {
            RevokeOutcome outcome = provisioning.revokeKey(viewer.clientId(), keyId);
            return Done.ok(messages.get(outcome == RevokeOutcome.REVOKED ? "keys.notice.revoked" : "keys.notice.alreadyrevoked", keyId), null);
        } catch (KeyNotFoundException e) {
            return new Done("missing", null, null, null);
        }
    }

    private static Figure figure(String code, String label, String value) {
        return new Figure(code, label, value, null, null, null);
    }
}
