package com.thanhdatpb.listingguard.api.trademark.tsdr;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.thanhdatpb.listingguard.api.trademark.tsdr.TsdrStatusStore.Details;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * The status reader (ADR-009, "TSDR status check"): XML and JSON, only plain values, nothing guessed, nothing resolved from the
 * outside. Every document here is synthetic and shaped like the default field names, which are themselves unverified.
 */
class TsdrStatusParserTest {

    private final TsdrStatusParser parser = with(Map.of());

    private static TsdrStatusParser with(Map<String, String> settings) {
        return new TsdrStatusParser(FakeTsdrServer.properties(settings).fields());
    }

    private static byte[] bytes(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    @Test
    void readsAnXmlDocumentWhereverTheNamesAre() throws Exception {
        var parsed = parser.parse(bytes(FakeTsdrServer.xml("700", "REGISTERED", "2020-01-02-04:00")));
        assertThat(parsed.code()).isEqualTo("700");
        assertThat(parsed.description()).isEqualTo("REGISTERED");
        assertThat(parsed.date()).isEqualTo(LocalDate.of(2020, 1, 2));
    }

    @Test
    void readsAJsonDocumentAndIgnoresCase() throws Exception {
        var parsed = parser.parse(bytes("{\"trademarks\":[{\"STATUS\":{\"Status\":603,\"extStatusDesc\":\"ABANDONED\","
                + "\"statusDate\":\"20190820\"}}]}"));
        assertThat(parsed.code()).isEqualTo("603");
        assertThat(parsed.description()).isEqualTo("ABANDONED");
        assertThat(parsed.date()).isEqualTo(LocalDate.of(2019, 8, 20));
    }

    @Test
    void readsTheSerialNumberTheDocumentIsAbout() throws Exception {
        assertThat(parser.parse(bytes(FakeTsdrServer.xml("90000001", "700", null, null))).serial()).isEqualTo("90000001");
        assertThat(parser.parse(bytes("{\"trademarks\":[{\"status\":{\"serialNumber\":90000001,\"status\":700}}]}")).serial()).isEqualTo("90000001");
        assertThat(parser.parse(bytes(FakeTsdrServer.xml("700", null, null))).serial()).as("a document that does not say").isNull();
    }

    @Test
    void saysWhichNamesHaveAValueAndNeverTheValue() throws Exception {
        assertThat(parser.seen(bytes(FakeTsdrServer.xml("90000001", "700", "REGISTERED", null))).toString()).isEqualTo(
                "Seen[names={status-code-names=[markcurrentstatuscode], status-description-names=[markcurrentstatusexternaldescriptiontext], "
                        + "status-date-names=[], serial-number-names=[applicationnumber/applicationnumbertext], owner-names=[], registration-number-names=[], "
                        + "goods-class-names=[], goods-text-names=[]}, owners=0]");
        assertThat(parser.seen(bytes(FakeTsdrServer.registered("90000001", "700", "7000001", List.of("First LLC", "Second LLC", "FIRST LLC"), "025", "Shirts")))
                .toString()).endsWith("owner-names=[applicant/contact/name/entityname], registration-number-names=[trademark/registrationnumber], "
                        + "goods-class-names=[classdescription/classnumber], goods-text-names=[classdescription/goodsservicesdescriptiontext]}, owners=2]");
    }

    @Test
    void aNameWithWhatItIsInIsNotTakenFromElsewhere() throws Exception {
        String about = "<t><Other><ApplicationNumberText>90000009</ApplicationNumberText></Other><ApplicationNumber><ApplicationNumberText>90000001"
                + "</ApplicationNumberText></ApplicationNumber><status>700</status></t>";
        assertThat(parser.parse(bytes(about)).serial()).isEqualTo("90000001");
        assertThat(parser.parse(bytes("<t><ApplicationNumberText>90000009</ApplicationNumberText><status>700</status></t>")).serial()).isNull();
        for (String bad : new String[] {"", "a//b", "/a", "a/", "a b", "a/*"}) {
            assertThatThrownBy(() -> FakeTsdrServer.properties(Map.of("fields.serial-number-names", bad))).as(bad)
                    .hasStackTraceContaining("serial-number-names");
        }
        assertThat(FakeTsdrServer.properties(Map.of("fields.serial-number-names", "a/*/B")).fields().serialNumberNames()).containsExactly("a/*/b");
    }

    // --- the owner, the registration number and the goods ---

    private static Details details(TsdrStatusParser parser, String document) throws Exception {
        return parser.parse(bytes(document)).details();
    }

    @Test
    void readsTheOwnerTheRegistrationNumberAndTheGoodsByClass() throws Exception {
        assertThat(details(parser, FakeTsdrServer.registered("90000001", "700", "7000001", List.of("Synthetic &amp; Sons LLC"), "025", "Shirts;\n  hats", "021", "Mugs",
                "abc", "Goods of no class"))).isEqualTo(new Details("Synthetic & Sons LLC", "7000001", "25: Shirts; hats\n21: Mugs\nGoods of no class"));
    }

    @Test
    void whatIsMissingOrOddNeverFailsTheStatus() throws Exception {
        assertThat(details(parser, FakeTsdrServer.xml("90000001", "700", "REGISTERED", null))).isEqualTo(Details.NONE);
        var odd = parser.parse(bytes(FakeTsdrServer.registered("90000001", "700", "0000000", List.of(" \u0085 "), "025", "")));
        assertThat(odd.code()).isEqualTo("700");
        assertThat(odd.details()).as("a pending application has only zeros").isEqualTo(Details.NONE);
        assertThat(details(parser, FakeTsdrServer.registered("90000001", "700", "none yet", List.of())).registrationNumber()).isNull();
    }

    @Test
    void aLongTextIsCutAndSaysSo() throws Exception {
        Details cut = details(parser, FakeTsdrServer.registered("90000001", "700", null, List.of("N".repeat(400)), "025", "x".repeat(5000), "021", "Mugs"));
        assertThat(cut.ownerName()).hasSize(300).endsWith("N…");
        assertThat(cut.goodsServices()).hasSize(2000).startsWith("25: xxx").endsWith("x…");
        Details whole = details(parser, FakeTsdrServer.registered("90000001", "700", null, List.of("N".repeat(300)), "025", "x".repeat(1996)));
        assertThat(whole.ownerName()).hasSize(300).endsWith("NN");
        assertThat(whole.goodsServices()).hasSize(2000).endsWith("xx");
    }

    @Test
    void amongDifferentOwnersNoneIsTakenUnlessTheSettingsSayWhich() throws Exception {
        String document = FakeTsdrServer.registered("90000001", "700", null, List.of("First LLC", "Second LLC"));
        assertThat(details(parser, document).ownerName()).as("which one is the current owner is not known").isNull();
        assertThat(details(with(Map.of("fields.owner-when-several", "FIRST")), document).ownerName()).isEqualTo("First LLC");
        assertThat(details(with(Map.of("fields.owner-when-several", "LAST")), document).ownerName()).isEqualTo("Second LLC");
        assertThat(details(parser, FakeTsdrServer.registered("90000001", "700", null, List.of("First LLC", "FIRST LLC"))).ownerName())
                .as("one owner named twice").isEqualTo("First LLC");
    }

    @Test
    void anAddressAnEmailAPhoneAndAnAttorneyAreNeverRead() throws Exception {
        String xml = FakeTsdrServer.registered("90000001", "700", "7000001", List.of("Synthetic Owner LLC"), "025", "Shirts");
        assertThat(FakeTsdrServer.PRIVATE).allSatisfy(secret -> assertThat(xml).contains(secret));
        Details fromXml = details(parser, xml);
        assertThat(List.of(fromXml.ownerName(), fromXml.registrationNumber(), fromXml.goodsServices())).containsExactly("Synthetic Owner LLC", "7000001", "25: Shirts");
        // no owner: the name of the attorney and the places around it do not take its place
        assertThat(details(parser, FakeTsdrServer.registered("90000001", "700", null, List.of())).ownerName()).isNull();

        String json = "{\"trademarks\":[{\"status\":{\"serialNumber\":90000001,\"status\":700,\"usRegistrationNumber\":\"7000001\","
                + "\"attorney\":{\"name\":\"Synthetic Attorney\"}},\"parties\":{\"ownerGroups\":{\"30\":[{\"citizenship\":{\"stateCountry\":{"
                + "\"name\":\"Synthetic Country\"}},\"address1\":\"1 Synthetic Street\",\"city\":\"Synthetic City\",\"name\":\"Synthetic Owner LLC\"}]}},"
                + "\"gsList\":[{\"primeClassCode\":\"025\",\"description\":\"Shirts\"},{\"primeClassCode\":\"021\",\"description\":\"Mugs\"}]}]}";
        assertThat(details(parser, json)).isEqualTo(new Details("Synthetic Owner LLC", "7000001", "25: Shirts\n21: Mugs"));
        assertThat(details(parser, json.replace(",\"name\":\"Synthetic Owner LLC\"", "")).ownerName()).isNull();
    }

    @Test
    void theTextOfAnElementIsReadWholeWithItsReferences() throws Exception {
        assertThat(parser.parse(bytes("<t><status>700</status><extStatusDesc>A &amp; B <![CDATA[< C]]> &#68;</extStatusDesc></t>")).description())
                .isEqualTo("A & B < C D");
    }

    @Test
    void aMissingDescriptionOrDateIsNullButAMissingCodeIsNoAnswer() throws Exception {
        var parsed = parser.parse(bytes(FakeTsdrServer.xml("700", null, null)));
        assertThat(parsed.description()).isNull();
        assertThat(parsed.date()).isNull();

        assertThatThrownBy(() -> parser.parse(bytes("<a><b>x</b></a>"))).isInstanceOf(TsdrStatusParser.Unparseable.class)
                .hasMessageContaining("no status code");
        assertThatThrownBy(() -> parser.parse(bytes("{\"other\":1}"))).isInstanceOf(TsdrStatusParser.Unparseable.class);
    }

    @Test
    void anElementThatHoldsOtherElementsIsNotAValue() throws Exception {
        // the first name is an object here, so the reader must go on to a plain one and never join the children's text
        var parsed = parser.parse(bytes("<r><MarkCurrentStatusCode><x>1</x></MarkCurrentStatusCode><status>700</status></r>"));
        assertThat(parsed.code()).isEqualTo("700");
    }

    @Test
    void thingsThatAreNotDocumentsAreRefusedWithoutQuotingThem() {
        for (String text : new String[] {"", "   ", "plain text with SECRET-123", "<unclosed", "{broken"}) {
            assertThatThrownBy(() -> parser.parse(bytes(text))).isInstanceOf(TsdrStatusParser.Unparseable.class)
                    .satisfies(e -> assertThat(e.getMessage()).doesNotContain("SECRET-123"));
        }
        assertThatThrownBy(() -> parser.parse(bytes("<r><status>not a code!</status></r>")))
                .isInstanceOf(TsdrStatusParser.Unparseable.class);
    }

    @Test
    void anExternalEntityIsNeverResolved() {
        String xxe = "<?xml version=\"1.0\"?><!DOCTYPE r [<!ENTITY x SYSTEM \"file:///etc/passwd\">]><r><status>&x;</status></r>";
        // either refused or read without the entity's content: never a status code made of a local file
        try {
            var parsed = parser.parse(bytes(xxe));
            assertThat(parsed.code()).doesNotContain("root");
        } catch (TsdrStatusParser.Unparseable expected) {
            assertThat(expected.getMessage()).doesNotContain("passwd");
        }
    }

    @Test
    void datesInTheFormsTheDocumentsUse() {
        assertThat(TsdrStatusParser.date("2019-08-20")).isEqualTo(LocalDate.of(2019, 8, 20));
        assertThat(TsdrStatusParser.date("2019-08-20T10:00:00Z")).isEqualTo(LocalDate.of(2019, 8, 20));
        assertThat(TsdrStatusParser.date("20190820")).isEqualTo(LocalDate.of(2019, 8, 20));
        assertThat(TsdrStatusParser.date("2019-13-45")).isNull();
        assertThat(TsdrStatusParser.date("yesterday")).isNull();
        assertThat(TsdrStatusParser.date(null)).isNull();
    }
}
