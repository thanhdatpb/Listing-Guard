package com.thanhdatpb.listingguard.api.workspace.look;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.thanhdatpb.listingguard.api.workspace.duplicates.DuplicateIndex;
import com.thanhdatpb.listingguard.image.look.PictureThresholds;
import java.sql.Timestamp;
import java.time.Clock;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * The gallery of logos pictures are compared with (ADR-118): one vector for each drawing an operator chose, filled by the {@code logo-gallery} job. The search
 * is exact and compares only vectors of one image model. A likeness is a reason to look, nothing else: it says nothing about a registration or about use.
 */
public class LogoGallery {

    /** At most this many logos of a picture are shown. */
    public static final int SHOWN = 3;
    /** How many are kept of a picture, so that another threshold needs no new comparison. */
    static final int KEPT = 10;
    /** The question asked about a logo, as the "list" an answer belongs to: another wording is another version. */
    static final String QUESTION_VERSION = "logo-question-1";
    static final String CODE = "logo-";

    /** One drawing of the register. */
    public record Logo(String serial, String label, String owner, String classes, String sha256, String source, String model, float[] vector) {
    }

    /** A logo and how like it some part of a picture is, from -1 to 1. */
    public record Likeness(String serial, String label, double score) {
        /** What names it among the answers about a picture. */
        public String code() {
            return CODE + serial;
        }
    }

    /** How many logos there are, their image model (null for none) and a mark that changes with any of them. */
    public record State(int logos, String model, String mark) {
        public boolean empty() {
            return logos == 0;
        }
    }

    private static final TypeReference<List<Likeness>> LIKENESSES = new TypeReference<>() {
    };

    /** The nearest logos of the parts {@code %s}, an array of vectors; the inner product, because every vector has length one. */
    private static final String NEAREST = "SELECT coalesce(jsonb_agg(jsonb_build_object('serial', t.serial, 'label', t.label, 'score', t.score) "
            + "ORDER BY t.score DESC, t.serial), '[]'::jsonb) FROM (SELECT g.serial, g.label, round(max(-(p.part <#> g.embedding))::numeric, 4) AS score "
            + "FROM unnest(%s) AS p (part) CROSS JOIN logo_gallery g WHERE g.model = %s GROUP BY g.serial, g.label ORDER BY score DESC, g.serial LIMIT " + KEPT + ") t";

    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final Clock clock;
    private volatile State state;

    public LogoGallery(JdbcTemplate jdbc, ObjectMapper mapper, Clock clock) {
        this.jdbc = jdbc;
        this.mapper = mapper;
        this.clock = clock;
    }

    /** The state as it was read last: a page asks nothing, the job that looks at pictures reads it again. */
    public State state() {
        State known = state;
        return known == null ? refresh() : known;
    }

    public State refresh() {
        State read = jdbc.queryForObject("SELECT count(*) AS logos, min(model) AS model, md5(string_agg(serial || sha256 || label || model, '|' ORDER BY serial)) AS mark "
                + "FROM logo_gallery", (rs, n) -> new State(rs.getInt("logos"), rs.getString("model"), rs.getString("mark")));
        state = read;
        return read;
    }

    /** The bytes the vector of a logo was made from, or null when it is not in the gallery. */
    public String sha256(String serial) {
        return jdbc.queryForList("SELECT sha256 FROM logo_gallery WHERE serial = ?", String.class, serial).stream().findFirst().orElse(null);
    }

    /** Adds a logo or puts another vector in its place; false when the gallery holds vectors of another model, which are never mixed. */
    public boolean put(Logo logo) {
        return jdbc.update("INSERT INTO logo_gallery (serial, label, owner, classes, sha256, source, model, embedding, added_at) "
                        + "SELECT ?, ?, ?, ?, ?, ?, ?, ?::vector, ? WHERE NOT EXISTS (SELECT 1 FROM logo_gallery WHERE model <> ?) "
                        + "ON CONFLICT (serial) DO UPDATE SET label = EXCLUDED.label, owner = EXCLUDED.owner, classes = EXCLUDED.classes, sha256 = EXCLUDED.sha256, "
                        + "source = EXCLUDED.source, embedding = EXCLUDED.embedding, added_at = EXCLUDED.added_at",
                logo.serial(), logo.label(), logo.owner(), logo.classes(), logo.sha256(), logo.source(), logo.model(), DuplicateIndex.literal(logo.vector()),
                Timestamp.from(clock.instant()), logo.model()) == 1;
    }

    /** Writes what the operator's file says of a logo that is there; its vector stays. */
    public void describe(String serial, String label, String owner, String classes) {
        jdbc.update("UPDATE logo_gallery SET label = ?, owner = ?, classes = ? WHERE serial = ? AND (label, owner, classes) IS DISTINCT FROM (?, ?, ?)",
                label, owner, classes, serial, label, owner, classes);
    }

    public boolean remove(String serial) {
        return jdbc.update("DELETE FROM logo_gallery WHERE serial = ?", serial) > 0;
    }

    /** Empties the gallery, for another image model. The vectors of pictures go too: they are of the model of before. */
    public int clear() {
        int logos = jdbc.update("DELETE FROM logo_gallery");
        jdbc.update("DELETE FROM workspace_picture_vector");
        return logos;
    }

    /** Whether vectors of this model can be compared with the gallery. */
    boolean comparable(String model) {
        return !state().empty() && state().model().equals(model);
    }

    /** Keeps the vectors of a picture and compares it. */
    void keep(UUID clientId, UUID pictureId, String sha256, String model, List<float[]> vectors) {
        jdbc.update("INSERT INTO workspace_picture_vector (client_id, picture_id, sha256, model, embeddings) VALUES (?, ?, ?, ?, ?::vector(768)[]) "
                        + "ON CONFLICT (client_id, picture_id) DO UPDATE SET sha256 = EXCLUDED.sha256, model = EXCLUDED.model, embeddings = EXCLUDED.embeddings, "
                        + "compared_with = NULL, logos = '[]'::jsonb", clientId, pictureId, sha256, model, array(vectors));
        if (comparable(model)) {
            compare(clientId, pictureId, state());
        }
    }

    /** Compares one picture whose vectors were last compared with another state of the gallery; false when there is none. */
    boolean compareNext() {
        State now = state();
        if (now.empty()) {
            return false;
        }
        List<UUID[]> next = jdbc.query("SELECT client_id, picture_id FROM workspace_picture_vector WHERE model = ? AND compared_with IS DISTINCT FROM ? "
                        + "ORDER BY client_id, picture_id LIMIT 1", (rs, n) -> new UUID[] {rs.getObject("client_id", UUID.class), rs.getObject("picture_id", UUID.class)},
                now.model(), now.mark());
        return !next.isEmpty() && compare(next.get(0)[0], next.get(0)[1], now);
    }

    private boolean compare(UUID clientId, UUID pictureId, State now) {
        return jdbc.update("UPDATE workspace_picture_vector v SET compared_with = ?, logos = (" + NEAREST.formatted("v.embeddings", "v.model")
                + ") WHERE v.client_id = ? AND v.picture_id = ?", now.mark(), clientId, pictureId) > 0;
    }

    /** The nearest logos of vectors that are not kept: the measurement of a folder of designs. */
    public List<Likeness> nearest(String model, List<float[]> vectors) {
        return read(jdbc.queryForObject(NEAREST.formatted("?::vector(768)[]", "?"), String.class, array(vectors), model));
    }

    List<Likeness> read(String json) {
        try {
            return mapper.readValue(json, LIKENESSES);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("The kept logos of a picture could not be read.", e);
        }
    }

    /** The logos to show, the likest first: from the threshold of today, at most {@link #SHOWN}. */
    public static List<Likeness> shown(List<Likeness> nearest, PictureThresholds thresholds) {
        return nearest.stream().filter(logo -> logo.score() >= thresholds.logo(logo.serial())).limit(SHOWN).toList();
    }

    /** The text form of vectors for a {@code ?::vector(768)[]} parameter. */
    private static String array(List<float[]> vectors) {
        return vectors.stream().map(vector -> "\"" + DuplicateIndex.literal(vector) + "\"").collect(Collectors.joining(",", "{", "}"));
    }
}
