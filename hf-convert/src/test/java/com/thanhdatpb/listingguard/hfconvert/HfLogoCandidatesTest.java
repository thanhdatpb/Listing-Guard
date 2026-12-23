package com.thanhdatpb.listingguard.hfconvert;

import static org.assertj.core.api.Assertions.assertThat;

import com.thanhdatpb.listingguard.hfconvert.HfFixture.CaseRow;
import com.thanhdatpb.listingguard.hfconvert.HfFixture.ClassRow;
import com.thanhdatpb.listingguard.hfconvert.HfFixture.OwnerRow;
import com.thanhdatpb.listingguard.trademark.catalog.MarkStatus;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** {@code hf-convert --logo-candidates} (ADR-118) on invented owners and marks. */
class HfLogoCandidatesTest {

    private static final HfConvertFilters FILTERS = HfConvertFilters.loadDefault();
    private static final String REGISTERED = code(MarkStatus.REGISTERED);
    private static final String PENDING = code(MarkStatus.PENDING);

    @TempDir
    Path work;

    private Path raw;
    private final ByteArrayOutputStream out = new ByteArrayOutputStream();
    private final ByteArrayOutputStream err = new ByteArrayOutputStream();

    @BeforeEach
    void dataset() throws Exception {
        raw = Files.createDirectories(work.resolve("catalogs/raw"));
        Path dataset = Files.createDirectories(raw.resolve("hf"));
        HfFixture.caseFile(dataset, "data_0", List.of(
                CaseRow.live("90000301", null, REGISTERED).withDraw("2000"),
                CaseRow.live("90000302", "Zorvexa", PENDING).withDraw("3000"),
                CaseRow.live("90000303", "Zorvexa", REGISTERED).withDraw("4000"),
                CaseRow.live("90000304", "Zorvexa Old", "602").withDraw("3000"),
                CaseRow.live("90000305", "Quillmont", REGISTERED).withDraw("3000"),
                CaseRow.live("90000306", "Sold Mark", REGISTERED).withDraw("2000"),
                // its latest record is dead: an older live one does not count
                CaseRow.live("90000307", "Was Live", REGISTERED).withDraw("2000").withLineage(LocalDate.of(2025, 1, 1), "apc250101.zip"),
                CaseRow.live("90000307", "Was Live", "602").withDraw("2000")));
        HfFixture.intlClass(dataset, "data_0", List.of(ClassRow.of("90000301", 1, "041"), ClassRow.of("90000301", 2, "025"),
                ClassRow.of("90000301", 3, "A"), ClassRow.of("90000302", 1, "009"), ClassRow.of("90000305", 1, "025")));
        HfFixture.owner(dataset, "data_0", List.of(
                new OwnerRow("90000301", 1, "30", "Zorvexa, Inc."), new OwnerRow("90000302", 1, "10", "ZORVEXA INC"),
                new OwnerRow("90000303", 1, "30", "Zorvexa, Inc."), new OwnerRow("90000304", 1, "30", "Zorvexa, Inc."),
                new OwnerRow("90000305", 1, "30", "Quillmont \"Q\" LLC"),
                // sold: the latest party is another company
                new OwnerRow("90000306", 1, "10", "Zorvexa, Inc."), new OwnerRow("90000306", 2, "30", "Somebody Else LLC"),
                new OwnerRow("90000307", 1, "30", "Zorvexa, Inc.")));
        HfFixture.lineageWithOwners(dataset, 8, 5, 8);
        HfFixture.lookup(dataset, FILTERS, Map.of());
    }

    private static String code(MarkStatus status) {
        return FILTERS.statusCodes().entrySet().stream().filter(e -> e.getValue() == status).findFirst().orElseThrow().getKey();
    }

    private int run(String... args) {
        Map<String, String> env = Map.of("CATALOGS_DIR", work.resolve("catalogs").toString(), "HF_CONVERT_MEMORY_LIMIT", "512MB", "HF_CONVERT_THREADS", "1");
        return HfConvertMain.run(args, env::get, new PrintStream(out, true, StandardCharsets.UTF_8), new PrintStream(err, true, StandardCharsets.UTF_8));
    }

    private String said() {
        return out.toString(StandardCharsets.UTF_8) + err.toString(StandardCharsets.UTF_8);
    }

    @Test
    void theLiveMarksWithADrawingOfTheListedOwnersAreWritten() throws Exception {
        Files.writeString(raw.resolve("owners.txt"), "# sports\nZorvexa\n\nQuillmont Q\nNobody At All Ltd\n");

        assertThat(run("--logo-candidates=owners.txt", "--output=candidates.csv")).as(said()).isZero();

        assertThat(Files.readAllLines(raw.resolve("candidates.csv"))).containsExactly("serial,owner,classes,status",
                "90000305,\"Quillmont \"\"Q\"\" LLC\",25,REGISTERED",
                "90000302,\"ZORVEXA INC\",9,PENDING",
                "90000301,\"Zorvexa, Inc.\",25 41,REGISTERED");
        // counts and lines only: an owner may be a person
        assertThat(said()).contains("Wrote 3 live marks", "of 3 owners", "line 5").doesNotContain("Nobody").doesNotContain("Quillmont").doesNotContain("Zorvexa");
        assertThat(raw.resolve("candidates.csv.part")).doesNotExist();
        assertThat(raw.resolve(".hf-convert-tmp")).doesNotExist();
    }

    @Test
    void anOwnersFileOutsideTheRawFolderAnEmptyOneAndCatalogOptionsAreRefused() throws Exception {
        Files.writeString(work.resolve("owners.txt"), "Zorvexa\n");
        Files.writeString(raw.resolve("empty.txt"), "# nobody\n");
        Files.writeString(raw.resolve("owners.txt"), "Zorvexa\n");

        assertThat(run("--logo-candidates=../../owners.txt", "--output=a.csv")).isEqualTo(1);
        assertThat(run("--logo-candidates=empty.txt", "--output=a.csv")).isEqualTo(1);
        assertThat(run("--logo-candidates=owners.txt", "--output=a.jsonl")).isEqualTo(1);
        assertThat(run("--logo-candidates=owners.txt", "--output=a.csv", "--wordlist=owners.txt")).isEqualTo(1);
        assertThat(run("--logo-candidates=owners.txt", "--output=owners.txt", "--overwrite")).isEqualTo(1);
        assertThat(said()).contains("--logo-candidates must be a regular file", "needs 1 to 2000 owners", "needs --output=<name>.csv",
                "does not go with --wordlist");
        assertThat(raw.resolve("a.csv")).doesNotExist();
        assertThat(raw.resolve("owners.txt")).hasContent("Zorvexa\n");
    }
}
