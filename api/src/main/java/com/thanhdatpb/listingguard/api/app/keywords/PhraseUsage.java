package com.thanhdatpb.listingguard.api.app.keywords;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.thanhdatpb.listingguard.api.app.AppNavEnabled;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess.Actor;
import com.thanhdatpb.listingguard.api.workspace.audit.FieldTexts;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectAccess;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.UnaryOperator;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * "Listings using this phrase" (ADR-096): the listings of the projects the person may read whose current title, bullets, search terms, tags or text read on a
 * picture holds the phrase. The database narrows by the longest word of the phrase (trigram indexes of V91); what counts is the same normalization the scanner
 * gives marks, applied here.
 */
@Repository
@AppNavEnabled
public class PhraseUsage {

    static final int MAX_SHOWN = 50;
    private static final int MAX_CANDIDATES = 500;

    /** A listing that uses the phrase. {@code places} are {@code title}, {@code bullet}, {@code search_terms}, {@code tags} or {@code image}. */
    public record Use(UUID id, String sku, String title, String account, String marketplace, String status, String level, List<String> places) {
    }

    /** At most {@value #MAX_SHOWN}; {@code more} says that there are others. */
    public record Found(List<Use> listings, boolean more) {
    }

    private record Candidate(UUID id, String sku, String title, String account, String marketplace, String status, String level, String fields, String images) {
    }

    private final JdbcTemplate jdbc;
    private final WorkspaceAccess access;
    private final ObjectMapper mapper;

    public PhraseUsage(JdbcTemplate jdbc, WorkspaceAccess access, ObjectMapper mapper) {
        this.jdbc = jdbc;
        this.access = access;
        this.mapper = mapper;
    }

    /** @param normalize the scanner's normalization of a mark, so "Mickey-Mouse" and "mickey mouse" are one phrase */
    public Found find(Actor actor, String phrase, UnaryOperator<String> normalize) {
        String wanted = normalize.apply(phrase);
        Set<UUID> projects = access.scope(actor, "all").map(ProjectAccess.Scope::effective).orElse(Set.of());
        if (wanted.isEmpty() || projects.isEmpty()) {
            return new Found(List.of(), false);
        }
        String longest = "";
        for (String word : wanted.split(" ")) {
            if (word.length() > longest.length()) {
                longest = word;
            }
        }
        String like = "%" + longest.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
        List<Candidate> candidates = jdbc.query("SELECT m.id, m.sku, m.title, a.name, a.marketplace, m.status, m.fields::text AS fields, "
                + "(SELECT string_agg(s.ocr_text, E'\\n') FROM workspace_listing_asset s WHERE s.client_id = m.client_id AND s.listing_id = m.id "
                + "AND s.deleted_at IS NULL) AS images, "
                + "CASE WHEN au.listing_id IS NULL OR au.content_hash IS DISTINCT FROM m.content_hash OR au.trademark_reason IS NULL "
                + "OR au.readings_hash IS DISTINCT FROM m.readings_hash "
                + "OR au.trademark_reason IN ('UNAVAILABLE', 'INCOMPLETE') THEN 'UNCHECKED' WHEN au.error_count > 0 THEN 'FIX' "
                + "WHEN au.warning_count > 0 THEN 'WATCH' ELSE 'OK' END AS level "
                + "FROM (SELECT id FROM workspace_listing WHERE client_id = ? AND deleted_at IS NULL AND fields::text ILIKE ? "
                + "UNION SELECT listing_id FROM workspace_listing_asset WHERE client_id = ? AND deleted_at IS NULL AND ocr_text ILIKE ?) c "
                + "JOIN workspace_listing m ON m.id = c.id AND m.client_id = ? AND m.deleted_at IS NULL "
                + "JOIN workspace_account a ON a.id = m.account_id AND a.client_id = m.client_id "
                + "LEFT JOIN workspace_listing_audit au ON au.listing_id = m.id AND au.client_id = m.client_id "
                + "WHERE a.project_id = ANY (?) ORDER BY m.sku, m.id LIMIT " + (MAX_CANDIDATES + 1),
                (rs, n) -> new Candidate(rs.getObject("id", UUID.class), rs.getString("sku"), rs.getString("title"), rs.getString("name"),
                        rs.getString("marketplace"), rs.getString("status"), rs.getString("level"), rs.getString("fields"), rs.getString("images")),
                actor.clientId(), like, actor.clientId(), like, actor.clientId(), projects.toArray(UUID[]::new));
        List<Use> uses = new ArrayList<>();
        boolean more = candidates.size() > MAX_CANDIDATES;
        for (Candidate candidate : candidates) {
            List<String> places = places(candidate, wanted, normalize);
            if (places.isEmpty()) {
                continue;
            }
            if (uses.size() == MAX_SHOWN) {
                more = true;
                break;
            }
            uses.add(new Use(candidate.id(), candidate.sku(), candidate.title() == null ? "" : candidate.title(), candidate.account(), candidate.marketplace(),
                    candidate.status(), candidate.level(), places));
        }
        return new Found(List.copyOf(uses), more);
    }

    private List<String> places(Candidate candidate, String wanted, UnaryOperator<String> normalize) {
        Set<String> places = new LinkedHashSet<>();
        for (Map.Entry<String, String> text : texts(candidate.fields()).entrySet()) {
            String path = text.getKey();
            String place = path.equals("title") || path.equals("search_terms") ? path : path.startsWith("bullet_points") ? "bullet"
                    : path.startsWith("tags") ? "tags" : null;
            if (place != null && holds(normalize.apply(text.getValue()), wanted)) {
                places.add(place);
            }
        }
        if (candidate.images() != null && holds(normalize.apply(candidate.images()), wanted)) {
            places.add("image");
        }
        return List.copyOf(places);
    }

    private static boolean holds(String text, String phrase) {
        return (" " + text + " ").contains(" " + phrase + " ");
    }

    private Map<String, String> texts(String fields) {
        try {
            return FieldTexts.of(mapper.readTree(fields));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Stored fields are not JSON", e);
        }
    }
}
