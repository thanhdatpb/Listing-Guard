package com.thanhdatpb.listingguard.api.workspace.duplicates;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * "A save never waits for the sidecar" (ADR-082 §3.2) is a property of what the code of a save can reach: nothing of the listing workspace except the admin
 * command and the screen of the tab refers to this package, so no save, import, clone or bulk fix can call the sidecar or write a vector.
 */
class DuplicateDecouplingTest {

    @Test
    void noWritePathOfTheWorkspaceReachesTheVectorCode() throws IOException {
        Path root = Path.of("src", "main", "java", "com", "thanhdatpb", "listingguard", "api");
        List<String> referring;
        try (Stream<Path> files = Files.walk(root)) {
            referring = files.filter(path -> path.toString().endsWith(".java")).filter(path -> !path.toString().replace('\\', '/').contains("/workspace/duplicates/"))
                    .filter(path -> {
                        try {
                            return Files.readString(path).contains("workspace.duplicates");
                        } catch (IOException e) {
                            throw new IllegalStateException(e);
                        }
                    }).map(path -> root.relativize(path).toString().replace('\\', '/')).sorted().toList();
        }
        assertThat(referring).containsExactly("app/duplicates/DuplicatesScreen.java", "app/duplicates/WorkbenchDuplicates.java",
                "workspace/WorkspaceDataCommands.java");
    }
}
