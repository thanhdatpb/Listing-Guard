package com.thanhdatpb.listingguard.api.workspace.designcheck;

import com.thanhdatpb.listingguard.api.console.ConsoleAccount;
import com.thanhdatpb.listingguard.api.console.ConsoleAccountRepository;
import com.thanhdatpb.listingguard.api.console.ConsoleLocales;
import com.thanhdatpb.listingguard.api.console.ConsoleMessages;
import com.thanhdatpb.listingguard.api.console.ConsoleProperties;
import com.thanhdatpb.listingguard.api.console.ConsoleRole;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess.Actor;
import com.thanhdatpb.listingguard.api.workspace.audit.AlertMailer;
import com.thanhdatpb.listingguard.api.workspace.designcheck.DesignSteps.Kind;
import com.thanhdatpb.listingguard.api.workspace.designcheck.DesignSteps.Unmailed;
import com.thanhdatpb.listingguard.api.workspace.review.ReviewMailEnabled;
import com.thanhdatpb.listingguard.api.workspace.review.ReviewStore;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * The e-mail about designs (ADR-124), where the e-mails of the review are on and for whoever did not turn theirs off: one e-mail tells a person how many designs
 * they were given and how many of theirs came back. It waits {@code batch-delay} after the oldest thing to tell, so that ten designs given in a row are one e-mail.
 * Counts and a link only: never the name of a design, a note or who gave it. What is older than a day is not told any more. The log names ids.
 */
@Component
@ReviewMailEnabled
@ConditionalOnBooleanProperty("listing-guard.workspace.design-check.enabled")
@EnableScheduling
public class DesignMail {

    private static final Logger log = LoggerFactory.getLogger(DesignMail.class);
    /** What was not told within this time is on the page and in the menu, and no news any more. */
    private static final Duration NEWS = Duration.ofDays(1);
    private static final int RUN_MAX = 500;

    private record Person(UUID clientId, UUID id) {
    }

    private final DesignSteps steps;
    private final DesignChecks checks;
    private final ReviewStore preferences;
    private final ConsoleAccountRepository people;
    private final AlertMailer mailer;
    private final ConsoleProperties console;
    private final ConsoleMessages messages;
    private final ConsoleLocales locales;
    private final Clock clock;
    private final Duration batchDelay;

    public DesignMail(JdbcTemplate jdbc, DesignChecks checks, ReviewStore preferences, ConsoleAccountRepository people, AlertMailer mailer, ConsoleProperties console,
                      ConsoleMessages messages, ConsoleLocales locales, Clock clock,
                      @Value("${listing-guard.workspace.review.email.batch-delay:PT5M}") Duration batchDelay) {
        this.steps = new DesignSteps(jdbc, clock);
        this.checks = checks;
        this.preferences = preferences;
        this.people = people;
        this.mailer = mailer;
        this.console = console;
        this.messages = messages;
        this.locales = locales;
        this.clock = clock;
        this.batchDelay = batchDelay;
    }

    /** @return how many e-mails were sent */
    @Scheduled(fixedDelayString = "${listing-guard.workspace.review.email.check-every:PT1M}", initialDelayString = "${listing-guard.workspace.review.email.check-every:PT1M}")
    public int send() {
        Instant now = clock.instant();
        List<Unmailed> found = steps.unmailed(now.minus(NEWS), RUN_MAX);
        steps.mailed(found.stream().filter(step -> !step.still() || step.personId() == null).map(Unmailed::id).toList());
        Map<Person, List<Unmailed>> waiting = found.stream().filter(step -> step.still() && step.personId() != null)
                .collect(Collectors.groupingBy(step -> new Person(step.clientId(), step.personId()), LinkedHashMap::new, Collectors.toList()));
        int sent = 0;
        for (Map.Entry<Person, List<Unmailed>> of : waiting.entrySet()) {
            if (of.getValue().get(0).at().isAfter(now.minus(batchDelay))) {
                continue;
            }
            ConsoleAccount person = people.findById(of.getKey().id()).filter(p -> p.getClientId().equals(of.getKey().clientId())).orElse(null);
            List<Unmailed> news = person == null || !preferences.preference(of.getKey().clientId(), of.getKey().id()).email() ? List.of() : seen(person, of.getValue());
            if (!news.isEmpty() && !deliver(person, news)) {
                // tried again with the next run, until it is no news any more
                continue;
            }
            steps.mailed(of.getValue().stream().map(Unmailed::id).toList());
            sent += news.isEmpty() ? 0 : 1;
        }
        return sent;
    }

    /** What the person may still see: whoever left the project since is told nothing about its designs. */
    private List<Unmailed> seen(ConsoleAccount person, List<Unmailed> news) {
        Actor actor = new Actor(person.getId(), person.getClientId(), person.getEmail(), person.getRole() == ConsoleRole.ADMIN, person.getRole());
        return news.stream().filter(step -> checks.find(actor, step.checkId()).isPresent()).toList();
    }

    private boolean deliver(ConsoleAccount person, List<Unmailed> news) {
        Locale before = LocaleContextHolder.getLocale();
        LocaleContextHolder.setLocale(locales.defaultLocale());
        try {
            String body = Stream.of(line("app.designcheck.mail.given", Kind.GIVEN, news), line("app.designcheck.mail.returned", Kind.RETURNED, news))
                    .filter(line -> !line.isEmpty()).collect(Collectors.joining("\n"));
            mailer.send(person.getEmail(), messages.get("app.designcheck.mail.subject"), body + link());
            return true;
        } catch (RuntimeException e) {
            // only the kind of failure is logged: a mail server's message can carry the address or the text
            log.warn("The e-mail about designs to account {} was not sent ({})", person.getId(), e.getClass().getSimpleName());
            return false;
        } finally {
            LocaleContextHolder.setLocale(before);
        }
    }

    private String line(String key, Kind kind, List<Unmailed> news) {
        long count = news.stream().filter(step -> step.kind() == kind).count();
        return count == 0 ? "" : messages.get(key, Long.toString(count));
    }

    private String link() {
        String base = console.baseUrl().replaceAll("/+$", "");
        return base.isEmpty() ? "" : "\n\n" + messages.get("app.designcheck.mail.open", base + "/app/design-check");
    }
}
