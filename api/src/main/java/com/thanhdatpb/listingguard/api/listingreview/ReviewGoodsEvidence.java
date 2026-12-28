package com.thanhdatpb.listingguard.api.listingreview;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.stereotype.Component;

/** Positive wording cues from a bounded sample of goods/services in the review's immutable catalog bundle. */
@Component
class ReviewGoodsEvidence {
    private static final Pattern SOURCE = Pattern.compile("uspto:[0-9]{8}");
    private final JdbcTemplate jdbc;

    ReviewGoodsEvidence(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    Set<String> matchingSources(String catalog, String productType, Set<Integer> classes, List<String> sourceIds) {
        if (productType == null || classes.isEmpty()) {
            return Set.of();
        }
        String[] serials = sourceIds.stream().filter(id -> SOURCE.matcher(id).matches()).distinct()
                .limit(25).map(id -> id.substring(6)).toArray(String[]::new);
        if (serials.length == 0) {
            return Set.of();
        }
        var matched = new HashSet<String>();
        jdbc.query("""
                WITH bundle AS (
                    SELECT id FROM tm_data_bundle WHERE catalog_version = ? ORDER BY imported_at DESC, id DESC LIMIT 1
                )
                SELECT source.serial, left(t.goods_text, 640) AS goods
                FROM unnest(?::text[]) AS source(serial)
                CROSS JOIN bundle b
                CROSS JOIN LATERAL (
                    SELECT g.text_sha256
                    FROM tm_goods g
                    WHERE g.bundle_id = b.id AND g.serial_no = source.serial AND g.nice_class = ANY (?::integer[])
                    ORDER BY g.nice_class, g.text_sha256
                    LIMIT 8
                ) AS sample
                JOIN tm_goods_text t ON t.text_sha256 = sample.text_sha256
                """, (RowCallbackHandler) row -> {
                    if (ProductWords.mentionsType(row.getString("goods"), productType)) {
                        matched.add("uspto:" + row.getString("serial"));
                    }
                }, catalog, serials, classes.toArray(Integer[]::new));
        return Set.copyOf(matched);
    }
}
