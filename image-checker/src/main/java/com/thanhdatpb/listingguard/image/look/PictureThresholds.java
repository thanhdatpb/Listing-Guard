package com.thanhdatpb.listingguard.image.look;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.function.Predicate;

/**
 * The scores from which something seen in a picture is reported (ADR-117). They belong to the operator of a server, not to the published list: the kept scores
 * are compared with them when a screen is shown, so a new threshold needs no new look and loses no answer.
 *
 * <pre>
 * objects:
 *   default: 0.10       # every object and character without a line of its own
 *   smartphone: 0.15
 * </pre>
 *
 * @param objects      the operator's lines by code
 * @param other        the score for every other code
 * @param logos        the operator's lines by serial number (ADR-118)
 * @param otherLogo    the likeness for every other logo
 * @param fromOperator false while the starting values are used; those were never measured on real designs
 */
public record PictureThresholds(Map<String, Double> objects, double other, Map<String, Double> logos, double otherLogo, boolean fromOperator) {

    /** Thresholds of objects only; the logos start where they start. */
    public PictureThresholds(Map<String, Double> objects, double other, boolean fromOperator) {
        this(objects, other, Map.of(), STARTING_LOGO, fromOperator);
    }

    /** Where every object starts. Not measured on real designs. */
    static final double STARTING = 0.10;

    /** Where every logo starts: from invented logos only, never measured on real ones (ADR-118). */
    static final double STARTING_LOGO = 0.85;

    private static final String DEFAULT = "default";

    private record Raw(Map<String, Double> objects, Map<String, Double> logos) {
    }

    public static PictureThresholds starting() {
        return new PictureThresholds(Map.of(), STARTING, Map.of(), STARTING_LOGO, false);
    }

    /**
     * The operator's file. A code that is not in the list, a logo that is not a serial number of eight digits, or a value that is not between 0 and 1, is a
     * mistake and stops the start.
     */
    public static PictureThresholds read(Path file, DesignObjects list) {
        Raw raw;
        try {
            raw = new ObjectMapper(new YAMLFactory()).readValue(Files.readAllBytes(file), Raw.class);
        } catch (IOException e) {
            throw new IllegalStateException("The file of picture thresholds could not be read (" + e.getClass().getSimpleName() + ").");
        }
        Map<String, Double> objects = checked(raw == null ? null : raw.objects(), code -> list.object(code).isPresent(), "an object that is not in " + list.version());
        Map<String, Double> logos = checked(raw == null ? null : raw.logos(), serial -> serial.matches("[0-9]{8}"), "a logo that is no serial number");
        return new PictureThresholds(objects, objects.getOrDefault(DEFAULT, STARTING), logos, logos.getOrDefault(DEFAULT, STARTING_LOGO), true);
    }

    private static Map<String, Double> checked(Map<String, Double> given, Predicate<String> known, String mistake) {
        if (given == null) {
            return Map.of();
        }
        given.forEach((code, value) -> {
            if (!DEFAULT.equals(code) && !known.test(code)) {
                throw new IllegalStateException("The file of picture thresholds names " + mistake + ": " + code);
            }
            if (value == null || !(value > 0 && value < 1)) {
                throw new IllegalStateException("The picture threshold of " + code + " is not between 0 and 1.");
            }
        });
        return Map.copyOf(given);
    }

    /** The score from which this object or character is reported. */
    public double object(String code) {
        return objects.getOrDefault(code, other);
    }

    /** The likeness (0 to 1) from which the logo of this serial number is reported. */
    public double logo(String serial) {
        return logos.getOrDefault(serial, otherLogo);
    }
}
