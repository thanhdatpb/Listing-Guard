package com.thanhdatpb.listingguard.api.trademark.tsdr;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.thanhdatpb.listingguard.api.trademark.tsdr.TsdrStatusStore.Details;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.time.LocalDate;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;
import javax.xml.XMLConstants;
import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamReader;

/**
 * Reads the status of one mark out of a TSDR answer (ADR-009, "TSDR status check"): an XML document or a JSON document, told
 * apart by their first character. It looks for the names the settings give ({@link TsdrProperties.Fields}, unverified),
 * anywhere in the document, and takes the first plain value of the first name that has one. A name may say what the value is in
 * ({@code ApplicationNumber/ApplicationNumberText}). It never guesses: an answer with no status code is {@link Unparseable}, and
 * its text is never copied into a message.
 *
 * <p>What it reads beside the status (the owner, the registration number, the goods) never fails an answer: a value that is not
 * there is null. The XML is read as a stream with no DTD and no external entity. Only the values of those names are kept.
 */
public final class TsdrStatusParser {

    /**
     * What an answer says. {@code description} and {@code date} may be null.
     *
     * @param serial  the serial number the document says it is about, as it writes it, or null when it does not say
     * @param details the owner, the registration number and the goods; what is missing or not plain is null and never an error
     */
    public record Parsed(String code, String description, LocalDate date, String serial, Details details) {
    }

    /**
     * What the settings meet in a document, with none of its values.
     *
     * @param names  for each setting of names, those that have a value
     * @param owners how many different names of owners there are
     */
    record Seen(Map<String, List<String>> names, int owners) {
    }

    /** The answer cannot be read as a status. The message names the problem, never the answer's text. */
    public static final class Unparseable extends Exception {
        Unparseable(String message) {
            super(message, null, false, false);
        }
    }

    private static final ObjectMapper JSON = new ObjectMapper();
    /** One more than anything stored, so that what is cut says so. */
    private static final int MAX_VALUE_CHARS = 2001;
    /** How many values of one name are kept. */
    private static final int MAX_VALUES = 200;
    /** The part of a name that stands for any one element or field. */
    private static final String ANY = "*";

    private final TsdrProperties.Fields names;

    public TsdrStatusParser(TsdrProperties.Fields names) {
        this.names = names;
    }

    public Parsed parse(byte[] body) throws Unparseable {
        Found found = read(body);
        String code = found.first(names.statusCodeNames());
        if (code == null) {
            throw new Unparseable("The answer holds no status code under the configured names "
                    + "(listing-guard.trademark.tsdr.fields.status-code-names).");
        }
        if (!code.matches("[A-Za-z0-9]{1,16}")) {
            throw new Unparseable("The status code in the answer is not a short code of letters and digits.");
        }
        return new Parsed(code, found.first(names.statusDescriptionNames()), date(found.first(names.statusDateNames())),
                found.first(names.serialNumberNames()), new Details(owner(found), registration(found), goods(found)));
    }

    /** Which of the names have a value in this document, for the operator who has to correct them. */
    Seen seen(byte[] body) throws Unparseable {
        Found found = read(body);
        Map<String, List<String>> named = new LinkedHashMap<>();
        names.all().forEach((setting, wanted) -> named.put(setting, wanted.stream().filter(name -> !found.all(name).isEmpty()).toList()));
        return new Seen(named, different(owners(found)));
    }

    // --- beside the status ---

    /** The names of owners, in document order: those of the first name of the settings that has any. */
    private List<String> owners(Found found) {
        return found.all(names.ownerNames()).stream().map(Found.Value::text).toList();
    }

    private static int different(List<String> owners) {
        return (int) owners.stream().map(owner -> owner.toLowerCase(Locale.ROOT)).distinct().count();
    }

    /** The one owner a document names. When it names different ones the settings say which, and by default none is said. */
    private String owner(Found found) {
        List<String> owners = owners(found);
        if (owners.isEmpty()) {
            return null;
        }
        String owner = different(owners) == 1 ? owners.get(0) : switch (names.ownerWhenSeveral()) {
            case NONE -> null;
            case FIRST -> owners.get(0);
            case LAST -> owners.get(owners.size() - 1);
        };
        return shortened(owner, TsdrStatusStore.MAX_OWNER_CHARS);
    }

    /** The registration number; a pending application has none, or only zeros. */
    private String registration(Found found) {
        String number = found.first(names.registrationNumberNames());
        return number != null && number.matches("[0-9]{1,8}") && !number.matches("0+") ? number : null;
    }

    /** One line for each class, in document order. */
    private String goods(Found found) {
        Map<Integer, String> classes = new HashMap<>();
        found.all(names.goodsClassNames()).forEach(value -> classes.putIfAbsent(value.holder(), goodsClass(value.text())));
        String lines = found.all(names.goodsTextNames()).stream().map(value -> {
            String goodsClass = classes.getOrDefault(value.holder(), "");
            return (goodsClass.isEmpty() ? "" : goodsClass + ": ") + value.text();
        }).distinct().collect(Collectors.joining("\n"));
        return lines.isEmpty() ? null : shortened(lines, TsdrStatusStore.MAX_GOODS_CHARS);
    }

    /** {@code 025} is class 25; what is not a class of the register is left out. */
    private static String goodsClass(String text) {
        return text.matches("[0-9]{1,3}|[A-Za-z]") ? text.replaceFirst("^0+", "").toUpperCase(Locale.ROOT) : "";
    }

    private static String shortened(String text, int max) {
        return text == null || text.codePointCount(0, text.length()) <= max ? text : TsdrStatusStore.bounded(text, max - 1) + "…";
    }

    // --- the document ---

    private Found read(byte[] body) throws Unparseable {
        int start = 0;
        if (body.length >= 3 && (body[0] & 0xFF) == 0xEF && (body[1] & 0xFF) == 0xBB && (body[2] & 0xFF) == 0xBF) {
            start = 3;
        }
        while (start < body.length && Character.isWhitespace(body[start])) {
            start++;
        }
        if (start >= body.length) {
            throw new Unparseable("The answer is empty.");
        }
        Found found = new Found(names.all().values());
        switch (body[start]) {
            case '<' -> xml(body, found);
            case '{', '[' -> json(body, found);
            default -> throw new Unparseable("The answer is neither XML nor JSON.");
        }
        return found;
    }

    /** The plain values of the wanted names, collected in document order while a document is walked. */
    private static final class Found {
        /** A wanted name: its parts, the last one being the element or the field that holds the value. */
        private record Wanted(String name, List<String> parts) {
        }

        /** @param holder the number of the element or object the value is in: what shares it belongs together */
        private record Value(String text, int holder) {
        }

        private final Map<String, List<Wanted>> wantedByLastPart = new HashMap<>();
        private final Map<String, List<Value>> values = new HashMap<>();
        /** The names of the elements or fields that are open, the innermost last, and the number of each. */
        private final List<String> path = new ArrayList<>();
        private final List<Integer> numbers = new ArrayList<>();
        private int entered;

        Found(Collection<List<String>> wanted) {
            for (String name : wanted.stream().flatMap(List::stream).distinct().toList()) {
                List<String> parts = List.of(name.split("/"));
                wantedByLastPart.computeIfAbsent(parts.get(parts.size() - 1), last -> new ArrayList<>()).add(new Wanted(name, parts));
            }
        }

        void enter(String name) {
            path.add(name.toLowerCase(Locale.ROOT));
            numbers.add(++entered);
        }

        void leave() {
            path.remove(path.size() - 1);
            numbers.remove(numbers.size() - 1);
        }

        /** The text of the element or field entered last, which holds no other. */
        void value(String text) {
            // one line, with no control character: a zero byte is no text to the database
            String value = text.replaceAll("[\\p{Cc}\\p{Z}]+", " ").strip();
            if (value.isEmpty()) {
                return;
            }
            for (Wanted wanted : wantedByLastPart.getOrDefault(path.get(path.size() - 1), List.of())) {
                if (isHere(wanted.parts())) {
                    List<Value> found = values.computeIfAbsent(wanted.name(), name -> new ArrayList<>());
                    if (found.size() < MAX_VALUES) {
                        found.add(new Value(value.length() > MAX_VALUE_CHARS ? value.substring(0, MAX_VALUE_CHARS) : value,
                                numbers.size() < 2 ? 0 : numbers.get(numbers.size() - 2)));
                    }
                }
            }
        }

        private boolean isHere(List<String> parts) {
            int offset = path.size() - parts.size();
            for (int i = 0; i < parts.size() && offset >= 0; i++) {
                if (!parts.get(i).equals(ANY) && !parts.get(i).equals(path.get(offset + i))) {
                    return false;
                }
            }
            return offset >= 0;
        }

        List<Value> all(String name) {
            return values.getOrDefault(name, List.of());
        }

        /** The values of the first of these names that has any. */
        List<Value> all(List<String> names) {
            return names.stream().map(this::all).filter(found -> !found.isEmpty()).findFirst().orElse(List.of());
        }

        /** The first value of the first of these names that has one, or null. */
        String first(List<String> names) {
            List<Value> found = all(names);
            return found.isEmpty() ? null : found.get(0).text();
        }
    }

    /** An element that is open: its own text, unless another element is in it. */
    private static final class Element {
        private final StringBuilder text = new StringBuilder();
        private boolean nested;
    }

    private static void xml(byte[] body, Found found) throws Unparseable {
        XMLInputFactory factory = XMLInputFactory.newFactory();
        factory.setProperty(XMLInputFactory.SUPPORT_DTD, false);
        factory.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false);
        factory.setProperty(XMLInputFactory.IS_REPLACING_ENTITY_REFERENCES, false);
        try {
            factory.setProperty(XMLConstants.ACCESS_EXTERNAL_DTD, "");
        } catch (IllegalArgumentException ignored) {
            // an implementation without the property has no DTD loading to switch off
        }
        XMLStreamReader reader = null;
        try {
            reader = factory.createXMLStreamReader(new ByteArrayInputStream(body));
            Deque<Element> open = new ArrayDeque<>();
            while (reader.hasNext()) {
                switch (reader.next()) {
                    case XMLStreamConstants.START_ELEMENT -> {
                        if (!open.isEmpty()) {
                            open.peek().nested = true;
                        }
                        open.push(new Element());
                        found.enter(reader.getLocalName());
                    }
                    case XMLStreamConstants.CHARACTERS, XMLStreamConstants.CDATA -> {
                        if (!open.isEmpty() && !open.peek().nested && open.peek().text.length() <= MAX_VALUE_CHARS) {
                            open.peek().text.append(reader.getText());
                        }
                    }
                    case XMLStreamConstants.END_ELEMENT -> {
                        Element element = open.pop();
                        if (!element.nested) {
                            found.value(element.text.toString());
                        }
                        found.leave();
                    }
                    default -> {
                        // a comment, a declaration, a reference that is not resolved: no value
                    }
                }
            }
        } catch (XMLStreamException e) {
            throw new Unparseable("The answer is not well-formed XML.");
        } finally {
            if (reader != null) {
                try {
                    reader.close();
                } catch (XMLStreamException ignored) {
                    // nothing left to release
                }
            }
        }
    }

    private static void json(byte[] body, Found found) throws Unparseable {
        JsonNode root;
        try {
            root = JSON.readTree(body);
        } catch (IOException e) {
            throw new Unparseable("The answer is not well-formed JSON.");
        }
        walk("", root, found);
    }

    /** The items of a list have the name of the list; a list of plain values has none. */
    private static void walk(String name, JsonNode node, Found found) {
        if (node.isArray()) {
            for (JsonNode item : node) {
                if (item.isContainerNode()) {
                    walk(name, item, found);
                }
            }
            return;
        }
        found.enter(name);
        if (node.isObject()) {
            node.fields().forEachRemaining(field -> walk(field.getKey(), field.getValue(), found));
        } else if (!node.isNull() && !node.isMissingNode()) {
            found.value(node.asText());
        }
        found.leave();
    }

    /** {@code 2019-08-20}, {@code 2019-08-20-04:00}, {@code 2019-08-20T10:00:00Z} or {@code 20190820}; anything else is no date. */
    static LocalDate date(String text) {
        if (text == null) {
            return null;
        }
        String value = text.strip();
        try {
            if (value.length() >= 10 && value.substring(0, 10).matches("[0-9]{4}-[0-9]{2}-[0-9]{2}")) {
                return LocalDate.parse(value.substring(0, 10));
            }
            if (value.matches("[0-9]{8}")) {
                return LocalDate.of(Integer.parseInt(value.substring(0, 4)), Integer.parseInt(value.substring(4, 6)),
                        Integer.parseInt(value.substring(6, 8)));
            }
        } catch (java.time.DateTimeException e) {
            return null;
        }
        return null;
    }
}
