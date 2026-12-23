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

    /** ADR-123: one box for each kept line, in the order of the text, also when a line is left out or cut. */
    @Test
    void everyKeptLineKeepsItsPlace() {
        ImageText.Assembled text = ImageText.assemble(reading(false, line("below", 0.9, 5, 90), line("  ", 0.9, 0, 50), line("above", 0.3, 7, 10)));

        assertThat(text.text().lines()).hasSize(2);
        assertThat(text.boxes()).containsExactly(new ImageText.Box(7, 10, 107, 30), new ImageText.Box(5, 90, 105, 110));
        ImageText.Assembled cut = ImageText.assemble(reading(false, line("a".repeat(9_000), 0.9, 0, 0), line("b".repeat(9_000), 0.9, 0, 50), line("left out", 0.9, 0, 99)));
        assertThat(cut.boxes()).hasSize(2).hasSameSizeAs(ImageText.lines(cut.text()));
        assertThat(ImageText.assemble(OcrReading.without(OcrReading.Status.REFUSED)).boxes()).isNull();
    }

    @Test
    void aFindIsShownOnItsLinesAndOnEveryLineWithTheSameWords() {
        String kept = "QUILT NIGHT\n⁇ ZORVAX\nQUILL CLUB\nzorvax-quill\nZORVAXQUILL\nQUILLED";
        List<ImageText.Box> boxes = List.of(box(0), box(1), box(2), box(3), box(4), box(5));
        String plain = ImageText.plain(kept);
        int at = plain.indexOf("ZORVAX");

        assertThat(ImageText.places(kept, boxes, new ImageText.Part(at, at + "ZORVAX\nQUILL".length()), "Zorvax Quill"))
                .as("the two lines of the part, the same words in one line and as one word").containsExactly(box(1), box(2), box(3), box(4));
        assertThat(ImageText.places(kept, boxes, null, "Zorvax Quill")).as("the words alone, for a check that kept no part")
                .containsExactly(box(1), box(2), box(3), box(4));
        assertThat(ImageText.places(kept, boxes, null, "Quill")).as("whole words only").containsExactly(box(2), box(3));
        assertThat(ImageText.places(kept, boxes, new ImageText.Part(0, 5), "Kwilt")).as("a mark that is only near: the part says where").containsExactly(box(0));
        assertThat(ImageText.places(kept, boxes, null, "Elsewhere")).isEmpty();
        assertThat(ImageText.places(kept, boxes, null, null)).isEmpty();
        assertThat(ImageText.places(kept, null, new ImageText.Part(0, 5), "Quilt")).as("an old reading has no places").isEmpty();
        assertThat(ImageText.places(kept, boxes.subList(0, 3), new ImageText.Part(0, 5), "Quilt")).as("places of another text are no places").isEmpty();
        assertThat(ImageText.places("Barça\nBARCA", List.of(box(0), box(1)), null, "Barca")).as("accents do not matter").containsExactly(box(0), box(1));
        String many = String.join("\n", java.util.Collections.nCopies(40, "LOVE"));
        assertThat(ImageText.places(many, java.util.Collections.nCopies(40, box(0)), null, "love")).as("not a mark on each of forty lines").hasSize(12);
        assertThat(ImageText.touched(many, java.util.Collections.nCopies(40, box(0)), null, "love")).as("but all of them are known to hold it").hasSize(40);
    }

    private static ImageText.Box box(int line) {
        return new ImageText.Box(0, line * 30, 100, line * 30 + 20);
    }

    @Test
    void aMarkWrittenAsOneWordOrLetterByLetterIsFoundInTheText() {
        String plain = "GO ZORVAXQUILL\nQ U I L L Y";

        assertThat(ImageText.glued(plain, "Zorvax Quill")).contains(new ImageText.Part(3, 14));
        assertThat(ImageText.glued(plain, "Quilly")).contains(new ImageText.Part(15, 26));
        assertThat(ImageText.glued(plain, "Zorvax")).isEmpty();
        assertThat(ImageText.glued(plain, " - ")).isEmpty();
    }

    @Test
    void wordsThatLostOrGainedSpacesAreComparedWithoutThem() {
        assertThat(ImageText.joinedForms("ZORVAXQUILL\nQ U I L L Y")).contains("zorvaxquill", "quilly");
        assertThat(ImageText.splits(ImageText.joinedForms("ZORVAXQUILL"))).contains("zorvax quill", "zorvaxquill");
        assertThat(ImageText.join("Zorvax-Quill!")).isEqualTo("zorvaxquill");
    }
}
