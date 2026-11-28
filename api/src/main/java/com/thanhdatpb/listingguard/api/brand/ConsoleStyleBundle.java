package com.thanhdatpb.listingguard.api.brand;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.springframework.core.io.ClassPathResource;

/**
 * The console's base style sheet (ADR-040), kept as files by layer (ADR-065) and served as one: {@code /brand/app.css}. The files are
 * {@code static/console/css/layers.css} (the order of the layers and the derived shades), {@code base.css}, {@code layout.css},
 * {@code components.css}, {@code library.css} (the component library, ADR-065) and {@code utilities.css}; {@link #FILES} lists them in the order they are joined, which is the order of the
 * layers. A page still writes one {@code <link>} (so the pages of the classic console stay what they were, byte for byte) and the
 * browser fetches one file, cached for a year under the address with the build's hash ({@link BrandResources}).
 *
 * <p>The sheet of a page that needs more ({@code css/pages/}, {@code editor.css}, ...) is not part of the bundle: the page links it
 * after this one. Nothing here reads the network or the database.
 */
public final class ConsoleStyleBundle {

    /** The files of the base sheet, in the order of the layers; one of them is a layer of its own, except the first, which orders them. */
    public static final List<String> FILES = List.of("css/layers.css", "css/base.css", "css/layout.css", "css/components.css",
            "css/library.css", "css/utilities.css");

    private static final String ROOT = "static/console/";

    private ConsoleStyleBundle() {
    }

    /** The bundle as it is served: the files one after the other, a line feed between two. */
    public static byte[] read() {
        StringBuilder bundle = new StringBuilder();
        for (String file : FILES) {
            bundle.append(readFile(ROOT + file));
            if (bundle.charAt(bundle.length() - 1) != '\n') {
                bundle.append('\n');
            }
        }
        return bundle.toString().getBytes(StandardCharsets.UTF_8);
    }

    private static String readFile(String path) {
        try (InputStream in = new ClassPathResource(path).getInputStream()) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException("A style sheet of the console is missing: " + path, e);
        }
    }
}
