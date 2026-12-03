package com.thanhdatpb.listingguard.api.brand;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HexFormat;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.stereotype.Component;

/**
 * The version of the console's visual assets (ADR-040): a short SHA-256 over the files of {@code static/brand/} and the console
 * style sheet of the layers ({@link ConsoleStyleBundle}, the bytes of {@code /brand/app.css}) and the scripts and sheets of the console pages
 * ({@code static/console/}, which {@link com.thanhdatpb.listingguard.api.console.ConsoleAssetCache} caches for a year), computed once at start-up from the class path. Pages write it as {@code ?v=} on the
 * address of the style sheets, the logos and the icons, so those files can be cached for a year ({@link BrandResources}) and a
 * new build, which changes the hash, still reaches every browser at once.
 *
 * <p>Nothing here reads the network or the database, and the hash names no setting or person: it is only a fingerprint of the files.
 */
@Component
public class BrandAssets {

    static final String BRAND_PATTERN = "classpath*:static/brand/**";
    /** The scripts and style sheets of the console pages (ADR-065): they are cached for a year under this version, so a change of any of them must change it. */
    static final String CONSOLE_PATTERN = "classpath*:static/console/**";
    private static final String CONSOLE_ROOT = "static/console/";
    private static final String BRAND_ROOT = "static/brand/";
    private static final int VERSION_LENGTH = 12;

    private final String version;

    public BrandAssets() {
        this.version = compute();
    }

    /** Twelve hexadecimal characters; the same on every start of the same build. */
    public String version() {
        return version;
    }

    private static String compute() {
        PathMatchingResourcePatternResolver resolver = new PathMatchingResourcePatternResolver();
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            Resource[] brand = resolver.getResources(BRAND_PATTERN);
            Arrays.stream(brand)
                    .filter(BrandAssets::isFile)
                    .sorted(Comparator.comparing(BrandAssets::relativeName))
                    .forEach(resource -> add(digest, relativeName(resource), resource));
            Resource[] console = resolver.getResources(CONSOLE_PATTERN);
            Arrays.stream(console)
                    .filter(BrandAssets::isFile)
                    .sorted(Comparator.comparing(resource -> relativeName(resource, CONSOLE_ROOT)))
                    .forEach(resource -> add(digest, "console/" + relativeName(resource, CONSOLE_ROOT), resource));
            digest.update("console/app.css".getBytes(StandardCharsets.UTF_8));
            digest.update(ConsoleStyleBundle.read());
            digest.update(("htmx " + com.thanhdatpb.listingguard.api.console.ConsoleVendorResources.HTMX_VERSION).getBytes(StandardCharsets.UTF_8));
            digest.update(("alpinejs " + com.thanhdatpb.listingguard.api.console.workbench.WorkbenchVendorResources.ALPINE_VERSION).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest.digest()).substring(0, VERSION_LENGTH);
        } catch (IOException e) {
            throw new UncheckedIOException("The brand assets could not be listed", e);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static boolean isFile(Resource resource) {
        try {
            return resource.isReadable() && !resource.getURL().toString().endsWith("/");
        } catch (IOException e) {
            return false;
        }
    }

    private static String relativeName(Resource resource) {
        return relativeName(resource, BRAND_ROOT);
    }

    private static String relativeName(Resource resource, String root) {
        try {
            String url = resource.getURL().toString();
            int at = url.lastIndexOf(root);
            return at < 0 ? url : url.substring(at + root.length());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static void add(MessageDigest digest, String name, Resource resource) {
        digest.update(name.getBytes(StandardCharsets.UTF_8));
        digest.update((byte) 0);
        try (InputStream in = resource.getInputStream()) {
            digest.update(in.readAllBytes());
        } catch (IOException e) {
            throw new UncheckedIOException("Could not read " + name, e);
        }
        digest.update((byte) 0);
    }
}
