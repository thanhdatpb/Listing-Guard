package com.thanhdatpb.listingguard.image.likeness;

import com.thanhdatpb.listingguard.image.upload.UploadedImage;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.Arrays;
import java.util.Iterator;
import java.util.Optional;
import javax.imageio.ImageIO;
import javax.imageio.ImageReadParam;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import javax.imageio.stream.MemoryCacheImageInputStream;

/**
 * What a picture looks like in 64 bits, and the same picture mirrored (ADR-119): copies that were resized, saved again, recoloured or cropped a little differ in
 * few bits, other designs in many. No model and no network; the same bytes always give the same hash.
 *
 * <p>Each pixel counts by how far its colour is from the ground (the colour of the corners), so that dark ink on white and white ink on dark are the same design.
 * The empty border is left out, the rest is averaged to 32 by 32 cells, and the bits say which of the 64 lowest frequencies of it lie above their median.
 */
public record PictureHash(long hash, long mirrored) {

    /** Hashes of two versions are never compared. A change of anything below is a new version. */
    public static final String VERSION = "ground-dct64-1";

    /** Why a picture has no hash: it cannot be decoded, or nothing on it stands out from the ground. */
    public enum Status {
        DONE, EMPTY, FAILED
    }

    /** {@code hash} is null unless the status is DONE. */
    public record Reading(Status status, PictureHash hash) {
    }

    private static final int CELLS = 32;
    private static final int LOW = 8;
    /** The picture is read at about this many pixels on its shorter side, so a picture of 25 megapixels needs little memory. */
    private static final int READ = 512;
    /** How far from the ground a pixel is ink, of the 441 between black and white; the noise of a JPEG stays below it. */
    private static final double INK = 40;
    /** The weight of a pixel rises fast and then levels off: ink of any colour counts nearly the same. */
    private static final double SOFT = 60;
    private static final double[][] COSINES = cosines();

    /** The hash of a PNG or JPEG within the limits of a kept picture. */
    public static Reading of(byte[] image) {
        if (UploadedImage.inspect(image).isEmpty()) {
            return new Reading(Status.FAILED, null);
        }
        BufferedImage read;
        try {
            read = decode(image);
        } catch (IOException | RuntimeException e) {
            return new Reading(Status.FAILED, null);
        }
        return ofDecoded(read).map(hash -> new Reading(Status.DONE, hash)).orElseGet(() -> new Reading(Status.EMPTY, null));
    }

    /** In how many bits this picture differs from the other one, or from the other one mirrored, whichever is less: 0 to 64. */
    public int distance(PictureHash other) {
        return Math.min(Long.bitCount(hash ^ other.hash), Long.bitCount(hash ^ other.mirrored));
    }

    private static BufferedImage decode(byte[] image) throws IOException {
        try (ImageInputStream stream = new MemoryCacheImageInputStream(new ByteArrayInputStream(image))) {
            Iterator<ImageReader> readers = ImageIO.getImageReaders(stream);
            if (!readers.hasNext()) {
                throw new IOException("no reader");
            }
            ImageReader reader = readers.next();
            try {
                reader.setInput(stream, true, true);
                int step = Math.max(1, Math.min(reader.getWidth(0), reader.getHeight(0)) / READ);
                ImageReadParam every = reader.getDefaultReadParam();
                every.setSourceSubsampling(step, step, 0, 0);
                return reader.read(0, every);
            } finally {
                reader.dispose();
            }
        }
    }

    static Optional<PictureHash> ofDecoded(BufferedImage image) {
        int width = image.getWidth();
        int height = image.getHeight();
        int[] pixels = image.getRGB(0, 0, width, height, null, 0, width);
        if (image.getColorModel().hasAlpha()) {
            flatten(pixels);
        }
        int[] corners = {pixels[0], pixels[width - 1], pixels[(height - 1) * width], pixels[height * width - 1]};
        double red = ground(corners, 16);
        double green = ground(corners, 8);
        double blue = ground(corners, 0);
        double[] weights = new double[pixels.length];
        int left = width;
        int right = -1;
        int top = height;
        int bottom = -1;
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                int pixel = pixels[y * width + x];
                double far = Math.sqrt(square((pixel >> 16 & 255) - red) + square((pixel >> 8 & 255) - green) + square((pixel & 255) - blue));
                weights[y * width + x] = far / (far + SOFT);
                if (far > INK) {
                    left = Math.min(left, x);
                    right = Math.max(right, x);
                    top = Math.min(top, y);
                    bottom = y;
                }
            }
        }
        if (right < 0) {
            return Optional.empty();
        }
        double[] cells = cells(weights, width, left, top, right + 1, bottom + 1);
        double[] turned = new double[cells.length];
        for (int y = 0; y < CELLS; y++) {
            for (int x = 0; x < CELLS; x++) {
                turned[y * CELLS + x] = cells[y * CELLS + CELLS - 1 - x];
            }
        }
        return Optional.of(new PictureHash(bits(cells), bits(turned)));
    }

    /** A transparent picture is put on white, or on black when its ink is light, as it is when it is saved without transparency or printed. */
    private static void flatten(int[] pixels) {
        double ink = 0;
        double cover = 0;
        for (int pixel : pixels) {
            int alpha = pixel >>> 24;
            ink += alpha * (0.299 * (pixel >> 16 & 255) + 0.587 * (pixel >> 8 & 255) + 0.114 * (pixel & 255));
            cover += alpha;
        }
        int under = cover > 0 && ink / cover > 150 ? 0 : 255;
        for (int i = 0; i < pixels.length; i++) {
            int alpha = pixels[i] >>> 24;
            pixels[i] = over(pixels[i] >> 16 & 255, alpha, under) << 16 | over(pixels[i] >> 8 & 255, alpha, under) << 8 | over(pixels[i] & 255, alpha, under);
        }
    }

    private static int over(int value, int alpha, int under) {
        return (value * alpha + under * (255 - alpha)) / 255;
    }

    /** The middle of the four corners in one channel, so that one corner with ink in it changes nothing. */
    private static double ground(int[] corners, int shift) {
        int[] values = Arrays.stream(corners).map(corner -> corner >> shift & 255).sorted().toArray();
        return (values[1] + values[2]) / 2.0;
    }

    private static double square(double value) {
        return value * value;
    }

    /** The mean weight of 32 by 32 cells of the part with ink; a part smaller than that repeats its pixels. */
    private static double[] cells(double[] weights, int width, int left, int top, int right, int bottom) {
        double[] cells = new double[CELLS * CELLS];
        for (int row = 0; row < CELLS; row++) {
            int fromY = top + row * (bottom - top) / CELLS;
            int toY = Math.max(fromY + 1, top + (row + 1) * (bottom - top) / CELLS);
            for (int column = 0; column < CELLS; column++) {
                int fromX = left + column * (right - left) / CELLS;
                int toX = Math.max(fromX + 1, left + (column + 1) * (right - left) / CELLS);
                double sum = 0;
                for (int y = fromY; y < toY; y++) {
                    for (int x = fromX; x < toX; x++) {
                        sum += weights[y * width + x];
                    }
                }
                cells[row * CELLS + column] = sum / ((toY - fromY) * (toX - fromX));
            }
        }
        return cells;
    }

    /** One bit for each of the 8 by 8 lowest frequencies; the constant one, which only says how much ink there is, gives its place to the next of its row. */
    private static long bits(double[] cells) {
        double[] frequencies = new double[LOW * LOW];
        for (int v = 0; v < LOW; v++) {
            for (int u = 0; u < LOW; u++) {
                double[] across = COSINES[u == 0 && v == 0 ? LOW : u];
                double sum = 0;
                for (int y = 0; y < CELLS; y++) {
                    for (int x = 0; x < CELLS; x++) {
                        sum += cells[y * CELLS + x] * across[x] * COSINES[v][y];
                    }
                }
                frequencies[v * LOW + u] = sum;
            }
        }
        double[] sorted = frequencies.clone();
        Arrays.sort(sorted);
        double median = (sorted[LOW * LOW / 2 - 1] + sorted[LOW * LOW / 2]) / 2;
        long bits = 0;
        for (double frequency : frequencies) {
            bits = bits << 1 | (frequency > median ? 1 : 0);
        }
        return bits;
    }

    private static double[][] cosines() {
        double[][] cosines = new double[LOW + 1][CELLS];
        for (int frequency = 0; frequency <= LOW; frequency++) {
            for (int cell = 0; cell < CELLS; cell++) {
                cosines[frequency][cell] = Math.cos((2 * cell + 1) * frequency * Math.PI / (2 * CELLS));
            }
        }
        return cosines;
    }
}
