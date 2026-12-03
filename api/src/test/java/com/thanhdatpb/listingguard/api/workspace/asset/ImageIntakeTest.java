package com.thanhdatpb.listingguard.api.workspace.asset;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.thanhdatpb.listingguard.api.workspace.asset.AssetModels.AssetException;
import com.thanhdatpb.listingguard.api.workspace.asset.AssetModels.Inspected;
import com.thanhdatpb.listingguard.api.workspace.asset.AssetModels.Problem;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import org.junit.jupiter.api.Test;

/** What the image check accepts and refuses (ADR-081 §1.4): the type comes from the content, the size and the pixels are limited before anything is decoded. */
class ImageIntakeTest {

    private final ImageIntake intake = new ImageIntake(64 * 1024, 25_000_000, 2);

    private Problem refused(byte[] bytes) {
        return org.junit.jupiter.api.Assertions.assertThrows(AssetException.class, () -> intake.inspect(bytes)).problem();
    }

    @Test
    void aPngAJpegAndAWebpAreAcceptedByWhatTheyContain() {
        Inspected png = intake.inspect(TestImages.png(40, 30));
        assertThat(png.mime()).isEqualTo("image/png");
        assertThat(png.width()).isEqualTo(40);
        assertThat(png.height()).isEqualTo(30);
        assertThat(png.sha256()).hasSize(64).matches("[0-9a-f]+");
        Inspected jpeg = intake.inspect(TestImages.jpeg(64, 48));
        assertThat(jpeg.mime()).isEqualTo("image/jpeg");
        assertThat(jpeg.width()).isEqualTo(64);
        assertThat(jpeg.height()).isEqualTo(48);
        Inspected webp = intake.inspect(TestImages.webp(300, 200));
        assertThat(webp.mime()).isEqualTo("image/webp");
        assertThat(webp.width()).isEqualTo(300);
        assertThat(webp.height()).isEqualTo(200);
        Inspected extended = intake.inspect(TestImages.webpExtended(1000, 500, 0));
        assertThat(extended.width()).isEqualTo(1000);
        assertThat(extended.height()).isEqualTo(500);
    }

    @Test
    void theHashIsOfTheBytesThatAreStored() {
        byte[] bytes = TestImages.png(8, 8);
        assertThat(intake.inspect(bytes).sha256()).isEqualTo(ImageIntake.sha256(bytes));
        assertThat(intake.inspect(bytes).bytes()).isEqualTo(bytes.length);
    }

    @Test
    void otherFormatsAreRefusedWhateverTheyAreNamed() {
        assertThat(refused("GIF89a\u0001\u0000\u0001\u0000".getBytes(StandardCharsets.ISO_8859_1))).isEqualTo(Problem.UNSUPPORTED);
        assertThat(refused("BM".concat("x".repeat(60)).getBytes(StandardCharsets.ISO_8859_1))).isEqualTo(Problem.UNSUPPORTED);
        assertThat(refused("<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"1\" height=\"1\"><script>alert(1)</script></svg>".getBytes(StandardCharsets.UTF_8)))
                .isEqualTo(Problem.UNSUPPORTED);
        assertThat(refused("<html><body>not a picture</body></html>".getBytes(StandardCharsets.UTF_8))).isEqualTo(Problem.UNSUPPORTED);
        assertThat(refused("%PDF-1.7\n%".concat("x".repeat(40)).getBytes(StandardCharsets.ISO_8859_1))).isEqualTo(Problem.UNSUPPORTED);
        assertThat(refused(new byte[] {'P', 'K', 3, 4, 0, 0, 0, 0, 0, 0, 0, 0})).isEqualTo(Problem.UNSUPPORTED);
        assertThat(refused("just text that says it is image.png".getBytes(StandardCharsets.UTF_8))).isEqualTo(Problem.UNSUPPORTED);
    }

    @Test
    void aFileThatOnlyStartsLikeAnImageIsRefusedAfterTheDecode() {
        byte[] png = TestImages.png(64, 64);
        // the signature and then nothing a decoder can use
        byte[] dressed = Arrays.copyOf(png, 8);
        assertThat(refused(dressed)).isEqualTo(Problem.CORRUPT);
        byte[] dressedWithText = TestImages.concat(Arrays.copyOf(png, 8), "this is a script, not an image".getBytes(StandardCharsets.UTF_8));
        assertThat(refused(dressedWithText)).isEqualTo(Problem.CORRUPT);
        // a truncated file
        assertThat(refused(Arrays.copyOf(png, png.length / 2))).isEqualTo(Problem.CORRUPT);
        byte[] jpeg = TestImages.jpeg(64, 64);
        assertThat(refused(Arrays.copyOf(jpeg, 3))).isEqualTo(Problem.CORRUPT);
        assertThat(refused(Arrays.copyOf(jpeg, jpeg.length / 2))).isEqualTo(Problem.CORRUPT);
        // the JPEG signature in front of PNG data does not make a JPEG
        assertThat(refused(TestImages.concat(new byte[] {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF}, png))).isEqualTo(Problem.CORRUPT);
    }

    @Test
    void aLargeFileIsRefusedBeforeItIsDecodedAndOnlyOneByteTooManyIsRead() {
        byte[] big = new byte[64 * 1024 + 1];
        assertThat(refused(big)).isEqualTo(Problem.TOO_LARGE);
        assertThatThrownBy(() -> intake.read(new ByteArrayInputStream(big))).isInstanceOfSatisfying(AssetException.class,
                e -> assertThat(e.problem()).isEqualTo(Problem.TOO_LARGE));
        assertThat(intake.read(new ByteArrayInputStream(new byte[64 * 1024]))).hasSize(64 * 1024);
        assertThatThrownBy(() -> intake.read(new ByteArrayInputStream(new byte[0]))).isInstanceOfSatisfying(AssetException.class,
                e -> assertThat(e.problem()).isEqualTo(Problem.EMPTY));
        assertThat(refused(new byte[0])).isEqualTo(Problem.EMPTY);
    }

    @Test
    void theNumberOfPixelsIsLimitedFromTheHeaderBeforeAnyDecoding() {
        byte[] claims = TestImages.pngClaiming(TestImages.png(8, 8), 20_000, 20_000);
        long started = System.nanoTime();
        assertThat(refused(claims)).isEqualTo(Problem.TOO_MANY_PIXELS);
        assertThat((System.nanoTime() - started) / 1_000_000).as("milliseconds to refuse 400 megapixels").isLessThan(2_000);
        // exactly at the limit is fine for the header; one pixel more is not (a WebP header says its size without a decode)
        ImageIntake tight = new ImageIntake(1024 * 1024, 300 * 200, 1);
        assertThat(tight.inspect(TestImages.webp(300, 200)).width()).isEqualTo(300);
        assertThatThrownBy(() -> tight.inspect(TestImages.webp(301, 200))).isInstanceOfSatisfying(AssetException.class,
                e -> assertThat(e.problem()).isEqualTo(Problem.TOO_MANY_PIXELS));
        assertThatThrownBy(() -> tight.inspect(TestImages.png(301, 200))).isInstanceOfSatisfying(AssetException.class,
                e -> assertThat(e.problem()).isEqualTo(Problem.TOO_MANY_PIXELS));
    }

    @Test
    void aWebpIsParsedToItsLastByte() {
        byte[] good = TestImages.webp(10, 10);
        // an animation, a size that does not fit the file, a chunk that runs past the end, bytes after the last chunk
        assertThat(refused(TestImages.webpExtended(10, 10, 0x02))).isEqualTo(Problem.CORRUPT);
        byte[] wrongSize = good.clone();
        wrongSize[4] = (byte) (wrongSize[4] + 4);
        assertThat(refused(wrongSize)).isEqualTo(Problem.CORRUPT);
        assertThat(refused(Arrays.copyOf(good, good.length - 3))).isEqualTo(Problem.CORRUPT);
        assertThat(refused(TestImages.riff(new byte[0]))).isEqualTo(Problem.CORRUPT);
        assertThat(refused(TestImages.riff(TestImages.chunkOf("EXIF", new byte[] {1, 2, 3, 4})))).isEqualTo(Problem.CORRUPT);
        byte[] trailing = TestImages.riff(TestImages.concat(TestImages.chunkOf("VP8L", Arrays.copyOfRange(good, 20, 25)), new byte[] {1, 2, 3}));
        assertThat(refused(trailing)).isEqualTo(Problem.CORRUPT);
        // a lossless header whose signature byte is wrong
        byte[] badSignature = good.clone();
        badSignature[20] = 0x00;
        assertThat(refused(badSignature)).isEqualTo(Problem.CORRUPT);
    }
}
