package com.thanhdatpb.listingguard.api.trademark.tsdr;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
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
import java.util.Objects;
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
 * <p>The XML is read as a stream with no DTD and no external entity. Only the values of those names are kept.
 */
public final class TsdrStatusParser {

    /**
     * What an answer says. {@code description} and {@code date} may be null.
     *
     * @param serial the serial number the document says it is about, as it writes it, or null when it does not say
     */
    public record Parsed(String code, String description, LocalDate date, String serial) {
    }

    /** The answer cannot be read as a status. The message names the problem, never the answer's text. */
    public static final class Unparseable extends Exception {
        Unparseable(String message) {
            super(message, null, false, false);
        }
    }

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final int MAX_VALUE_CHARS = 2000;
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
                found.first(names.serialNumberNames()));
    }

    /** For each setting of names, those that have a value in this document. Never a value. */
    Map<String, List<String>> named(byte[] body) throws Unparseable {
        Found found = read(body);
        Map<String, List<String>> named = new LinkedHashMap<>();
        names.all().forEach((setting, wanted) -> named.put(setting, wanted.stream().filter(name -> found.first(name) != null).toList()));
        return named;
    }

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

        private final Map<String, List<Wanted>> wantedByLastPart = new HashMap<>();
        private final Map<String, List<String>> values = new HashMap<>();
        /** The names of the elements or fields that are open, the innermost last. */
        private final List<String> path = new ArrayList<>();

        Found(Collection<List<String>> wanted) {
            for (String name : wanted.stream().flatMap(List::stream).distinct().toList()) {
                List<String> parts = List.of(name.split("/"));
                wantedByLastPart.computeIfAbsent(parts.get(parts.size() - 1), last -> new ArrayList<>()).add(new Wanted(name, parts));
            }
        }

        void enter(String name) {
            path.add(name.toLowerCase(Locale.ROOT));
        }

        void leave() {
            path.remove(path.size() - 1);
        }

        /** The text of the element or field entered last, which holds no other. */
        void value(String text) {
            String value = text.strip();
            if (value.isEmpty()) {
                return;
            }
            for (Wanted wanted : wantedByLastPart.getOrDefault(path.get(path.size() - 1), List.of())) {
                if (isHere(wanted.parts())) {
                    List<String> found = values.computeIfAbsent(wanted.name(), name -> new ArrayList<>());
                    if (found.size() < MAX_VALUES) {
                        found.add(value.length() > MAX_VALUE_CHARS ? value.substring(0, MAX_VALUE_CHARS) : value);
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

        /** The first value of a name, or null. */
        String first(String name) {
            List<String> found = values.get(name);
            return found == null ? null : found.get(0);
        }

        /** The first value of the first of these names that has one, or null. */
        String first(List<String> names) {
            return names.stream().map(this::first).filter(Objects::nonNull).findFirst().orElse(null);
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
