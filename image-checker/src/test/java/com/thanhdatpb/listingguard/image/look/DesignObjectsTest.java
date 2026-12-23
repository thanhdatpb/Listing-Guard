package com.thanhdatpb.listingguard.image.look;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.thanhdatpb.listingguard.image.look.DesignObjects.DesignObject;
import com.thanhdatpb.listingguard.image.look.DesignObjects.Kind;
import com.thanhdatpb.listingguard.image.look.DesignObjects.Level;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DesignObjectsTest {

    private final DesignObjects list = DesignObjects.load();

    private List<DesignObject> things() {
        return list.objects().stream().filter(object -> !object.character()).toList();
    }

    private List<DesignObject> characters() {
        return list.objects().stream().filter(DesignObject::character).toList();
    }

    @Test
    void theListHoldsTheThirteenObjectsOfTheFirstOneWithTheSameQuestions() {
        assertThat(things()).extracting(DesignObject::code).containsExactly("smartphone", "game_controller", "sneaker", "headphones", "laptop",
                "wrist_watch", "camera", "car", "motorcycle", "tractor", "toy_brick", "teddy_bear", "guitar");
        assertThat(things()).isEqualTo(DesignObjects.load("design-objects-2026-12").objects());
        assertThat(things()).allSatisfy(object -> assertThat(object.questions()).extracting(DesignObjects.Question::kind)
                .contains(Kind.MARK, Kind.FEATURE));
        DesignObject phone = list.object("smartphone").orElseThrow();
        assertThat(phone.questions()).extracting(DesignObjects.Question::code)
                .containsExactly("apple_logo", "camera_cluster", "notch_island", "ios_screen", "brand_word");
        assertThat(phone.name().of(Locale.forLanguageTag("vi"))).isEqualTo("điện thoại");
    }

    @Test
    void thirtyCharactersAreAskedAboutWithOneQuestionEach() throws IOException {
        assertThat(characters()).hasSize(30).allSatisfy(character -> {
            assertThat(character.questions()).hasSize(1);
            String name = character.name().vi();
            assertThat(character.questions().getFirst().text()).isEqualTo(new DesignObjects.Text(
                    "Nhân vật trong hình có phải " + name + " không?", "Is the character in the picture " + name + "?"));
            assertThat(character.level(null)).isEqualTo(Level.WATCH);
            assertThat(character.level(Map.of("is_character", true))).isEqualTo(Level.FIX);
            assertThat(character.level(Map.of("is_character", false))).isEqualTo(Level.OK);
        });
        // only names the scanner's own list calls distinctive
        Set<String> distinctive = new HashSet<>();
        for (JsonNode item : new ObjectMapper().readTree(Files.readAllBytes(
                Path.of("..", "trademark-scanner", "src", "main", "resources", "matching", "characters.v1.json"))).path("items")) {
            if ("distinctive".equals(item.path("rule").asText())) {
                distinctive.add(item.path("name").asText());
            }
        }
        assertThat(distinctive).containsAll(characters().stream().map(character -> character.name().en()).toList());
    }

    @Test
    void anAnswerCountsUnderEveryListThatAskedTheSameQuestions() {
        assertThat(list.validAnswers()).hasSize(13 + 43).contains("design-objects-2026-12/guitar", "design-objects-2026-12b/guitar", "design-objects-2026-12b/pikachu")
                .doesNotContain("design-objects-2026-12/pikachu");
        DesignObject guitar = list.object("guitar").orElseThrow();
        DesignObjects.Question first = guitar.questions().getFirst();
        DesignObject reworded = new DesignObject("guitar", false, guitar.name(), guitar.phrases(), List.of(new DesignObjects.Question(first.code(), first.kind(),
                new DesignObjects.Text("Câu khác?", first.text().en())), guitar.questions().get(1), guitar.questions().get(2)), guitar.fix());
        assertThat(new DesignObjects(DesignObjects.VERSION, List.of(reworded), 3).validAnswers()).as("another wording is another question").isEmpty();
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
        });
        assertThat(things()).allSatisfy(object -> assertThat(object.level(Map.of(object.questions().getFirst().code(), true)))
                .as("not every question answered").isEqualTo(Level.WATCH));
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
        assertThat(list.detected(List.of(found("guitar", 0.09), found("smartphone", 0.10), found("unknown", 0.99)), PictureThresholds.starting()))
                .extracting(detected -> detected.object().code()).containsExactly("smartphone");
    }

    @Test
    void theOperatorsThresholdsAreUsedInTheirPlace(@TempDir Path folder) throws IOException {
        Path file = folder.resolve("thresholds.yaml");
        Files.writeString(file, "objects:\n  default: 0.2\n  guitar: 0.05\n");
        PictureThresholds thresholds = PictureThresholds.read(file, list);
        assertThat(thresholds.fromOperator()).isTrue();
        assertThat(list.detected(List.of(found("guitar", 0.09), found("smartphone", 0.10), found("camera", 0.20)), thresholds))
                .extracting(detected -> detected.object().code()).containsExactly("camera", "guitar");
        for (String wrong : List.of("objects:\n  unicorn: 0.2\n", "objects:\n  guitar: 1.5\n", "objects:\n  guitar:\n", "object:\n  guitar: 0.2\n", "- 1")) {
            Files.writeString(file, wrong);
            assertThatThrownBy(() -> PictureThresholds.read(file, list)).as(wrong).isInstanceOf(IllegalStateException.class);
        }
        assertThatThrownBy(() -> PictureThresholds.read(folder.resolve("none.yaml"), list)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void theOperatorsFileAlsoSaysFromWhichLikenessALogoIsReported(@TempDir Path folder) throws Exception {
        assertThat(PictureThresholds.starting().logo("90000001")).isEqualTo(PictureThresholds.STARTING_LOGO);
        Path file = folder.resolve("thresholds.yaml");
        Files.writeString(file, "logos:\n  default: 0.9\n  \"90000001\": 0.7\n");
        PictureThresholds thresholds = PictureThresholds.read(file, list);
        assertThat(thresholds.logo("90000001")).isEqualTo(0.7);
        assertThat(thresholds.logo("90000002")).isEqualTo(0.9);
        assertThat(thresholds.object("smartphone")).as("objects without a line start where they start").isEqualTo(PictureThresholds.STARTING);
        for (String wrong : List.of("logos:\n  some_logo: 0.7\n", "logos:\n  \"90000001\": 1.2\n")) {
            Files.writeString(file, wrong);
            assertThatThrownBy(() -> PictureThresholds.read(file, list)).as(wrong).isInstanceOf(IllegalStateException.class);
        }
    }

    @Test
    void atMostTheThreeBestCharactersOfAPictureAreReported() {
        assertThat(list.detected(List.of(found("yoda", 0.3), found("pikachu", 0.5), found("grogu", 0.9), found("naruto", 0.4), found("guitar", 0.2),
                found("tigger", 0.09)), PictureThresholds.starting())).extracting(detected -> detected.object().code())
                .containsExactly("guitar", "grogu", "pikachu", "naruto");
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
