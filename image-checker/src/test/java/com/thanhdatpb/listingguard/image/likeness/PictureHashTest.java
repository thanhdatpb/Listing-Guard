package com.thanhdatpb.listingguard.image.likeness;

import static org.assertj.core.api.Assertions.assertThat;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

/** ADR-119: what the hash of a picture stands, on invented designs drawn here. {@code -Dlikeness.designs=300} measures more of them and prints the table. */
class PictureHashTest {

    /** The distance the application starts with ({@code listing-guard.workspace.takedowns.near-distance}). */
    private static final int NEAR = 8;

    private record Measured(PictureHash own, Map<String, Integer> copies) {
    }

    private static PictureHash hash(byte[] image) {
        PictureHash.Reading reading = PictureHash.of(image);
        assertThat(reading.status()).isEqualTo(PictureHash.Status.DONE);
        return reading.hash();
    }

    @Test
    void theSameBytesHaveTheSameHashAndTheMirroredPictureIsTheOtherHalf() {
        byte[] image = DrawnDesigns.png(DrawnDesigns.design(5));
        PictureHash hash = hash(image);
        assertThat(hash(image)).isEqualTo(hash);
        assertThat(hash.distance(hash)).isZero();
        assertThat(new PictureHash(hash.mirrored(), hash.hash()).distance(hash)).as("a mirrored copy").isZero();
    }

    @Test
    void aPictureOfOneColourHasNoHashAndWhatIsNoPictureFails() {
        BufferedImage blank = new BufferedImage(60, 40, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = blank.createGraphics();
        g.setColor(Color.ORANGE);
        g.fillRect(0, 0, 60, 40);
        g.dispose();
        assertThat(PictureHash.of(DrawnDesigns.png(blank))).isEqualTo(new PictureHash.Reading(PictureHash.Status.EMPTY, null));
        assertThat(PictureHash.of(DrawnDesigns.png(new BufferedImage(60, 40, BufferedImage.TYPE_INT_ARGB))).status()).isEqualTo(PictureHash.Status.EMPTY);
        assertThat(PictureHash.of("not a picture".getBytes(java.nio.charset.StandardCharsets.UTF_8)).status()).isEqualTo(PictureHash.Status.FAILED);
        assertThat(PictureHash.of(new byte[0]).status()).isEqualTo(PictureHash.Status.FAILED);
        assertThat(PictureHash.of(null).status()).isEqualTo(PictureHash.Status.FAILED);
        assertThat(hash(DrawnDesigns.png(tiny()))).as("two dark pixels are enough").isNotNull();
    }

    private static BufferedImage tiny() {
        BufferedImage image = new BufferedImage(3, 1, BufferedImage.TYPE_INT_RGB);
        image.setRGB(0, 0, 0xffffff);
        image.setRGB(2, 0, 0xffffff);
        return image;
    }

    @Test
    void copiesAreNearAndOtherDesignsAreNot() {
        int count = Integer.getInteger("likeness.designs", 60);
        List<Measured> all = IntStream.rangeClosed(1, count).parallel().mapToObj(seed -> {
            BufferedImage design = DrawnDesigns.design(seed);
            PictureHash own = PictureHash.ofDecoded(design).orElseThrow();
            Map<String, Integer> distances = new LinkedHashMap<>();
            DrawnDesigns.copies(design).forEach((name, copy) -> distances.put(name, PictureHash.ofDecoded(copy.apply(design)).map(own::distance).orElse(64)));
            return new Measured(own, distances);
        }).toList();

        Map<String, int[]> copies = new LinkedHashMap<>();
        all.stream().flatMap(measured -> measured.copies().keySet().stream()).distinct()
                .forEach(name -> copies.put(name, all.stream().filter(measured -> measured.copies().containsKey(name)).mapToInt(measured -> measured.copies().get(name)).sorted().toArray()));
        int[] others = IntStream.range(0, count).flatMap(i -> IntStream.range(i + 1, count).map(j -> all.get(i).own().distance(all.get(j).own()))).sorted().toArray();
        if (System.getProperty("likeness.designs") != null) {
            print(count, copies, others);
        }

        copies.forEach((name, distances) -> assertThat(missed(distances, NEAR)).as(name).isLessThanOrEqualTo(name.startsWith("one tint") ? 0.35 : 0.2));
        assertThat(copies.get("mirrored")[copies.get("mirrored").length - 1]).isLessThanOrEqualTo(NEAR);
        assertThat(1 - missed(others, NEAR)).as("other designs called near").isLessThan(0.002);
    }

    /** The share of distances above {@code near}. */
    private static double missed(int[] distances, int near) {
        return Arrays.stream(distances).filter(distance -> distance > near).count() / (double) distances.length;
    }

    private static void print(int count, Map<String, int[]> copies, int[] others) {
        System.out.println("likeness: " + count + " designs, share of copies missed at a distance of 6, 8, 10, 12, 14");
        copies.forEach((name, distances) -> System.out.printf("likeness: %-36s median %2d  %s%n", name, distances[distances.length / 2],
                IntStream.of(6, 8, 10, 12, 14).mapToObj(near -> "%5.1f%%".formatted(100 * missed(distances, near))).toList()));
        System.out.println("likeness: pairs of other designs, " + others.length + ", called near at 6, 8, 10, 12, 14: "
                + IntStream.of(6, 8, 10, 12, 14).mapToObj(near -> Long.toString(Arrays.stream(others).filter(distance -> distance <= near).count())).toList());
    }
}
