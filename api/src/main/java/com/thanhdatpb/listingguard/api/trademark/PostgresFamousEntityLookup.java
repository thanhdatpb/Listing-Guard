package com.thanhdatpb.listingguard.api.trademark;

import com.thanhdatpb.listingguard.trademark.catalog.FamousEntity;
import com.thanhdatpb.listingguard.trademark.catalog.FamousEntityLookup;
import java.sql.Array;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.jdbc.core.JdbcTemplate;

/** PostgreSQL implementation of {@link FamousEntityLookup} over one {@code tm_data_bundle}. */
public final class PostgresFamousEntityLookup implements FamousEntityLookup {

    private final JdbcTemplate jdbc;
    private final long bundleId;

    public PostgresFamousEntityLookup(JdbcTemplate jdbc, long bundleId) {
        this.jdbc = jdbc;
        this.bundleId = bundleId;
    }

    @Override
    public Map<String, List<FamousEntity>> findByNormalizedForms(Collection<String> normalizedForms) {
        Map<String, List<FamousEntity>> matches = new LinkedHashMap<>();
        if (normalizedForms == null || normalizedForms.isEmpty()) {
            return matches;
        }
        Set<String> distinctForms = new LinkedHashSet<>(normalizedForms);
        String[] arr = distinctForms.toArray(String[]::new);
        List<FamousEntity> entities = jdbc.query("""
                SELECT wikidata_id, label, normalized_label, aliases, normalized_aliases, kind, bundle_version
                FROM famous_entity
                WHERE bundle_id = ?
                  AND (normalized_label = ANY (?) OR normalized_aliases && ?)
                ORDER BY wikidata_id""",
                ps -> {
                    Array sqlArr = ps.getConnection().createArrayOf("text", arr);
                    ps.setLong(1, bundleId);
                    ps.setArray(2, sqlArr);
                    ps.setArray(3, sqlArr);
                },
                (rs, rowNum) -> new FamousEntity(
                        rs.getString("wikidata_id"),
                        rs.getString("label"),
                        rs.getString("normalized_label"),
                        toList(rs.getArray("aliases")),
                        toList(rs.getArray("normalized_aliases")),
                        FamousEntity.Kind.valueOf(rs.getString("kind")),
                        rs.getString("bundle_version")));

        for (String form : distinctForms) {
            List<FamousEntity> hits = new ArrayList<>();
            for (FamousEntity entity : entities) {
                if (entity.matchesNormalized(form)) {
                    hits.add(entity);
                }
            }
            if (!hits.isEmpty()) {
                matches.put(form, List.copyOf(hits));
            }
        }
        return matches;
    }

    private static List<String> toList(Array array) throws java.sql.SQLException {
        if (array == null) {
            return List.of();
        }
        Object raw = array.getArray();
        if (raw == null) {
            return List.of();
        }
        Object[] items = (Object[]) raw;
        List<String> list = new ArrayList<>(items.length);
        for (Object item : items) {
            if (item != null) {
                list.add(item.toString());
            }
        }
        return list;
    }
}
