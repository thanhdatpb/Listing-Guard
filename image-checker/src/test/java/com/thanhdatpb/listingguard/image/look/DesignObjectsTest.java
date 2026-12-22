package com.thanhdatpb.listingguard.image.look;

import com.thanhdatpb.listingguard.image.look.DesignObjects.DesignObject;
import com.thanhdatpb.listingguard.image.look.DesignObjects.Kind;
import com.thanhdatpb.listingguard.image.look.DesignObjects.Level;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

class DesignObjectsTest {

    private final DesignObjects list = DesignObjects.load();

    @Test
    void theListIsNotVerifiedYetAndHoldsTheThirteenObjects() {
        assertThat(list.verified()).isFalse();
        assertThat(list.objects()).extracting(DesignObject::code).containsExactly("smartphone", "game_controller", "sneaker", "headphones", "laptop",
                "wrist_watch", "camera", "car", "motorcycle", "tractor", "toy_brick", "teddy_bear", "guitar");
        assertThat(list.objects()).allSatisfy(object -> assertThat(object.questions()).extracting(DesignObjects.Question::kind)
                .contains(Kind.MARK, Kind.FEATURE));
        DesignObject phone = list.object("smartphone").orElseThrow();
        assertThat(phone.questions()).extracting(DesignObjects.Question::code)
                .containsExactly("apple_logo", "camera_cluster", "notch_island", "ios_screen", "brand_word");
        assertThat(phone.name().of(Locale.forLanguageTag("vi"))).isEqualTo("điện thoại");
    }

    @Test
    void theSidecarHoldsTheSameList() throws IOException {
        byte[] sidecar = Files.readAllBytes(Path.of("..", "ai-sidecar", DesignObjects.VERSION + ".yaml"));
        try (InputStream packaged = DesignObjects.class.getResourceAsStream("/design-objects/" + DesignObjects.VERSION + ".yaml")) {
            assertThat(packaged).isNotNull();
            assertThat(packaged.readAllBytes()).isEqualTo(sidecar);
        }
    }

    @Test
    void theModelAloneIsNeverMoreThanSomethingToLookAt() {
        assertThat(list.objects()).allSatisfy(object -> {
            assertThat(object.level(null)).isEqualTo(Level.WATCH);
            assertThat(object.level(Map.of())).isEqualTo(Level.WATCH);
            assertThat(object.level(Map.of(object.questions().getFirst().code(), true))).isEqualTo(Level.WATCH);
        });
    }

    @Test
    void theAnswersOfAPersonDecide() {
        DesignObject phone = list.object("smartphone").orElseThrow();
        assertThat(phone.level(answers(phone))).isEqualTo(Level.OK);
        assertThat(phone.level(answers(phone, "notch_island"))).isEqualTo(Level.WATCH);
        assertThat(phone.level(answers(phone, "apple_logo"))).isEqualTo(Level.FIX);
        assertThat(phone.level(answers(phone, "brand_word", "ios_screen"))).isEqualTo(Level.FIX);
    }

    @Test
    void anObjectIsReportedOnlyFromItsThresholdOn() {
        assertThat(list.detected(List.of(found("guitar", 0.09), found("smartphone", 0.10), found("unknown", 0.99))))
                .extracting(detected -> detected.object().code()).containsExactly("smartphone");
    }

    @Test
    void noWordOfTheListIsALegalOne() {
        String words = list.objects().stream().flatMap(object -> java.util.stream.Stream.concat(
                        java.util.stream.Stream.of(object.name(), object.fix()), object.questions().stream().map(DesignObjects.Question::text)))
                .flatMap(text -> java.util.stream.Stream.of(text.vi(), text.en())).collect(Collectors.joining("\n")).toLowerCase(Locale.ROOT);
        assertThat(words).doesNotContain("vi phạm", "bản quyền", "nhãn hiệu", "pháp luật", "trademark", "infring", "copyright", "illegal", "lawsuit");
    }

    private static Map<String, Boolean> answers(DesignObject object, String... yes) {
        List<String> said = List.of(yes);
        return object.questions().stream().collect(Collectors.toMap(DesignObjects.Question::code, question -> said.contains(question.code())));
    }

    private static LookReading.Found found(String code, double score) {
        return new LookReading.Found(code, score, 0, 0, 10, 10);
    }
}
