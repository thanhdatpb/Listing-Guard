package com.thanhdatpb.listingguard.api.app.look;

import com.thanhdatpb.listingguard.api.app.AppNavEnabled;
import com.thanhdatpb.listingguard.api.app.look.PictureObjectsView.ObjectQuestion;
import com.thanhdatpb.listingguard.api.app.look.PictureObjectsView.PictureObjects;
import com.thanhdatpb.listingguard.api.app.look.PictureObjectsView.SeenObject;
import com.thanhdatpb.listingguard.api.console.ConsoleAccountRoles;
import com.thanhdatpb.listingguard.api.console.ConsoleDates;
import com.thanhdatpb.listingguard.api.console.ConsoleMessages;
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

    /** The level of each picture only, for a list: two statements for all of them. */
    public Map<UUID, Level> levels(UUID clientId, Collection<UUID> pictureIds) {
        Map<UUID, Look> seen = looks.looks(clientId, pictureIds);
        Map<UUID, Map<String, Answered>> answers = looks.answers(clientId, pictureIds);
        Map<UUID, Level> levels = new LinkedHashMap<>();
        pictureIds.forEach(id -> levels.put(id, level(seen.get(id), answers.getOrDefault(id, Map.of()))));
        return levels;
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
        return level;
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
        }
        String note = !done ? messages.get("app.objects.not_checked")
                : objects.isEmpty() ? none() : messages.get("app.objects.caveat");
        return new PictureObjects(done ? "DONE" : look == null ? "NOT_CHECKED" : "FAILED", level.name(), label(level), note,
                look == null && looks.configured(), canChange && look != null && !done && looks.configured(), objects);
    }

    private SeenObject object(DesignObjects.DesignObject object, Answered answered, Map<UUID, String> emails, Locale locale, boolean canChange) {
        Map<String, Boolean> given = answered != null && object.answeredBy(answered.answers()) ? answered.answers() : null;
        Level level = object.level(given);
        String name = object.name().of(locale);
        String by = given == null ? null : answered.answeredBy() == null ? "—" : emails.getOrDefault(answered.answeredBy(), "—");
        String at = given == null ? null : ConsoleDates.dateTime(messages, answered.answeredAt());
        return new SeenObject(object.code(), name, messages.get(object.character() ? "app.objects.headline.character" : "app.objects.headline", name), level.name(), label(level), canChange, given != null, by, at,
                object.fix().of(locale),
                object.questions().stream().map(q -> new ObjectQuestion(q.code(), q.text().of(locale), given == null ? null : given.get(q.code()))).toList());
    }

    private String none() {
        long characters = looks.objects().objects().stream().filter(DesignObjects.DesignObject::character).count();
        return messages.get("app.objects.none", looks.objects().objects().size() - characters, characters);
    }

    private String label(Level level) {
        return messages.get("app.level." + level.name().toLowerCase(Locale.ROOT));
    }
}
