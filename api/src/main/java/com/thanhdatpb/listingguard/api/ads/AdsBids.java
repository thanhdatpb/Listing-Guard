package com.thanhdatpb.listingguard.api.ads;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceProperties;
import com.thanhdatpb.listingguard.workspace.sheets.*;
import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.*;
import java.util.regex.Pattern;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import static com.thanhdatpb.listingguard.api.ads.AdsModels.*;

/**
 * The suggested bids of new SKUs (ADR-100): a file a person exported by hand with keywords and Amazon's three levels. The layout is not verified, so columns
 * are found by name. Only keywords and numbers are read. No bid is ever made up: a keyword without one keeps what the plan already has.
 */
@Component
@AdsEnabled
public class AdsBids {
    private static final Pattern AMOUNT = Pattern.compile("\\d{1,7}(\\.\\d{1,4})?");
    private final Map<String, List<String>> aliases;
    private final SheetLimits limits;

    public AdsBids(ObjectMapper mapper, WorkspaceProperties properties) throws IOException {
        try (var input = new ClassPathResource("ads/bid-aliases.json").getInputStream()) {
            aliases = mapper.readValue(input, new TypeReference<>() {});
        }
        limits = properties.exportLimits();
    }

    public static String keywordKey(String keyword) {
        return keyword == null ? "" : keyword.strip().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
    }

    public static String matchKey(String matchType) {
        return keywordKey(matchType);
    }

    public static String key(String keyword, String matchType) {
        return AdsSheets.key(keywordKey(keyword), matchKey(matchType));
    }

    /** The suggestion for a keyword row: of its match type, else the one the file gave without a match type. */
    public static Optional<Bid> lookup(Map<String, Bid> bids, Row row) {
        Bid exact = bids.get(key(row.keyword(), row.matchType()));
        return Optional.ofNullable(exact != null ? exact : bids.get(key(row.keyword(), "")));
    }

    /** Rows that take a suggestion: a new positive keyword. An update of a running keyword is bid optimisation, which is out of scope. */
    public static boolean takesSuggestion(Row row) {
        return row.entity() == Entity.KEYWORD && !row.negative() && row.operation() == Operation.CREATE;
    }

    /** Rounded to cents and kept inside the limits of the marketplace. */
    public static BigDecimal within(BigDecimal value, Limits bounds) {
        return value.setScale(2, RoundingMode.HALF_UP).max(bounds.bidMin()).min(bounds.bidMax());
    }

    public List<Bid> parse(byte[] bytes, String sheet, int headerRow) {
        String name = sheet == null || sheet.isBlank() ? SheetReader.inspect(bytes, limits).sheets().getFirst().name() : sheet;
        var grid = SheetReader.read(bytes, name, limits);
        if (headerRow < 1 || headerRow > grid.rowCount()) { throw AdsFailure.invalid("header-row"); }
        var headers = grid.row(headerRow);
        var columns = new HashMap<String, Integer>();
        for (var alias : aliases.entrySet()) {
            for (int c = 0; c < headers.size(); c++) {
                String header = headers.get(c).strip();
                if (alias.getValue().stream().anyMatch(header::equalsIgnoreCase) && columns.putIfAbsent(alias.getKey(), c) != null) {
                    throw AdsFailure.invalid("bid-columns");
                }
            }
        }
        if (!columns.keySet().containsAll(List.of("keyword", "low", "suggested", "high"))) { throw AdsFailure.invalid("bid-columns"); }
        var found = new LinkedHashMap<String, Bid>();
        for (int n = headerRow + 1; n <= grid.rowCount(); n++) {
            var cells = grid.row(n);
            if (cells.stream().allMatch(String::isBlank)) { continue; }
            String keyword = cell(cells, columns.get("keyword")).strip();
            String match = cell(cells, columns.get("matchType")).strip();
            BigDecimal low = amount(cell(cells, columns.get("low")), n);
            BigDecimal suggested = amount(cell(cells, columns.get("suggested")), n);
            BigDecimal high = amount(cell(cells, columns.get("high")), n);
            if (low == null && suggested == null && high == null) { continue; }
            if (keyword.isEmpty() || keyword.length() > 200 || match.length() > 40) { throw row("bid-row", n); }
            var bid = new Bid(keyword, match, low, suggested, high);
            var earlier = found.putIfAbsent(key(keyword, match), bid);
            if (earlier != null && !(same(earlier.low(), low) && same(earlier.suggested(), suggested) && same(earlier.high(), high))) {
                throw row("bid-duplicate", n);
            }
        }
        if (found.isEmpty()) { throw AdsFailure.invalid("bid-empty"); }
        return List.copyOf(found.values());
    }

    private static boolean same(BigDecimal a, BigDecimal b) {
        return a == null ? b == null : b != null && a.compareTo(b) == 0;
    }

    private static String cell(List<String> cells, Integer column) {
        return column == null || column >= cells.size() ? "" : cells.get(column);
    }

    /** Null for an empty cell. A comma or a word is refused rather than guessed at. */
    private static BigDecimal amount(String text, int line) {
        String value = text.replace("USD", "").replace("$", "").strip();
        if (value.isEmpty() || value.equals("-") || value.equals("—")) { return null; }
        if (!AMOUNT.matcher(value).matches()) { throw row("bid-number", line); }
        var number = new BigDecimal(value);
        if (number.signum() <= 0) { throw row("bid-number", line); }
        return number;
    }

    private static AdsFailure row(String code, int line) {
        var failure = AdsFailure.invalid(code);
        failure.getBody().setProperty("at", "#" + line);
        return failure;
    }
}
