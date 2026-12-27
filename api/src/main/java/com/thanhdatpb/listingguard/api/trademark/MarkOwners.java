package com.thanhdatpb.listingguard.api.trademark;

import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.stereotype.Component;

/** The owners of registrations by serial number, as the latest data bundle of a catalog version names them. */
@Component
public class MarkOwners {

    private final JdbcTemplate jdbc;

    public MarkOwners(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Empty when the catalog version has no data bundle; a serial the bundle does not name is absent. */
    public Map<String, String> of(String catalogVersion, Collection<String> serials) {
        Map<String, String> owners = new HashMap<>();
        if (catalogVersion != null && !serials.isEmpty()) {
            jdbc.query("SELECT o.serial_no, string_agg(o.raw_owner_name, '; ' ORDER BY o.raw_owner_name) AS names FROM tm_owner o WHERE o.bundle_id = "
                    + "(SELECT id FROM tm_data_bundle WHERE catalog_version = ? ORDER BY imported_at DESC LIMIT 1) AND o.serial_no = ANY (?) GROUP BY o.serial_no",
                    (RowCallbackHandler) rs -> owners.put(rs.getString("serial_no"), rs.getString("names")), catalogVersion, serials.toArray(String[]::new));
        }
        return owners;
    }
}
