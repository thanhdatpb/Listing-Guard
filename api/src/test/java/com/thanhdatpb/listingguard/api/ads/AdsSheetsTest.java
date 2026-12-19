package com.thanhdatpb.listingguard.api.ads;

import static org.assertj.core.api.Assertions.*;
import static com.thanhdatpb.listingguard.api.ads.AdsFixtures.*;
import static com.thanhdatpb.listingguard.api.ads.AdsModels.*;
import com.thanhdatpb.listingguard.workspace.sheets.*;
import java.util.*;
import java.math.BigDecimal;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class AdsSheetsTest {
    @ParameterizedTest @ValueSource(booleans={false,true})
    void reorderedLayoutsCreateBlankIdsAndUpdateOnlyMutableValues(boolean legacy) {
        var sheets=sheets(); var t=template(legacy);
        var campaign=campaign("Synthetic campaign");var group=group(campaign.campaign(),"Synthetic group");var keyword=keyword(campaign.campaign(),group.adGroup(),"fictional phrase","Exact");
        var rows=List.of(campaign,group,keyword);
        var grid=SheetReader.read(sheets.export(Product.SP,t,rows,Map.of()),"Sponsored Products",SheetLimits.defaults());
        assertThat(grid.row(1)).isEqualTo(t.headers());
        assertThat(grid.rowCount()).isEqualTo(4);
        assertThat(sheets.cell(t,grid.row(4),legacy?"recordId":"keywordId")).isEmpty();
        assertThat(sheets.cell(t,grid.row(4),"keyword")).isEqualTo("fictional phrase");
        assertThat(sheets.cell(t,grid.row(3),legacy?"bid":"defaultBid")).isEqualTo("0.05");
        var updates=List.of(update(campaign,null,new BigDecimal("3"),State.PAUSED),update(group,new BigDecimal("0.03"),null,null),update(keyword,new BigDecimal("0.04"),null,null));
        grid=SheetReader.read(sheets.export(Product.SP,t,updates,index(rows)),"Sponsored Products",SheetLimits.defaults());
        assertThat(sheets.cell(t,grid.row(4),legacy?"recordId":"keywordId")).isEqualTo("902");
        assertThat(sheets.cell(t,grid.row(4),"keyword")).isEmpty();
        assertThat(sheets.cell(t,grid.row(2),"startDate")).isEmpty();
        assertThat(grid.rows().stream().flatMap(List::stream)).doesNotContain("12345.67");
    }
    @Test void downloadedIndexKeepsOnlyIdentityAndNeverPerformance() {
        var p=sheets().parse(Product.SP,workbook(CURRENT,List.of(Map.of("Product","Sponsored Products","Entity","Campaign","Campaign Name","Exact Case","Campaign ID","100", "State","Enabled","Spend","12345.67"))),
            "Sponsored Products",1,Map.of());
        var entries=sheets().index(p);
        assertThat(entries).hasSize(1);
        assertThat(entries.getFirst().entityId()).isEqualTo("100");
        assertThat(entries.getFirst().campaign()).isEqualTo("Exact Case");
        assertThatCode(()->assertThat(JSON.writeValueAsString(entries)).doesNotContain("12345.67","Spend")).doesNotThrowAnyException();
        assertThat(sheets().export(Product.SP,p.template(),List.of(update(campaign("Exact Case"),null,new BigDecimal("3"),null)),index(List.of(campaign("Exact Case"))))).isNotEmpty();
    }
    @Test void ambiguousAliasesAndMissingRequiredColumnsFailClearly() {
        assertThatThrownBy(()->sheets().parse(Product.SP,workbook(List.of("Entity","Record Type"),List.of()),"Sponsored Products",1,Map.of())).isInstanceOf(AdsFailure.class)
            .satisfies(e->assertThat(((AdsFailure)e).getBody().getDetail()).isEqualTo("ads.ambiguous-column-entity"));
        assertThatThrownBy(()->sheets().require(template(true),"keywordId")).isInstanceOf(AdsFailure.class)
            .satisfies(e->assertThat(((AdsFailure)e).getBody().getDetail()).isEqualTo("ads.missing-column-keywordId"));
    }
    @Test void resultIdsWinOverNamesAndAmbiguousRowsStayUnattached() {
        Row c=campaign("Synthetic campaign"),g=group(c.campaign(),"Synthetic group"),k=keyword(c.campaign(),g.adGroup(),"fictional phrase","Exact");
        var headers=new ArrayList<>(CURRENT);headers.addAll(List.of("Error Code","Error Message"));
        var error=Map.of("Product","Sponsored Products","Entity","Keyword","Keyword ID","902","Campaign Name","wrong name","Error Code","E1","Error Message","Synthetic rejection");
        var parsed=sheets().parse(Product.SP,workbook(headers,List.of(error)),"Sponsored Products",1,Map.of());
        assertThat(sheets().results(parsed,List.of(k),index(List.of(k))).getFirst().rowId()).isEqualTo(k.id());
        var duplicate=keyword(c.campaign(),g.adGroup(),k.keyword(),k.matchType());
        parsed=sheets().parse(Product.SP,workbook(headers,List.of(Map.of("Entity","Keyword","Campaign Name",c.campaign(),"Ad Group Name",g.adGroup(),"Keyword Text",k.keyword(),"Match Type","Exact","Error Message","Synthetic"))),"Sponsored Products",1,Map.of());
        assertThat(sheets().results(parsed,List.of(k,duplicate),Map.of()).getFirst().resolution()).isEqualTo("AMBIGUOUS");
    }
    @Test void freshWorkbookNeverCopiesOtherSheetsOrFormulaCells() throws Exception {
        byte[] input;
        try(var book=new org.apache.poi.xssf.usermodel.XSSFWorkbook();var out=new java.io.ByteArrayOutputStream()) {
            var header=book.createSheet("Template").createRow(0);for(int n=0;n<CURRENT.size();n++){header.createCell(n).setCellValue(CURRENT.get(n));}
            book.createSheet("private metrics").createRow(0).createCell(0).setCellValue("private performance");
            book.write(out);input=out.toByteArray();
        }
        var t=sheets().parse(Product.SP,input,"Template",1,VALUES).template();
        var rows=List.of(campaign("=synthetic formula text"));
        byte[] output=sheets().export(Product.SP,t,rows,Map.of());
        try(var book=new org.apache.poi.xssf.usermodel.XSSFWorkbook(new java.io.ByteArrayInputStream(output))) {
            assertThat(book.getNumberOfSheets()).isEqualTo(1);
            assertThat(book.getSheetAt(0).getRow(1).getCell(t.columns().get("campaign")).getCellType()).isEqualTo(org.apache.poi.ss.usermodel.CellType.STRING);
        }
    }
}
