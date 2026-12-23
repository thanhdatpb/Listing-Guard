package com.thanhdatpb.listingguard.api.workspace.look;

import com.fasterxml.jackson.databind.MappingIterator;
import com.fasterxml.jackson.dataformat.csv.CsvMapper;
import com.fasterxml.jackson.dataformat.csv.CsvSchema;
import com.thanhdatpb.listingguard.api.trademark.TrademarkProperties;
import com.thanhdatpb.listingguard.api.trademark.tsdr.TsdrDrawings;
import com.thanhdatpb.listingguard.api.workspace.look.LogoGallery.Logo;
import com.thanhdatpb.listingguard.image.look.LogoVector;
import com.thanhdatpb.listingguard.image.look.LookReading;
import com.thanhdatpb.listingguard.image.look.PictureLooker;
import com.thanhdatpb.listingguard.image.sidecar.SidecarState;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * One-shot job {@code --spring.profiles.active=logo-gallery} (ADR-118): fills the gallery of logos from {@code catalogs/raw/logos}, then the application exits.
 * It never runs in the API process. The folder holds {@code logos.csv} ({@code serial,label,owner,classes}, other columns are ignored) and one picture for each
 * serial number, {@code <serial>.png} or {@code .jpg}.
 *
 * <pre>
 * (no option)        add the logos that have a picture in the folder; no network
 * --live             also ask the USPTO for the drawings of the logos without a picture (needs the TSDR calls on, and the key)
 * --max=&lt;n&gt;          ask for at most n drawings in this run (never more than 200)
 * --dry-run          count what a run would do; ask nothing, write nothing
 * --remove=&lt;serial&gt;  take one logo out
 * --clear            empty the gallery and the kept vectors of pictures, for another image model
 * </pre>
 * Logged are counts and serial numbers, never an owner or the key.
 */
@Component
@Profile("logo-gallery")
public class LogoGalleryRunner implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(LogoGalleryRunner.class);

    static final String FOLDER = "logos";
    private static final String FILE = "logos.csv";
    private static final int MAX_LIVE = 200;
    private static final int MAX_LOGOS = 5_000;
    private static final long MAX_PICTURE_BYTES = 10L * 1024 * 1024;
    private static final Set<String> OPTIONS = Set.of("live", "max", "dry-run", "remove", "clear");
    private static final List<String> TYPES = List.of(".png", ".jpg", ".jpeg");
    private static final CsvMapper CSV = new CsvMapper();

    /** One line of the operator's file. */
    record Row(String serial, String label, String owner, String classes) {
    }

    private final LogoGallery gallery;
    private final PictureLooker looker;
    private final TsdrDrawings drawings;
    private final Path folder;

    public LogoGalleryRunner(LogoGallery gallery, PictureLooker looker, TsdrDrawings drawings, TrademarkProperties trademark) {
        this.gallery = gallery;
        this.looker = looker;
        this.drawings = drawings;
        this.folder = Path.of(trademark.catalogsDir()).toAbsolutePath().normalize().resolve("raw").resolve(FOLDER);
    }

    @Override
    public void run(ApplicationArguments args) throws IOException {
        for (String name : args.getOptionNames()) {
            if (!name.contains(".") && !OPTIONS.contains(name)) {
                throw new IllegalArgumentException("Unknown option. logo-gallery takes --live, --max, --dry-run, --remove and --clear.");
            }
        }
        if (args.containsOption("clear")) {
            log.info("logo-gallery: {} logos and the kept vectors of all pictures removed.", gallery.clear());
            return;
        }
        if (args.containsOption("remove")) {
            String serial = serial(one(args, "remove"));
            log.info("logo-gallery: {} {}.", serial, gallery.remove(serial) ? "removed" : "is not in the gallery");
            return;
        }
        fill(args.containsOption("live"), args.containsOption("dry-run"), max(args));
    }

    private static int max(ApplicationArguments args) {
        if (!args.containsOption("max")) {
            return MAX_LIVE;
        }
        String text = one(args, "max");
        if (!text.matches("[0-9]{1,4}") || Integer.parseInt(text) < 1) {
            throw new IllegalArgumentException("--max must be a number from 1 to " + MAX_LIVE + ".");
        }
        return Math.min(MAX_LIVE, Integer.parseInt(text));
    }

    private static String one(ApplicationArguments args, String name) {
        List<String> values = args.getOptionValues(name);
        if (values == null || values.size() != 1 || values.get(0).isBlank()) {
            throw new IllegalArgumentException("Pass --" + name + "=<value> once.");
        }
        return values.get(0).strip();
    }

    private void fill(boolean live, boolean dryRun, int max) throws IOException {
        List<Row> rows = rows(folder.resolve(FILE));
        Map<String, Path> pictures = pictures();
        List<Row> toMake = new ArrayList<>();
        List<Row> toAsk = new ArrayList<>();
        int unchanged = 0;
        for (Row row : rows) {
            Path picture = pictures.get(row.serial());
            String kept = gallery.sha256(row.serial());
            if (picture != null && !sha256(Files.readAllBytes(picture)).equals(kept)) {
                toMake.add(row);
            } else if (picture == null && kept == null) {
                toAsk.add(row);
            } else {
                unchanged++;
                if (!dryRun) {
                    gallery.describe(row.serial(), row.label(), row.owner(), row.classes());
                }
            }
        }
        log.info("logo-gallery: {} logos in {}; {} are in the gallery already, {} have a new picture in the folder, {} have none.", rows.size(), FILE, unchanged,
                toMake.size(), toAsk.size());
        List<Row> asked = live ? toAsk.stream().limit(max).toList() : List.of();
        if (dryRun) {
            log.info("logo-gallery: dry run, nothing was asked or written. {} drawings would be asked from the USPTO.", asked.size());
            return;
        }
        if (live) {
            drawings.requireReady();
        }
        if ((!toMake.isEmpty() || !asked.isEmpty()) && looker.state() != SidecarState.READY) {
            throw new IllegalStateException("The AI sidecar is not ready: start it first (trademark-setup.sh pictures on).");
        }

        List<String> refused = new ArrayList<>();
        int[] added = new int[1];
        for (Row row : toMake) {
            added[0] += add(row, Files.readAllBytes(pictures.get(row.serial())), "FILE", refused);
        }
        String stopped = null;
        if (!asked.isEmpty()) {
            Map<String, Row> bySerial = asked.stream().collect(Collectors.toMap(Row::serial, row -> row));
            TsdrDrawings.Outcome outcome = drawings.fetch(asked.stream().map(Row::serial).toList(),
                    (serial, bytes) -> added[0] += add(bySerial.get(serial), bytes, "TSDR", refused));
            log.info("logo-gallery: {} drawings received from the USPTO; no drawing of {}; no answer about {}.", outcome.received(), outcome.missing(), outcome.failed());
            stopped = outcome.stopped();
        }
        if (!refused.isEmpty()) {
            log.warn("logo-gallery: not a JPEG or PNG within the limits: {}. Save the drawing as <serial>.png in the folder.", refused);
        }
        log.info("logo-gallery: {} logos added or changed, {} in the gallery now, {} still without a picture.", added[0], gallery.refresh().logos(),
                toAsk.stream().filter(row -> gallery.sha256(row.serial()) == null).count());
        if (stopped != null) {
            throw new IllegalStateException("logo-gallery stopped early: " + stopped);
        }
    }

    /** Makes the vector of a drawing and keeps it, not the drawing; 1 when it was kept. */
    private int add(Row row, byte[] picture, String source, List<String> refused) {
        LogoVector made = looker.logo(picture);
        for (int i = 1; i < 3 && made.status() == LookReading.Status.NOT_READY; i++) {
            made = looker.logo(picture);
        }
        if (made.status() == LookReading.Status.REFUSED) {
            refused.add(row.serial());
            return 0;
        }
        if (made.status() != LookReading.Status.DONE) {
            throw new IllegalStateException("The AI sidecar gave no vector for " + row.serial() + "; run the job again, what was added stays.");
        }
        if (!gallery.put(new Logo(row.serial(), row.label(), row.owner(), row.classes(), sha256(picture), source, made.model(), made.vector()))) {
            throw new IllegalStateException("The gallery holds vectors of another image model than the sidecar's, and they are never mixed. "
                    + "Run the job with --clear, then fill it again.");
        }
        return 1;
    }

    private Map<String, Path> pictures() throws IOException {
        Map<String, Path> pictures = new LinkedHashMap<>();
        try (Stream<Path> files = Files.list(folder)) {
            for (Path file : files.filter(Files::isRegularFile).sorted().toList()) {
                String name = file.getFileName().toString().toLowerCase(java.util.Locale.ROOT);
                for (String type : TYPES) {
                    if (name.matches("[0-9]{8}" + java.util.regex.Pattern.quote(type)) && Files.size(file) <= MAX_PICTURE_BYTES) {
                        pictures.putIfAbsent(name.substring(0, 8), file);
                    }
                }
            }
        }
        return pictures;
    }

    /** The operator's file. A mistake stops the job with the number of its line, never with its text. */
    static List<Row> rows(Path file) throws IOException {
        if (!Files.isRegularFile(file)) {
            throw new IllegalArgumentException("There is no catalogs/raw/" + FOLDER + "/" + FILE + " (docs/logo-gallery.md).");
        }
        Map<String, Row> rows = new LinkedHashMap<>();
        String text = Files.readString(file, StandardCharsets.UTF_8).replace("\uFEFF", "");
        try (MappingIterator<Map<String, String>> lines = CSV.readerFor(Map.class).with(CsvSchema.emptySchema().withHeader()).readValues(text)) {
            int number = 1;
            while (lines.hasNext()) {
                Map<String, String> line = lines.next();
                number++;
                String serial = value(line, "serial");
                String label = value(line, "label");
                String classes = value(line, "classes").replaceAll("[^0-9]+", " ").strip();
                if (!serial.matches("[0-9]{8}") || label.isEmpty() || label.length() > 80 || classes.length() > 160
                        || rows.put(serial, new Row(serial, label, shortened(value(line, "owner")), classes)) != null) {
                    throw new IllegalArgumentException("Logo " + (number - 1) + " of " + FILE + " needs a serial number of eight digits that is there once, a label of "
                            + "1 to 80 characters, and classes that are numbers.");
                }
                if (rows.size() > MAX_LOGOS) {
                    throw new IllegalArgumentException(FILE + " has more than " + MAX_LOGOS + " logos.");
                }
            }
        } catch (com.fasterxml.jackson.core.JsonProcessingException | RuntimeException e) {
            if (e instanceof IllegalArgumentException) {
                throw (IllegalArgumentException) e;
            }
            // no message of the parser: it quotes the line
            throw new IllegalArgumentException(FILE + " is not a CSV file with the columns serial, label, owner and classes.");
        }
        return List.copyOf(rows.values());
    }

    private static String value(Map<String, String> line, String column) {
        String value = line.get(column);
        return value == null ? "" : value.replaceAll("\\s+", " ").strip();
    }

    private static String shortened(String owner) {
        return owner.length() > 255 ? owner.substring(0, 255) : owner;
    }

    private static String serial(String text) {
        if (!text.matches("[0-9]{8}")) {
            throw new IllegalArgumentException("A serial number is eight digits.");
        }
        return text;
    }

    private static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
