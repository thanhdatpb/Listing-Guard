package com.thanhdatpb.listingguard.api.workspace.review;

import com.thanhdatpb.listingguard.api.console.ConsoleAccount;
import com.thanhdatpb.listingguard.api.console.ConsoleAccountRepository;
import com.thanhdatpb.listingguard.api.console.ConsoleDates;
import com.thanhdatpb.listingguard.api.console.ConsoleLocales;
import com.thanhdatpb.listingguard.api.console.ConsoleMessages;
import com.thanhdatpb.listingguard.api.console.ConsoleProperties;
import com.thanhdatpb.listingguard.api.console.ConsoleRole;
import com.thanhdatpb.listingguard.api.workspace.audit.AlertMailer;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.Project;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.ProjectRole;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectStore;
import com.thanhdatpb.listingguard.api.workspace.review.ReviewModels.Notice;
import com.thanhdatpb.listingguard.api.workspace.review.ReviewModels.NoticeKind;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * The two e-mails of the review (ADR-072 §7). The grouped one tells a person, in one e-mail, what was decided about their sets since the last one; it waits
 * {@code batch-delay} after the oldest thing to tell, so that a reviewer who decides ten sets sends one e-mail. The daily one, only to who asked for it, counts the
 * sets that wait in the projects they review. Plain text: SKUs, account names, counts and a link; never a cell of a listing and never a word of a comment. A
 * notice is marked as told only after its e-mail was sent (a crash between can send one twice), or when the person turned the e-mail off. The log names ids.
 */
@Component
@ReviewMailEnabled
@EnableScheduling
public class ReviewMail {

    private static final Logger log = LoggerFactory.getLogger(ReviewMail.class);

    private final ReviewStore store;
    private final ProjectStore projects;
    private final ConsoleAccountRepository people;
    private final AlertMailer mailer;
    private final ConsoleProperties console;
    private final ConsoleMessages messages;
    private final ConsoleLocales locales;
    private final Clock clock;
    private final Duration batchDelay;
    private final ZoneId zone;

    public ReviewMail(ReviewStore store, ProjectStore projects, ConsoleAccountRepository people, AlertMailer mailer, ConsoleProperties console,
                      ConsoleMessages messages, ConsoleLocales locales, Clock clock,
                      @Value("${listing-guard.workspace.review.email.batch-delay:PT5M}") Duration batchDelay,
                      @Value("${listing-guard.workspace.review.email.zone:Asia/Ho_Chi_Minh}") ZoneId zone) {
        this.store = store;
        this.projects = projects;
        this.people = people;
        this.mailer = mailer;
        this.console = console;
        this.messages = messages;
        this.locales = locales;
        this.clock = clock;
        this.batchDelay = batchDelay;
        this.zone = zone;
    }

    /** @return how many grouped e-mails were sent */
    @Scheduled(fixedDelayString = "${listing-guard.workspace.review.email.check-every:PT1M}", initialDelayString = "${listing-guard.workspace.review.email.check-every:PT1M}")
    public int sendGrouped() {
        int sent = 0;
        for (ReviewStore.Unsent unsent : store.unsent(clock.instant().minus(batchDelay))) {
            List<Notice> notices = store.unsentOf(unsent.clientId(), unsent.recipientId());
            List<Long> ids = notices.stream().map(Notice::id).toList();
            ConsoleAccount person = person(unsent);
            if (notices.isEmpty() || person == null || !store.preference(unsent.clientId(), unsent.recipientId()).email()) {
                store.markEmailed(unsent.clientId(), ids);
                continue;
            }
            boolean done = inDefaultLocale(() -> {
                long approved = notices.stream().filter(n -> n.kind() == NoticeKind.APPROVED).count();
                long back = notices.stream().filter(n -> n.kind() == NoticeKind.CHANGES_REQUESTED).count();
                String body = notices.stream().map(n -> messages.get("lrv.mail.line." + n.kind().name().toLowerCase(Locale.ROOT), n.sku(), n.accountName(), n.comments()))
                        .collect(Collectors.joining("\n")) + link("/app/review");
                return deliver(person, messages.get("lrv.mail.subject", approved, back), body);
            });
            if (done) {
                store.markEmailed(unsent.clientId(), ids);
                sent++;
            }
        }
        return sent;
    }

    /** @return how many daily summaries were sent */
    @Scheduled(cron = "${listing-guard.workspace.review.email.digest-cron:0 0 8 * * *}", zone = "${listing-guard.workspace.review.email.zone:Asia/Ho_Chi_Minh}")
    public int sendDigests() {
        LocalDate today = LocalDate.ofInstant(clock.instant(), zone);
        int sent = 0;
        for (ReviewStore.Unsent wanted : store.digestWanted(today)) {
            ConsoleAccount person = person(wanted);
            if (person == null) {
                continue;
            }
            Map<UUID, String> reviewed = reviewedBy(wanted.clientId(), person);
            Map<UUID, ReviewStore.Waiting> waiting = store.waiting(wanted.clientId(), reviewed.keySet());
            if (waiting.isEmpty()) {
                continue;
            }
            boolean done = inDefaultLocale(() -> deliver(person, messages.get("lrv.mail.digest.subject", waiting.values().stream().mapToInt(ReviewStore.Waiting::units).sum()),
                    waiting.entrySet().stream().map(e -> messages.get("lrv.mail.digest.line", reviewed.get(e.getKey()), e.getValue().units(),
                            ConsoleDates.dateTime(messages, e.getValue().oldest()))).collect(Collectors.joining("\n")) + link("/app/review")));
            if (done) {
                store.digestSent(wanted.clientId(), wanted.recipientId(), today);
                sent++;
            }
        }
        return sent;
    }

    private ConsoleAccount person(ReviewStore.Unsent unsent) {
        return people.findById(unsent.recipientId()).filter(p -> p.getClientId().equals(unsent.clientId()) && p.getRole() != ConsoleRole.TRADEMARK_REVIEWER).orElse(null);
    }

    /** The projects the person reviews in and that ask for a review, with their names: every one for an OWNER, else those where they are a reviewer or a lead. */
    private Map<UUID, String> reviewedBy(UUID clientId, ConsoleAccount person) {
        Map<UUID, ProjectRole> memberships = projects.memberships(clientId, person.getId());
        Map<UUID, String> found = new LinkedHashMap<>();
        for (Project project : projects.projects(clientId)) {
            ProjectRole role = memberships.get(project.id());
            if ((person.getRole() == ConsoleRole.OWNER || role == ProjectRole.REVIEWER || role == ProjectRole.LEAD)
                    && ReviewTransitions.requiredBy(projects.settings(clientId, project.id()))) {
                found.put(project.id(), project.name());
            }
        }
        return found;
    }

    private String link(String path) {
        String base = console.baseUrl().replaceAll("/+$", "");
        return base.isEmpty() ? "" : "\n\n" + messages.get("lrv.mail.open", base + path);
    }

    private boolean inDefaultLocale(java.util.function.BooleanSupplier work) {
        Locale before = LocaleContextHolder.getLocale();
        LocaleContextHolder.setLocale(locales.defaultLocale());
        try {
            return work.getAsBoolean();
        } finally {
            LocaleContextHolder.setLocale(before);
        }
    }

    private boolean deliver(ConsoleAccount person, String subject, String body) {
        try {
            mailer.send(person.getEmail(), subject, body);
            return true;
        } catch (RuntimeException e) {
            // only the kind of failure is logged: a mail server's message can carry the address or the text
            log.warn("The review e-mail to account {} was not sent ({})", person.getId(), e.getClass().getSimpleName());
            return false;
        }
    }
}
