package com.thanhdatpb.listingguard.api;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * A new migration takes a number above every number that {@code main} has. Flyway refuses a database that already applied a higher one, and
 * neither a test on an empty database nor two branches that merge without a conflict show it. The ledger lists the migrations in the order
 * they arrived: a branch appends its own at the end, so its number must be above the last line, and two branches that add one conflict in git.
 */
class MigrationOrderTest {

    @Test
    void everyMigrationIsInTheLedgerAndEachNumberIsAboveTheOneThatArrivedBeforeIt() throws IOException {
        List<String> ledger = Files.readAllLines(Path.of("src/test/resources/migration-ledger.txt"), StandardCharsets.UTF_8)
                .stream().filter(line -> !line.isBlank()).toList();
        List<String> present;
        try (Stream<Path> files = Files.list(Path.of("src/main/resources/db/migration"))) {
            present = files.map(file -> file.getFileName().toString()).filter(name -> name.endsWith(".sql")).toList();
        }

        assertThat(present).as("append a new migration to the end of migration-ledger.txt; never rename or remove one that is there")
                .containsExactlyInAnyOrderElementsOf(ledger);
        assertThat(ledger.stream().map(MigrationOrderTest::number).toList())
                .as("a migration's number is above every number that arrived before it")
                .isSorted().doesNotHaveDuplicates();
    }

    private static int number(String name) {
        return Integer.parseInt(name.substring(1, name.indexOf("__")));
    }
}
