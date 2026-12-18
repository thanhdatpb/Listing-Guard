package com.thanhdatpb.listingguard.image.provenance;

import static com.thanhdatpb.listingguard.image.provenance.SyntheticImages.*;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

class AiProvenanceReaderTest {

    private static final String TAG = AiProvenance.SYNTHETIC_PERFORMER;

    private static List<byte[]> withXmp(String xmp) {
        return List.of(jpeg(xmpSegment(xmp)), png(xmpChunk(xmp, false)), png(xmpChunk(xmp, true)), webp(riff("XMP ", utf8(xmp))));
    }

    @Test
    void readsKeywordsFromEveryFormat() {
        for (byte[] image : withXmp(xmp(null, "mug", TAG))) {
            AiProvenance read = AiProvenanceReader.read(image);
            assertThat(read.subjects()).containsExactly("mug", TAG);
            assertThat(read.hasKeyword(TAG)).isTrue();
            assertThat(read.declaresAiSource()).isFalse();
            assertThat(read.c2paPresent()).isFalse();
        }
    }

    @Test
    void saysWhenTheKeywordIsMissing() {
        for (byte[] image : withXmp(xmp(null, "mug"))) {
            assertThat(AiProvenanceReader.read(image).hasKeyword(TAG)).isFalse();
        }
        assertThat(AiProvenanceReader.read(jpeg())).isEqualTo(AiProvenance.NONE);
        assertThat(AiProvenanceReader.read(png())).isEqualTo(AiProvenance.NONE);
    }

    @Test
    void readsTheDigitalSourceType() {
        for (byte[] image : withXmp(xmp(TRAINED))) {
            assertThat(AiProvenanceReader.read(image).digitalSourceType()).isEqualTo("trainedAlgorithmicMedia");
            assertThat(AiProvenanceReader.read(image).declaresAiSource()).isTrue();
        }
        assertThat(AiProvenanceReader.read(jpeg(xmpSegment(xmp("compositeWithTrainedAlgorithmicMedia")))).declaresAiSource()).isTrue();
        assertThat(AiProvenanceReader.read(jpeg(xmpSegment(xmp("digitalCapture")))).declaresAiSource()).isFalse();
    }

    @Test
    void notesAC2paManifest() {
        assertThat(AiProvenanceReader.read(jpeg(app(0xeb, utf8("JP\0\1\0\0\0\1\0\0\0 jumb\0\0\0\36jumdc2pa")))).c2paPresent()).isTrue();
        assertThat(AiProvenanceReader.read(png(chunk("caBX", utf8("x")))).c2paPresent()).isTrue();
        assertThat(AiProvenanceReader.read(webp(riff("C2PA", utf8("x")))).c2paPresent()).isTrue();
    }

    @Test
    void joinsExtendedXmp() {
        byte[] all = utf8(xmp(TRAINED, TAG));
        int half = all.length / 2;
        byte[] image = jpeg(extendedSegment(Arrays.copyOfRange(all, half, all.length), all.length, half),
                extendedSegment(Arrays.copyOfRange(all, 0, half), all.length, 0));
        AiProvenance read = AiProvenanceReader.read(image);
        assertThat(read.hasKeyword(TAG)).isTrue();
        assertThat(read.declaresAiSource()).isTrue();
    }

    @Test
    void neverThrowsOnBrokenBytes() {
        for (byte[] image : withXmp("<x:xmpmeta><not closed")) {
            assertThat(AiProvenanceReader.read(image)).isEqualTo(AiProvenance.NONE);
        }
        byte[] good = png(xmpChunk(xmp(null, TAG), true));
        for (int length = 0; length < good.length; length++) {
            AiProvenanceReader.read(Arrays.copyOf(good, length));
        }
        AiProvenanceReader.read(null);
        AiProvenanceReader.read(new byte[] {(byte) 0xff, (byte) 0xd8, (byte) 0xff, (byte) 0xe1, (byte) 0xff, (byte) 0xff});
    }

    @Test
    void refusesADtdAndItsEntities() {
        String xxe = "<!DOCTYPE x [<!ENTITY secret SYSTEM \"file:///etc/passwd\">]>"
                + "<dc:subject xmlns:dc=\"http://purl.org/dc/elements/1.1/\">&secret;</dc:subject>";
        assertThat(AiProvenanceReader.read(jpeg(xmpSegment(xxe))).subjects()).isEmpty();
    }

    @Test
    void doesNotReadAnOversizedPacket() {
        String huge = xmp(null, TAG) + " ".repeat(AiProvenanceReader.MAX_XMP_BYTES);
        assertThat(AiProvenanceReader.read(png(xmpChunk(huge, false))).subjects()).isEmpty();
        // a small compressed chunk that inflates past the limit
        assertThat(AiProvenanceReader.read(png(xmpChunk(huge, true))).subjects()).isEmpty();
        assertThat(AiProvenanceReader.read(webp(riff("XMP ", utf8(huge)))).subjects()).isEmpty();
    }
}
