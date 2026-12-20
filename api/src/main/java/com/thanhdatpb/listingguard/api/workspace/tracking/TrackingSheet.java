package com.thanhdatpb.listingguard.api.workspace.tracking;

import com.thanhdatpb.listingguard.api.workspace.StandardTargets;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * What the import knows about a tracking sheet before anybody confirms it: the words a header may be written with (Vietnamese or English,
 * compared without accents, case, spaces and signs), the row the headers are probably on, and how a date is written. Every answer is a
 * suggestion the person sees and may change.
 */
public final class TrackingSheet {

    /** What a column of the sheet may feed. The order is the order a screen offers them. */
    public enum Target {
        SKU, ACCOUNT, ITEM_ID, OWNER, TITLE, PRODUCT_TYPE, STATUS, LIVE_STATE, DESIGN, DESIGN_TEXT, NOTE, POSTED_ON
    }

    private static final Map<Target, Set<String>> NAMES = new LinkedHashMap<>();

    static {
        NAMES.put(Target.SKU, Set.of("sku", "masku", "sellersku", "itemsku", "mahang", "masanpham", "masp"));
        NAMES.put(Target.ACCOUNT, Set.of("account", "store", "shop", "selleraccount", "accountname", "storename", "shopname", "taikhoan",
                "tentaikhoan", "cuahang", "tencuahang", "gianhang", "taikhoanban"));
        NAMES.put(Target.ITEM_ID, Set.of("asin", "marketplaceitemid", "listingid", "maasin"));
        NAMES.put(Target.OWNER, Set.of("owner", "assignee", "pic", "seller", "nguoiphutrach", "phutrach", "nguoilam", "nhanvien", "nguoidang"));
        NAMES.put(Target.TITLE, Set.of("title", "producttitle", "listingtitle", "productname", "itemname", "name", "tieude", "tensanpham",
                "tenlisting"));
        NAMES.put(Target.PRODUCT_TYPE, Set.of("producttype", "type", "loaisanpham", "loaisp", "dongsanpham"));
        NAMES.put(Target.STATUS, Set.of("status", "listingstatus", "trangthai", "trangthailisting", "tinhtrang", "tiendo"));
        NAMES.put(Target.LIVE_STATE, Set.of("livestate", "livestatus", "marketplacestatus", "amazonstatus", "trangthaisan",
                "trangthaitrensan", "trangthailive", "tinhtranglive"));
        NAMES.put(Target.DESIGN, Set.of("design", "designlink", "linkdesign", "designcode", "madesign", "filedesign", "linkthietke",
                "mathietke", "thietke"));
        NAMES.put(Target.DESIGN_TEXT, Set.of("designtext", "textondesign", "textonproduct", "printedtext", "chuinthietke", "chuintrenthietke",
                "chutrenthietke", "chuin"));
        NAMES.put(Target.NOTE, Set.of("note", "notes", "comment", "comments", "ghichu", "luuy"));
        NAMES.put(Target.POSTED_ON, Set.of("posteddate", "dateposted", "postdate", "publishdate", "listeddate", "ngaydang", "ngayup",
                "ngaylist", "ngaylenlisting", "ngaydanglisting"));
    }

    private static final int SCAN_ROWS = 40;
    private static final Pattern ISO = Pattern.compile("(\\d{4})[-/.](\\d{1,2})[-/.](\\d{1,2})(?:[ T].*)?");
    private static final Pattern SHORT = Pattern.compile("(\\d{1,2})[-/.](\\d{1,2})[-/.](\\d{2}|\\d{4})(?:[ T].*)?");

    private TrackingSheet() {
    }

    public static String key(String header) {
        return StandardTargets.normalize(header);
    }

    public static Optional<Target> suggest(String header) {
        String word = key(header);
        return word.isEmpty() ? Optional.empty()
                : NAMES.entrySet().stream().filter(entry -> entry.getValue().contains(word)).map(Map.Entry::getKey).findFirst();
    }

    /**
     * The 1-based row that looks most like the headers: the one of the first rows that names the most targets; else the first row with two
     * or more cells; else row 1.
     */
    public static int headerRow(List<List<String>> rows) {
        int best = 0;
        int bestScore = 0;
        int firstWithCells = 0;
        for (int i = 0; i < Math.min(rows.size(), SCAN_ROWS); i++) {
            List<String> cells = rows.get(i);
            long filled = cells.stream().filter(cell -> cell != null && !cell.isBlank()).count();
            int known = (int) cells.stream().filter(cell -> suggest(cell).isPresent()).count();
            if (firstWithCells == 0 && filled >= 2) {
                firstWithCells = i + 1;
            }
            if (known > bestScore) {
                best = i + 1;
                bestScore = known;
            }
        }
        return best > 0 ? best : Math.max(firstWithCells, 1);
    }

    /**
     * The dates of one column, in the order of the values. A short date is read day first, as it is written in Vietnam, unless some value
     * of the column can only be read month first (a sheet downloaded with an English locale). A value that is no date is empty.
     */
    public static List<Optional<LocalDate>> dates(List<String> values) {
        boolean dayFirstSeen = false;
        boolean monthFirstSeen = false;
        for (String value : values) {
            Matcher m = SHORT.matcher(value.strip());
            if (m.matches()) {
                dayFirstSeen |= Integer.parseInt(m.group(1)) > 12;
                monthFirstSeen |= Integer.parseInt(m.group(2)) > 12;
            }
        }
        boolean monthFirst = monthFirstSeen && !dayFirstSeen;
        List<Optional<LocalDate>> found = new ArrayList<>(values.size());
        for (String value : values) {
            found.add(date(value.strip(), monthFirst));
        }
        return found;
    }

    private static Optional<LocalDate> date(String value, boolean monthFirst) {
        try {
            Matcher iso = ISO.matcher(value);
            if (iso.matches()) {
                return Optional.of(LocalDate.of(Integer.parseInt(iso.group(1)), Integer.parseInt(iso.group(2)), Integer.parseInt(iso.group(3))));
            }
            Matcher m = SHORT.matcher(value);
            if (m.matches()) {
                int first = Integer.parseInt(m.group(1));
                int second = Integer.parseInt(m.group(2));
                int year = Integer.parseInt(m.group(3));
                return Optional.of(LocalDate.of(year < 100 ? 2000 + year : year, monthFirst ? first : second, monthFirst ? second : first));
            }
        } catch (DateTimeException notADate) {
            return Optional.empty();
        }
        return Optional.empty();
    }
}
