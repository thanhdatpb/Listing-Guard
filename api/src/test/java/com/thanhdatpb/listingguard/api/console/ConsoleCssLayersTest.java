package com.thanhdatpb.listingguard.api.console;

import static org.assertj.core.api.Assertions.assertThat;

import com.thanhdatpb.listingguard.api.brand.BrandTokens;
import com.thanhdatpb.listingguard.api.brand.ConsoleStyleBundle;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/**
 * The base sheet is split by layer (ADR-065): {@code static/console/css/} holds one file for each layer, joined in order by {@link ConsoleStyleBundle} and served as one file,
 * {@code /brand/app.css}. This holds the shape: the order of the layers is declared once and first; every rule of every file is inside the layer its file is named for, so a
 * page sheet that is not in a layer is the only thing that can beat a layer by writing less; the sheets of the pages are in a layer too (or they are the page sheets the
 * ADRs keep unlayered on purpose); and the bundle is exactly the files in the order of {@link ConsoleStyleBundle#FILES}. Runs from the module directory.
 */
class ConsoleCssLayersTest {

    private static final Path CSS = Path.of("src/main/resources/static/console/css");
    private static final String ORDER = "@layer tokens, base, layout, components, utilities;";

    private static String source(String file) {
        return BrandTokens.read(CSS.resolve(file)).replaceAll("(?s)/\\*.*?\\*/", "");
    }

    /** The text of a file with the blocks of its layer taken out: what is left is what sits outside any layer. */
    private static String outsideLayers(String css) {
        StringBuilder rest = new StringBuilder();
        int depth = 0;
        boolean inLayer = false;
        int start = 0;
        for (int i = 0; i < css.length(); i++) {
            char c = css.charAt(i);
            if (c == '{') {
                if (depth == 0 && css.substring(start, i).strip().startsWith("@layer")) {
                    inLayer = true;
                }
                depth++;
            } else if (c == '}') {
                depth--;
                if (depth == 0) {
                    if (!inLayer) {
                        rest.append(css, start, i + 1);
                    }
                    inLayer = false;
                    start = i + 1;
                }
            } else if (c == ';' && depth == 0) {
                rest.append(css, start, i + 1);
                start = i + 1;
            }
        }
        return rest.toString().strip();
    }

    @Test
    void theFilesAreTheFiveLayersAndTheLibraryInTheOrderOfTheLayers() {
        assertThat(ConsoleStyleBundle.FILES).containsExactly("css/layers.css", "css/base.css", "css/layout.css", "css/components.css",
                "css/library.css", "css/utilities.css");
    }

    @Test
    void theOrderOfTheLayersIsDeclaredOnceAndFirst() {
        String bundle = BrandTokens.appCss().replaceAll("(?s)/\\*.*?\\*/", "").strip();
        assertThat(bundle).startsWith(ORDER);
        assertThat(bundle.indexOf("@layer tokens, ")).isEqualTo(bundle.lastIndexOf("@layer tokens, "));
    }

    @Test
    void everyFileIsOneLayerNamedForIt() {
        for (String file : List.of("base", "layout", "components", "library", "utilities")) {
            String layer = file.equals("library") ? "components" : file;
            String css = source(file + ".css");
            Matcher blocks = Pattern.compile("(?m)^@layer\\s+([a-z]+)\\s*\\{").matcher(css);
            int found = 0;
            while (blocks.find()) {
                found++;
                assertThat(blocks.group(1)).as(file + ".css holds only the " + layer + " layer").isEqualTo(layer);
            }
            assertThat(found).as("@layer blocks in " + file + ".css").isEqualTo(1);
        }
        assertThat(source("layers.css")).contains("@layer tokens {");
    }

    @Test
    void nothingIsOutsideALayerExceptThePageOfThePrintedReport() {
        for (String file : List.of("layers.css", "base.css", "layout.css", "components.css", "library.css", "utilities.css")) {
            String rest = outsideLayers(source(file)).replaceAll("\\s+", " ");
            if (file.equals("layers.css")) {
                assertThat(rest).as(file).isEqualTo(ORDER);
            } else if (file.equals("utilities.css")) {
                // an at-rule that is not part of the cascade: the page of the manager report
                assertThat(rest).as(file).isEqualTo("@media print { @page pilot { size: A4 portrait; margin: 12mm; } }");
            } else {
                assertThat(rest).as(file + " has a rule outside its layer").isEmpty();
            }
        }
    }

    @Test
    void theSheetsOfThePagesThatAreInTheCssFolderAreInTheComponentsLayer() throws Exception {
        try (var pages = java.nio.file.Files.list(CSS.resolve("pages"))) {
            for (Path page : pages.toList()) {
                String css = BrandTokens.read(page).replaceAll("(?s)/\\*.*?\\*/", "").strip();
                assertThat(css).as(page.getFileName().toString()).startsWith("@layer components {");
                assertThat(outsideLayers(css)).as(page.getFileName() + " has a rule outside its layer").isEmpty();
            }
        }
    }

    @Test
    void theBundleIsTheFilesJoinedInOrderWithALineFeedBetweenTwo() {
        StringBuilder expected = new StringBuilder();
        for (String file : ConsoleStyleBundle.FILES) {
            String text = BrandTokens.read(Path.of("src/main/resources/static/console").resolve(file));
            expected.append(text).append(text.endsWith("\n") ? "" : "\n");
        }
        assertThat(new String(ConsoleStyleBundle.read(), StandardCharsets.UTF_8)).isEqualTo(expected.toString());
    }

    @Test
    void aRuleThatOverridesAComponentOnTheSameElementIsInTheComponentsLayer() {
        // a lower layer would lose to the component whatever its specificity (found by comparing the computed style of every element before and after the split)
        assertThat(source("components.css")).contains(".app-nav__link .app-nav__count").contains(".lg-auth__card").contains(".lg-section {");
        assertThat(source("layout.css")).doesNotContain(".app-nav__link .app-nav__count").doesNotContain(".lg-auth__card");
        assertThat(source("utilities.css")).doesNotContain(".lg-section {").doesNotContain(".lg-plain").doesNotContain(".lg-inline");
    }
}
