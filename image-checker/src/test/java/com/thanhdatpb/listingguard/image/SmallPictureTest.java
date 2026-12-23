package com.thanhdatpb.listingguard.image;

import static org.assertj.core.api.Assertions.assertThat;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;

/** ADR-123: the small copy of a design for the list. Every picture is drawn here. */
class SmallPictureTest {

    /** The left half red and the right half blue; {@code type} decides whether the rest is see-through. */
    private static BufferedImage halves(int width, int height, int type) {
        BufferedImage image = new BufferedImage(width, height, type);
        Graphics2D graphics = image.createGraphics();
        graphics.setColor(Color.RED);
        graphics.fillRect(0, 0, width / 2, height);
        graphics.setColor(Color.BLUE);
        graphics.fillRect(width / 2, 0, width - width / 2, height);
        graphics.dispose();
        return image;
    }

    private static byte[] encoded(BufferedImage image, String format) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(image, format, out);
        return out.toByteArray();
    }

    private static BufferedImage read(byte[] bytes) throws IOException {
        return ImageIO.read(new ByteArrayInputStream(bytes));
    }

    /** A JPEG that says in its Exif data that it was taken with the camera turned. */
    private static byte[] turned(byte[] jpeg, int orientation) {
        ByteBuffer exif = ByteBuffer.allocate(36);
        exif.put((byte) 0xff).put((byte) 0xe1).putShort((short) 34).put(new byte[] {'E', 'x', 'i', 'f', 0, 0, 'M', 'M'}).putShort((short) 42).putInt(8)
                .putShort((short) 1).putShort((short) 0x0112).putShort((short) 3).putInt(1).putShort((short) orientation).putShort((short) 0).putInt(0);
        return ByteBuffer.allocate(jpeg.length + 36).put(jpeg, 0, 2).put(exif.array()).put(jpeg, 2, jpeg.length - 2).array();
    }

    @Test
    void aLargePictureIsMadeSmallAndKeepsItsShapeAndColours() throws IOException {
        byte[] small = SmallPicture.of(encoded(halves(3000, 1500, BufferedImage.TYPE_INT_RGB), "png"), 320).orElseThrow();

        assertThat(SmallPicture.mime(small)).isEqualTo("image/jpeg");
        BufferedImage image = read(small);
        assertThat(image.getWidth()).isEqualTo(320);
        assertThat(image.getHeight()).isEqualTo(160);
        assertThat(new Color(image.getRGB(40, 80)).getRed()).isGreaterThan(200);
        assertThat(new Color(image.getRGB(280, 80)).getBlue()).isGreaterThan(200);
        assertThat(small.length).isLessThan(40_000);
    }

    @Test
    void aSeeThroughDesignStaysSeeThroughAndASmallPictureKeepsItsSize() throws IOException {
        BufferedImage ink = new BufferedImage(200, 100, BufferedImage.TYPE_INT_ARGB);
        Graphics2D graphics = ink.createGraphics();
        graphics.setColor(Color.WHITE);
        graphics.fillRect(50, 25, 100, 50);
        graphics.dispose();
        byte[] small = SmallPicture.of(encoded(ink, "png"), 320).orElseThrow();

        assertThat(SmallPicture.mime(small)).isEqualTo("image/png");
        BufferedImage image = read(small);
        assertThat(image.getWidth()).isEqualTo(200);
        assertThat(image.getRGB(5, 5) >>> 24).isZero();
        assertThat(image.getRGB(100, 50)).isEqualTo(Color.WHITE.getRGB());
        assertThat(SmallPicture.mime(SmallPicture.of(encoded(halves(60, 40, BufferedImage.TYPE_INT_ARGB), "png"), 320).orElseThrow()))
                .as("nothing is see-through after all").isEqualTo("image/jpeg");
    }

    @Test
    void aTurnedPhotoIsUpright() throws IOException {
        byte[] photo = turned(encoded(halves(400, 200, BufferedImage.TYPE_INT_RGB), "jpg"), 6);
        BufferedImage image = read(SmallPicture.of(photo, 100).orElseThrow());

        assertThat(image.getWidth()).isEqualTo(50);
        assertThat(image.getHeight()).isEqualTo(100);
        assertThat(new Color(image.getRGB(25, 15)).getRed()).as("the left side is on top now").isGreaterThan(200);
        assertThat(new Color(image.getRGB(25, 85)).getBlue()).isGreaterThan(200);
    }

    @Test
    void whatIsNoPictureHasNoCopy() {
        assertThat(SmallPicture.of(new byte[] {1, 2, 3}, 320)).isEmpty();
        assertThat(SmallPicture.of(new byte[0], 320)).isEmpty();
        assertThat(SmallPicture.of(null, 320)).isEmpty();
    }
}
