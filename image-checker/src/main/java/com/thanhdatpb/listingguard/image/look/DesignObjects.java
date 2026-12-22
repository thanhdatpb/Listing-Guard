package com.thanhdatpb.listingguard.image.look;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * The objects and characters looked for in a picture (ADR-112, ADR-117): the published list, what a person is asked about each, and what their answers come to.
 * A published list is never edited; a change is a new version. The score from which something is reported is not part of it ({@link PictureThresholds}). The AI
 * sidecar holds the same file for the label phrases; a test compares the two.
 *
 * @param charactersShown how many characters of one picture are reported at most, the best ones by score
 */
public record DesignObjects(String version, List<DesignObject> objects, int charactersShown) {

    /** The list this application serves; the sidecar must answer with the same one. */
    public static final String VERSION = "design-objects-2026-12b";

    /** Every list ever served, the oldest first: an answer names the list it was given under. */
    private static final List<String> PUBLISHED = List.of("design-objects-2026-12", VERSION);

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

    /** One object, or one {@code character}; {@code phrases} are what the sidecar's model compares a picture with. */
    public record DesignObject(String code, boolean character, Text name, List<String> phrases, List<Question> questions, Text fix) {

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

    /**
     * The objects whose score reached their threshold, in the order of the list, then the best {@link #charactersShown} of the characters that did, the best
     * first.
     */
    public List<Detected> detected(List<LookReading.Found> found, PictureThresholds thresholds) {
        Map<Boolean, List<Detected>> reached = objects.stream().flatMap(object -> found.stream()
                        .filter(f -> f.code().equals(object.code()) && f.score() >= thresholds.object(object.code()))
                        .limit(1).map(f -> new Detected(object, f)))
                .collect(Collectors.partitioningBy(detected -> detected.object().character()));
        return Stream.concat(reached.get(false).stream(), reached.get(true).stream()
                .sorted(Comparator.comparingDouble((Detected detected) -> detected.found().score()).reversed()).limit(charactersShown)).toList();
    }

    /**
     * Which answers still count under this list, as {@code "list version/object code"}: those of every published list whose object had, word for word, the
     * questions it has here.
     */
    public Set<String> validAnswers() {
        Set<String> valid = new LinkedHashSet<>();
        for (String version : PUBLISHED) {
            for (DesignObject then : load(version).objects()) {
                if (object(then.code()).filter(now -> Set.copyOf(now.questions()).equals(Set.copyOf(then.questions()))).isPresent()) {
                    valid.add(version + "/" + then.code());
                }
            }
        }
        return valid;
    }

    /** The served list, read from the module's resources. A list that is not complete stops the application. */
    public static DesignObjects load() {
        return load(VERSION);
    }

    static DesignObjects load(String version) {
        String resource = "/design-objects/" + version + ".yaml";
        try (InputStream in = DesignObjects.class.getResourceAsStream(resource)) {
            if (in == null) {
                throw new IllegalStateException("The list of design objects is missing: " + resource);
            }
            return parse(version, new ObjectMapper(new YAMLFactory()).readValue(in, Raw.class));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private record RawText(String vi, String en) {
    }

    private record RawQuestion(String code, String kind, String vi, String en) {
    }

    /** {@code threshold} is in the first list only and is not read. */
    private record RawObject(String code, RawText name, List<String> phrases, Double threshold, List<RawQuestion> questions, RawText fix) {
    }

    private record RawCharacter(String code, String name) {
    }

    /** What every character has in common; {@code {name}} stands for its name. */
    private record RawCharacters(@JsonProperty("show_at_most") int showAtMost, List<String> phrases, RawQuestion question, RawText fix, List<RawCharacter> list) {

        List<RawObject> objects() {
            return list.stream().map(character -> {
                UnaryOperator<String> named = text -> text.replace("{name}", character.name());
                return new RawObject(character.code(), new RawText(character.name(), character.name()), phrases.stream().map(named).toList(), null,
                        List.of(new RawQuestion(question.code(), question.kind(), named.apply(question.vi()), named.apply(question.en()))), fix);
            }).toList();
        }
    }

    /** {@code verified} is in the first list only: it was about its thresholds. */
    private record Raw(String version, Boolean verified, List<RawObject> objects, RawCharacters characters) {
    }

    private static DesignObjects parse(String version, Raw raw) {
        require(version.equals(raw.version()) && raw.objects() != null && !raw.objects().isEmpty());
        Set<String> codes = new HashSet<>();
        List<DesignObject> objects = new ArrayList<>(parse(raw.objects(), false, codes));
        if (raw.characters() != null) {
            require(raw.characters().showAtMost() > 0 && raw.characters().question() != null && raw.characters().list() != null);
            objects.addAll(parse(raw.characters().objects(), true, codes));
        }
        return new DesignObjects(version, List.copyOf(objects), raw.characters() == null ? 0 : raw.characters().showAtMost());
    }

    private static List<DesignObject> parse(List<RawObject> objects, boolean character, Set<String> codes) {
        return objects.stream().map(object -> {
            require(object.code() != null && object.code().matches("[a-z_]{1,40}") && codes.add(object.code()));
            require(object.phrases() != null && !object.phrases().isEmpty());
            require(object.questions() != null && !object.questions().isEmpty());
            Set<String> asked = new HashSet<>();
            List<Question> questions = object.questions().stream().map(q -> {
                require(q.code() != null && q.kind() != null && asked.add(q.code()));
                return new Question(q.code(), Kind.valueOf(q.kind().toUpperCase(Locale.ROOT)), text(q.vi(), q.en()));
            }).toList();
            return new DesignObject(object.code(), character, text(object.name()), List.copyOf(object.phrases()), questions, text(object.fix()));
        }).toList();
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
            throw new IllegalStateException("A list of design objects is not complete.");
        }
    }
}
