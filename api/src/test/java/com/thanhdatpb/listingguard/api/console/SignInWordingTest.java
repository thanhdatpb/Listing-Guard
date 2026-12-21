package com.thanhdatpb.listingguard.api.console;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;

/**
 * Every page before sign-in speaks neutrally (ADR-108): it names no product behind the sign-in, no part of the system, no role and no setting, so
 * a person who is not in learns nothing about how the system is run. The scan reads both message bundles and the sign-in templates; the words
 * the second renderer ({@code pages.on()}) draws come from the same keys.
 */
class SignInWordingTest {

    private static final Path TEMPLATES = Path.of("src/main/resources/templates/console");
    private static final List<String> PAGES = List.of("login.html", "forgot.html", "login-sent.html", "verify.html", "no-access.html",
            "app-off.html", "components/auth.html");

    /** Words that stay out, whole words, in any case. {@code access} is the product of the sign-in, so only the word itself. */
    private static final Pattern BANNED = Pattern.compile(
            "(?iu)(?<![\\p{L}\\p{N}_])(cloudflare|access|console|projects?|dự án|workspace|lead|quản trị|admin\\p{L}*|version|phiên bản)(?![\\p{L}\\p{N}_])");
    /** A setting of the server: upper-case words joined by underscores. */
    private static final Pattern SETTING = Pattern.compile("\\b[A-Z][A-Z0-9]*(?:_[A-Z0-9]+)+\\b");

    /**
     * The keys of the pages before sign-in: the families of the card, the link, the new password and the refusals. {@code login.project.*} is
     * left out: that page is shown after sign-in, to somebody who belongs to several projects.
     */
    private static boolean beforeSignIn(String key) {
        return (key.startsWith("login.") || key.startsWith("app.login.") || key.startsWith("forgot.") || key.startsWith("verify.")
                || key.startsWith("password.") || key.equals("brand.name")) && !key.startsWith("login.project.");
    }

    private static TreeMap<String, String> bundle(String name) throws IOException {
        Properties properties = new Properties();
        try (InputStream in = new ClassPathResource(name).getInputStream();
             InputStreamReader reader = new InputStreamReader(in, StandardCharsets.UTF_8)) {
            properties.load(reader);
        }
        TreeMap<String, String> sorted = new TreeMap<>();
        properties.forEach((key, value) -> sorted.put(key.toString(), value.toString()));
        return sorted;
    }

    private static List<String> offences(String where, String text) {
        List<String> found = new ArrayList<>();
        Matcher banned = BANNED.matcher(text);
        while (banned.find()) {
            found.add(where + ": '" + banned.group() + "' in \"" + text + "\"");
        }
        Matcher setting = SETTING.matcher(text);
        while (setting.find()) {
            found.add(where + ": the setting " + setting.group() + " in \"" + text + "\"");
        }
        return found;
    }

    @Test
    void theMessagesOfThePagesBeforeSignInNameNothingBehindIt() throws IOException {
        List<String> found = new ArrayList<>();
        for (String name : List.of("messages.properties", "messages_vi.properties")) {
            TreeMap<String, String> messages = bundle(name);
            long scanned = messages.keySet().stream().filter(SignInWordingTest::beforeSignIn).count();
            assertThat(scanned).as("keys scanned in " + name).isGreaterThan(40);
            messages.forEach((key, text) -> {
                if (beforeSignIn(key)) {
                    found.addAll(offences(name + " " + key, text));
                }
            });
        }
        assertThat(found).isEmpty();
    }

    @Test
    void theSignInTemplatesWriteNoBannedWordEither() throws IOException {
        List<String> found = new ArrayList<>();
        for (String page : PAGES) {
            Path file = TEMPLATES.resolve(page);
            assertThat(file).exists();
            for (String node : ConsoleTextInTemplatesTest.textNodes(read(file))) {
                String text = node.strip();
                if (!text.isEmpty()) {
                    found.addAll(offences(page, text));
                }
            }
        }
        assertThat(found).isEmpty();
    }

    @Test
    void theScanSeesTheWordsItIsMeantToStopAndLeavesPlainWordsAlone() {
        assertThat(offences("x", "Signed out of Cloudflare Access.")).hasSize(2);
        assertThat(offences("x", "Sign in to the console")).hasSize(1);
        assertThat(offences("x", "Chọn dự án, gửi cho Lead hoặc quản trị.")).hasSize(3);
        assertThat(offences("x", "Listing Guard version 1")).hasSize(1);
        assertThat(offences("x", "Set LISTING_GUARD_CONSOLE_AUTH_MODE")).hasSize(1);
        assertThat(offences("x", "Please wait: your accessibility, a leader, a misleading page")).isEmpty();
    }

    private static String read(Path path) {
        try {
            return Files.readString(path, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
