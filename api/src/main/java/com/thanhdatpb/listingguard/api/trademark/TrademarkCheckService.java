package com.thanhdatpb.listingguard.api.trademark;

import com.thanhdatpb.listingguard.api.check.CheckRequest;
import com.thanhdatpb.listingguard.api.check.NormalizerRegistry;
import com.thanhdatpb.listingguard.api.listing.Normalizer;
import com.thanhdatpb.listingguard.api.plan.Pack;
import com.thanhdatpb.listingguard.api.plan.PlanService;
import com.thanhdatpb.listingguard.api.trademark.tsdr.TsdrStatusOverlay;
import com.thanhdatpb.listingguard.api.trademark.judge.JudgeContext;
import com.thanhdatpb.listingguard.api.trademark.judge.TrademarkContextJudge;
import com.thanhdatpb.listingguard.api.trademark.watchlist.WatchlistService;
import com.thanhdatpb.listingguard.core.listing.Listing;
import com.thanhdatpb.listingguard.image.ocr.ImageText;
import com.thanhdatpb.listingguard.trademark.CanonicalInput;
import com.thanhdatpb.listingguard.trademark.Completeness;
import com.thanhdatpb.listingguard.trademark.TrademarkCheckInput;
import com.thanhdatpb.listingguard.trademark.TrademarkResult;
import com.thanhdatpb.listingguard.trademark.ListingClasses;
import com.thanhdatpb.listingguard.trademark.TrademarkScanner;
import com.thanhdatpb.listingguard.trademark.watchlist.WatchlistEntry;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Locale;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Runs the trademark scanner on a listing and stores the result (ADR-009, ADR-010).
 *
 * <p>The request is the same envelope as {@code /checks} and goes through the same {@link Normalizer}, so a client sends
 * one JSON to both endpoints. The normalized listing is mapped to the scanner's input; a field the standard input does
 * not have (the shop name) is null. Only the canonical input hash and the result are stored, never the listing.
 *
 * <p>Cache identity is {@code (client, marketplace, pack, input hash, ruleset version, analysis version)}; the analysis
 * version is the pack's fingerprint (ruleset, algorithms, catalog, PostgreSQL major version, {@code pg_trgm} version,
 * marketplace). Only a complete, unexpired result answers a request. A result that is {@code INCOMPLETE} is stored so
 * that its id can be read again, and never reused. A complete result past its retention period is replaced: the expired
 * row and its findings are deleted and the new result inserted in one transaction. Two requests that replace the same
 * row at the same time are settled by the unique index: the one that loses rolls back and answers from the winner's
 * row; any other integrity failure is not a cache hit and is raised as it is.
 *
 * <p>The client's watchlist (ADR-031) is scanned in the same check. While it has an enabled entry, its hash, the watchlist
 * settings and the matcher version are part of the fingerprint, so a change of the list misses the cache; a client without one
 * keeps the fingerprint it always had. When no catalog is served and the client has a watchlist, the check runs the watchlist
 * and the rules that need no catalog and answers an INCOMPLETE result with {@code catalogStatus} NOT_CONFIGURED; without a
 * watchlist it is refused as before ({@link TrademarkUnavailableException}).
 */
@Service
public class TrademarkCheckService {

    private static final Logger log = LoggerFactory.getLogger(TrademarkCheckService.class);

    private final NormalizerRegistry normalizers;
    private final TrademarkCatalogRuntime runtime;
    private final TrademarkRulesets rulesets;
    private final TrademarkCheckStore store;
    private final TransactionTemplate transactions;
    private final PlanService plans;
    private final TsdrStatusOverlay tsdrStatus;
    private final WatchlistService watchlists;
    private final TrademarkContextJudge judge;

    /** A service whose answers never carry a TSDR status (the overlay is off). */
    public TrademarkCheckService(NormalizerRegistry normalizers, TrademarkCatalogRuntime runtime,
                                 TrademarkRulesets rulesets, TrademarkCheckStore store, TransactionTemplate transactions,
                                 PlanService plans) {
        this(normalizers, runtime, rulesets, store, transactions, plans, null);
    }

    /** A service with a TSDR overlay and no watchlist. */
    public TrademarkCheckService(NormalizerRegistry normalizers, TrademarkCatalogRuntime runtime,
                                 TrademarkRulesets rulesets, TrademarkCheckStore store, TransactionTemplate transactions,
                                 PlanService plans, TsdrStatusOverlay tsdrStatus) {
        this(normalizers, runtime, rulesets, store, transactions, plans, tsdrStatus, null);
    }

    /** A service whose answers are never judged by a language model: the checks of before ADR-036. */
    public TrademarkCheckService(NormalizerRegistry normalizers, TrademarkCatalogRuntime runtime,
                                 TrademarkRulesets rulesets, TrademarkCheckStore store, TransactionTemplate transactions,
                                 PlanService plans, TsdrStatusOverlay tsdrStatus, WatchlistService watchlists) {
        this(normalizers, runtime, rulesets, store, transactions, plans, tsdrStatus, watchlists, TrademarkContextJudge.off());
    }

    @Autowired
    public TrademarkCheckService(NormalizerRegistry normalizers, TrademarkCatalogRuntime runtime,
                                 TrademarkRulesets rulesets, TrademarkCheckStore store, TransactionTemplate transactions,
                                 PlanService plans, TsdrStatusOverlay tsdrStatus, WatchlistService watchlists,
                                 TrademarkContextJudge judge) {
        this.judge = judge;
        this.watchlists = watchlists;
        this.tsdrStatus = tsdrStatus;
        this.normalizers = normalizers;
        this.runtime = runtime;
        this.rulesets = rulesets;
        this.store = store;
        this.transactions = transactions;
        this.plans = plans;
    }

    /**
     * @throws TrademarkUnavailableException if no catalog is served (DISABLED or REFUSED)
     * @throws com.thanhdatpb.listingguard.api.plan.PlanNotAllowedException if the client's plan has no {@code trademark-risk} pack
     * @throws com.thanhdatpb.listingguard.api.plan.QuotaExceededException  if the answer is not stored yet and the month's quota is used up
     */
    public TrademarkCheckResult check(UUID clientId, CheckRequest request) {
        return check(clientId, request, null);
    }

    /** The request of {@code POST /api/v1/trademark-checks}: the {@code /checks} envelope and an optional product type. */
    public TrademarkCheckResult check(UUID clientId, TrademarkCheckRequest request) {
        return check(clientId, new CheckRequest(request.marketplace(), request.listing()), request.productType());
    }

    /**
     * @param requestedProductType a product type the ruleset declares, or null or blank for none (ADR-009)
     * @throws com.thanhdatpb.listingguard.trademark.config.UnknownProductTypeException if the ruleset does not declare it;
     *         the request is refused before the cache, the quota or any work, and before the catalog is looked at
     */
    public TrademarkCheckResult check(UUID clientId, CheckRequest request, String requestedProductType) {
        return check(clientId, null, request, requestedProductType);
    }

    /**
     * A check of a listing of one project (ADR-066): the watchlist is the client's and the project's together ({@link WatchlistService#activeFor}), and
     * its version is part of the analysis version, so the same listing in two projects whose watchlists differ is two analyses. With a null project
     * this is the check above.
     */
    public TrademarkCheckResult check(UUID clientId, UUID projectId, CheckRequest request, String requestedProductType) {
        // the last TSDR status is added to the answer only (ADR-009, "TSDR status check"): never stored, never cached, and
        // nothing when the deployment has not turned it on
        return withTsdrStatus(checkStored(clientId, projectId, request, requestedProductType, null, null, null, true));
    }

    /**
     * A check of a stored listing (the workspace). With a ruleset that reduces noise (ADR-082) its Nice classes come from the
     * listing as in every other check (ADR-134), with the project's default between the category and the title, and enter the
     * analysis version.
     *
     * @param projectDefault the project's default Nice classes; empty when it has none
     * @param designText     the text the seller typed as printed on the product, or null: not checked here, but the words in it that say whose name a
     *                       character's or a team's in the fields is count (ADR-129), and they are part of the analysis version
     */
    public TrademarkCheckResult checkListing(UUID clientId, UUID projectId, CheckRequest request, Set<Integer> projectDefault, String designText) {
        return withTsdrStatus(checkStored(clientId, projectId, request, null, projectDefault, designText, null, true));
    }

    /** {@link #evaluate} of a stored listing, with its Nice classes and the words of its printed text taken as {@link #checkListing} takes them. */
    public TrademarkResult evaluateListing(UUID clientId, UUID projectId, CheckRequest request, Set<Integer> projectDefault, String designText) {
        return scanOnly(clientId, projectId, request, null, projectDefault, designText);
    }

    /**
     * {@link #evaluate(UUID, CheckRequest)} with the product type a person chose for the check, so that a preview of a change is judged
     * with the classes the check itself used. Stores, caches and counts nothing.
     */
    public TrademarkResult evaluate(UUID clientId, CheckRequest request, String productType) {
        return scanOnly(clientId, null, request, productType, null, null);
    }

    /**
     * The Nice classes of a stored listing and where they came from (ADR-082 §1.2, ADR-134), by the one function the scan itself uses, so the source the panel names is
     * the source the scan lowered by. Empty while the ruleset does not lower findings, or when nothing says what the product is.
     */
    public Optional<ListingClasses> listingClassesOf(CheckRequest request, Set<Integer> projectDefault) {
        Normalizer normalizer = normalizers.get(request.marketplace());
        Listing listing = normalizer.normalize(request.listing());
        return listingClasses(normalizer.marketplace().toUpperCase(Locale.ROOT), listing, projectDefault);
    }

    /** Whether the served ruleset lowers findings by ADR-082, so that the workspace keeps what it lowered to LOW. */
    public boolean reducesNoise() {
        return rulesets.ruleset().noise().declared();
    }

    /**
     * How many information findings of one listing are kept as examples (ADR-130), empty while the served ruleset does not name ordinary words:
     * then every one is kept, as before.
     */
    public OptionalInt informationExamples() {
        var words = rulesets.ruleset().ordinaryWords();
        return words.declared() ? OptionalInt.of(words.informationExamples()) : OptionalInt.empty();
    }

    /**
     * The same for a listing that is stored and for one that only came in a request (ADR-134): empty with a ruleset that does not reduce noise, or when nothing
     * says what the product is.
     *
     * @param projectDefault the project's default Nice classes, null when the check belongs to no stored listing
     */
    private Optional<ListingClasses> listingClasses(String marketplace, Listing listing, Set<Integer> projectDefault) {
        return ListingClasses.resolve(rulesets.ruleset().noise(), marketplace,
                new ListingClasses.Product(listing.productType(), listing.category(), listing.title()), projectDefault == null ? Set.of() : projectDefault);
    }

    /**
     * The products a person may name for a design (ADR-134): the product types of the served ruleset and their Nice classes, empty while the ruleset checks printed
     * text with no classes.
     */
    public Map<String, List<Integer>> designProducts() {
        var ruleset = rulesets.ruleset();
        return ruleset.noise().declared() && ruleset.noise().hints().printedText() ? ruleset.productClasses().types() : Map.of();
    }

    /** The classes of the products named for a design; null when none is named or none of them is known. */
    public ListingClasses chosenClasses(Collection<String> products) {
        Set<Integer> classes = new java.util.TreeSet<>();
        designProducts().forEach((product, of) -> {
            if (products.contains(product)) {
                classes.addAll(of);
            }
        });
        return classes.isEmpty() ? null : new ListingClasses(List.copyOf(classes), ListingClasses.Source.CHOSEN);
    }

    private static Map<String, String> withClasses(Map<String, String> components, ListingClasses classes) {
        if (classes == null) {
            return components;
        }
        Map<String, String> all = new java.util.TreeMap<>(components);
        all.put("listing_classes", classes.fingerprintValue());
        return all;
    }

    public record AppResult(TrademarkCheckResult result, int omitted) {}

    public AppResult checkApp(UUID clientId, UUID projectId, CheckRequest request, String productType, Set<Integer> defaults,
                              String designText, AppEvidence app) {
        return checkApp(clientId, projectId, request, productType, defaults, designText, app, true);
    }

    /**
     * @param judged false for a check that strict verification reads: then no model is asked, whatever the deployment has switched on, so no model can
     *               lower a level the publication of a listing depends on (ADR-147)
     */
    public AppResult checkApp(UUID clientId, UUID projectId, CheckRequest request, String productType, Set<Integer> defaults,
                              String designText, AppEvidence app, boolean judged) {
        var mode = informationExamples().isPresent() ? app : null;
        var result = withTsdrStatus(checkStored(clientId, projectId, request, productType, defaults, designText, mode, judged));
        return new AppResult(result, mode == null ? 0 : store.omitted(clientId, result.checkId()));
    }

    private TrademarkCheckResult checkStored(UUID clientId, UUID projectId, CheckRequest request, String requestedProductType,
                                             Set<Integer> projectDefault, String designText, AppEvidence app, boolean judged) {
        PlanService.Admission admission = plans.requirePack(clientId, Pack.TRADEMARK_RISK);
        Normalizer normalizer = normalizers.get(request.marketplace());
        Listing listing = normalizer.normalize(request.listing());
        String marketplace = normalizer.marketplace().toUpperCase(Locale.ROOT);
        // an undeclared product type is the client's mistake: refuse it, never scan as if none had been named
        String productType = productType(requestedProductType);
        WatchlistService.Active watchlist = watchlists == null ? WatchlistService.Active.NONE : watchlists.activeFor(clientId, projectId);
        // the watchlist and, when the LLM judge is on (ADR-036), its prompt and models are part of the analysis version; with both
        // absent the map is empty and the fingerprint is the one a check always had
        // a product type the person chose wins over what the listing says, so then there are no classes of the listing
        ListingClasses classes = productType != null ? null : listingClasses(marketplace, listing, projectDefault).orElse(null);
        var watchlistComponents = withClasses(watchlist.watchlist().fingerprintComponents(), classes);
        if (app != null) {
            watchlistComponents = new java.util.TreeMap<>(watchlistComponents);
            watchlistComponents.put("app_examples_v1", app.scope());
        }
        Prepared prepared = prepareFor(clientId, marketplace, watchlist, watchlistComponents, judged);
        // the words of the printed text that can change what the fields say, as the scanner's own lists write them; a text without one asks for the
        // check of the same fields without it, which may be stored already
        Set<String> cues = prepared.scanner().cuesIn(designText);
        if (!cues.isEmpty()) {
            Map<String, String> components = new java.util.TreeMap<>(watchlistComponents);
            components.put("name_cues", String.join("|", cues));
            prepared = prepareFor(clientId, marketplace, watchlist, components, judged);
        }
        TrademarkScanner scanner = prepared.scanner();
        String fingerprint = prepared.fingerprint();
        Long catalogVersionId = prepared.catalogVersionId();

        TrademarkCheckInput input = input(listing, productType);
        TrademarkCheckStore.Identity identity = new TrademarkCheckStore.Identity(clientId, marketplace,
                scanner.ruleset().packId(), CanonicalInput.of(input).hash(),
                rulesets.rulesetVersionId(marketplace), fingerprint);

        Optional<TrademarkCheckResult> cached = store.findCached(identity);
        if (cached.isPresent()) {
            return cached.get();
        }

        // a cached answer costs nothing and was returned above; a new result is stored, and a complete one is counted
        // (ADR-013). An INCOMPLETE result is stored for GET and never reused, so the client is not charged for it.
        plans.requireQuota(admission);
        // the judge may be given an evidence pack (ADR-051): the Nice classes of the declared product type come from the ruleset's own
        // mapping, and the client's id lets it read this client's verified decisions and no other's
        Set<Integer> productClasses = productType == null ? null : scanner.ruleset().productClasses().classesOf(productType);
        TrademarkResult scanned = scanner.scan(input, watchlist.watchlist(), classes, cues);
        TrademarkResult result = prepared.demo() || !judged ? scanned : judge.judge(input, scanned, scanner.catalog(),
                new JudgeContext(clientId, marketplace, productClasses));
        try {
            return transactions.execute(status -> {
                if (result.completeness() == Completeness.COMPLETE) {
                    plans.charge(admission);
                }
                UUID id = app == null ? store.insert(identity, catalogVersionId, result, productType, watchlist, scanner.dataVersions())
                        : store.insert(identity, catalogVersionId, result, productType, watchlist, scanner.dataVersions(), app, informationExamples().orElseThrow());
                return store.find(clientId, id).orElseThrow();
            });
        } catch (DataIntegrityViolationException e) {
            if (result.completeness() == Completeness.COMPLETE && TrademarkCheckStore.isCacheIdentityViolation(e)) {
                // another request of this client stored the same complete result between our lookup and our insert
                log.debug("Concurrent identical trademark check for {}; answering from the stored result", marketplace);
                return store.findCached(identity).orElseThrow(() -> e);
            }
            throw e;
        }
    }

    /** The scanner a check of one marketplace uses, with the fingerprint that identifies it and the catalog version it serves. */
    private record Prepared(TrademarkScanner scanner, String fingerprint, Long catalogVersionId, boolean demo) {
    }

    /** The scanner of a stored check of this client, which the judge may follow unless the catalog is the client's own demo one. */
    private Prepared prepareFor(UUID clientId, String marketplace, WatchlistService.Active watchlist, Map<String, String> watchlistComponents,
                                boolean judged) {
        return runtime.demoServing(clientId, marketplace, watchlistComponents)
                .map(serving -> new Prepared(serving.scanner(), serving.fingerprint().value(), serving.catalogVersionId(), true))
                .orElseGet(() -> {
                    Map<String, String> components = new java.util.TreeMap<>(watchlistComponents);
                    if (judged) {
                        components.putAll(judge.fingerprintComponents(new JudgeContext(clientId, marketplace, null)));
                    }
                    return prepare(marketplace, watchlist, components);
                });
    }

    private Prepared prepare(String marketplace, WatchlistService.Active watchlist, Map<String, String> watchlistComponents) {
        if (runtime.ready() || watchlist.watchlist().isEmpty() && !runtime.namesWithoutCatalog()) {
            // without a watchlist an unserved catalog is refused here, exactly as before ADR-031, unless the ruleset has names of its own (ADR-115)
            // a client without a watchlist asks exactly as before (the one-argument form), so its fingerprint cannot move
            TrademarkCatalogRuntime.Serving serving = watchlistComponents.isEmpty()
                    ? runtime.serving(marketplace) : runtime.serving(marketplace, watchlistComponents);
            return new Prepared(serving.scanner(), serving.fingerprint().value(), serving.catalogVersionId(), false);
        }
        TrademarkCatalogRuntime.Unserved unserved = runtime.withoutCatalog(marketplace, watchlistComponents);
        return new Prepared(unserved.scanner(), unserved.fingerprint().value(), null, false);
    }

    /**
     * Scans a listing with the served catalog and the client's active watchlist and returns the outcome without storing,
     * caching or counting anything (ADR-037): the verification of a rewrite suggestion, which is not a listing of the seller.
     * Same normalizer, scanner and watchlist as {@link #check}; only the plan's pack is required, no quota is used. The LLM judge of
     * ADR-036 is deliberately not asked: it can only lower a finding, so the plain scan is at least as strict as what the seller sees,
     * and a verification must not spend a model call per candidate.
     *
     * @throws TrademarkUnavailableException if no catalog is served and the client has no watchlist
     * @throws com.thanhdatpb.listingguard.api.plan.PlanNotAllowedException if the client's plan has no {@code trademark-risk} pack
     */
    public TrademarkResult evaluate(UUID clientId, CheckRequest request) {
        return scanOnly(clientId, null, request, null, null, null);
    }

    /**
     * {@link #evaluate(UUID, CheckRequest)} for a listing of one project (ADR-068): the watchlist is the client's and the project's together
     * ({@link WatchlistService#activeFor}), the one the background audit scans with. Stores, caches and counts nothing.
     *
     * @throws TrademarkUnavailableException if no catalog is served and neither the client nor the project has a watchlist
     * @throws com.thanhdatpb.listingguard.api.plan.PlanNotAllowedException if the client's plan has no {@code trademark-risk} pack
     */
    public TrademarkResult evaluate(UUID clientId, UUID projectId, CheckRequest request) {
        return scanOnly(clientId, projectId, request, null, null, null);
    }

    /**
     * {@link #evaluate(UUID, UUID, CheckRequest)} of text printed on a product (ADR-114), typed by the seller or read from a picture: with a ruleset that has
     * the section {@code printed_text} one ordinary English word that equals a mark is MEDIUM instead of HIGH. With any other ruleset it is the scan above.
     *
     * @param classes the Nice classes of the listing the text is printed for, or of the product named for a design, null when none are determined: they count only
     *                with a ruleset that says so (ADR-134)
     * @param beside  the other texts of the same listing or design: not scanned, but a phrase or a name may be named there as its owner's (ADR-122, ADR-129)
     */
    public TrademarkResult evaluatePrinted(UUID clientId, UUID projectId, CheckRequest request, ListingClasses classes, Collection<String> beside) {
        plans.requirePack(clientId, Pack.TRADEMARK_RISK);
        Normalizer normalizer = normalizers.get(request.marketplace());
        String marketplace = normalizer.marketplace().toUpperCase(Locale.ROOT);
        WatchlistService.Active watchlist = watchlists == null ? WatchlistService.Active.NONE : watchlists.activeFor(clientId, projectId);
        return scanner(clientId, marketplace, watchlist).scanPrinted(input(normalizer.normalize(request.listing()), null), watchlist.watchlist(), classes, beside);
    }

    /** The scanner that answers this client on this marketplace now, with this watchlist and no product type. */
    private TrademarkScanner scanner(UUID clientId, String marketplace, WatchlistService.Active watchlist) {
        var components = watchlist.watchlist().fingerprintComponents();
        return runtime.demoServing(clientId, marketplace, components).map(TrademarkCatalogRuntime.Serving::scanner)
                .orElseGet(() -> prepare(marketplace, watchlist, components).scanner());
    }

    /**
     * One catalog and one watchlist for every text of a design that has no listing (ADR-124): each text is scanned as {@link #evaluatePrinted} scans it, and the
     * watchlists are read once for all of them. Empty when there is nothing to scan with ({@link #available}).
     *
     * @throws TrademarkUnavailableException if the catalog cannot answer now
     * @throws com.thanhdatpb.listingguard.api.plan.PlanNotAllowedException if the client's plan has no {@code trademark-risk} pack
     */
    public Optional<VerificationScan> designScan(UUID clientId, UUID projectId, String marketplace) {
        WatchlistService.Active watchlist = watchlists == null ? WatchlistService.Active.NONE : watchlists.activeFor(clientId, projectId);
        if (!answers(clientId, () -> !watchlist.watchlist().isEmpty())) {
            return Optional.empty();
        }
        plans.requirePack(clientId, Pack.TRADEMARK_RISK);
        Normalizer normalizer = normalizers.get(marketplace);
        return Optional.of(new VerificationScan(normalizer, scanner(clientId, normalizer.marketplace().toUpperCase(Locale.ROOT), watchlist), watchlist));
    }

    /** Captures one catalog and one watchlist for all supplemental scans of a strict workspace audit. */
    public VerificationScan verificationScan(UUID clientId, UUID projectId, String marketplace, String catalogVersion,
                                               String watchlistVersion) {
        plans.requirePack(clientId, Pack.TRADEMARK_RISK);
        Normalizer normalizer = normalizers.get(marketplace);
        String name = normalizer.marketplace().toUpperCase(Locale.ROOT);
        WatchlistService.Active watchlist = watchlists == null ? WatchlistService.Active.NONE : watchlists.activeFor(clientId, projectId);
        var active = watchlist.watchlist();
        TrademarkCatalogRuntime.Serving serving = runtime.serving(name, active.fingerprintComponents());
        if (!serving.catalogVersion().equals(catalogVersion)
                || !java.util.Objects.equals(watchlistVersion, active.isEmpty() ? null : active.contentHash())) {
            throw new TrademarkUnavailableException("Trademark verification context changed.");
        }
        return new VerificationScan(normalizer, serving.scanner(), watchlist);
    }

    public final class VerificationScan {
        private final Normalizer normalizer;
        private final TrademarkScanner scanner;
        private final WatchlistService.Active watchlist;

        private VerificationScan(Normalizer normalizer, TrademarkScanner scanner, WatchlistService.Active watchlist) {
            this.normalizer = normalizer;
            this.scanner = scanner;
            this.watchlist = watchlist;
        }

        public TrademarkResult scan(CheckRequest request, Set<Integer> projectDefault) {
            Listing listing = normalizer.normalize(request.listing());
            var classes = listingClasses(normalizer.marketplace().toUpperCase(Locale.ROOT), listing, projectDefault).orElse(null);
            return scanner.scan(input(listing, null), watchlist.watchlist(), classes);
        }

        /** {@link #evaluatePrinted} with this catalog and watchlist. */
        public TrademarkResult scanPrinted(CheckRequest request, ListingClasses classes, Collection<String> beside) {
            return scanner.scanPrinted(input(normalizer.normalize(request.listing()), null), watchlist.watchlist(), classes, beside);
        }

        public Set<String> restoreSpaces(Set<String> joined, Set<String> splits) {
            return TrademarkCheckService.restoreSpaces(scanner, watchlist, joined, splits);
        }
    }

    private TrademarkResult scanOnly(UUID clientId, UUID projectId, CheckRequest request, String requestedProductType,
                                     Set<Integer> projectDefault, String designText) {
        plans.requirePack(clientId, Pack.TRADEMARK_RISK);
        Normalizer normalizer = normalizers.get(request.marketplace());
        Listing listing = normalizer.normalize(request.listing());
        String marketplace = normalizer.marketplace().toUpperCase(Locale.ROOT);
        String productType = productType(requestedProductType);
        WatchlistService.Active watchlist = watchlists == null ? WatchlistService.Active.NONE : watchlists.activeFor(clientId, projectId);
        // as in a stored check: a product type the person chose wins over what the listing says
        ListingClasses classes = productType != null ? null : listingClasses(marketplace, listing, projectDefault).orElse(null);
        var components = withClasses(watchlist.watchlist().fingerprintComponents(), classes);
        TrademarkScanner scanner = runtime.demoServing(clientId, marketplace, components).map(TrademarkCatalogRuntime.Serving::scanner)
                .orElseGet(() -> prepare(marketplace, watchlist, components).scanner());
        return scanner.scan(input(listing, productType), watchlist.watchlist(), classes, scanner.cuesIn(designText));
    }

    /**
     * The catalog marks and watched marks of several words that a text writes without its spaces ({@code JUSTDOIT}), as they are written with them, so
     * that the text can be scanned with them added (ADR-104). The scanner and its matching rules are not changed. Nothing is stored or counted.
     *
     * @param joined the words and lines of the text with their spaces removed, in lower case
     * @param splits those forms written as several words, to look up in the catalog
     */
    public Set<String> marksWrittenWithoutSpaces(UUID clientId, UUID projectId, String marketplace, Set<String> joined, Set<String> splits) {
        plans.requirePack(clientId, Pack.TRADEMARK_RISK);
        String name = normalizers.get(marketplace).marketplace().toUpperCase(Locale.ROOT);
        WatchlistService.Active watchlist = watchlists == null ? WatchlistService.Active.NONE : watchlists.activeFor(clientId, projectId);
        return restoreSpaces(scanner(clientId, name, watchlist), watchlist, joined, splits);
    }

    private static Set<String> restoreSpaces(TrademarkScanner scanner, WatchlistService.Active watchlist, Set<String> joined, Set<String> splits) {
        Set<String> found = new java.util.LinkedHashSet<>();
        if (scanner.catalog() != null) {
            List<String> forms = splits.stream().filter(form -> form.indexOf(' ') > 0).toList();
            for (int from = 0; from < forms.size(); from += 5_000) {
                found.addAll(scanner.catalog().findExact(forms.subList(from, Math.min(forms.size(), from + 5_000))).keySet());
            }
        }
        for (WatchlistEntry entry : watchlist.watchlist().entries()) {
            java.util.stream.Stream.concat(java.util.stream.Stream.of(entry.mark()), entry.aliases().stream())
                    .filter(mark -> mark.strip().indexOf(' ') > 0 && joined.contains(ImageText.join(mark)))
                    .forEach(found::add);
        }
        return found;
    }

    /**
     * A retained check of this client. One that belongs to another client, one that never existed and one past its
     * retention period are reported exactly alike, so the answer does not reveal which ids are in use.
     */
    public TrademarkCheckResult get(UUID clientId, UUID id) {
        return withTsdrStatus(store.find(clientId, id).orElseThrow(() -> new TrademarkCheckNotFoundException(id)));
    }

    /**
     * Whether a trademark check of this client can be answered now: a catalog is served, or the client has a watchlist that
     * the check can run without one (ADR-031), or the ruleset reads the lists of well-known names (ADR-115). The batch job and the console use it before they call {@link #check}.
     */
    public boolean available(UUID clientId) {
        return available(clientId, null);
    }

    /** The same for a listing of one project (ADR-066): the project's own watchlist also lets a check run without a catalog. */
    public boolean available(UUID clientId, UUID projectId) {
        return answers(clientId, () -> watchlists != null && !watchlists.activeFor(clientId, projectId).watchlist().isEmpty());
    }

    private boolean answers(UUID clientId, java.util.function.BooleanSupplier watched) {
        return runtime.demoStatus(clientId).map(status -> status.state() == TrademarkCatalogRuntime.State.READY)
                .orElseGet(() -> runtime.ready() || runtime.namesWithoutCatalog() || watched.getAsBoolean());
    }

    private TrademarkCheckResult withTsdrStatus(TrademarkCheckResult result) {
        return tsdrStatus == null ? result : tsdrStatus.apply(result);
    }

    /** What the scanner reads of a request's listing, through the marketplace's normalizer: for a count that scans only a watchlist (ADR-073 §5). Nothing is stored. */
    public TrademarkCheckInput scanInput(CheckRequest request) {
        return input(normalizers.get(request.marketplace()).normalize(request.listing()));
    }

    /**
     * The text the scanner reads, from the normalized listing: title, tags, bullet points, description, brand and search
     * terms. The category is the Etsy category or the Amazon product type; it takes part in the hash and is not scanned.
     * The shop name is not in the standard input (docs/input-schema.md), so it is null.
     */
    static TrademarkCheckInput input(Listing listing) {
        return input(listing, null);
    }

    /**
     * The same with the request's product type (ADR-009), which is not the listing's own {@code productType}: that one is the
     * Amazon product type, only hashed as the category.
     */
    public static TrademarkCheckInput input(Listing listing, String productType) {
        String category = listing.category() != null ? listing.category() : listing.productType();
        return new TrademarkCheckInput(listing.title(), listing.tags(), listing.bulletPoints(), listing.description(),
                listing.brand(), null, listing.searchTerms(), category, productType);
    }

    /** The product type as the ruleset keys it (stripped), null for none; a type the ruleset does not declare is refused. */
    private String productType(String requested) {
        if (requested == null || requested.isBlank()) {
            return null;
        }
        String type = requested.strip();
        rulesets.ruleset().productClasses().classesOf(type);
        return type;
    }
}
