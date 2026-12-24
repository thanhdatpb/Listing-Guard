package com.thanhdatpb.listingguard.api.workspace.audit;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditModels.StoredFinding;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditTypes.Level;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditTypes.Source;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** ADR-127: what is the same finding and what is another one, without a database. */
class FindingFingerprintsTest {

    private static final UUID LISTING = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final UUID PICTURE = UUID.fromString("00000000-0000-0000-0000-00000000000a");
    private final ObjectMapper mapper = new ObjectMapper();

    private FindingFingerprints of(UUID listing, String title, Map<String, String> data, String... bullets) {
        ObjectNode fields = mapper.createObjectNode().put("title", title).put("price", 12);
        List.of(bullets).forEach(fields.withArray("bullet_points")::add);
        return new FindingFingerprints(listing, fields, data, "On the mug");
    }

    private FindingFingerprints of(String title, String... bullets) {
        return of(LISTING, title, Map.of(), bullets);
    }

    private static StoredFinding finding(String pack, String rule, String field, Integer start, Integer end, String mark, UUID picture, String about) {
        return new StoredFinding(1, 0, pack, rule, Level.MEDIUM, Source.CATALOG, field, start, end, mark, null, null, null, null, "m", null, false, picture, about);
    }

    private static StoredFinding mark(String field, int start, int end, String mark) {
        return finding("trademark-risk", "catalog_fuzzy", field, start, end, mark, null, null);
    }

    private static StoredFinding rule(String rule, String field) {
        return finding("listing-rules", rule, field, null, null, null, null, null);
    }

    private static String only(Optional<String> fingerprint) {
        assertThat(fingerprint.orElseThrow()).matches("[0-9a-f]{64}");
        return fingerprint.get();
    }

    @Test
    void theWordsAreTheSameWhereverTheyStandAndHoweverTheyAreWritten() {
        String one = only(of("Zorvexx mug").of(mark("title", 0, 7, "Zorvex")));
        assertThat(only(of("A big ZORVEXX mug").of(mark("title", 6, 13, "ZORVEX")))).isEqualTo(one);
        assertThat(only(of("Zor\u200bvexx mug").of(mark("title", 0, 8, "Zorvex")))).as("a sign nobody sees").isEqualTo(one);
        Set<String> others = new HashSet<>(Set.of(one));
        assertThat(others.add(only(of("Zorvexy mug").of(mark("title", 0, 7, "Zorvex"))))).as("other words").isTrue();
        assertThat(others.add(only(of("Zorvéxx mug").of(mark("title", 0, 7, "Zorvex"))))).as("an accent is another letter").isTrue();
        assertThat(others.add(only(of("Zorvexx mug").of(mark("title", 0, 7, "Zorvexa"))))).as("another mark").isTrue();
        assertThat(others.add(only(of("Zorvexx mug").of(finding("trademark-risk", "catalog_exact", "title", 0, 7, "Zorvex", null, null))))).as("another rule").isTrue();
        assertThat(others.add(only(of("Mug", "Zorvexx").of(mark("bullet_points[0]", 0, 7, "Zorvex"))))).as("another field").isTrue();
        assertThat(others.add(only(of(UUID.randomUUID(), "Zorvexx mug", Map.of()).of(mark("title", 0, 7, "Zorvex"))))).as("another listing").isTrue();
    }

    @Test
    void aBulletIsTheSameWhenOneIsPutBeforeItAndAFindingOfAWholeFieldIsForAllOfIt() {
        assertThat(only(of("Mug", "Zorvexx", "Plain").of(mark("bullet_points[0]", 0, 7, "Zorvex"))))
                .isEqualTo(only(of("Mug", "New", "Zorvexx").of(mark("bullet_points[1]", 0, 7, "Zorvex"))));
        String length = only(of("A title").of(rule("title_length", "title")));
        assertThat(only(of("A title", "Another bullet").of(rule("title_length", "title")))).isEqualTo(length);
        assertThat(only(of("Another title").of(rule("title_length", "title")))).isNotEqualTo(length);
        // a value that is no text, and a finding of no field at all
        assertThat(only(of("A").of(rule("price_range", "price")))).isNotEqualTo(only(of("A").of(rule("price_range", "quantity"))));
        assertThat(only(of("A").of(rule("whole", null)))).isEqualTo(only(of("B").of(rule("whole", null))));
        // a span that does not fit the text any more says nothing about words: the whole field is meant, never a wrong piece of it
        assertThat(only(of("Mug").of(finding("listing-rules", "words", "title", 1, 99, null, null, null)))).isEqualTo(only(of("Mug").of(rule("words", "title"))));
    }

    @Test
    void aPictureIsMeantByItselfAndALikenessByTheDesignThatWasTakenDown() {
        StoredFinding read = finding("trademark-risk", "catalog_fuzzy", "image_ocr", 3, 9, "Zorvex", PICTURE, null);
        StoredFinding later = finding("trademark-risk", "catalog_fuzzy", "image_ocr", 40, 46, "Zorvex", PICTURE, null);
        assertThat(only(of("Mug").of(read))).isEqualTo(only(of("Other").of(later)));
        assertThat(only(of("Mug").of(finding("trademark-risk", "catalog_fuzzy", "image_ocr", 3, 9, "Zorvex", UUID.randomUUID(), null)))).isNotEqualTo(only(of("Mug").of(read)));
        String entry = UUID.randomUUID().toString();
        StoredFinding near = finding("taken-down-designs", "taken_down_near", "picture", null, null, null, PICTURE, entry);
        assertThat(only(of("Mug").of(near))).isNotEqualTo(only(of("Mug").of(finding("taken-down-designs", "taken_down_near", "picture", null, null, null, PICTURE,
                UUID.randomUUID().toString()))));
        assertThat(of("Mug").of(finding("taken-down-designs", "taken_down_near", "picture", null, null, null, PICTURE, null))).as("which one was not kept").isEmpty();
        assertThat(FindingFingerprints.ofObject(LISTING, PICTURE, "guitar")).matches("[0-9a-f]{64}").isNotEqualTo(FindingFingerprints.ofObject(LISTING, PICTURE, "car"))
                .isNotEqualTo(FindingFingerprints.ofObject(LISTING, UUID.randomUUID(), "guitar")).isNotEqualTo(FindingFingerprints.ofObject(UUID.randomUUID(), PICTURE, "guitar"));
    }

    @Test
    void aCellOfTheTemplateIsMeantByItsColumnAndItsValue() {
        Map<String, String> data = Map.of("color", "Zblue", "size", "");
        StoredFinding invalid = finding("template-requirements", "template_invalid_value", null, null, null, null, null, "color");
        String one = only(of(LISTING, "Mug", data).of(invalid));
        assertThat(only(of(LISTING, "Cup", Map.of("color", "zblue ", "size", "M")).of(invalid))).isEqualTo(one);
        assertThat(only(of(LISTING, "Mug", Map.of("color", "Zred")).of(invalid))).isNotEqualTo(one);
        assertThat(of(LISTING, "Mug", Map.of()).of(invalid)).as("the value is not there").isEmpty();
        assertThat(only(of(LISTING, "Mug", data).of(finding("template-requirements", "template_required_missing", null, null, null, null, null, "size"))))
                .isNotEqualTo(only(of(LISTING, "Mug", data).of(finding("template-requirements", "template_required_missing", null, null, null, null, null, "material"))));
    }
}
