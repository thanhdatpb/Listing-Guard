package com.thanhdatpb.listingguard.image.ocr;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

/** ADR-104: how the lines of a reading are kept, and how words that lost their spaces are compared. All text is made up. */
class ImageTextTest {

    private static OcrReading.Line line(String text, double confidence, int left, int top) {
        return new OcrReading.Line(text, confidence, left, top, left + 100, top + 20);
    }

    private static OcrReading reading(boolean truncated, OcrReading.Line... lines) {
        return new OcrReading(lines.length == 0 ? OcrReading.Status.EMPTY : OcrReading.Status.DONE, "engine-1", List.of(lines), truncated);
    }

    @Test
    void linesGoTopToBottomThenLeftToRight() {
        ImageText.Assembled text = ImageText.assemble(reading(false, line("third", 0.9, 0, 100), line("second", 0.9, 200, 8),
                line("first", 0.9, 0, 12)));

        assertThat(text.status()).isEqualTo(ImageText.Status.DONE);
        assertThat(text.engine()).isEqualTo("engine-1");
        assertThat(text.text()).isEqualTo("first\nsecond\nthird");
    }

    @Test
    void anUnsureLineIsKeptAndMarked() {
        ImageText.Assembled text = ImageText.assemble(reading(false, line("sure", 0.9, 0, 0), line("maybe", 0.3, 0, 50)));

        assertThat(ImageText.lines(text.text())).containsExactly(new ImageText.Line("sure", false), new ImageText.Line("maybe", true));
        assertThat(ImageText.plain(text.text())).isEqualTo("sure\nmaybe");
    }

    @Test
    void noLineIsEmptyAndARefusedPictureIsFailed() {
        assertThat(ImageText.assemble(reading(false)).status()).isEqualTo(ImageText.Status.EMPTY);
        ImageText.Assembled refused = ImageText.assemble(OcrReading.without(OcrReading.Status.REFUSED));
        assertThat(refused.status()).isEqualTo(ImageText.Status.FAILED);
        assertThat(refused.text()).isNull();
    }

    @Test
    void textOverTheCapIsCutAndIncomplete() {
        String half = "a".repeat(6_000);
        ImageText.Assembled text = ImageText.assemble(reading(false, line(half, 0.9, 0, 0), line(half, 0.9, 0, 50)));

        assertThat(text.status()).isEqualTo(ImageText.Status.INCOMPLETE);
        assertThat(text.text()).hasSize(ImageText.MAX_CHARS);
    }

    @Test
    void anEngineThatLeftLinesOutIsIncomplete() {
        assertThat(ImageText.assemble(reading(true, line("some", 0.9, 0, 0))).status()).isEqualTo(ImageText.Status.INCOMPLETE);
    }

    @Test
    void wordsThatLostOrGainedSpacesAreComparedWithoutThem() {
        assertThat(ImageText.joinedForms("ZORVAXQUILL\nQ U I L L Y")).contains("zorvaxquill", "quilly");
        assertThat(ImageText.splits(ImageText.joinedForms("ZORVAXQUILL"))).contains("zorvax quill", "zorvaxquill");
        assertThat(ImageText.join("Zorvax-Quill!")).isEqualTo("zorvaxquill");
    }
}
