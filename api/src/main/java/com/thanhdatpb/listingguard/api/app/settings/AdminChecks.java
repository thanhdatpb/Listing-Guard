package com.thanhdatpb.listingguard.api.app.settings;

import com.thanhdatpb.listingguard.api.ai.SidecarEmbeddingProvider;
import com.thanhdatpb.listingguard.api.app.AppNavEnabled;
import com.thanhdatpb.listingguard.api.app.ScreenAccess;
import com.thanhdatpb.listingguard.api.app.ScreenId;
import com.thanhdatpb.listingguard.api.app.Viewer;
import com.thanhdatpb.listingguard.api.plan.Pack;
import com.thanhdatpb.listingguard.api.plan.PlanService;
import com.thanhdatpb.listingguard.api.trademark.CatalogHealth;
import com.thanhdatpb.listingguard.api.trademark.TrademarkCatalogRuntime;
import com.thanhdatpb.listingguard.api.trademark.TrademarkRulesets;
import com.thanhdatpb.listingguard.api.trademark.tsdr.TsdrRecheck;
import com.thanhdatpb.listingguard.api.workspace.assets.ImageTextReader;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditProperties;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditWorker;
import com.thanhdatpb.listingguard.api.workspace.duplicates.DuplicateFinder;
import com.thanhdatpb.listingguard.api.workspace.duplicates.DuplicateIndex;
import com.thanhdatpb.listingguard.api.workspace.look.PictureLooks;
import com.thanhdatpb.listingguard.api.workspace.look.PictureLooks.LogoSearch;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectWatchlistStore;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectsEnabled;
import com.thanhdatpb.listingguard.api.workspace.requirements.TemplateRequirementService;
import com.thanhdatpb.listingguard.api.workspace.takedown.TakenDownDesigns;
import com.thanhdatpb.listingguard.image.look.PictureLooker;
import com.thanhdatpb.listingguard.image.ocr.OcrReader;
import com.thanhdatpb.listingguard.image.sidecar.SidecarState;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;

/**
 * "Hệ thống đang kiểm được gì" (ADR-126): every check that can find something on a listing, a design or a file, whether it runs now and what that means for the
 * staff. {@link #read} asks the running application, not the text of its settings, and {@link #of} makes the rows from the answer. No row holds the name of a
 * setting, a version, a key or an address.
 *
 * <p>What only lowers a finding (the noise reduction, the judge of ADR-036) is no row: it finds nothing. Neither is a check that no page of the app runs.
 */
@Component
@AppNavEnabled
@ProjectsEnabled
class AdminChecks {

    /** Whether a part of the application works: it is switched off; it answers; it is on and does not. */
    enum Part {
        OFF, READY, FAILING
    }

    /** The state of a check, what needs somebody first. */
    enum State {
        FAILING, ON, OFF
    }

    /**
     * The trademark data for one client.
     *
     * @param kept whether somebody keeps it up to date: false for an installation without trademark data and for the demo of a client
     * @param day  the day the data is from, or null
     */
    record Register(Part part, boolean kept, LocalDate day) {
    }

    /**
     * What runs now.
     *
     * @param plan       whether the client's plan has the trademark checks
     * @param names      whether well-known names are looked for, {@code phrases} whether slogans and nicknames are too
     * @param watchlist  whether the client or one of its projects has a mark of its own to look for
     * @param template   the columns a template asks for, {@code leftover} the values of the original in a clone: both run only inside the check of a listing
     * @param titles     whether near copies are looked for by title, {@code contents} whether by content too
     */
    record Running(Part listings, boolean plan, Register register, boolean names, boolean phrases, boolean watchlist, boolean template, boolean leftover,
                   Part text, Part objects, LogoSearch logos, boolean takedowns, boolean titles, Part contents, boolean designs, boolean keywords, Part uspto,
                   boolean ads) {
    }

    /** One row. {@code sentence} is the key of what the state means for the staff, {@code day} the day it names or null. */
    record Check(String code, State state, String sentence, LocalDate day) {

        String name() {
            return KEYS + code;
        }
    }

    private static final String KEYS = "admin.check.";

    private final ScreenAccess screens;
    private final PlanService plans;
    private final TrademarkCatalogRuntime catalog;
    private final CatalogHealth health;
    private final TrademarkRulesets rulesets;
    private final ProjectWatchlistStore watchlists;
    private final OcrReader ocr;
    private final PictureLooker looker;
    private final ObjectProvider<AuditWorker> worker;
    private final ObjectProvider<AuditProperties> audit;
    private final ObjectProvider<TemplateRequirementService> templates;
    private final ObjectProvider<ImageTextReader> texts;
    private final ObjectProvider<PictureLooks> looks;
    private final ObjectProvider<TakenDownDesigns> takedowns;
    private final ObjectProvider<DuplicateFinder> duplicates;
    private final ObjectProvider<DuplicateIndex> contents;
    private final ObjectProvider<SidecarEmbeddingProvider> embeddings;
    private final ObjectProvider<TsdrRecheck> uspto;

    AdminChecks(ScreenAccess screens, PlanService plans, TrademarkCatalogRuntime catalog, CatalogHealth health, TrademarkRulesets rulesets,
                ProjectWatchlistStore watchlists, OcrReader ocr, PictureLooker looker, ObjectProvider<AuditWorker> worker, ObjectProvider<AuditProperties> audit,
                ObjectProvider<TemplateRequirementService> templates, ObjectProvider<ImageTextReader> texts, ObjectProvider<PictureLooks> looks,
                ObjectProvider<TakenDownDesigns> takedowns, ObjectProvider<DuplicateFinder> duplicates, ObjectProvider<DuplicateIndex> contents,
                @Qualifier("sidecarEmbeddingProvider") ObjectProvider<SidecarEmbeddingProvider> embeddings, ObjectProvider<TsdrRecheck> uspto) {
        this.screens = screens;
        this.plans = plans;
        this.catalog = catalog;
        this.health = health;
        this.rulesets = rulesets;
        this.watchlists = watchlists;
        this.ocr = ocr;
        this.looker = looker;
        this.worker = worker;
        this.audit = audit;
        this.templates = templates;
        this.texts = texts;
        this.looks = looks;
        this.takedowns = takedowns;
        this.duplicates = duplicates;
        this.contents = contents;
        this.embeddings = embeddings;
        this.uspto = uspto;
    }

    // ------------------------------------------------------------------ what runs

    Running read(Viewer viewer) {
        AuditWorker running = worker.getIfAvailable();
        Part listings = running == null ? Part.OFF : running.backgroundAvailable() ? Part.READY : Part.FAILING;
        PictureLooks look = looks.getIfAvailable();
        SidecarEmbeddingProvider embedding = embeddings.getIfAvailable();
        // each question waits for an answer as long as a connection may take: asked one after the other they could hold the page
        CompletableFuture<Part> text = ask(texts.getIfAvailable() != null, ocr::state);
        CompletableFuture<Part> objects = ask(look != null, () -> look.configured() ? looker.state() : SidecarState.NOT_ENABLED);
        CompletableFuture<Part> content = ask(contents.getIfAvailable() != null && embedding != null, () -> embedding.state());
        var famous = rulesets.ruleset().famousName();
        TsdrRecheck recheck = uspto.getIfAvailable();
        return new Running(listings, plans.includes(viewer.clientId(), Pack.TRADEMARK_RISK), register(viewer), famous != null, famous != null && famous.phrases(),
                watchlists.inUse(viewer.clientId()), templates.getIfAvailable() != null, running != null && audit.getObject().cloneLeftover(), text.join(),
                objects.join(), look == null ? LogoSearch.OFF : look.logoSearch(), takedowns.getIfAvailable() != null, duplicates.getIfAvailable() != null,
                content.join(), screens.designCheck(), screens.open(viewer, ScreenId.PHRASES),
                recheck == null ? Part.OFF : recheck.paused() ? Part.FAILING : Part.READY, screens.open(viewer, ScreenId.ADS));
    }

    private Register register(Viewer viewer) {
        var view = catalog.operationsView(viewer.clientId());
        boolean kept = !"OFF".equals(view.mode()) && !"TENANT_DEMO".equals(view.mode());
        if (view.state() == TrademarkCatalogRuntime.State.READY) {
            return new Register(Part.READY, kept, health.sourceDate(view));
        }
        return new Register("OFF".equals(view.mode()) ? Part.OFF : Part.FAILING, kept, null);
    }

    /** The page that says what is broken must open when something is: a question that fails is an answer too. */
    static CompletableFuture<Part> ask(boolean on, Supplier<SidecarState> state) {
        return on ? CompletableFuture.supplyAsync(() -> state.get() == SidecarState.READY ? Part.READY : Part.FAILING, Thread::startVirtualThread)
                .exceptionally(problem -> Part.FAILING) : CompletableFuture.completedFuture(Part.OFF);
    }

    // ------------------------------------------------------------------ the rows

    /** The rows of the table: what fails first, then in the order in which the work of a listing goes. */
    static List<Check> of(Running now) {
        List<Check> checks = new ArrayList<>();
        checks.add(part("listing", now.listings()));
        if (now.plan()) {
            checks.add(now.register().part() == Part.READY && now.register().day() != null
                    ? new Check("register", State.ON, KEYS + "register.day", now.register().day()) : part("register", now.register().part()));
            checks.add(!now.names() ? off("names") : now.phrases() ? on("names") : on("names", "some"));
            checks.add(now.watchlist() ? on("watchlist") : off("watchlist"));
        } else {
            List.of("register", "names", "watchlist").forEach(code -> checks.add(new Check(code, State.OFF, "admin.checks.plan", null)));
        }
        checks.add(inside("template", now.template(), now.listings()));
        checks.add(inside("leftover", now.leftover(), now.listings()));
        checks.add(part("text", now.text()));
        checks.add(part("objects", now.objects()));
        checks.add(logos(now));
        checks.add(now.takedowns() ? on("takedowns") : off("takedowns"));
        checks.add(!now.titles() ? off("duplicates") : now.contents() == Part.OFF ? on("duplicates", "titles") : part("duplicates", now.contents()));
        checks.add(now.designs() ? on("design") : off("design"));
        checks.add(!now.keywords() ? off("keywords") : now.plan() ? on("keywords") : new Check("keywords", State.OFF, "admin.checks.plan", null));
        checks.add(part("uspto", now.uspto()));
        checks.add(now.ads() ? on("ads") : off("ads"));
        checks.sort(Comparator.comparing(check -> check.state() != State.FAILING));
        return checks;
    }

    /** Logos are looked for by the job that looks for objects, among the logos somebody loaded. */
    private static Check logos(Running now) {
        return switch (now.logos()) {
            case OFF -> off("logos");
            case EMPTY -> new Check("logos", State.FAILING, KEYS + "logos.empty", null);
            case ON -> part("logos", now.objects());
        };
    }

    /** A check that is made only while a listing is checked: it is off without that, and waits with it. */
    private static Check inside(String code, boolean on, Part listings) {
        if (!on || listings == Part.OFF) {
            return off(code);
        }
        return listings == Part.READY ? on(code) : new Check(code, State.FAILING, "admin.checks.waiting", null);
    }

    private static Check part(String code, Part part) {
        return switch (part) {
            case OFF -> off(code);
            case READY -> on(code);
            case FAILING -> new Check(code, State.FAILING, KEYS + code + ".failing", null);
        };
    }

    private static Check on(String code) {
        return on(code, "on");
    }

    private static Check on(String code, String how) {
        return new Check(code, State.ON, KEYS + code + "." + how, null);
    }

    private static Check off(String code) {
        return new Check(code, State.OFF, KEYS + code + ".off", null);
    }
}
