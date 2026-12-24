package com.thanhdatpb.listingguard.api.workspace.designcheck;

import com.thanhdatpb.listingguard.api.console.ConsoleProperties;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.Marketplace;
import com.thanhdatpb.listingguard.api.workspace.assets.ImageTextProperties;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditContexts;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditModels.NewFinding;
import com.thanhdatpb.listingguard.api.workspace.audit.ListingAuditor;
import com.thanhdatpb.listingguard.api.workspace.designcheck.DesignChecks.Level;
import com.thanhdatpb.listingguard.api.workspace.look.LogoGallery;
import com.thanhdatpb.listingguard.image.look.DesignObjects;
import com.thanhdatpb.listingguard.image.look.LookReading;
import com.thanhdatpb.listingguard.image.look.PictureLooker;
import com.thanhdatpb.listingguard.image.look.PictureThresholds;
import com.thanhdatpb.listingguard.image.ocr.ImageText;
import com.thanhdatpb.listingguard.image.ocr.OcrReader;
import com.thanhdatpb.listingguard.image.ocr.OcrReading;
import com.thanhdatpb.listingguard.image.sidecar.SidecarState;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.stream.Stream;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * One-shot job {@code --spring.profiles.active=design-measure} (ADR-116): takes every design of a folder through what "Kiểm thiết kế" does with one (the text is
 * read, checked by the trademark path and the listed objects are looked for) and prints totals. {@code scripts/vps/measure-designs.sh} starts it.
 *
 * <pre>
 * --dir=&lt;folder&gt;            the JPEG and PNG files directly in this folder
 * --labels=&lt;file.csv&gt;       optional: lines "file name,level" with the level a person gave (FIX, WATCH, OK or the names of the app)
 * --marketplace=ETSY|AMAZON  whose scanner reads them (ETSY)
 * --objects=true|false      whether objects are looked for (true)
 * </pre>
 * It stores nothing and prints no file name, no text and no mark: an error says only what kind it was. It belongs to no client, so no watchlist, allowlist or
 * rule profile applies.
 */
@Component
@Profile("design-measure")
// The workspace reads the settings of the Console, which a process without a web server does not bind by itself.
@EnableConfigurationProperties(ConsoleProperties.class)
public class DesignMeasureRunner implements ApplicationRunner {

    /** What the script prints: the lines between these two. */
    static final String BEGIN = "=== design-measure ===";
    static final String END = "=== design-measure: end ===";

    private static final Set<String> OPTIONS = Set.of("dir", "labels", "marketplace", "objects");
    private static final int MAX_PICTURES = 5_000;
    private static final int ATTEMPTS = 3;

    private final ListingAuditor auditor;
    private final AuditContexts contexts;
    private final OcrReader ocr;
    private final PictureLooker looker;
    private final PictureThresholds thresholds;
    /** Null while the search for logos is off (ADR-118). */
    private final LogoGallery gallery;
    private final boolean columns;
    private final DesignObjects objects = DesignObjects.load();

    public DesignMeasureRunner(ListingAuditor auditor, AuditContexts contexts, OcrReader ocr, PictureLooker looker, PictureThresholds thresholds,
                               ObjectProvider<LogoGallery> gallery, ImageTextProperties imageText) {
        this.auditor = auditor;
        this.contexts = contexts;
        this.ocr = ocr;
        this.looker = looker;
        this.thresholds = thresholds;
        this.gallery = gallery.getIfAvailable();
        this.columns = imageText.columns();
    }

    @Override
    public void run(ApplicationArguments args) throws IOException {
        for (String name : args.getOptionNames()) {
            if (!name.contains(".") && !OPTIONS.contains(name)) {
                throw new IllegalArgumentException("Unknown option. design-measure takes --dir, --labels, --marketplace and --objects.");
            }
        }
        Path folder = Path.of(option(args, "dir").orElseThrow(() -> new IllegalArgumentException("Pass the folder of designs as --dir=<folder>.")));
        Marketplace marketplace = Marketplace.valueOf(option(args, "marketplace").orElse("ETSY").toUpperCase(Locale.ROOT));
        // a sidecar told to leave out the object search measures the text alone (ADR-133)
        boolean look = !"false".equals(option(args, "objects").orElse("true")) && looker.state() != SidecarState.OFF;
        Optional<String> labels = option(args, "labels");
        Map<String, Level> labelled = labels.isEmpty() ? Map.of() : labels(Path.of(labels.get()));
        if (ocr.state() != SidecarState.READY || look && looker.state() != SidecarState.READY) {
            throw new IllegalStateException("The AI sidecar is not ready: start it first (trademark-setup.sh pictures on).");
        }
        String report = measure(folder, labelled, labels.isPresent(), marketplace, look);
        // bytes, so that the words do not depend on the encoding of the terminal of a container
        System.out.write((BEGIN + "\n" + report + END + "\n").getBytes(StandardCharsets.UTF_8));
        System.out.flush();
    }

    private static Optional<String> option(ApplicationArguments args, String name) {
        List<String> values = args.getOptionValues(name);
        return values == null || values.isEmpty() || values.get(0).isBlank() ? Optional.empty() : Optional.of(values.get(0).strip());
    }

    /** The level a person gave each file, by file name. A line that says no level stops the job: a wrong total would not show. */
    static Map<String, Level> labels(Path file) throws IOException {
        Map<String, Level> labels = new HashMap<>();
        int line = 0;
        for (String raw : Files.readString(file, StandardCharsets.UTF_8).replace("\uFEFF", "").split("\r?\n")) {
            line++;
            int comma = Math.max(raw.lastIndexOf(','), raw.lastIndexOf(';'));
            if (raw.isBlank()) {
                continue;
            }
            Level level = comma < 0 ? null : level(raw.substring(comma + 1));
            if (level == null) {
                if (line == 1) {
                    continue;
                }
                throw new IllegalArgumentException("Line " + line + " of the labels has no level (FIX, WATCH or OK).");
            }
            labels.put(unquoted(raw.substring(0, comma)), level);
        }
        return labels;
    }

    private static String unquoted(String cell) {
        String value = cell.strip();
        return value.length() >= 2 && value.startsWith("\"") && value.endsWith("\"") ? value.substring(1, value.length() - 1).replace("\"\"", "\"") : value;
    }

    private static Level level(String cell) {
        return switch (Normalizer.normalize(unquoted(cell), Normalizer.Form.NFC).toLowerCase(Locale.ROOT)) {
            case "fix", "cần sửa ngay", "can sua ngay" -> Level.FIX;
            case "watch", "nên xem", "nen xem" -> Level.WATCH;
            case "ok", "ổn", "on" -> Level.OK;
            default -> null;
        };
    }

    /** What one rule said over the whole folder. */
    private static final class Rule {
        private int pictures;
        private int fix;
        private int watch;

        /** What the model reported on one picture; nobody answered, so it is "Nên xem". */
        private void add(int reported) {
            pictures += reported > 0 ? 1 : 0;
            watch += reported;
        }
    }

    private String measure(Path folder, Map<String, Level> labelled, boolean withLabels, Marketplace marketplace, boolean look) throws IOException {
        List<Path> files;
        long others;
        try (Stream<Path> found = Files.list(folder)) {
            List<Path> all = found.filter(Files::isRegularFile).sorted().toList();
            files = all.stream().filter(DesignMeasureRunner::isPicture).limit(MAX_PICTURES).toList();
            others = all.size() - files.size();
        }
        if (files.isEmpty()) {
            throw new IllegalArgumentException("The folder has no JPEG or PNG file.");
        }
        UUID nobody = UUID.randomUUID();
        AuditContexts.Context context = contexts.of(nobody, marketplace.name(), null);
        ListingAuditor.Env env = auditor.designEnv(nobody, marketplace, context);

        Map<Level, Integer> levels = new EnumMap<>(Level.class);
        Map<Level, Map<Level, Integer>> against = new EnumMap<>(Level.class);
        Map<String, Rule> rules = new TreeMap<>();
        Set<String> seen = new HashSet<>();
        List<Long> reading = new ArrayList<>();
        List<Long> checking = new ArrayList<>();
        List<Long> looking = new ArrayList<>();
        List<Long> whole = new ArrayList<>();
        int unread = 0;
        int unlooked = 0;
        int incomplete = 0;
        Rule things = new Rule();
        Rule characters = new Rule();
        Rule logos = new Rule();
        boolean compare = look && gallery != null && !gallery.refresh().empty();
        for (Path file : files) {
            byte[] image;
            try {
                image = Files.readAllBytes(file);
            } catch (IOException e) {
                throw new IllegalStateException("A file of the folder could not be read (" + e.getClass().getSimpleName() + ").");
            }
            long start = System.nanoTime();
            ImageText.Assembled read = ImageText.assemble(read(image), columns);
            long afterReading = System.nanoTime();
            ListingAuditor.DesignDraft draft = auditor.checkDesign(env, null, UUID.randomUUID(), read.status().name(), read.text());
            long afterCheck = System.nanoTime();
            Level level = DesignChecks.level(draft.findings(), draft.complete());
            List<DesignObjects.Detected> detected = List.of();
            int alike = 0;
            if (look) {
                LookReading looked = look(image, compare);
                if (looked.status() == LookReading.Status.DONE) {
                    detected = objects.detected(looked.found(), thresholds);
                    alike = compare ? LogoGallery.shown(gallery.nearest(looked.model(), looked.vectors()), thresholds).size() : 0;
                } else {
                    unlooked++;
                }
            }
            long end = System.nanoTime();
            if (!detected.isEmpty() || alike > 0) {
                int ofPeople = (int) detected.stream().filter(one -> one.object().character()).count();
                characters.add(ofPeople);
                things.add(detected.size() - ofPeople);
                logos.add(alike);
                level = level == Level.OK ? Level.WATCH : level;
            }
            unread += read.status() == ImageText.Status.FAILED || read.status() == ImageText.Status.INCOMPLETE ? 1 : 0;
            incomplete += draft.complete() ? 0 : 1;
            levels.merge(level, 1, Integer::sum);
            count(rules, draft.findings());
            String name = file.getFileName().toString();
            Level label = labelled.get(name);
            if (label != null) {
                seen.add(name);
                against.computeIfAbsent(label, key -> new EnumMap<>(Level.class)).merge(level, 1, Integer::sum);
            }
            reading.add(afterReading - start);
            checking.add(afterCheck - afterReading);
            if (look) {
                looking.add(end - afterCheck);
            }
            whole.add(end - start);
        }

        StringBuilder out = new StringBuilder();
        out.append("Ruleset ").append(context.trademarkRuleset()).append("; catalog: ")
                .append(context.catalogVersion() == null ? "không có (chưa ảnh nào kiểm xong)" : context.catalogVersion()).append('\n');
        out.append("Danh sách vật thể và nhân vật: ").append(look ? objects.version() + (thresholds.fromOperator() ? " (ngưỡng của máy chủ này)"
                : " (ngưỡng ban đầu, chưa được kiểm chứng)") : "không tìm").append('\n');
        if (look && gallery != null) {
            out.append("Thư viện logo: ").append(gallery.state().logos()).append(" logo\n");
        }
        out.append("Ảnh đã kiểm: ").append(files.size()).append("; tệp khác bị bỏ qua: ").append(others).append('\n');
        out.append("Chưa đọc hết chữ: ").append(unread).append("; chưa kiểm xong: ").append(incomplete);
        if (look) {
            out.append("; chưa tìm được vật thể: ").append(unlooked);
        }
        out.append("\n\nẢnh theo mức\n");
        for (Level level : Level.values()) {
            out.append(row(name(level), levels.getOrDefault(level, 0), files.size()));
        }
        out.append("\nPhát hiện theo quy tắc (số ảnh; số phát hiện Cần sửa ngay / Nên xem)\n");
        if (look) {
            rules.put("design_objects", things);
            rules.put("design_characters", characters);
            if (compare) {
                rules.put("design_logos", logos);
            }
        }
        rules.forEach((rule, r) -> out.append(String.format(Locale.ROOT, "  %-28s %5d ảnh; %d / %d\n", rule, r.pictures, r.fix, r.watch)));
        if (withLabels) {
            out.append("\nSo với nhãn của người (hàng: nhãn; cột: Cần sửa ngay / Nên xem / Ổn)\n");
            for (Level label : Level.values()) {
                Map<Level, Integer> got = against.getOrDefault(label, Map.of());
                out.append(String.format(Locale.ROOT, "  %-14s %d / %d / %d\n", name(label), got.getOrDefault(Level.FIX, 0), got.getOrDefault(Level.WATCH, 0),
                        got.getOrDefault(Level.OK, 0)));
            }
            Map<Level, Integer> bad = against.getOrDefault(Level.FIX, Map.of());
            Map<Level, Integer> good = against.getOrDefault(Level.OK, Map.of());
            out.append("  Bỏ sót: nhãn Cần sửa ngay mà máy nói Nên xem ").append(bad.getOrDefault(Level.WATCH, 0)).append(", nói Ổn ")
                    .append(bad.getOrDefault(Level.OK, 0)).append('\n');
            out.append("  Báo nhầm: nhãn Ổn mà máy nói Cần sửa ngay ").append(good.getOrDefault(Level.FIX, 0)).append(", nói Nên xem ")
                    .append(good.getOrDefault(Level.WATCH, 0)).append('\n');
            out.append("  Ảnh không có nhãn: ").append(files.size() - seen.size()).append("; nhãn không có ảnh: ").append(labelled.size() - seen.size()).append('\n');
        }
        out.append("\nThời gian mỗi ảnh, giây (giữa / 95% / lâu nhất)\n");
        out.append(times("đọc chữ", reading)).append(times("kiểm chữ", checking));
        if (look) {
            out.append(times("tìm vật thể", looking));
        }
        return out.append(times("cả ảnh", whole)).toString();
    }

    private static boolean isPicture(Path file) {
        String name = file.getFileName().toString().toLowerCase(Locale.ROOT);
        return name.endsWith(".png") || name.endsWith(".jpg") || name.endsWith(".jpeg");
    }

    /** A sidecar that is busy or slow once is asked again; one that stays silent makes the picture unread, which the totals say. */
    private OcrReading read(byte[] image) {
        OcrReading reading = ocr.read(image);
        for (int i = 1; i < ATTEMPTS && reading.status() == OcrReading.Status.NOT_READY; i++) {
            reading = ocr.read(image);
        }
        return reading;
    }

    private LookReading look(byte[] image, boolean vectors) {
        LookReading reading = vectors ? looker.lookWithVectors(image) : looker.look(image);
        for (int i = 1; i < ATTEMPTS && reading.status() == LookReading.Status.NOT_READY; i++) {
            reading = vectors ? looker.lookWithVectors(image) : looker.look(image);
        }
        return reading;
    }

    private static void count(Map<String, Rule> rules, List<NewFinding> findings) {
        Set<String> here = new HashSet<>();
        for (NewFinding finding : findings) {
            Rule rule = rules.computeIfAbsent(finding.ruleId(), key -> new Rule());
            rule.pictures += here.add(finding.ruleId()) ? 1 : 0;
            if (finding.level().weight() >= 3) {
                rule.fix++;
            } else {
                rule.watch++;
            }
        }
    }

    private static String name(Level level) {
        return switch (level) {
            case FIX -> "Cần sửa ngay";
            case WATCH -> "Nên xem";
            case OK -> "Ổn";
        };
    }

    private static String row(String name, int count, int all) {
        return String.format(Locale.ROOT, "  %-14s %5d (%.1f%%)\n", name, count, 100.0 * count / all);
    }

    private static String times(String name, List<Long> nanos) {
        long[] sorted = nanos.stream().mapToLong(Long::longValue).sorted().toArray();
        return String.format(Locale.ROOT, "  %-14s %.2f / %.2f / %.2f\n", name, at(sorted, 0.5), at(sorted, 0.95), sorted[sorted.length - 1] / 1e9);
    }

    private static double at(long[] sorted, double part) {
        return sorted[(int) Math.min(sorted.length - 1L, Math.max(0, Math.ceil(part * sorted.length) - 1))] / 1e9;
    }
}
