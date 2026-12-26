package com.thanhdatpb.listingguard.api.app.listings;

import com.thanhdatpb.listingguard.api.app.AppNavEnabled;
import com.thanhdatpb.listingguard.api.app.Coded;
import com.thanhdatpb.listingguard.api.app.Viewer;
import com.thanhdatpb.listingguard.api.app.listings.ListingCauses.Cause;
import com.thanhdatpb.listingguard.api.app.listings.ListingCauses.Kind;
import com.thanhdatpb.listingguard.api.app.listings.ListingCauses.Others;
import com.thanhdatpb.listingguard.api.app.listings.ListingCauses.Place;
import com.thanhdatpb.listingguard.api.app.listings.ListingCauses.Proposal;
import com.thanhdatpb.listingguard.api.app.listings.ListingCauses.Row;
import com.thanhdatpb.listingguard.api.app.listings.ListingCauses.Seen;
import com.thanhdatpb.listingguard.api.app.listings.ListingCausesView.CauseAction;
import com.thanhdatpb.listingguard.api.app.listings.ListingCausesView.CauseKeep;
import com.thanhdatpb.listingguard.api.app.listings.ListingCausesView.CauseKept;
import com.thanhdatpb.listingguard.api.app.listings.ListingCausesView.CausePlace;
import com.thanhdatpb.listingguard.api.app.listings.ListingCausesView.CauseReason;
import com.thanhdatpb.listingguard.api.app.listings.ListingCausesView.Causes;
import com.thanhdatpb.listingguard.api.app.listings.ListingPageScreen.Found;
import com.thanhdatpb.listingguard.api.app.listings.ListingPageView.Answer;
import com.thanhdatpb.listingguard.api.app.look.PictureObjectsScreen;
import com.thanhdatpb.listingguard.api.app.look.PictureObjectsScreen.Summary;
import com.thanhdatpb.listingguard.api.app.look.PictureObjectsView.SeenObject;
import com.thanhdatpb.listingguard.api.console.ConsoleDates;
import com.thanhdatpb.listingguard.api.console.ConsoleMessages;
import com.thanhdatpb.listingguard.api.console.workspace.FamilyPageViews;
import com.thanhdatpb.listingguard.api.console.workspace.FamilyPageViews.Shown;
import com.thanhdatpb.listingguard.api.console.workspace.WorkspaceAuditViews;
import com.thanhdatpb.listingguard.api.feedback.FeedbackTarget;
import com.thanhdatpb.listingguard.api.feedback.FeedbackVerdict;
import com.thanhdatpb.listingguard.api.feedback.FindingFeedbackService;
import com.thanhdatpb.listingguard.api.trademark.CatalogDates;
import com.thanhdatpb.listingguard.api.workspace.ListingEditor;
import com.thanhdatpb.listingguard.api.workspace.ListingStatusService;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess.Actor;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ListingStatus;
import com.thanhdatpb.listingguard.api.workspace.assets.ImageTextReader;
import com.thanhdatpb.listingguard.api.workspace.assets.ListingAssets;
import com.thanhdatpb.listingguard.api.workspace.assets.ListingAssets.SetPicture;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditModels.StoredAudit;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditModels.StoredFinding;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditStore;
import com.thanhdatpb.listingguard.api.workspace.audit.FindingFingerprints;
import com.thanhdatpb.listingguard.api.workspace.designcheck.DesignHandoffs;
import com.thanhdatpb.listingguard.api.workspace.designcheck.DesignHandoffs.Behind;
import com.thanhdatpb.listingguard.api.workspace.designcheck.DesignHandoffs.Stand;
import com.thanhdatpb.listingguard.api.workspace.designcheck.DesignSteps;
import com.thanhdatpb.listingguard.api.workspace.family.FamilyModels.Family;
import com.thanhdatpb.listingguard.api.workspace.family.FamilyOps;
import com.thanhdatpb.listingguard.api.workspace.page.WorkspaceFindingFeedback;
import com.thanhdatpb.listingguard.api.workspace.page.WorkspaceFindingFeedback.Reason;
import com.thanhdatpb.listingguard.api.workspace.page.WorkspaceFindingFeedback.Subject;
import com.thanhdatpb.listingguard.api.workspace.requirements.TemplateFinding;
import com.thanhdatpb.listingguard.image.look.DesignObjects;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

/**
 * What is left to do on the page of a listing or a set, by cause (ADR-125): the stored results of all its rows and pictures put together ({@link ListingCauses}), in
 * the words of the person, with the one step that helps most. It reads the results the page shows and stores nothing of its own; a reason for leaving a finding is a
 * verdict of {@link WorkspaceFindingFeedback}, and a change of texts is worked out for the grid and saved by the person like anything they type.
 *
 * <p>A row whose stored result is not of its text is not in the list, and the answer says so: a short list never reads as "nothing was found".
 */
@Service
@ConditionalOnExpression(AppNavEnabled.EXPRESSION + " && ${listing-guard.workspace.families.enabled:false} && ${listing-guard.workspace.listing-page.enabled:false}")
public class ListingCausesScreen {

    /** The most characters that take the place of a phrase, and of a value put into a missing column. */
    static final int REPLACE_MAX = 500;
    static final int FILL_MAX = 2_000;
    static final int MAX_CAUSES = 30;
    static final int MAX_PLACES = 8;
    private static final int MAX_REASONS = 3;
    private static final int MAX_TEXT = 90;
    /** Only the first places are sent: a text the person can go to before a picture somebody else draws, and the worst before the rest. */
    private static final Comparator<Place> FIRST = Comparator.comparing(Place::print).thenComparing(Comparator.comparingInt(Place::weight).reversed());

    private final ListingPageScreen pages;
    private final FamilyPageViews views;
    private final ListingStatusService statusService;
    private final WorkspaceAccess access;
    private final ObjectProvider<AuditStore> audits;
    private final ObjectProvider<WorkspaceAuditViews> auditViews;
    private final ObjectProvider<WorkspaceFindingFeedback> feedback;
    private final ObjectProvider<ListingAssets> assets;
    private final ObjectProvider<ImageTextReader> reader;
    private final ObjectProvider<PictureObjectsScreen> objects;
    private final ObjectProvider<DesignHandoffs> designs;
    private final CatalogDates dates;
    private final ConsoleMessages messages;

    ListingCausesScreen(ListingPageScreen pages, FamilyPageViews views, ListingStatusService statusService, WorkspaceAccess access, ObjectProvider<AuditStore> audits,
                        ObjectProvider<WorkspaceAuditViews> auditViews, ObjectProvider<WorkspaceFindingFeedback> feedback, ObjectProvider<ListingAssets> assets,
                        ObjectProvider<ImageTextReader> reader, ObjectProvider<PictureObjectsScreen> objects, ObjectProvider<DesignHandoffs> designs,
                        CatalogDates dates, ConsoleMessages messages) {
        this.pages = pages;
        this.views = views;
        this.statusService = statusService;
        this.access = access;
        this.audits = audits;
        this.auditViews = auditViews;
        this.feedback = feedback;
        this.assets = assets;
        this.reader = reader;
        this.objects = objects;
        this.designs = designs;
        this.dates = dates;
        this.messages = messages;
    }

    /** What is left to do on the page the listing is on; empty for a listing the person may not see, and while listings are not checked at all. */
    public Optional<Causes> causes(Viewer viewer, UUID id) {
        AuditStore store = audits.getIfAvailable();
        WorkspaceAuditViews words = auditViews.getIfAvailable();
        return store == null || words == null ? Optional.empty() : pages.find(viewer, id).map(found -> causes(found, store, words));
    }

    private Causes causes(Found found, AuditStore store, WorkspaceAuditViews words) {
        Actor actor = found.actor();
        List<Listing> members = found.family().members();
        Shown shown = views.shown(actor, found.family(), found.account());
        List<Row> rows = rows(found, shown, store);
        Map<UUID, List<SetPicture>> pictures = pictures(actor, members);
        Map<UUID, Summary> summaries = summaries(actor, pictures);
        List<Cause> causes = ListingCauses.of(rows, shown.choices(), seen(members, pictures, summaries));
        Subjects subjects = new Subjects(members, rows, pictures);
        Page page = new Page(found, shown, rows, pictures, subjects, reasons(actor, subjects, causes), behind(actor, found, causes, pictures), words);
        List<ListingCausesView.Cause> cards = causes.stream().map(page::card).sorted(Comparator.comparing(ListingCausesView.Cause::done)).toList();

        int unchecked = members.size() - rows.size();
        int partial = (int) rows.stream().filter(row -> !row.audit().trademarkRan()).count();
        long unread = pictures.values().stream().flatMap(List::stream).filter(picture -> !picture.read()).count();
        long unseen = summaries.values().stream().filter(summary -> !summary.finished()).count();
        boolean running = unchecked > 0 && store.hasOpenRun(actor.clientId(), found.account().id());
        boolean pending = running || unread > 0 && reader.getIfAvailable() != null || summaries.values().stream().anyMatch(Summary::pending);
        int left = (int) cards.stream().filter(card -> !card.done()).count();
        boolean whole = unchecked == 0 && partial == 0 && unread == 0 && unseen == 0;
        List<String> notes = new ArrayList<>();
        if (unchecked > 0) {
            notes.add(running ? messages.get("app.causes.note.checking")
                    : found.single() ? messages.get("app.causes.note.unchecked.single") : messages.get("app.causes.note.unchecked", unchecked));
        }
        if (partial > 0) {
            notes.add(found.single() ? messages.get("app.causes.note.trademark.single") : messages.get("app.causes.note.trademark", partial));
        }
        if (unread > 0) {
            notes.add(messages.get("app.causes.note.unread", unread));
        }
        if (unseen > 0) {
            notes.add(messages.get("app.causes.note.unseen", unseen));
        }
        notes.add(messages.get("app.causes.disclaimer"));
        Listing head = head(found.family());
        return new Causes(title(found, left, whole), left, notes, unchecked > 0 && !running && access.canEdit(actor, head.accountId(), head.ownerAccountId()), pending,
                List.of(new Coded(FeedbackVerdict.FALSE_POSITIVE.name(), messages.get("app.causes.keep.wrong")),
                        new Coded(FeedbackVerdict.CORRECT.name(), messages.get("app.causes.keep.right"))),
                members.stream().map(member -> member.id().toString()).toList(), cards.stream().limit(MAX_CAUSES).toList(),
                cards.size() > MAX_CAUSES ? messages.get("app.causes.more", cards.size() - MAX_CAUSES) : null);
    }

    private static Listing head(Family family) {
        return family.parent() != null ? family.parent() : family.children().get(0);
    }

    /** "Còn n việc trước khi gửi duyệt": before the review or the export while the text is still being written, else only how many are left. */
    private String title(Found found, int left, boolean whole) {
        if (left == 0) {
            return messages.get(whole ? "app.causes.title.none" : "app.causes.title.unchecked");
        }
        ListingStatus status = head(found.family()).status();
        String title = status != ListingStatus.DRAFT && status != ListingStatus.CHANGES_REQUESTED ? messages.get("app.causes.title.left", left)
                : pages.reviewed(found.actor(), found.account().id()) ? messages.get("app.causes.title.review", left)
                : messages.get("app.causes.title.export", left);
        return whole ? title : messages.get("app.causes.title.partial", title);
    }

    // ------------------------------------------------------------------ what is read

    /** The rows whose stored result is of what they are now. A row made with another template has no cell of this page. */
    private List<Row> rows(Found found, Shown shown, AuditStore store) {
        UUID client = found.actor().clientId();
        List<Listing> members = found.family().members();
        AuditStore.AuditsAndFindings read = store.auditsAndFindings(client, members.stream().map(Listing::id).toList());
        List<Row> rows = new ArrayList<>();
        for (int i = 0; i < members.size(); i++) {
            Listing member = members.get(i);
            StoredAudit audit = read.audits().get(member.id());
            if (audit != null && !audit.picturesChanged() && audit.inputHash().equals(statusService.inputHash(client, member))) {
                rows.add(new Row(i, member, audit, read.findings().getOrDefault(member.id(), List.of()), sameTemplate(member, shown)
                        ? FamilyPageViews.bindingsFor(i, member, shown.choices(), Map.of(), shown.template()) : field -> null, FindingFingerprints.of(member)));
            }
        }
        return rows;
    }

    private static boolean sameTemplate(Listing member, Shown shown) {
        return member.templateId().equals(shown.template().id());
    }

    private Map<UUID, List<SetPicture>> pictures(Actor actor, List<Listing> members) {
        ListingAssets kept = assets.getIfAvailable();
        return kept == null ? Map.of() : kept.ofListings(actor, members).stream().collect(Collectors.groupingBy(SetPicture::listingId));
    }

    private Map<UUID, Summary> summaries(Actor actor, Map<UUID, List<SetPicture>> pictures) {
        List<UUID> ids = pictures.values().stream().flatMap(List::stream).map(SetPicture::id).toList();
        PictureObjectsScreen looked = ids.isEmpty() ? null : objects.getIfAvailable();
        return looked == null ? Map.of() : looked.summaries(actor.clientId(), ids);
    }

    private static List<Seen> seen(List<Listing> members, Map<UUID, List<SetPicture>> pictures, Map<UUID, Summary> summaries) {
        List<Seen> seen = new ArrayList<>();
        for (int i = 0; i < members.size(); i++) {
            int row = i;
            pictures.getOrDefault(members.get(i).id(), List.of()).forEach(picture -> Optional.ofNullable(summaries.get(picture.id()))
                    .ifPresent(summary -> summary.objects().forEach(object -> seen.add(new Seen(row, picture.id(), object)))));
        }
        return seen;
    }

    /** What a reason for leaving a cause is about, place by place (ADR-127). */
    private static final class Subjects {

        private final List<Listing> members;
        private final Map<Integer, Row> rows = new HashMap<>();
        private final Map<UUID, String> pictures;
        /** By the very place: a cause is asked for its subjects more than once. */
        private final Map<Place, Optional<Subject>> known = new IdentityHashMap<>();

        Subjects(List<Listing> members, List<Row> rows, Map<UUID, List<SetPicture>> pictures) {
            this.members = members;
            rows.forEach(row -> this.rows.put(row.index(), row));
            this.pictures = pictures.values().stream().flatMap(List::stream).collect(Collectors.toMap(SetPicture::id, SetPicture::sha256, (one, other) -> one));
        }

        /**
         * The subject of a place; empty for one a reason has no place for: a finding of another pack, one nobody can tell from another like it, and something drawn
         * whose questions are not answered, because the answer can make it something to fix.
         */
        Optional<Subject> of(Place place) {
            return known.computeIfAbsent(place, this::read);
        }

        private Optional<Subject> read(Place place) {
            StoredFinding finding = place.finding();
            if (finding == null) {
                String sha256 = place.object().answered() ? pictures.get(place.picture()) : null;
                return Optional.ofNullable(sha256).map(sha -> Subject.ofObject(members.get(place.row()).id(), place.picture(), sha, place.object().code()));
            }
            Row row = rows.get(place.row());
            return !FeedbackTarget.WORKSPACE_PACKS.contains(finding.pack()) ? Optional.empty()
                    : Optional.of(Subject.of(row.audit(), finding, row.fingerprints())).filter(subject -> subject.fingerprint() != null);
        }

        /** Whether a person may leave a cause as it is with a reason: a "Nên xem", never more than that, with a subject in every place. */
        boolean keepable(Cause cause) {
            return cause.weight() == 2 && cause.found().stream().allMatch(place -> of(place).isPresent());
        }

        List<Subject> of(Cause cause) {
            return cause.found().stream().map(this::of).flatMap(Optional::stream).distinct().toList();
        }
    }

    private Map<Subject, List<Reason>> reasons(Actor actor, Subjects subjects, List<Cause> causes) {
        WorkspaceFindingFeedback given = feedback.getIfAvailable();
        return given == null ? Map.of()
                : given.reasons(actor.clientId(), causes.stream().filter(subjects::keepable).flatMap(cause -> subjects.of(cause).stream()).toList());
    }

    /** The designs behind the pictures of the set, asked for only when something stands on a product. */
    private Map<String, Behind> behind(Actor actor, Found found, List<Cause> causes, Map<UUID, List<SetPicture>> pictures) {
        DesignHandoffs handed = designs.getIfAvailable();
        return handed == null || causes.stream().flatMap(cause -> cause.found().stream()).noneMatch(Place::print) ? Map.of()
                : handed.behind(actor, found.account().projectId(), pictures.values().stream().flatMap(List::stream).map(SetPicture::sha256).toList());
    }

    // ------------------------------------------------------------------ the cards

    /** What the cards of one answer are drawn from. */
    private final class Page {

        private final Found found;
        private final Shown shown;
        private final List<Listing> members;
        private final Map<Integer, Row> rows = new HashMap<>();
        private final Map<UUID, List<SetPicture>> pictures;
        private final Subjects subjects;
        private final Map<Subject, List<Reason>> reasons;
        private final Map<String, Behind> behind;
        private final WorkspaceAuditViews words;
        private final Map<UUID, String> names;
        private final Set<Integer> editable = new LinkedHashSet<>();

        Page(Found found, Shown shown, List<Row> rows, Map<UUID, List<SetPicture>> pictures, Subjects subjects, Map<Subject, List<Reason>> reasons,
             Map<String, Behind> behind, WorkspaceAuditViews words) {
            this.found = found;
            this.shown = shown;
            this.members = found.family().members();
            rows.forEach(row -> this.rows.put(row.index(), row));
            this.pictures = pictures;
            this.subjects = subjects;
            this.reasons = reasons;
            this.behind = behind;
            this.words = words;
            this.names = PreviewVariants.of(found.family(), null).names();
            for (int i = 0; i < members.size(); i++) {
                Listing member = members.get(i);
                if (access.canEdit(found.actor(), member.accountId(), member.ownerAccountId()) && sameTemplate(member, shown)) {
                    editable.add(i);
                }
            }
        }

        ListingCausesView.Cause card(Cause cause) {
            List<Place> places = cause.places();
            List<CauseReason> why = why(cause);
            boolean fix = cause.weight() >= 3;
            List<List<Reason>> given = cause.found().stream().map(this::given).toList();
            boolean kept = subjects.keepable(cause) && given.stream().noneMatch(List::isEmpty);
            boolean answered = cause.kind() == Kind.OBJECT && places.stream().allMatch(place -> place.object().answered());
            Behind design = places.stream().anyMatch(Place::print) ? design(places) : null;
            String state = kept ? messages.get("app.causes.state.kept") : design != null && design.stand() == Stand.ASKED
                    ? messages.get("app.causes.state.asked", ConsoleDates.dateTime(messages, design.at()))
                    : answered && !fix ? messages.get("app.causes.state.answered") : null;
            int inRows = cause.rows().size();
            String many = places.size() == 1 ? messages.get("app.causes.place.one") : messages.get("app.causes.place.many", places.size());
            return new ListingCausesView.Cause(cause.id(), fix ? "FIX" : "WATCH", messages.get(fix ? "app.level.fix" : "app.level.watch"), title(cause),
                    found.single() ? many : messages.get("app.causes.where", many, inRows == 1 ? messages.get("app.causes.row.one") : messages.get("app.causes.row.many", inRows)),
                    state, why, cause.rows(), places.stream().sorted(FIRST).limit(MAX_PLACES).map(place -> place(cause, place, why)).toList(),
                    places.size() > MAX_PLACES ? messages.get("app.causes.place.more", places.size() - MAX_PLACES) : null,
                    actions(cause, places, design, kept, answered), kept(given), kept || answered && !fix);
        }

        private String title(Cause cause) {
            Place worst = cause.worst();
            StoredFinding finding = worst.finding();
            return switch (cause.kind()) {
                case OBJECT -> worst.object().headline();
                case MARK -> messages.get("app.causes.summary", finding.mark().strip(),
                        messages.get("famous_name".equals(finding.ruleId()) ? "app.causes.known"
                                : finding.source() == com.thanhdatpb.listingguard.api.workspace.audit.AuditTypes.Source.WATCHLIST
                                ? "app.causes.watched" : "app.causes.reference"),
                        cause.found().stream().map(this::field).distinct().limit(4).collect(java.util.stream.Collectors.joining(", ")));
                case MISSING -> messages.get("app.causes.missing", field(worst));
                default -> TemplateFinding.PACK.equals(finding.pack()) ? messages.get("app.causes.template", field(worst), rule(finding)) : rule(finding);
            };
        }

        private String rule(StoredFinding finding) {
            return messages.getOrDefault("rules.name." + finding.ruleId(), finding.ruleId());
        }

        /** The field of a place as people know it: the column of the template, else the standard field, else the picture by its number. */
        private String field(Place place) {
            if (place.picture() != null) {
                List<UUID> mine = pictures.getOrDefault(members.get(place.row()).id(), List.of()).stream().map(SetPicture::id).toList();
                return mine.contains(place.picture()) ? messages.get("app.causes.picture", mine.indexOf(place.picture()) + 1) : words.fieldLabel("picture");
            }
            String field = Objects.toString(place.finding().field(), "");
            return field.startsWith("col:") ? TemplateFinding.decode(place.finding().message()).map(TemplateFinding::column).orElse(field)
                    : field.isEmpty() ? messages.get("app.causes.whole") : words.fieldLabel(field);
        }

        private CausePlace place(Cause cause, Place place, List<CauseReason> why) {
            Listing member = members.get(place.row());
            StoredFinding finding = place.finding();
            boolean at = place.cell() && !place.whole() && finding.hasSpan();
            String text = null;
            if (finding != null && cause.kind() != Kind.MISSING) {
                String message = words.text(finding);
                text = why.stream().noneMatch(reason -> reason.message().equals(message)) && cause.kind() != Kind.MARK ? message
                        : ListingCauses.words(rows.get(place.row()), finding).map(String::strip)
                        .filter(said -> cause.kind() != Kind.MARK || !said.equalsIgnoreCase(finding.mark().strip())).map(said -> messages.get("app.causes.mark", said)).orElse(null);
            }
            return new CausePlace(place.row(), found.single() ? field(place) : messages.get("app.causes.at", names.getOrDefault(member.id(), member.sku()), field(place)),
                    place.column(), at ? finding.spanStart() : null, at ? finding.spanEnd() : null, place.picture() == null ? null : place.picture().toString(), brief(text));
        }

        private static String brief(String text) {
            return text == null || text.codePointCount(0, text.length()) <= MAX_TEXT ? text : text.substring(0, text.offsetByCodePoints(0, MAX_TEXT)).strip() + "…";
        }

        /** Why it was found, once for each source, the worst first. */
        private List<CauseReason> why(Cause cause) {
            Map<String, CauseReason> why = new LinkedHashMap<>();
            cause.found().stream().sorted(Comparator.comparingInt(Place::weight).reversed()).forEach(place -> {
                CauseReason reason = place.finding() == null ? why(place.object()) : why(place);
                why.putIfAbsent(reason.source(), reason);
            });
            return why.values().stream().limit(MAX_REASONS).toList();
        }

        private CauseReason why(Place place) {
            StoredFinding finding = place.finding();
            String day = dates.of(finding.catalogVersion()).map(of -> messages.get("app.finding.data_of", messages.date(of.atStartOfDay(messages.zone()).toInstant())))
                    .orElseGet(() -> messages.get("app.finding.checked_on", ConsoleDates.date(messages, rows.get(place.row()).audit().auditedAt())));
            return new CauseReason(words.text(finding), words.source(finding, found.account().marketplace().name()), day,
                    finding.mark() == null ? finding.suggestion() : messages.get("app.causes.action"), finding.tsdrUrl());
        }

        private CauseReason why(SeenObject object) {
            return new CauseReason(object.fix(), object.link() == null
                    ? messages.get("app.designcheck.source.objects", DesignObjects.VERSION.substring("design-objects-".length())) : messages.get("app.designcheck.source.logos"),
                    null, null, object.link());
        }

        // -------------------------------------------------------------- reasons for what stays

        private List<Reason> given(Place place) {
            return subjects.of(place).map(reasons::get).orElse(List.of());
        }

        /** Each reason once, however many places it was given for. */
        private List<CauseKept> kept(List<List<Reason>> given) {
            return given.stream().flatMap(List::stream).sorted(Comparator.comparing(Reason::at).reversed()).map(reason -> new CauseKept(reason.note(),
                    messages.get(reason.verdict() == FeedbackVerdict.CORRECT ? "app.causes.kept.right" : "app.causes.kept.wrong", reason.by(),
                            ConsoleDates.dateTime(messages, reason.at())))).distinct().limit(MAX_REASONS).toList();
        }

        // -------------------------------------------------------------- what can be done

        /** The design to ask for a new version of: that of a picture it stands on, else that of a design kept with the row or with the set. */
        private Behind design(List<Place> places) {
            List<Place> prints = places.stream().filter(Place::print).toList();
            Optional<Behind> of = prints.stream().filter(place -> place.picture() != null)
                    .flatMap(place -> pictures.getOrDefault(members.get(place.row()).id(), List.of()).stream().filter(picture -> picture.id().equals(place.picture())))
                    .map(picture -> behind.get(picture.sha256())).filter(Objects::nonNull).min(Comparator.comparing(Behind::stand));
            return of.orElseGet(() -> prints.stream().flatMap(place -> kept(place.row())).map(picture -> behind.get(picture.sha256())).filter(Objects::nonNull)
                    .min(Comparator.comparing(Behind::stand)).orElse(null));
        }

        /** The designs kept with a row; a child without one of its own wears that of the set. */
        private Stream<SetPicture> kept(int row) {
            List<SetPicture> mine = designsOf(members.get(row).id());
            return (mine.isEmpty() && found.family().parent() != null ? designsOf(found.family().parent().id()) : mine).stream();
        }

        private List<SetPicture> designsOf(UUID listing) {
            return pictures.getOrDefault(listing, List.of()).stream().filter(picture -> picture.kind() == ListingAssets.Kind.DESIGN).toList();
        }

        private List<CauseAction> actions(Cause cause, List<Place> places, Behind design, boolean kept, boolean answered) {
            List<CauseAction> actions = new ArrayList<>();
            List<Place> cells = places.stream().filter(place -> place.cell() && editable.contains(place.row())).toList();
            if (subjects.keepable(cause) && feedback.getIfAvailable() != null && cause.rows().stream().anyMatch(editable::contains)) {
                actions.add(new CauseAction("KEEP", messages.get(kept ? "app.causes.do.keep.again" : "app.causes.do.keep"), messages.get("app.causes.keep.hint"), null,
                        FindingFeedbackService.MAX_NOTE_CHARS, null));
            }
            if (cause.kind() == Kind.MISSING && !cells.isEmpty()) {
                fill(cause, cells).ifPresent(actions::add);
            } else if (cells.stream().map(place -> place.row() + place.column()).distinct().count() > 1) {
                List<String> phrases = ListingCauses.phrases(cause, List.copyOf(rows.values()));
                if (!phrases.isEmpty()) {
                    actions.add(new CauseAction("REPLACE", messages.get("app.causes.do.replace"), messages.get("app.causes.replace.hint", String.join("”, “", phrases)), "",
                            REPLACE_MAX, null));
                }
            }
            if (places.stream().anyMatch(Place::print)) {
                actions.add(cause.kind() == Kind.OBJECT && !answered ? new CauseAction("PICTURE", messages.get("app.causes.do.answer"), null, null, null, null)
                        : print(cause, design));
            }
            if (places.stream().anyMatch(place -> !place.print()) && actions.stream().noneMatch(action -> action.code().equals("REPLACE") || action.code().equals("FILL"))) {
                CauseAction go = go(cause);
                // a text the person can correct at once comes before a picture somebody else draws
                actions.add(!actions.isEmpty() && !actions.get(0).code().equals("KEEP") ? 0 : actions.size(), go);
            }
            return actions;
        }

        /** What to do about something on the product: its designer makes a new version, unless one is there already or was asked for. */
        private CauseAction print(Cause cause, Behind design) {
            if (design != null && design.stand() == Stand.ASK) {
                String on = cause.kind() == Kind.MARK ? messages.get("app.causes.ask.mark", cause.worst().finding().mark().strip()) : title(cause);
                return new CauseAction("ASK", messages.get("app.causes.do.ask"), messages.get("app.causes.design", design.name(), design.number()),
                        messages.get("app.causes.ask.note", on), DesignSteps.NOTE_MAX, design.checkId().toString());
            }
            if (design != null && design.stand() != Stand.ASKED) {
                return new CauseAction("DESIGN", messages.get(design.stand() == Stand.NEWER ? "app.causes.do.newer" : "app.causes.do.design"),
                        messages.get("app.causes.design", design.name(), design.number()), null, null, design.checkId().toString());
            }
            return cause.places().stream().anyMatch(place -> place.picture() != null)
                    ? new CauseAction("PICTURE", messages.get("app.causes.do.picture"), null, null, null, null) : go(cause);
        }

        private CauseAction go(Cause cause) {
            return new CauseAction("GOTO", messages.get(cause.weight() >= 3 ? "app.causes.do.goto" : "app.causes.do.look"), null, null, null, null);
        }

        private Optional<CauseAction> fill(Cause cause, List<Place> cells) {
            ListingEditor.Field column = shown.choices().stream().filter(field -> field.key().equals(cause.worst().column())).findFirst().orElse(null);
            if (column == null) {
                return Optional.empty();
            }
            Proposal proposal = ListingCauses.proposal(column, members.stream().filter(member -> sameTemplate(member, shown)).toList(), PreviewVariants.columns(found.family()));
            boolean agree = proposal.others() == Others.AGREE && proposal.value().length() <= FILL_MAX;
            if (!agree && (proposal.others() != Others.NONE || cells.size() < 2)) {
                return Optional.empty();
            }
            return Optional.of(new CauseAction("FILL", messages.get("app.causes.do.fill"), messages.get(agree ? "app.causes.fill.same" : "app.causes.fill.none"),
                    proposal.value(), FILL_MAX, null));
        }
    }

    // ------------------------------------------------------------------ what a cause changes

    /**
     * What replacing a cause in the texts ({@code replace}) or filling a missing column ({@code fill}) would do to {@code values}, the rows as they are on the screen
     * with every column a person can type into. The cause is worked out again from the stored results; empty when it is not there any more.
     */
    Optional<FamilyOps.Plan> plan(Found found, Shown shown, List<FamilyOps.Row> values, String op, String cause, String value) {
        AuditStore store = audits.getIfAvailable();
        boolean fill = "fill".equals(op);
        if (value.length() > (fill ? FILL_MAX : REPLACE_MAX)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        if (store == null) {
            return Optional.empty();
        }
        List<Row> rows = rows(found, shown, store);
        return ListingCauses.of(rows, shown.choices(), List.of()).stream().filter(one -> one.id().equals(cause) && (one.kind() == Kind.MISSING) == fill)
                .findFirst().map(one -> fill ? ListingCauses.fill(one, rows, values, value) : ListingCauses.replace(one, rows, values, value));
    }

    /**
     * Leaves a "Nên xem" as it is, with a reason: a verdict on each finding of the cause in the rows the person may change. Empty for a listing they may not see and
     * while verdicts are off; 403 when none of the rows is theirs to change. A cause that is not there any more, or is not a warning any more, is a conflict.
     */
    public Optional<Answer> keep(Viewer viewer, UUID id, CauseKeep given) {
        AuditStore store = audits.getIfAvailable();
        WorkspaceFindingFeedback verdicts = feedback.getIfAvailable();
        Optional<Found> read = store == null || verdicts == null ? Optional.empty() : pages.find(viewer, id);
        if (read.isEmpty()) {
            return Optional.empty();
        }
        FeedbackVerdict verdict = given == null ? null : FeedbackVerdict.parse(given.verdict()).orElse(null);
        if (verdict != FeedbackVerdict.CORRECT && verdict != FeedbackVerdict.FALSE_POSITIVE) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        Found found = read.get();
        Actor actor = found.actor();
        if (found.family().members().stream().noneMatch(member -> access.canEdit(actor, member.accountId(), member.ownerAccountId()))) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        String note = given.note() == null ? "" : given.note().strip();
        if (note.isEmpty() || note.codePointCount(0, note.length()) > FindingFeedbackService.MAX_NOTE_CHARS) {
            return Optional.of(new Answer("REJECTED", messages.get("app.causes.keep.note", FindingFeedbackService.MAX_NOTE_CHARS)));
        }
        Shown shown = views.shown(actor, found.family(), found.account());
        List<Listing> members = found.family().members();
        List<Row> rows = rows(found, shown, store).stream().filter(row -> access.canEdit(actor, row.listing().accountId(), row.listing().ownerAccountId())).toList();
        // what is drawn is read only for a cause of that kind
        Map<UUID, List<SetPicture>> pictures = given.cause() == null || !given.cause().startsWith(ListingCauses.DRAWN) ? Map.of()
                : pictures(actor, members.stream().filter(member -> access.canEdit(actor, member.accountId(), member.ownerAccountId())).toList());
        Subjects subjects = new Subjects(members, rows, pictures);
        Cause cause = ListingCauses.of(rows, shown.choices(), seen(members, pictures, summaries(actor, pictures))).stream()
                .filter(one -> one.id().equals(given.cause())).findFirst().filter(subjects::keepable).orElse(null);
        if (cause == null) {
            return Optional.of(new Answer("CONFLICT", messages.get("app.causes.gone")));
        }
        verdicts.recordAll(actor, found.account(), subjects.of(cause), verdict, note);
        return Optional.of(new Answer("DONE", messages.get("app.causes.keep.done")));
    }
}
