package com.thanhdatpb.listingguard.api.console.bulk;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import com.thanhdatpb.listingguard.api.console.bulk.BulkCheckService.Input;
import com.thanhdatpb.listingguard.api.console.editor.EditorMarketplace;
import org.junit.jupiter.api.Test;
import org.springframework.util.unit.DataSize;

class RowCheckServiceTest {

    private final RowCheckService service = new RowCheckService(mock(BulkCheckService.class),
            new BulkProperties(200, DataSize.ofMegabytes(1), ""), BulkTestMessages.vi());

    @Test
    void automaticPreparationGuessesHeadersAndMapsRowsLikeBulkCheck() {
        RowCheckService.Prepared prepared = service.prepare(
                "SKU;Tiêu đề;Tag 1;Tag 2\nMUG-1;Linen cup;linen;cup\nMUG-2;Ceramic cup;ceramic;cup\n",
                EditorMarketplace.ETSY, BulkTable.HeaderMode.AUTO);

        assertThat(prepared.header()).isTrue();
        assertThat(prepared.labels()).containsExactly("SKU", "Tiêu đề", "Tag 1", "Tag 2");
        assertThat(prepared.rows()).hasSize(2);
        Input first = prepared.inputs().get(0);
        assertThat(first.sku()).isEqualTo("MUG-1");
        assertThat(first.listing().path("title").asText()).isEqualTo("Linen cup");
        assertThat(first.listing().path("tags").toString()).isEqualTo("[\"linen\",\"cup\"]");
        assertThat(prepared.rows().get(1).cells()).containsExactly("MUG-2", "Ceramic cup", "ceramic", "cup");
    }

    @Test
    void automaticPreparationPreservesBlankRowsAndOriginalLineNumbers() {
        RowCheckService.Prepared prepared = service.prepare("Title\tTags\nLinen cup\tlinen\n\nCeramic cup\tceramic\n",
                EditorMarketplace.ETSY, BulkTable.HeaderMode.AUTO);

        assertThat(prepared.rows()).hasSize(3);
        assertThat(prepared.rows().get(1).blank()).isTrue();
        assertThat(prepared.inputs().get(1).preset()).isEqualTo(BulkResult.Status.EMPTY);
        assertThat(prepared.inputs().get(2).line()).isEqualTo(4);
    }
}
