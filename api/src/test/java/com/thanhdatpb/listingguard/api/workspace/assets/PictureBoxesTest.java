package com.thanhdatpb.listingguard.api.workspace.assets;

import static org.assertj.core.api.Assertions.assertThat;

import com.thanhdatpb.listingguard.image.ocr.ImageText.Box;
import java.util.List;
import org.junit.jupiter.api.Test;

class PictureBoxesTest {

    @Test
    void whatIsKeptIsWhatWasRead() {
        List<Box> boxes = List.of(new Box(10, 20, 300, 60), new Box(-1, 70, 0, 71));

        assertThat(PictureBoxes.json(boxes)).isEqualTo("[[10,20,300,60],[-1,70,0,71]]");
        assertThat(PictureBoxes.of(PictureBoxes.json(boxes))).isEqualTo(boxes);
        assertThat(PictureBoxes.of(PictureBoxes.json(List.of()))).isEmpty();
    }

    @Test
    void aPictureReadBeforePlacesWereKeptHasNone() {
        assertThat(PictureBoxes.json(null)).isNull();
        assertThat(PictureBoxes.of(null)).isNull();
    }

    @Test
    void aValueThatIsNoListOfPlacesIsNone() {
        for (String odd : new String[] {"", "{}", "[[1,2,3]]", "[null]", "[[1,2,3,4],[1,2]]", "[[\"a\",1,2,3]]", "null"}) {
            assertThat(PictureBoxes.of(odd)).as(odd).isNull();
        }
    }
}
