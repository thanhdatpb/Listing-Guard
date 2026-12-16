package com.thanhdatpb.listingguard.trademark.scoring;

import com.thanhdatpb.listingguard.trademark.catalog.MarkRegister;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;

/**
 * The metadata joined to one record id in {@code FuzzyTrademarkIndex}.
 *
 * <p>The index deliberately stores retrieval keys only. This immutable value carries the fields
 * needed by step-5 scoring and by a complete finding; adding future weak-mark or context signals
 * does not require changing the retrieval structure.</p>
 */
public record TrademarkRecord(
        int recordId,
        String mark,
        String serial,
        String owner,
        List<Integer> niceClasses,
        String goodsText,
        String statusCode,
        LocalDate dataDate,
        boolean famous,
        Set<Integer> disclaimedTokenIndexes,
        Integer drawingCode,
        LocalDate filingDate,
        MarkRegister register) {

    public TrademarkRecord {
        if (mark == null || mark.isBlank()) {
            throw new IllegalArgumentException("mark is required");
        }
        niceClasses = niceClasses == null ? List.of() : List.copyOf(niceClasses);
        disclaimedTokenIndexes = disclaimedTokenIndexes == null ? Set.of() : Set.copyOf(disclaimedTokenIndexes);
        goodsText = goodsText == null ? "" : goodsText;
        statusCode = statusCode == null ? "" : statusCode;
    }

    public TrademarkRecord(int recordId, String mark, String serial, String owner, List<Integer> niceClasses,
                           String goodsText, String statusCode, LocalDate dataDate, boolean famous) {
        this(recordId, mark, serial, owner, niceClasses, goodsText, statusCode, dataDate, famous,
                Set.of(), null, null, null);
    }

    public TrademarkRecord(int recordId, String mark) {
        this(recordId, mark, "", "", List.of(), "", "", null, false);
    }
}
