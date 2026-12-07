package com.thanhdatpb.listingguard.api.console.bulk;

import com.thanhdatpb.listingguard.api.check.CheckScope;
import com.thanhdatpb.listingguard.api.console.ConsoleMessages;
import com.thanhdatpb.listingguard.api.console.bulk.BulkCheckService.Input;
import com.thanhdatpb.listingguard.api.console.editor.EditorMarketplace;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

/** Reads, maps and checks listing rows for both the bulk console and the quick-check API. */
@Service
@ConditionalOnProperty(prefix = "listing-guard.console", name = "enabled", havingValue = "true")
public class RowCheckService {

    public static final class Refusal extends RuntimeException {
        private final int status;
        private final String code;

        Refusal(int status, String code) {
            super(code);
            this.status = status;
            this.code = code;
        }

        public int status() {
            return status;
        }

        public String code() {
            return code;
        }
    }

    public static final class Prepared {
        private final BulkTable.Prepared table;
        private final ColumnMapping mapping;
        private final List<Input> inputs;
        private final List<String> originalHeaders;

        private Prepared(BulkTable.Prepared table, ColumnMapping mapping, List<Input> inputs, List<String> originalHeaders) {
            this.table = table;
            this.mapping = mapping;
            this.inputs = List.copyOf(inputs);
            this.originalHeaders = List.copyOf(originalHeaders);
        }

        public boolean header() {
            return table.header();
        }

        public List<String> labels() {
            return table.labels();
        }

        public List<DelimitedText.Row> rows() {
            return table.rows();
        }

        public List<Input> inputs() {
            return inputs;
        }

        public List<String> originalHeaders() {
            return originalHeaders;
        }

        public char delimiter() {
            return table.delimiter();
        }

        BulkTable.Prepared table() {
            return table;
        }

        ColumnMapping mapping() {
            return mapping;
        }
    }

    private final BulkCheckService checks;
    private final BulkProperties properties;
    private final ConsoleMessages messages;

    public RowCheckService(BulkCheckService checks, BulkProperties properties, ConsoleMessages messages) {
        this.checks = checks;
        this.properties = properties;
        this.messages = messages;
    }

    /** Prepares a pasted TSV/CSV table using the same header and row limits as the bulk console. */
    public Prepared prepare(String text, EditorMarketplace marketplace) {
        return prepare(text, marketplace, DelimitedText.detectDelimiter(text), BulkTable.HeaderMode.AUTO, Set.of(), null);
    }

    public Prepared prepareQuickCheck(String text, EditorMarketplace marketplace) {
        try {
            return prepare(text, marketplace);
        } catch (BulkTable.Refused e) {
            throw new Refusal(e.status, e.status == 413 ? "size" : "invalid-table");
        }
    }

    Prepared prepare(String text, EditorMarketplace marketplace, BulkTable.HeaderMode headerMode) {
        return prepare(text, marketplace, DelimitedText.detectDelimiter(text), headerMode, Set.of(), null);
    }

    Prepared prepare(String text, EditorMarketplace marketplace, char delimiter, BulkTable.HeaderMode headerMode,
                     Set<String> remembered, BulkMappingStore.Stored stored) {
        BulkTable.Prepared table = BulkTable.prepare(messages, text, delimiter, headerMode, marketplace, remembered,
                properties.maxRows());
        ColumnMapping mapping = ColumnMapping.suggest(marketplace, table.labels(), stored);
        List<Input> inputs = map(table, mapping, marketplace);
        List<String> originalHeaders = table.header()
                ? DelimitedText.parse(text, delimiter).rows().get(0).cells()
                : List.of();
        return new Prepared(table, mapping, inputs, originalHeaders);
    }

    Prepared withMapping(Prepared prepared, ColumnMapping mapping, EditorMarketplace marketplace) {
        return new Prepared(prepared.table, mapping, map(prepared.table, mapping, marketplace), prepared.originalHeaders);
    }

    public Prepared withInputs(Prepared prepared, List<Input> inputs) {
        if (inputs.size() != prepared.rows().size()) {
            throw new IllegalArgumentException("The prepared table and row inputs must have the same size.");
        }
        return new Prepared(prepared.table, prepared.mapping(), inputs, prepared.originalHeaders);
    }

    public BulkResult check(UUID clientId, EditorMarketplace marketplace, Prepared prepared, CheckScope scope) {
        return checks.run(clientId, marketplace, prepared.inputs(), prepared.header(), scope);
    }

    public BulkResult check(UUID clientId, EditorMarketplace marketplace, Prepared prepared, CheckScope scope,
                            String productType) {
        return checks.run(clientId, marketplace, prepared.inputs(), prepared.header(), scope, productType);
    }

    public List<String> mappingProblems(Prepared prepared, EditorMarketplace marketplace) {
        return prepared.mapping().problems(messages, marketplace, prepared.labels());
    }

    public BulkResult check(UUID clientId, EditorMarketplace marketplace, List<Input> inputs, boolean header, CheckScope scope) {
        return checks.run(clientId, marketplace, inputs, header, scope);
    }

    public BulkResult check(UUID clientId, EditorMarketplace marketplace, List<Input> inputs, boolean header, CheckScope scope,
                            String productType) {
        return checks.run(clientId, marketplace, inputs, header, scope, productType);
    }

    public BulkResult check(UUID clientId, EditorMarketplace marketplace, List<Input> inputs, boolean header) {
        return check(clientId, marketplace, inputs, header, CheckScope.FULL);
    }

    private List<Input> map(BulkTable.Prepared table, ColumnMapping mapping, EditorMarketplace marketplace) {
        List<Input> inputs = new ArrayList<>();
        for (DelimitedText.Row row : table.rows()) {
            BulkListingMapper.Mapped mapped = BulkListingMapper.map(messages, marketplace, mapping, table.labels(), row.cells());
            if (mapped.blank()) {
                inputs.add(Input.empty(row.line()));
            } else if (mapped.error() != null) {
                inputs.add(Input.unreadable(row.line(), mapped.sku(), mapped.error()));
            } else {
                inputs.add(Input.of(row.line(), mapped.sku(), mapped.parentSku(), mapped.theme(), mapped.attributes(), mapped.listing()));
            }
        }
        return List.copyOf(inputs);
    }
}
