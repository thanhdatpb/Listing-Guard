package com.thanhdatpb.listingguard.image.look;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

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
 * @param fromOperator false while the starting values are used; those were never measured on real designs
 */
public record PictureThresholds(Map<String, Double> objects, double other, boolean fromOperator) {

    /** Where every object starts. Not measured on real designs. */
    static final double STARTING = 0.10;

    private static final String DEFAULT = "default";

    private record Raw(Map<String, Double> objects) {
    }

    public static PictureThresholds starting() {
        return new PictureThresholds(Map.of(), STARTING, false);
    }

    /** The operator's file. A code that is not in the list, or a value that is not between 0 and 1, is a mistake and stops the start. */
    public static PictureThresholds read(Path file, DesignObjects list) {
        Raw raw;
        try {
            raw = new ObjectMapper(new YAMLFactory()).readValue(Files.readAllBytes(file), Raw.class);
        } catch (IOException e) {
            throw new IllegalStateException("The file of picture thresholds could not be read (" + e.getClass().getSimpleName() + ").");
        }
        Map<String, Double> given = raw == null || raw.objects() == null ? Map.of() : raw.objects();
        given.forEach((code, value) -> {
            if (!DEFAULT.equals(code) && list.object(code).isEmpty()) {
                throw new IllegalStateException("The file of picture thresholds names an object that is not in " + list.version() + ": " + code);
            }
            if (value == null || !(value > 0 && value < 1)) {
                throw new IllegalStateException("The picture threshold of " + code + " is not between 0 and 1.");
            }
        });
        return new PictureThresholds(Map.copyOf(given), given.getOrDefault(DEFAULT, STARTING), true);
    }

    /** The score from which this object or character is reported. */
    public double object(String code) {
        return objects.getOrDefault(code, other);
    }
}
