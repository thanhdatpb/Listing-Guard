package com.thanhdatpb.listingguard.api.workspace.look;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.thanhdatpb.listingguard.api.workspace.assets.AssetStore;
import com.thanhdatpb.listingguard.api.workspace.look.LogoGallery.Likeness;
import com.thanhdatpb.listingguard.image.look.DesignObjects;
import com.thanhdatpb.listingguard.image.look.LookReading;
import com.thanhdatpb.listingguard.image.look.PictureLooker;
import com.thanhdatpb.listingguard.image.look.PictureThresholds;
import com.thanhdatpb.listingguard.image.sidecar.SidecarState;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Semaphore;
import java.util.function.BooleanSupplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * What was seen in pictures and what people answered about it (ADR-112), and the job that looks at the pictures nobody has looked at: the pictures of listings
 * and the designs of "Kiểm thiết kế", oldest first, one at a time in the process. It decides no right: a caller passes only pictures it has already found the
 * person may see, and every statement is scoped by the client. Nothing of a picture is logged, only ids.
 *
 * <p>Nothing here enters an audit of a listing: it blocks no status change, approval or export.
 */
public class PictureLooks {

    /**
     * What the model saw in a picture; {@code status} is DONE or FAILED. {@code logos} are the nearest logos of the gallery, {@code compared} whether the
     * picture was compared with one (ADR-118). {@code sha256} is that of the bytes looked at, {@code model} the engine's, null when it did not name itself.
     */
    public record Look(UUID pictureId, String status, List<LookReading.Found> found, List<Likeness> logos, boolean compared, String sha256, String model) {
        public boolean done() {
            return "DONE".equals(status);
        }
    }

    /** Whether pictures are compared with logos: the search is off, on without a single logo, or on. */
    public enum LogoSearch {
        OFF, EMPTY, ON
    }

    /** The latest answers of a person about one object of a picture. */
    public record Answered(String code, Map<String, Boolean> answers, UUID answeredBy, Instant answeredAt) {
    }

    /** What an answer came to: kept; the object is not one the model reports on this picture; or not every question of it was answered. */
    public enum Answering {
        KEPT, NOT_SEEN, INCOMPLETE
    }

    private static final Logger log = LoggerFactory.getLogger(PictureLooks.class);

    /** The one question about a logo: "Logo trong hình có phải logo ... không?" */
    public static final String SAME_LOGO = "same_logo";

    /** How often a ready sidecar may fail on one picture before the picture is called unreadable, as for its text (ADR-104). */
    private static final int ATTEMPTS = 3;

    private static final TypeReference<List<LookReading.Found>> FOUND = new TypeReference<>() {
    };
    private static final TypeReference<Map<String, Boolean>> ANSWERS = new TypeReference<>() {
    };

    private static final String NOT_LOOKED = " AND NOT EXISTS (SELECT 1 FROM workspace_picture_look k WHERE k.client_id = p.client_id AND k.picture_id = p.id "
            + "AND k.sha256 = p.sha256 AND k.list_version = ?%1$s) ORDER BY p.created_at, p.id LIMIT 1)";

    /** With a gallery of logos a picture without vectors was not looked at either, unless it cannot be read. */
    private static final String WITH_VECTORS = " AND (k.status = 'FAILED' OR EXISTS (SELECT 1 FROM workspace_picture_vector v WHERE v.client_id = k.client_id "
            + "AND v.picture_id = k.picture_id AND v.sha256 = k.sha256))";

    /** The oldest picture, of any client, that was never looked at with the list served now; {@code %1$s} is empty or {@link #WITH_VECTORS}. */
    private static final String NEXT = "SELECT source, id, client_id, owner, sha256 FROM ("
            + "(SELECT 'LISTING' AS source, p.id, p.client_id, p.listing_id AS owner, p.sha256, p.created_at FROM workspace_listing_asset p "
            + "JOIN workspace_listing l ON l.id = p.listing_id AND l.client_id = p.client_id WHERE p.deleted_at IS NULL AND l.deleted_at IS NULL" + NOT_LOOKED
            + " UNION ALL "
            + "(SELECT 'DESIGN', p.id, p.client_id, p.project_id, p.sha256, p.created_at FROM workspace_design_check p WHERE TRUE" + NOT_LOOKED
            + ") waiting ORDER BY created_at, id LIMIT 1";

    private final DesignObjects objects = DesignObjects.load();
    /** The answers that count, as an array of PostgreSQL: a new list keeps those whose questions did not change (ADR-117). */
    private final String validAnswers = "{" + String.join(",", objects.validAnswers()) + "}";
    private final PictureThresholds thresholds;
    /** Null while the search for logos is off. */
    private final LogoGallery gallery;
    private final AssetStore store;
    private final PictureLooker looker;
    private final boolean configured;
    /** Whether the sidecar says it does not load the object search (ADR-133): nothing is looked at then, and nothing waits for it. */
    private final BooleanSupplier off;
    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final Clock clock;
    private final Semaphore one = new Semaphore(1);
    /** The pictures a ready sidecar failed on, and how often; used only by the thread that holds {@link #one}. */
    private final Map<UUID, Integer> failures = new HashMap<>();

    PictureLooks(PictureThresholds thresholds, LogoGallery gallery, AssetStore store, PictureLooker looker, boolean configured, BooleanSupplier off, JdbcTemplate jdbc,
                 ObjectMapper mapper, Clock clock) {
        this.thresholds = thresholds;
        this.gallery = gallery;
        this.store = store;
        this.looker = looker;
        this.configured = configured;
        this.off = off;
        this.jdbc = jdbc;
        this.mapper = mapper;
        this.clock = clock;
    }

    /** The published list this application serves. */
    public DesignObjects objects() {
        return objects;
    }

    /** What is reported of a look: every kept score against the threshold of today, so that a new threshold needs no new look (ADR-117). */
    public List<DesignObjects.Detected> detected(Look look) {
        return objects.detected(look.found(), thresholds);
    }

    public LogoSearch logoSearch() {
        return gallery == null ? LogoSearch.OFF : gallery.state().empty() ? LogoSearch.EMPTY : LogoSearch.ON;
    }

    /** How many logos a picture is compared with. */
    public int logosCompared() {
        return gallery == null ? 0 : gallery.state().logos();
    }

    /** The logos to ask about, the likest first: none while the gallery is empty, whatever was found before. */
    public List<Likeness> logos(Look look) {
        return logoSearch() == LogoSearch.ON ? LogoGallery.shown(look.logos(), thresholds) : List.of();
    }

    /** Whether a picture not looked at yet will be: a sidecar is configured and does not say that it leaves out the object search. */
    public boolean configured() {
        return configured && !off.getAsBoolean();
    }

    /** Whether a sidecar is configured at all, whatever it loads. */
    public boolean sidecar() {
        return configured;
    }

    /** What was seen in these pictures of the client with the list served now; a picture not looked at is not in the map. One statement. */
    public Map<UUID, Look> looks(UUID clientId, Collection<UUID> pictureIds) {
        Map<UUID, Look> looks = new HashMap<>();
        if (pictureIds.isEmpty()) {
            return looks;
        }
        String logos = gallery == null ? "NULL AS logos, FALSE AS compared FROM workspace_picture_look k "
                : "v.logos::text AS logos, v.compared_with IS NOT NULL AS compared FROM workspace_picture_look k LEFT JOIN workspace_picture_vector v "
                        + "ON v.client_id = k.client_id AND v.picture_id = k.picture_id AND v.sha256 = k.sha256 ";
        jdbc.query("SELECT k.picture_id, k.status, k.objects::text AS objects, k.sha256, k.model, " + logos
                + "WHERE k.client_id = ? AND k.list_version = ? AND k.picture_id IN (" + placeholders(pictureIds.size()) + ")", rs -> {
            UUID id = rs.getObject("picture_id", UUID.class);
            String nearest = rs.getString("logos");
            looks.put(id, new Look(id, rs.getString("status"), read(rs.getString("objects"), FOUND), nearest == null ? List.of() : gallery.read(nearest),
                    rs.getBoolean("compared"), rs.getString("sha256"), rs.getString("model")));
        }, args(clientId, objects.version(), pictureIds));
        return looks;
    }

    /** The latest answers about each object of these pictures, given for the bytes and to the questions they have now, under whichever list. One statement. */
    public Map<UUID, Map<String, Answered>> answers(UUID clientId, Collection<UUID> pictureIds) {
        Map<UUID, Map<String, Answered>> answers = new HashMap<>();
        if (pictureIds.isEmpty()) {
            return answers;
        }
        jdbc.query("SELECT DISTINCT ON (a.picture_id, a.code) a.picture_id, a.code, a.answers::text AS answers, a.answered_by, a.answered_at "
                + "FROM workspace_picture_answer a JOIN workspace_picture_look k ON k.client_id = a.client_id AND k.picture_id = a.picture_id "
                + "AND k.sha256 = a.sha256 WHERE a.client_id = ? AND (a.list_version || '/' || a.code = ANY (?::text[]) OR a.list_version = '"
                + LogoGallery.QUESTION_VERSION + "') AND a.picture_id IN ("
                + placeholders(pictureIds.size()) + ") ORDER BY a.picture_id, a.code, a.answered_at DESC, a.id", rs -> {
            answers.computeIfAbsent(rs.getObject("picture_id", UUID.class), id -> new HashMap<>()).put(rs.getString("code"),
                    new Answered(rs.getString("code"), read(rs.getString("answers"), ANSWERS), rs.getObject("answered_by", UUID.class),
                            rs.getTimestamp("answered_at").toInstant()));
        }, args(clientId, validAnswers, pictureIds));
        return answers;
    }

    /** Keeps a person's answers about an object the model reports on a picture, with who and when. */
    public Answering answer(UUID clientId, UUID pictureId, String code, Map<String, Boolean> answers, UUID accountId) {
        Look look = looks(clientId, List.of(pictureId)).get(pictureId);
        if (look == null || !look.done()) {
            return Answering.NOT_SEEN;
        }
        boolean logo = code.startsWith(LogoGallery.CODE_PREFIX);
        if (logo) {
            if (logos(look).stream().noneMatch(one -> one.code().equals(code))) {
                return Answering.NOT_SEEN;
            }
            if (sameLogo(answers) == null) {
                return Answering.INCOMPLETE;
            }
        } else {
            Optional<DesignObjects.DesignObject> object = detected(look).stream().map(DesignObjects.Detected::object).filter(o -> o.code().equals(code)).findFirst();
            if (object.isEmpty()) {
                return Answering.NOT_SEEN;
            }
            if (!object.get().answeredBy(answers)) {
                return Answering.INCOMPLETE;
            }
        }
        jdbc.update("INSERT INTO workspace_picture_answer (id, client_id, picture_id, sha256, list_version, code, answers, answered_by, answered_at) "
                        + "SELECT ?, client_id, picture_id, sha256, ?, ?, ?::jsonb, ?, ? FROM workspace_picture_look WHERE client_id = ? AND picture_id = ?",
                UUID.randomUUID(), logo ? LogoGallery.QUESTION_VERSION : objects.version(), code, json(answers), accountId, Timestamp.from(clock.instant()), clientId,
                pictureId);
        log.info("Object {} of picture {} answered by account {}", code, pictureId, accountId);
        return Answering.KEPT;
    }

    /** The answer to the one question about a logo; null when it was not given as asked. */
    public static Boolean sameLogo(Map<String, Boolean> answers) {
        return answers == null || answers.size() != 1 ? null : answers.get(SAME_LOGO);
    }

    /** Puts a picture that could not be looked at back in front of the job; false when there is no such failure. */
    public boolean lookAgain(UUID clientId, UUID pictureId) {
        return jdbc.update("DELETE FROM workspace_picture_look WHERE client_id = ? AND picture_id = ? AND status = 'FAILED'", clientId, pictureId) > 0;
    }

    // ------------------------------------------------------------------ the job

    /** A picture nobody has looked at: {@code owner} is its listing or the project of its design check, the middle part of its key in the store. */
    private record Waiting(String source, UUID id, UUID clientId, UUID owner, String sha256) {
    }

    /** Looks at the oldest picture nobody has looked at; false when there is none, or nothing can be looked at now, so the job waits. */
    public boolean lookNext() {
        if (!configured() || !one.tryAcquire()) {
            return false;
        }
        try {
            boolean vectors = gallery != null && !gallery.refresh().empty();
            Optional<Waiting> next = jdbc.query(NEXT.formatted(vectors ? WITH_VECTORS : ""), (rs, n) -> new Waiting(rs.getString("source"), rs.getObject("id", UUID.class),
                            rs.getObject("client_id", UUID.class), rs.getObject("owner", UUID.class), rs.getString("sha256")), objects.version(), objects.version())
                    .stream().findFirst();
            if (next.isEmpty()) {
                return vectors && gallery.compareNext();
            }
            Waiting picture = next.get();
            Optional<byte[]> bytes = store.read(new AssetStore.Key(picture.clientId(), picture.owner(), picture.id()), picture.sha256());
            // an object that is gone can never be looked at, and it must not stand in front of the others
            LookReading reading = bytes.map(vectors ? looker::lookWithVectors : looker::look).orElseGet(() -> LookReading.without(LookReading.Status.REFUSED));
            if (reading.status() == LookReading.Status.NOT_ENABLED) {
                return false;
            }
            if (reading.status() == LookReading.Status.NOT_READY
                    && (looker.state() != SidecarState.READY || failures.merge(picture.id(), 1, Integer::sum) < ATTEMPTS)) {
                return false;
            }
            failures.remove(picture.id());
            keep(picture, reading);
            return true;
        } finally {
            one.release();
        }
    }

    private void keep(Waiting picture, LookReading reading) {
        String status = reading.status() == LookReading.Status.DONE ? "DONE" : "FAILED";
        String model = reading.model().length() > 255 ? reading.model().substring(0, 255) : reading.model();
        if (!reading.vectors().isEmpty()) {
            // before the look: a picture without its vectors is looked at again
            gallery.keep(picture.clientId(), picture.id(), picture.sha256(), model, reading.vectors());
        }
        jdbc.update("INSERT INTO workspace_picture_look (client_id, picture_id, source, sha256, status, list_version, model, objects, looked_at) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?) ON CONFLICT (client_id, picture_id) DO UPDATE SET sha256 = EXCLUDED.sha256, "
                        + "status = EXCLUDED.status, list_version = EXCLUDED.list_version, model = EXCLUDED.model, objects = EXCLUDED.objects, "
                        + "looked_at = EXCLUDED.looked_at", picture.clientId(), picture.id(), picture.source(), picture.sha256(), status, objects.version(),
                model.isEmpty() ? null : model, json(reading.found()), Timestamp.from(clock.instant()));
        log.info("Picture {} looked at: {}", picture.id(), status);
    }

    // ------------------------------------------------------------------ rows

    /** The values of a statement over some pictures of a client: the client, the list or the answers that count, then the ids. */
    private static Object[] args(UUID clientId, String which, Collection<UUID> pictureIds) {
        List<Object> args = new ArrayList<>();
        args.add(clientId);
        args.add(which);
        args.addAll(pictureIds);
        return args.toArray();
    }

    private static String placeholders(int count) {
        return String.join(", ", Collections.nCopies(count, "?"));
    }

    private <T> T read(String json, TypeReference<T> type) {
        try {
            return mapper.readValue(json, type);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("A kept look of a picture could not be read.", e);
        }
    }

    private String json(Object value) {
        try {
            return mapper.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("A look of a picture could not be written.", e);
        }
    }
}
