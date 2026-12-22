package com.thanhdatpb.listingguard.image.look;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * The objects looked for in a picture (ADR-112): the published list {@code design-objects-2026-12}, what a person is asked about each, and what their answers
 * come to. A published list is never edited; a change is a new version. Its thresholds are unverified ({@code verified} is false) until they were measured on
 * real designs. The AI sidecar holds the same file for the label phrases; a test compares the two.
 */
public record DesignObjects(String version, boolean verified, List<DesignObject> objects) {

    /** The list this application serves; the sidecar must answer with the same one. */
    public static final String VERSION = "design-objects-2026-12";

    private static final String RESOURCE = "/design-objects/" + VERSION + ".yaml";

    /** What a picture, or one object on it, comes to: "Ổn", "Nên xem", "Cần sửa ngay", from the best to the worst. */
    public enum Level {
        OK, WATCH, FIX;

        public Level worse(Level other) {
            return other != null && other.ordinal() > ordinal() ? other : this;
        }
    }

    /** MARK: a brand logo or brand word is there. FEATURE: another trait that makes the object recognisable. */
    public enum Kind {
        MARK, FEATURE
    }

    /** A sentence of the list in the two languages of the app. */
    public record Text(String vi, String en) {
        public String of(Locale locale) {
            return locale != null && "vi".equals(locale.getLanguage()) ? vi : en;
        }
    }

    public record Question(String code, Kind kind, Text text) {
    }

    /** One object: {@code threshold} is the score from which it is reported; {@code phrases} are what the sidecar's model compares a picture with. */
    public record DesignObject(String code, Text name, List<String> phrases, double threshold, List<Question> questions, Text fix) {

        /** Whether these are answers to exactly the questions of this object, every one of them. */
        public boolean answeredBy(Map<String, Boolean> answers) {
            return answers != null && answers.values().stream().allMatch(Objects::nonNull)
                    && answers.keySet().equals(questions.stream().map(Question::code).collect(Collectors.toSet()));
        }

        /**
         * The level of this object on a picture. The model alone ({@code answers} null) gives "Nên xem" and never more. With every question answered: a brand
         * logo or word gives "Cần sửa ngay", another trait "Nên xem", nothing "Ổn". Answers that do not cover the questions count as none.
         */
        public Level level(Map<String, Boolean> answers) {
            if (!answeredBy(answers)) {
                return Level.WATCH;
            }
            Level level = Level.OK;
            for (Question question : questions) {
                if (answers.get(question.code())) {
                    level = level.worse(question.kind() == Kind.MARK ? Level.FIX : Level.WATCH);
                }
            }
            return level;
        }
    }

    /** An object the model reports on a picture, and where it scored highest. */
    public record Detected(DesignObject object, LookReading.Found found) {
    }

    public Optional<DesignObject> object(String code) {
        return objects.stream().filter(object -> object.code().equals(code)).findFirst();
    }

    /** The objects whose score reached their threshold, in the order of the list. */
    public List<Detected> detected(List<LookReading.Found> found) {
        return objects.stream().flatMap(object -> found.stream()
                        .filter(f -> f.code().equals(object.code()) && f.score() >= object.threshold())
                        .limit(1).map(f -> new Detected(object, f)))
                .toList();
    }

    /** The published list, read from the module's resources. A list that is not complete stops the application. */
    public static DesignObjects load() {
        try (InputStream in = DesignObjects.class.getResourceAsStream(RESOURCE)) {
            if (in == null) {
                throw new IllegalStateException("The list of design objects is missing: " + RESOURCE);
            }
            return parse(new ObjectMapper(new YAMLFactory()).readValue(in, Raw.class));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private record RawText(String vi, String en) {
    }

    private record RawQuestion(String code, String kind, String vi, String en) {
    }

    private record RawObject(String code, RawText name, List<String> phrases, double threshold, List<RawQuestion> questions, RawText fix) {
    }

    private record Raw(String version, boolean verified, List<RawObject> objects) {
    }

    private static DesignObjects parse(Raw raw) {
        require(VERSION.equals(raw.version()) && raw.objects() != null && !raw.objects().isEmpty());
        Set<String> codes = new HashSet<>();
        List<DesignObject> objects = raw.objects().stream().map(object -> {
            require(object.code() != null && object.code().matches("[a-z_]{1,40}") && codes.add(object.code()));
            require(object.threshold() > 0 && object.threshold() < 1 && object.phrases() != null && !object.phrases().isEmpty());
            require(object.questions() != null && !object.questions().isEmpty());
            Set<String> asked = new HashSet<>();
            List<Question> questions = object.questions().stream().map(q -> {
                require(q.code() != null && q.kind() != null && asked.add(q.code()));
                return new Question(q.code(), Kind.valueOf(q.kind().toUpperCase(Locale.ROOT)), text(q.vi(), q.en()));
            }).toList();
            return new DesignObject(object.code(), text(object.name()), List.copyOf(object.phrases()), object.threshold(), questions, text(object.fix()));
        }).toList();
        return new DesignObjects(raw.version(), raw.verified(), objects);
    }

    private static Text text(RawText raw) {
        require(raw != null);
        return text(raw.vi(), raw.en());
    }

    private static Text text(String vi, String en) {
        require(vi != null && !vi.isBlank() && en != null && !en.isBlank());
        return new Text(vi, en);
    }

    private static void require(boolean holds) {
        if (!holds) {
            throw new IllegalStateException("The list of design objects " + VERSION + " is not complete.");
        }
    }
}
