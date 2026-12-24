package com.thanhdatpb.listingguard.api.app.listings;

import com.thanhdatpb.listingguard.api.app.look.PictureObjectsView.SeenObject;
import com.thanhdatpb.listingguard.api.console.workspace.FindingsPanel;
import com.thanhdatpb.listingguard.api.workspace.ListingEditor;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditModels.StoredAudit;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditModels.StoredFinding;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditTypes.Level;
import com.thanhdatpb.listingguard.api.workspace.audit.FieldTexts;
import com.thanhdatpb.listingguard.api.workspace.audit.ListingAuditor;
import com.thanhdatpb.listingguard.api.workspace.bulk.PhraseEdit;
import com.thanhdatpb.listingguard.api.workspace.family.FamilyOps;
import com.thanhdatpb.listingguard.api.workspace.requirements.TemplateFinding;
import com.thanhdatpb.listingguard.api.workspace.requirements.TemplateMerge;
import com.thanhdatpb.listingguard.image.look.DesignObjects;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * What the checks found in a whole set, put together by cause (ADR-125): one mark, one missing column or one rule is one thing to do, in however many rows and
 * pictures it stands. Pure: it groups what it is given and reads nothing, so that a cause the browser names is worked out again from the stored results by the same
 * code that drew its card.
 */
final class ListingCauses {

    enum Kind {
        /** A name, by the mark the finding names, whatever found it. */
        MARK,
        /** A column the template or the marketplace requires, and that is empty. */
        MISSING,
        /** Any other rule. */
        RULE,
        /** A picture like a design that was taken down. */
        LIKE,
        /** Something drawn on a picture. */
        OBJECT
    }

    /** A row whose stored result is of what is stored now; {@code cells} says which cell of {@code columns} a field of a finding is in. */
    record Row(int index, Listing listing, StoredAudit audit, List<StoredFinding> findings, Function<String, FindingsPanel.Binding> cells) {
    }

    /** Something seen on a picture of a row. */
    record Seen(int row, UUID picture, SeenObject object) {
    }

    /**
     * Where a cause stands: a cell of a row, the text printed on its product ({@code column} is {@link ListingEditor#DESIGN_KEY}), one of its pictures, or, with
     * neither, the row. {@code whole} is a cell that holds a list, in which a finding has no position.
     */
    record Place(int row, StoredFinding finding, SeenObject object, UUID picture, String column, boolean whole) {

        /** On the product and not in a text of the listing. */
        boolean print() {
            return picture != null || ListingEditor.DESIGN_KEY.equals(column);
        }

        boolean cell() {
            return column != null && !print();
        }

        int weight() {
            return finding != null ? finding.level().weight() : DesignObjects.Level.FIX.name().equals(object.level()) ? 3 : 2;
        }

        /** What makes two findings one place: a picture and the printed text are one each, a cell is one for each position in it. */
        private String key() {
            return print() ? row + "|" + (picture == null ? column : picture)
                    : row + "|" + (column == null ? Objects.toString(finding.field(), "") : column) + "|" + (whole || !finding.hasSpan() ? "" : finding.spanStart());
        }
    }

    /** @param found every finding of the cause; {@link #places} says where they are, each place once */
    record Cause(String id, Kind kind, List<Place> found) {

        int weight() {
            return found.stream().mapToInt(Place::weight).max().orElse(0);
        }

        /** The place where it is worst first, then in the order of the rows. */
        Place worst() {
            return found.stream().max(Comparator.comparingInt(Place::weight).thenComparing(Comparator.comparingInt(Place::row).reversed())).orElseThrow();
        }

        /** Each place once, with the worst that was found there. */
        List<Place> places() {
            Map<String, Place> places = new LinkedHashMap<>();
            found.forEach(place -> places.merge(place.key(), place, (one, other) -> other.weight() > one.weight() ? other : one));
            return List.copyOf(places.values());
        }

        List<Integer> rows() {
            return found.stream().map(Place::row).distinct().sorted().toList();
        }
    }

    private static final Pattern CELL = Pattern.compile("c-\\d+-(\\d+)");
    /** Columns whose value is each row's own: no value of another row is put forward for them. */
    private static final Pattern OWN = Pattern.compile("sku|upc|ean|gtin|barcode|asin|productid|image|photo|picture|url");

    private ListingCauses() {
    }

    /** The causes, the worst first: by level, then by the number of places. */
    static List<Cause> of(List<Row> rows, List<ListingEditor.Field> columns, List<Seen> seen) {
        Map<String, Cause> causes = new LinkedHashMap<>();
        for (Row row : rows) {
            boolean[] twins = TemplateMerge.mergedAway(row.findings(), StoredFinding::ruleId, StoredFinding::field, f -> f.level().weight());
            for (int i = 0; i < twins.length; i++) {
                StoredFinding finding = row.findings().get(i);
                // that a picture was not read is said of the pictures, and what is only noted is no work
                if (!twins[i] && finding.level() != Level.INFO && !ListingAuditor.PICTURE_PACK.equals(finding.pack())) {
                    Place place = place(row, finding, columns);
                    Kind kind = kind(finding);
                    causes.computeIfAbsent(id(kind, finding, place), id -> new Cause(id, kind, new ArrayList<>())).found().add(place);
                }
            }
        }
        for (Seen one : seen) {
            if (!DesignObjects.Level.OK.name().equals(one.object().level())) {
                causes.computeIfAbsent("o:" + one.object().code(), id -> new Cause(id, Kind.OBJECT, new ArrayList<>())).found()
                        .add(new Place(one.row(), null, one.object(), one.picture(), null, false));
            }
        }
        return causes.values().stream().sorted(Comparator.comparingInt(Cause::weight).thenComparingInt(cause -> cause.places().size()).reversed()).toList();
    }

    private static Kind kind(StoredFinding finding) {
        return ListingAuditor.TAKEDOWN_PACK.equals(finding.pack()) ? Kind.LIKE : finding.mark() != null ? Kind.MARK
                : TemplateFinding.REQUIRED_MISSING.equals(finding.ruleId()) || TemplateMerge.LEGACY_RULE.equals(finding.ruleId()) ? Kind.MISSING : Kind.RULE;
    }

    private static String id(Kind kind, StoredFinding finding, Place place) {
        String column = place.column() == null ? Objects.toString(finding.field(), "") : place.column();
        return switch (kind) {
            case MARK -> "m:" + finding.mark().strip().toLowerCase(Locale.ROOT);
            case MISSING -> "c:" + column;
            case LIKE -> "d:" + finding.ruleId();
            // a value outside its list is one thing to do for each column
            default -> "r:" + finding.pack() + ":" + finding.ruleId() + (TemplateFinding.PACK.equals(finding.pack()) ? ":" + column : "");
        };
    }

    private static Place place(Row row, StoredFinding finding, List<ListingEditor.Field> columns) {
        String field = finding.field();
        if (finding.assetId() != null) {
            return new Place(row.index(), finding, null, finding.assetId(), null, false);
        }
        if (ListingAuditor.DESIGN_TEXT_FIELD.equals(field)) {
            return new Place(row.index(), finding, null, null, ListingEditor.DESIGN_KEY, false);
        }
        FindingsPanel.Binding cell = field == null || field.isEmpty() ? null : row.cells().apply(field);
        Matcher at = cell == null ? null : CELL.matcher(cell.inputId());
        return at != null && at.matches() ? new Place(row.index(), finding, null, null, columns.get(Integer.parseInt(at.group(1))).key(), cell.whole())
                : new Place(row.index(), finding, null, null, null, false);
    }

    // ------------------------------------------------------------------ words

    /** The words a finding stands on, as the listing has them; empty for one without a position. */
    static Optional<String> words(Row row, StoredFinding finding) {
        if (!finding.hasSpan() || finding.field() == null) {
            return Optional.empty();
        }
        String text = ListingAuditor.DESIGN_TEXT_FIELD.equals(finding.field()) ? row.listing().designText() : FieldTexts.of(row.listing().fields()).get(finding.field());
        return text == null || finding.spanStart() < 0 || finding.spanEnd() > text.length() || finding.spanStart() >= finding.spanEnd() ? Optional.empty()
                : Optional.of(text.substring(finding.spanStart(), finding.spanEnd())).filter(words -> !words.isBlank());
    }

    /**
     * What is looked for when a cause is replaced in the texts: the words its findings stand on, and the mark; the longest first, so that a part of one is not
     * replaced before the whole. Empty when the cause names no mark and its findings do not all stand on the same words: then there is nothing to replace by one.
     */
    static List<String> phrases(Cause cause, List<Row> rows) {
        Map<Integer, Row> byIndex = byIndex(rows);
        Set<String> found = new TreeSet<>(Comparator.comparingInt(String::length).reversed().thenComparing(String.CASE_INSENSITIVE_ORDER));
        boolean everywhere = true;
        for (Place place : cause.found()) {
            if (place.cell()) {
                Optional<String> words = words(byIndex.get(place.row()), place.finding()).map(String::strip);
                words.ifPresent(found::add);
                everywhere &= words.isPresent();
            }
        }
        if (cause.kind() == Kind.MARK) {
            found.add(cause.worst().finding().mark().strip());
            return List.copyOf(found);
        }
        return cause.kind() == Kind.RULE && everywhere && found.size() == 1 ? List.copyOf(found) : List.of();
    }

    private static Map<Integer, Row> byIndex(List<Row> rows) {
        Map<Integer, Row> byIndex = new TreeMap<>();
        rows.forEach(row -> byIndex.put(row.index(), row));
        return byIndex;
    }

    /** The words of a cause replaced by others, or taken out, in every cell of a text it was found in; {@code values} are the rows as they are on the screen. */
    static FamilyOps.Plan replace(Cause cause, List<Row> rows, List<FamilyOps.Row> values, String replacement) {
        List<String> phrases = phrases(cause, rows);
        List<FamilyOps.Change> changes = new ArrayList<>();
        Map<UUID, FamilyOps.Row> shown = new LinkedHashMap<>();
        values.forEach(row -> shown.put(row.id(), row));
        Set<String> done = new LinkedHashSet<>();
        for (Place place : cause.found()) {
            FamilyOps.Row row = place.cell() ? shown.get(byIndex(rows).get(place.row()).listing().id()) : null;
            if (row == null || !done.add(row.id() + "|" + place.column())) {
                continue;
            }
            String before = row.value(place.column());
            String after = before;
            for (String phrase : phrases) {
                // a phrase that begins or ends with a sign has no word boundary there
                boolean word = Character.isLetterOrDigit(phrase.codePointAt(0)) && Character.isLetterOrDigit(phrase.codePointBefore(phrase.length()));
                after = PhraseEdit.apply(after, new PhraseEdit.Options(phrase, replacement, word, true)).text();
            }
            if (!after.equals(before)) {
                changes.add(new FamilyOps.Change(row.id(), row.sku(), place.column(), before, after));
            }
        }
        return new FamilyOps.Plan(List.copyOf(changes), List.of(), done.size());
    }

    // ------------------------------------------------------------------ a missing column

    /** One value put into the cells of a missing column that are still empty. */
    static FamilyOps.Plan fill(Cause cause, List<Row> rows, List<FamilyOps.Row> values, String value) {
        Set<UUID> missing = new LinkedHashSet<>();
        Map<Integer, Row> byIndex = byIndex(rows);
        cause.found().stream().filter(Place::cell).forEach(place -> missing.add(byIndex.get(place.row()).listing().id()));
        String column = cause.worst().column();
        return new FamilyOps.Plan(values.stream().filter(row -> missing.contains(row.id()) && row.value(column).isBlank() && !value.isBlank())
                .map(row -> new FamilyOps.Change(row.id(), row.sku(), column, row.value(column), value.strip())).toList(), List.of(), missing.size());
    }

    /** What the other rows say of a missing column. */
    enum Others {
        /** They all have the same value. */
        AGREE,
        /** None has one. */
        NONE,
        DIFFER
    }

    record Proposal(Others others, String value) {
    }

    /**
     * What to put into a missing column: the value every other row has. One row alone is not asked for a column of the variants ({@code varying}, by header) or one
     * whose value names the row, such as a barcode or a picture.
     */
    static Proposal proposal(ListingEditor.Field column, Collection<Listing> members, Set<String> varying) {
        List<String> given = members.stream().map(member -> Objects.toString(member.data().get(column.key()), "").strip()).filter(value -> !value.isEmpty()).toList();
        if (given.isEmpty()) {
            return new Proposal(Others.NONE, "");
        }
        boolean own = varying.contains(column.header()) || Stream.of(column.key(), column.header()).map(FamilyOps::normalize).anyMatch(name -> OWN.matcher(name).find());
        return given.stream().distinct().count() == 1 && (given.size() > 1 || !own) ? new Proposal(Others.AGREE, given.get(0)) : new Proposal(Others.DIFFER, "");
    }
}
