package com.thanhdatpb.listingguard.api.workspace.assets;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.thanhdatpb.listingguard.image.ocr.ImageText;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;

/** The places of the lines read from a picture as the column {@code ocr_boxes} keeps them (ADR-123, V114): {@code [[left,top,right,bottom],...]}. */
public final class PictureBoxes {

    private static final ObjectMapper JSON = new ObjectMapper();

    private PictureBoxes() {
    }

    /** What the column keeps; null for a picture that was not read. */
    public static String json(List<ImageText.Box> boxes) {
        return boxes == null ? null : boxes.stream().map(box -> "[" + box.left() + "," + box.top() + "," + box.right() + "," + box.bottom() + "]")
                .collect(Collectors.joining(",", "[", "]"));
    }

    /** The places the column keeps, one for each line of the text; null when it keeps none, and for a value that is no such list. */
    public static List<ImageText.Box> of(String json) {
        if (json == null) {
            return null;
        }
        try {
            int[][] boxes = JSON.readValue(json, int[][].class);
            return boxes != null && Arrays.stream(boxes).allMatch(box -> box != null && box.length == 4)
                    ? Arrays.stream(boxes).map(box -> new ImageText.Box(box[0], box[1], box[2], box[3])).toList() : null;
        } catch (JsonProcessingException e) {
            return null;
        }
    }
}
