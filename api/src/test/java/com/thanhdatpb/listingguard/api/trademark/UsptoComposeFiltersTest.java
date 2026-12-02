package com.thanhdatpb.listingguard.api.trademark;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.Yaml;

/**
 * Both Compose files set the filters of the USPTO services themselves, so their default overrides the application's. A new filters version that reaches only
 * some of the services leaves the others on the old one: every USPTO service of both files must default to the filters of application.yml.
 */
class UsptoComposeFiltersTest {

    private static final String VARIABLE = "LISTING_GUARD_TRADEMARK_USPTO_FILTERS";

    private static final Pattern APPLICATION_DEFAULT = Pattern.compile("filters: (classpath:uspto/uspto-convert-filters-[0-9a-z-]+[.]yaml)");

    private static final Pattern COMPOSE_VALUE = Pattern.compile("[$][{]USPTO_FILTERS:-(.+)[}]");

    private final Path root = Files.isDirectory(Path.of("deploy")) ? Path.of(".") : Path.of("..");

    @Test
    void everyUsptoServiceOfBothComposeFilesDefaultsToTheFiltersOfTheApplication() throws IOException {
        String expected = applicationDefault();
        for (String file : List.of("docker-compose.yml", "docker-compose.prod.yml")) {
            Map<String, String> defaults = composeDefaults(file);
            assertThat(defaults).as(file).containsKeys("uspto-convert", "uspto-sync", "uspto-odp-check");
            assertThat(defaults).as(file).allSatisfy((service, filters) -> assertThat(filters).as("%s of %s", service, file).isEqualTo(expected));
        }
    }

    private String applicationDefault() throws IOException {
        Matcher matcher = APPLICATION_DEFAULT.matcher(read("api/src/main/resources/application.yml"));
        assertThat(matcher.find()).as("application.yml names the default filters").isTrue();
        return matcher.group(1);
    }

    /** The default filters of every service that is a USPTO service or passes the filters; a USPTO service that passes none maps to an empty string. */
    private Map<String, String> composeDefaults(String file) throws IOException {
        Map<String, Object> compose = new Yaml().load(read(file));
        Map<String, String> defaults = new LinkedHashMap<>();
        ((Map<?, ?>) compose.get("services")).forEach((name, service) -> {
            Object environment = ((Map<?, ?>) service).get("environment");
            Object value = environment instanceof Map<?, ?> variables ? variables.get(VARIABLE) : null;
            if (value != null || name.toString().startsWith("uspto-")) {
                Matcher matcher = COMPOSE_VALUE.matcher(String.valueOf(value));
                defaults.put(name.toString(), matcher.matches() ? matcher.group(1) : "");
            }
        });
        return defaults;
    }

    private String read(String file) throws IOException {
        return Files.readString(root.resolve(file)).replace("\r\n", "\n");
    }
}
