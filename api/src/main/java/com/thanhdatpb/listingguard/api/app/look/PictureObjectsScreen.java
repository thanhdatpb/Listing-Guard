package com.thanhdatpb.listingguard.api.app.look;

import com.thanhdatpb.listingguard.api.app.AppNavEnabled;
import com.thanhdatpb.listingguard.api.app.look.PictureObjectsView.ObjectQuestion;
import com.thanhdatpb.listingguard.api.app.look.PictureObjectsView.PictureObjects;
import com.thanhdatpb.listingguard.api.app.look.PictureObjectsView.SeenObject;
import com.thanhdatpb.listingguard.api.console.ConsoleAccountRoles;
import com.thanhdatpb.listingguard.api.console.ConsoleDates;
import com.thanhdatpb.listingguard.api.console.ConsoleMessages;
import com.thanhdatpb.listingguard.api.workspace.look.LogoGallery.Likeness;
import com.thanhdatpb.listingguard.api.workspace.look.PictureLooks;
import com.thanhdatpb.listingguard.api.workspace.look.PictureLooks.Answered;
import com.thanhdatpb.listingguard.api.workspace.look.PictureLooks.Look;
import com.thanhdatpb.listingguard.image.look.DesignObjects;
import com.thanhdatpb.listingguard.image.look.DesignObjects.Level;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.stereotype.Component;

/**
 * Says in the person's words what was seen in pictures and what it comes to (ADR-112). The caller has already decided which pictures the person may see and
 * whether they may answer. A picture that was not looked at is "Chưa kiểm được hình" and at least "Nên xem", never "Ổn".
 */
@Component
@ConditionalOnExpression(AppNavEnabled.EXPRESSION + " && ${listing-guard.workspace.design-objects.enabled:false}")
public class PictureObjectsScreen {

    private final PictureLooks looks;
    private final ConsoleMessages messages;
    private final ConsoleAccountRoles people;

    PictureObjectsScreen(PictureLooks looks, ConsoleMessages messages, ConsoleAccountRoles people) {
        this.looks = looks;
        this.messages = messages;
        this.people = people;
    }

    /**
     * What a list says of a picture: its level, whether it was looked at and compared with everything there is (until then it is never "Ổn"), and whether the job
     * is still to do so.
     */
    public record Summary(Level level, boolean finished, boolean pending) {
    }

    /** The level of each picture only, for a list: two statements for all of them. */
    public Map<UUID, Summary> summaries(UUID clientId, Collection<UUID> pictureIds) {
        Map<UUID, Look> seen = looks.looks(clientId, pictureIds);
        Map<UUID, Map<String, Answered>> answers = looks.answers(clientId, pictureIds);
        Map<UUID, Summary> summaries = new LinkedHashMap<>();
        pictureIds.forEach(id -> {
            Look look = seen.get(id);
            summaries.put(id, new Summary(level(look, answers.getOrDefault(id, Map.of())), look != null && look.done() && !waitsForLogos(look), pending(look)));
        });
        return summaries;
    }

    private Level level(Look look, Map<String, Answered> answers) {
        if (look == null || !look.done()) {
            return Level.WATCH;
        }
        Level level = Level.OK;
        for (DesignObjects.Detected detected : looks.detected(look)) {
            Answered answered = answers.get(detected.object().code());
            level = level.worse(detected.object().level(answered == null ? null : answered.answers()));
        }
        for (Likeness logo : looks.logos(look)) {
            level = level.worse(level(answers.get(logo.code())));
        }
        return waitsForLogos(look) ? level.worse(Level.WATCH) : level;
    }

    /** A logo alone is something to look at; a person says that it is the one, or that it is not. */
    private static Level level(Answered logo) {
        Boolean same = logo == null ? null : PictureLooks.sameLogo(logo.answers());
        return same == null ? Level.WATCH : same ? Level.FIX : Level.OK;
    }

    /** Whether there are logos this picture was not compared with yet: it is not checked, so it is never "Ổn". */
    private boolean waitsForLogos(Look look) {
        return !look.compared() && looks.logoSearch() == PictureLooks.LogoSearch.ON;
    }

    private boolean pending(Look look) {
        return (look == null || look.done() && waitsForLogos(look)) && looks.configured();
    }

    /** Each picture as the screen shows it. */
    public Map<UUID, PictureObjects> pictures(UUID clientId, Collection<UUID> pictureIds, boolean canChange) {
        Map<UUID, Look> seen = looks.looks(clientId, pictureIds);
        Map<UUID, Map<String, Answered>> answers = looks.answers(clientId, pictureIds);
        boolean someoneAnswered = answers.values().stream().flatMap(of -> of.values().stream()).anyMatch(a -> a.answeredBy() != null);
        Map<UUID, String> emails = someoneAnswered ? people.emails(clientId) : Map.of();
        Locale locale = LocaleContextHolder.getLocale();
        Map<UUID, PictureObjects> pictures = new LinkedHashMap<>();
        for (UUID id : pictureIds) {
            pictures.put(id, picture(seen.get(id), answers.getOrDefault(id, Map.of()), emails, locale, canChange));
        }
        return pictures;
    }

    private PictureObjects picture(Look look, Map<String, Answered> answers, Map<UUID, String> emails, Locale locale, boolean canChange) {
        Level level = level(look, answers);
        boolean done = look != null && look.done();
        List<SeenObject> objects = new ArrayList<>();
        if (done) {
            for (DesignObjects.Detected detected : looks.detected(look)) {
                objects.add(object(detected.object(), answers.get(detected.object().code()), emails, locale, canChange));
            }
            for (Likeness logo : looks.logos(look)) {
                objects.add(logo(logo, answers.get(logo.code()), emails, canChange));
            }
        }
        String note = !done ? messages.get("app.objects.not_checked")
                : objects.isEmpty() ? none() : messages.get("app.objects.caveat");
        return new PictureObjects(done ? "DONE" : look == null ? "NOT_CHECKED" : "FAILED", level.name(), label(level), note, done ? logoNote(look) : null,
                pending(look), canChange && look != null && !done && looks.configured(), objects);
    }

    private SeenObject object(DesignObjects.DesignObject object, Answered answered, Map<UUID, String> emails, Locale locale, boolean canChange) {
        Map<String, Boolean> given = answered != null && object.answeredBy(answered.answers()) ? answered.answers() : null;
        Level level = object.level(given);
        String name = object.name().of(locale);
        String by = given == null ? null : by(answered, emails);
        String at = given == null ? null : ConsoleDates.dateTime(messages, answered.answeredAt());
        return new SeenObject(object.code(), name, messages.get(object.character() ? "app.objects.headline.character" : "app.objects.headline", name), level.name(), label(level), canChange, given != null, by, at,
                object.fix().of(locale),
                object.questions().stream().map(q -> new ObjectQuestion(q.code(), q.text().of(locale), given == null ? null : given.get(q.code()))).toList(), null);
    }

    private static String by(Answered answered, Map<UUID, String> emails) {
        return answered.answeredBy() == null ? "—" : emails.getOrDefault(answered.answeredBy(), "—");
    }

    /** A logo of the gallery a part of the picture is like (ADR-118): the label the operator gave it and its page of the USPTO, never its owner. */
    private SeenObject logo(Likeness logo, Answered answered, Map<UUID, String> emails, boolean canChange) {
        Boolean same = answered == null ? null : PictureLooks.sameLogo(answered.answers());
        Level level = level(answered);
        return new SeenObject(logo.code(), logo.label(), messages.get("app.objects.logo.headline", logo.label()), level.name(), label(level), canChange, same != null,
                same == null ? null : by(answered, emails), same == null ? null : ConsoleDates.dateTime(messages, answered.answeredAt()),
                messages.get("app.objects.logo.fix", logo.label()),
                List.of(new ObjectQuestion(PictureLooks.SAME_LOGO, messages.get("app.objects.logo.question", logo.label()), same)),
                "https://tsdr.uspto.gov/#caseNumber=" + logo.serial() + "&caseSearchType=US_APPLICATION&caseType=DEFAULT&searchType=statusSearch");
    }

    private String logoNote(Look look) {
        return switch (looks.logoSearch()) {
            case OFF -> null;
            case EMPTY -> messages.get("app.objects.logos.empty");
            case ON -> look.compared() ? messages.get("app.objects.logos.done", looks.logosCompared()) : messages.get("app.objects.logos.waiting");
        };
    }

    private String none() {
        long characters = looks.objects().objects().stream().filter(DesignObjects.DesignObject::character).count();
        return messages.get("app.objects.none", looks.objects().objects().size() - characters, characters);
    }

    private String label(Level level) {
        return messages.get("app.level." + level.name().toLowerCase(Locale.ROOT));
    }
}
