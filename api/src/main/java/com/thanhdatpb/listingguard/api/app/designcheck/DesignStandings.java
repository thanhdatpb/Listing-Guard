package com.thanhdatpb.listingguard.api.app.designcheck;

import com.thanhdatpb.listingguard.api.ai.SidecarEngines;
import com.thanhdatpb.listingguard.api.app.AppNavEnabled;
import com.thanhdatpb.listingguard.api.app.designcheck.DesignTasks.Standing;
import com.thanhdatpb.listingguard.api.app.look.PictureObjectsScreen;
import com.thanhdatpb.listingguard.api.app.takedown.TakedownScreen;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess.Actor;
import com.thanhdatpb.listingguard.api.workspace.assets.ImageTextReader;
import com.thanhdatpb.listingguard.api.workspace.designcheck.DesignChecks.Check;
import com.thanhdatpb.listingguard.api.workspace.designcheck.DesignHandoffs;
import com.thanhdatpb.listingguard.api.workspace.designcheck.DesignSteps.Kind;
import com.thanhdatpb.listingguard.api.workspace.designcheck.DesignSteps.Step;
import java.time.Clock;
import java.time.Duration;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.stereotype.Component;

/**
 * Where designs stand at this moment (ADR-124), read the same way for the list, for the line on "Listing" and for the question whether one may be given to a seller:
 * what the check found, what is drawn in the picture, what it came to against the designs that were taken down, and what a person wrote about it.
 */
@Component
@ConditionalOnExpression(AppNavEnabled.EXPRESSION + " && ${listing-guard.workspace.design-check.enabled:false}")
class DesignStandings {

    /** How long a picture may wait for the machine before it is no longer "Đang kiểm" and a person may vouch for its text: longer means that nothing reads pictures now. */
    static final Duration READING_LATE = Duration.ofMinutes(10);

    /** What is kept about one version: the last reason of each subject, the last confirmation of its text, and the last time it was given and given back. */
    record Kept(Map<String, Step> reasons, Step confirmed, Step given, Step returned) {

        static final Kept NONE = new Kept(Map.of(), null, null, null);

        /** @param steps the steps of one version; of two of the same kind and subject the later one counts */
        static Kept of(List<Step> steps) {
            Map<String, Step> reasons = new LinkedHashMap<>();
            Step confirmed = null;
            Step given = null;
            Step returned = null;
            for (Step step : steps) {
                if (step.kind() == Kind.REASON) {
                    reasons.merge(step.subject(), step, DesignStandings::later);
                } else if (step.kind() == Kind.CONFIRMED) {
                    confirmed = later(confirmed, step);
                } else if (step.kind() == Kind.GIVEN) {
                    given = later(given, step);
                } else if (step.kind() == Kind.RETURNED) {
                    returned = later(returned, step);
                }
            }
            return new Kept(reasons, confirmed, given, returned);
        }

        Set<String> explained() {
            return reasons.keySet();
        }

        /** The reason for a subject, also one written before the words of a mark were a part of it (ADR-127); null for none. */
        Step reason(String subject) {
            return later(reasons.get(subject), reasons.get(DesignTasks.plain(subject)));
        }

        /** The last reason for the same thing, for a mark whatever its words were: something to begin with, never an answer. */
        Step alike(String subject) {
            return reasons.values().stream().filter(step -> DesignTasks.plain(step.subject()).equals(DesignTasks.plain(subject)))
                    .reduce(null, DesignStandings::later);
        }
    }

    private final DesignTasks tasks;
    private final DesignHandoffs handoffs;
    private final ObjectProvider<ImageTextReader> reader;
    private final ObjectProvider<PictureObjectsScreen> pictureObjects;
    private final ObjectProvider<TakedownScreen> takedowns;
    private final Clock clock;
    private final SidecarEngines engines;
    private final boolean confirmReadText;

    DesignStandings(DesignTasks tasks, DesignHandoffs handoffs, ObjectProvider<ImageTextReader> reader, ObjectProvider<PictureObjectsScreen> pictureObjects,
                    ObjectProvider<TakedownScreen> takedowns, Clock clock, SidecarEngines engines,
                    @Value("${listing-guard.workspace.design-check.confirm-read-text:false}") boolean confirmReadText) {
        this.engines = engines;
        this.confirmReadText = confirmReadText;
        this.tasks = tasks;
        this.handoffs = handoffs;
        this.reader = reader;
        this.pictureObjects = pictureObjects;
        this.takedowns = takedowns;
        this.clock = clock;
    }

    static Step later(Step one, Step other) {
        return one == null || other != null && other.id() > one.id() ? other : one;
    }

    /** Whether this server reads the text on pictures at all. */
    boolean readingOn() {
        return reader.getIfAvailable() != null;
    }

    /**
     * Whether a person confirms even text the machine read in full (ADR-133): this server reads the text of a picture and nothing else in it. It is so when the
     * setting says it ("pictures text" of the server script) and when the sidecar says it does not load the object search.
     */
    boolean readNeedsPerson() {
        return confirmReadText || engines.looksOff();
    }

    /** Whether the sidecar says it does not load the object search, so that nothing waits for objects or logos (ADR-133). */
    boolean objectsOff() {
        return engines.looksOff();
    }

    /** What is kept about each of these checks; one that has nothing is not in the map. One statement. */
    Map<UUID, Kept> kept(Actor actor, List<Check> checks) {
        return handoffs.latest(actor.clientId(), checks.stream().map(Check::id).toList()).stream().collect(Collectors.groupingBy(Step::checkId)).entrySet().stream()
                .collect(Collectors.toMap(Map.Entry::getKey, of -> Kept.of(of.getValue())));
    }

    /** Where each of these checks stands. Three statements at most, whatever their number. */
    Map<UUID, Standing> of(Actor actor, List<Check> checks, Map<UUID, Kept> kept) {
        List<UUID> ids = checks.stream().map(Check::id).toList();
        PictureObjectsScreen objects = pictureObjects.getIfAvailable();
        Map<UUID, PictureObjectsScreen.Summary> pictures = objects == null || ids.isEmpty() ? Map.of() : objects.summaries(actor.clientId(), ids);
        TakedownScreen down = takedowns.getIfAvailable();
        Map<UUID, TakedownScreen.Likeness> alike = down == null || ids.isEmpty() ? Map.of() : down.likenesses(actor, ids);
        boolean reading = readingOn();
        boolean person = readNeedsPerson();
        boolean off = objects != null && objectsOff();
        Map<UUID, Standing> standings = new HashMap<>();
        for (Check check : checks) {
            PictureObjectsScreen.Summary seen = pictures.get(check.id());
            // nothing looks here: a picture never looked at waits for nothing, and one looked at keeps what was found
            PictureObjectsScreen.Summary picture = off && seen != null && !seen.done() ? null : seen;
            standings.put(check.id(), tasks.standing(check, reading, late(check), kept.getOrDefault(check.id(), Kept.NONE).confirmed() != null, person,
                    picture == null ? null : picture.level(), picture == null || picture.finished(), picture != null && picture.pending(),
                    picture == null ? List.of() : picture.objects(), alike.get(check.id())));
        }
        return standings;
    }

    /**
     * Whether a person may vouch for the text on the picture: the machine did not read it in full, and is not about to. That is so when nothing reads pictures here,
     * when the reading failed or was cut, and when the picture has waited so long that nothing seems to read them. Whoever vouched may correct their words at once,
     * although confirming checked the design anew. Where only the text is read (ADR-133) a person confirms what the machine read in full too.
     */
    boolean mayConfirm(Check check, Kept kept) {
        return check.readFull() ? readNeedsPerson() : kept.confirmed() != null || check.ocrStatus() != null || !readingOn() || late(check);
    }

    /** Whether the design was sent, or asked to be checked or read again, so long ago that what still waits for the machine waits for one that is not there. */
    boolean late(Check check) {
        return check.checkedAt().isBefore(clock.instant().minus(READING_LATE));
    }
}
