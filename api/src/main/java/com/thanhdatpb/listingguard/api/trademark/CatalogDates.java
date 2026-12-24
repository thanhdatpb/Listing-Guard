package com.thanhdatpb.listingguard.api.trademark;

import java.time.LocalDate;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * The day of the register data behind a catalog version, for a screen that says how old the source of a finding is (ADR-123). An imported version is never
 * changed, so the day of one that was asked for is kept in memory: a page costs one statement the first time and none after that.
 */
@Component
public class CatalogDates {

    /** The most versions kept: a page names the served one, and old findings a few before it. */
    private static final int KEPT = 50;

    private final JdbcTemplate jdbc;
    private final Map<String, LocalDate> known = new LinkedHashMap<>();

    public CatalogDates(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Empty for no version, and for one that is not there any more. */
    public Optional<LocalDate> of(String version) {
        if (version == null) {
            return Optional.empty();
        }
        synchronized (known) {
            if (known.containsKey(version)) {
                return Optional.of(known.get(version));
            }
        }
        Optional<LocalDate> day = jdbc.query("SELECT source_date FROM trademark_catalog_version WHERE version = ?",
                (rs, n) -> rs.getObject(1, LocalDate.class), version).stream().findFirst();
        day.ifPresent(found -> keep(version, found));
        return day;
    }

    /** The days of several versions, those that are not kept yet in one statement; a version that is not there any more has none. */
    public Map<String, LocalDate> of(Collection<String> versions) {
        Map<String, LocalDate> days = new HashMap<>();
        Set<String> asked = new LinkedHashSet<>();
        synchronized (known) {
            for (String version : versions) {
                if (known.containsKey(version)) {
                    days.put(version, known.get(version));
                } else if (version != null) {
                    asked.add(version);
                }
            }
        }
        if (!asked.isEmpty()) {
            jdbc.query("SELECT version, source_date FROM trademark_catalog_version WHERE version = ANY (?)", rs -> {
                String version = rs.getString(1);
                LocalDate day = rs.getObject(2, LocalDate.class);
                days.put(version, day);
                keep(version, day);
            }, (Object) asked.toArray(String[]::new));
        }
        return days;
    }

    private void keep(String version, LocalDate day) {
        synchronized (known) {
            if (known.size() >= KEPT) {
                known.clear();
            }
            known.put(version, day);
        }
    }
}
