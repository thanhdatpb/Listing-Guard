package com.thanhdatpb.listingguard.api.console.workbench;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import java.util.zip.GZIPOutputStream;
import org.junit.jupiter.api.Test;

/** ADR-081 §2.3, §2.4, §3: what the sources of the Workbench page must keep. Runs from the module directory. */
class WorkbenchPageSourceTest {

    private static final Path TEMPLATES = Path.of("src/main/resources/templates/console/workbench");
    private static final Path SHEET = Path.of("src/main/resources/static/console/css/pages/workbench.css");
    private static final Path SCRIPT = Path.of("src/main/resources/static/console/js/workbench-editor.js");

    private static String read(Path file) {
        try {
            return Files.readString(file, StandardCharsets.UTF_8).replace("\r\n", "\n");
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String templates() throws IOException {
        try (Stream<Path> files = Files.list(TEMPLATES)) {
            return files.sorted().map(WorkbenchPageSourceTest::read).reduce("", String::concat).replaceAll("(?s)<!--.*?-->", "");
        }
    }

    /** An attribute of Alpine is code that runs: it holds a name of the component and never a value of the page (ADR-081 §2.4). */
    @Test
    void anAlpineAttributeHoldsOnlyANameOfTheState() throws IOException {
        String html = templates();
        assertThat(html).doesNotContain("x-html", "x-text", "x-init");
        Matcher attribute = Pattern.compile("\\s(x-[a-z:.-]+)=\"([^\"]*)\"").matcher(html);
        List<String> wrong = new ArrayList<>();
        while (attribute.find()) {
            if (!attribute.group(2).matches("[a-zA-Z]+")) {
                wrong.add(attribute.group());
            }
        }
        assertThat(wrong).isEmpty();
        Matcher written = Pattern.compile("th:attr(?:append|prepend)?=\"([^\"]*)\"").matcher(html);
        while (written.find()) {
            assertThat(written.group(1)).doesNotContainPattern("(^|,)\\s*(x-|@|:)");
        }
    }

    @Test
    void everyClassOfThePageIsInItsSheetAndTheSheetHasNoneToSpare() throws IOException {
        String used = templates() + read(SCRIPT);
        Set<String> declared = new TreeSet<>();
        Matcher selector = Pattern.compile("\\.((?:wb|hl|mark)-[a-zA-Z0-9_-]+)").matcher(read(SHEET).replaceAll("(?s)/\\*.*?\\*/", ""));
        while (selector.find()) {
            declared.add(selector.group(1));
        }
        Set<String> classes = new TreeSet<>();
        Matcher inTemplate = Pattern.compile("\\sclass(?:append)?=\"([^\"]*)\"").matcher(templates());
        while (inTemplate.find()) {
            Matcher name = Pattern.compile("(?<![\\w-])((?:wb|hl)-[a-zA-Z0-9_-]+)").matcher(inTemplate.group(1));
            while (name.find()) {
                classes.add(name.group(1));
            }
        }
        assertThat(declared).containsAll(classes);
        assertThat(declared).allSatisfy(name -> assertThat(used).containsPattern("(?<![\\w-])" + Pattern.quote(name) + "(?![\\w-])"));
    }

    /** Without this an absolutely positioned label far down a column makes the whole window scroll and pushes the page out of it (found in a walk). */
    @Test
    void theColumnsHoldWhatIsPositionedInThem() {
        assertThat(read(SHEET)).contains(".wb-side, .wb-main, .wb-audit { position: relative;");
    }

    @Test
    void theScriptIsSmallAndKeepsNothingInTheBrowser() throws IOException {
        String script = read(SCRIPT);
        ByteArrayOutputStream packed = new ByteArrayOutputStream();
        try (GZIPOutputStream gzip = new GZIPOutputStream(packed)) {
            gzip.write(script.getBytes(StandardCharsets.UTF_8));
        }
        assertThat(packed.size()).isLessThanOrEqualTo(10 * 1024);
        assertThat(script).doesNotContain("localStorage", "sessionStorage", "indexedDB", "innerHTML", "eval(");
    }

    @Test
    void alpineIsTheFileOfTheVersionThePomPins() {
        assertThat(read(Path.of("pom.xml"))).contains("<alpinejs.version>" + WorkbenchVendorResources.ALPINE_VERSION + "</alpinejs.version>");
        assertThat(getClass().getClassLoader().getResource(WorkbenchVendorResources.ALPINE_LOCATION.substring("classpath:/".length()) + "cdn.min.js")).isNotNull();
    }
}
