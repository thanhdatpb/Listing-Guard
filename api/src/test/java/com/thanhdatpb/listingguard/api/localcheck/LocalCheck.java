package com.thanhdatpb.listingguard.api.localcheck;

import com.thanhdatpb.listingguard.api.ads.AdsFailure;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceProperties;
import com.thanhdatpb.listingguard.workspace.sheets.SheetLimits;
import com.thanhdatpb.listingguard.workspace.sheets.SheetRejected;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.regex.Pattern;
import org.opentest4j.TestAbortedException;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.mock.env.MockEnvironment;

import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * What the local checks of real company files share. A check is skipped unless its environment variable names a file outside
 * the repository. It prints header names, column roles, list words and counts only: every printed cell goes through
 * {@link #safe} or {@link #words}, and a failure never carries the message of its cause, which can quote a cell.
 */
public final class LocalCheck {

    private static final Pattern PRIVATE = Pattern.compile("(?i)\\bB0[A-Z0-9]{8}\\b|@|\\d{6,}");
    private static final Pattern WORD = Pattern.compile("[\\p{L} ()&/_+\\-]{1,60}");
    private static final Pattern NUMBER = Pattern.compile("[-+]?[$]?\\d+([.,]\\d+)*");
    private static final int MAX_WORDS = 20;

    private LocalCheck() {
    }

    @FunctionalInterface
    public interface Check {
        void run(byte[] bytes) throws Exception;
    }

    /** The limits the application applies to a written file, with its default settings. */
    public static SheetLimits limits() {
        return bounds().exportLimits();
    }

    public static WorkspaceProperties bounds() {
        return Binder.get(new MockEnvironment()).bindOrCreate("listing-guard.workspace", WorkspaceProperties.class);
    }

    public static void run(String variable, Check check) {
        String named = System.getenv(variable);
        assumeTrue(named != null && !named.isBlank(), variable + " is not set");
        Path file = Path.of(named);
        assumeTrue(Files.isRegularFile(file), "The file of " + variable + " does not exist");
        try {
            Path real = file.toRealPath();
            // the tests run in the api module; its parent is the repository
            assumeTrue(!real.startsWith(Path.of("..").toRealPath()), "Use a file outside the repository");
            System.out.println("== " + variable);
            check.run(Files.readAllBytes(real));
        } catch (TestAbortedException skipped) {
            throw skipped;
        } catch (IOException unreadable) {
            throw new AssertionError(variable + ": the file cannot be read (" + unreadable.getClass().getSimpleName() + ")");
        } catch (Exception | AssertionError failed) {
            throw new AssertionError(variable + ": " + describe(failed));
        }
    }

    /** A failure by its code or its place. Never its message. */
    public static String describe(Throwable failed) {
        if (failed instanceof AdsFailure ads) {
            return "ads failure " + ads.getBody().getType();
        }
        if (failed instanceof SheetRejected sheet) {
            return "sheet rejected " + sheet.reason();
        }
        String place = "";
        for (StackTraceElement frame : failed.getStackTrace()) {
            if (frame.getClassName().startsWith("com.thanhdatpb")) {
                place = " at " + frame.getFileName() + ":" + frame.getLineNumber();
                break;
            }
        }
        return failed.getClass().getSimpleName() + place;
    }

    /** A header name or a list word of a template. What looks like an identifier or an address is withheld. */
    public static String safe(String cell) {
        String text = cell == null ? "" : cell.strip().replaceAll("\\s+", " ");
        if (PRIVATE.matcher(text).find()) {
            return "<withheld>";
        }
        return text.length() > 100 ? text.substring(0, 100) + "..." : text;
    }

    public static List<String> safe(Collection<String> cells) {
        return cells.stream().filter(c -> c != null && !c.isBlank()).map(LocalCheck::safe).toList();
    }

    /** The distinct values of an enumeration column that are plain words; anything else is only counted. */
    public static String words(Collection<String> values) {
        List<String> plain = new ArrayList<>();
        int withheld = 0;
        for (String value : values.stream().map(String::strip).filter(v -> !v.isEmpty()).distinct().toList()) {
            if (plain.size() < MAX_WORDS && WORD.matcher(value).matches()) {
                plain.add(value);
            } else {
                withheld++;
            }
        }
        return plain + (withheld == 0 ? "" : " +" + withheld + " other values not printed");
    }

    /**
     * The 1-based row that holds the header names, or 0. The row of the first ten with the most known names, when it has at
     * least {@code enough}; else row 1 when it holds no number, so that a file with unknown names can still be read.
     */
    public static int headerRow(List<List<String>> rows, Collection<String> known, int enough) {
        int best = 0;
        long most = 0;
        for (int i = 0; i < Math.min(10, rows.size()); i++) {
            long matches = rows.get(i).stream().map(String::strip).filter(h -> known.stream().anyMatch(h::equalsIgnoreCase)).count();
            if (matches > most) {
                most = matches;
                best = i + 1;
            }
        }
        if (most >= enough) {
            return best;
        }
        boolean names = !rows.isEmpty() && rows.getFirst().stream().filter(c -> !c.isBlank()).count() >= 3
                && rows.getFirst().stream().noneMatch(c -> NUMBER.matcher(c.strip()).matches());
        return names ? 1 : 0;
    }
}
