package com.thanhdatpb.listingguard.api.app.look;

import com.thanhdatpb.listingguard.image.ocr.ImageText;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.Collection;
import java.util.List;

/**
 * A numbered mark on a picture (ADR-123): where something to do about it stands, in pixels of the picture as a person sees it (a turned photo is upright).
 * {@code number} is the one the thing has in the list beside the picture, {@code level} FIX or WATCH, and {@code label} says what it is in words.
 */
@Schema(name = "PictureMark")
public record PictureMark(int number, String level, String label, int left, int top, int right, int bottom) {

    /** The marks of one thing; a box without an area is none. */
    public static List<PictureMark> of(int number, String level, String label, Collection<ImageText.Box> boxes) {
        return boxes.stream().filter(box -> box.right() > box.left() && box.bottom() > box.top())
                .map(box -> new PictureMark(number, level, label, box.left(), box.top(), box.right(), box.bottom())).toList();
    }
}
