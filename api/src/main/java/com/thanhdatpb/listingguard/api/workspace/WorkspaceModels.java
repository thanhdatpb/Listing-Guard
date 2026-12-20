package com.thanhdatpb.listingguard.api.workspace;

import com.fasterxml.jackson.databind.JsonNode;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ExportFormat;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ListingRole;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ListingSource;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ListingStatus;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.Marketplace;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.TemplateKind;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** The records of the workspace (ADR-059). */
public final class WorkspaceModels {

    private WorkspaceModels() {
    }

    /** A seller account on a marketplace of a client (an Amazon seller account, an Etsy shop). Not a console login. */
    public record SellerAccount(UUID id, UUID clientId, Marketplace marketplace, String name, String brand, ExportFormat exportFormat,
                                boolean enabled, Instant createdAt, UUID projectId, UUID brandId) {

        /** An account as it was before the projects (ADR-066): no project and no brand row. */
        public SellerAccount(UUID id, UUID clientId, Marketplace marketplace, String name, String brand, ExportFormat exportFormat,
                             boolean enabled, Instant createdAt) {
            this(id, clientId, marketplace, name, brand, exportFormat, enabled, createdAt, null, null);
        }
    }

    /**
     * A column of a template: its position, the key its values are kept under in a listing's {@code data}, and the field-name cell as the file
     * wrote it. A header that repeats gets the key {@code header~2}, {@code header~3}; a column without a header gets {@code col_<letters>}.
     */
    public record TemplateColumn(int index, String key, String header) {
    }

    /**
     * What a person confirmed about the columns: {@code targets} (column key to standard field), {@code separators} (list target to separator
     * key) and, for an Etsy template whose columns are fixed, {@code source} (the header of a file's column to the Etsy field it feeds).
     */
    public record Mapping(Map<String, String> targets, Map<String, String> separators, Map<String, String> source) {

        public Mapping {
            targets = java.util.Collections.unmodifiableMap(new LinkedHashMap<>(targets));
            separators = java.util.Collections.unmodifiableMap(new LinkedHashMap<>(separators));
            source = java.util.Collections.unmodifiableMap(new LinkedHashMap<>(source));
        }

        public static Mapping empty() {
            return new Mapping(Map.of(), Map.of(), Map.of());
        }
    }

    /** One version of an account's template. The bytes of an Excel file are read separately ({@code WorkspaceTemplates.fileBytes}). */
    public record Template(UUID id, UUID clientId, UUID accountId, TemplateKind kind, int version, String sourceFormat,
                           String sourceFileName, String fileSha256, String sheetName, int fieldRow, int firstDataRow,
                           List<List<String>> headerRows, List<TemplateColumn> columns, Mapping mapping, String headerHash,
                           boolean unverified, Instant createdAt) {

        public Template {
            headerRows = List.copyOf(headerRows);
            columns = List.copyOf(columns);
        }

        public boolean hasFile() {
            return fileSha256 != null;
        }

        public Template withMapping(Mapping changed) {
            return new Template(id, clientId, accountId, kind, version, sourceFormat, sourceFileName, fileSha256, sheetName, fieldRow,
                    firstDataRow, headerRows, columns, changed, headerHash, unverified, createdAt);
        }
    }

    /** Marketplace information kept separately from the listing's workflow state and content. */
    public record MarketplaceState(String itemId, String storeName, WorkspaceTypes.LiveStatus liveStatus, Instant liveStatusAt) {

        public static final MarketplaceState EMPTY = new MarketplaceState(null, null, null, null);

        public boolean differsFrom(ListingStatus status) {
            return liveStatus != null && !liveStatus.name().equals(status.name());
        }
    }

    /**
     * A listing of the workspace. {@code data} holds every column by key, in the template's order; {@code fields} the standard fields.
     * {@code designText} is the text printed on the product (ADR-105), null for none: it is no column of the template and is never exported.
     * A copy of a listing keeps it with {@link #withDesignText}.
     */
    public record Listing(UUID id, UUID clientId, UUID accountId, UUID templateId, String sku, String parentSku, ListingRole role,
                          String title, Map<String, String> data, JsonNode fields, String contentHash, UUID ownerAccountId,
                          ListingStatus status, ListingSource source, UUID clonedFrom, long version, Instant createdAt,
                          Instant updatedAt, Instant deletedAt, MarketplaceState marketplaceState, String designText) {

        public Listing(UUID id, UUID clientId, UUID accountId, UUID templateId, String sku, String parentSku, ListingRole role,
                       String title, Map<String, String> data, JsonNode fields, String contentHash, UUID ownerAccountId,
                       ListingStatus status, ListingSource source, UUID clonedFrom, long version, Instant createdAt,
                       Instant updatedAt, Instant deletedAt, MarketplaceState marketplaceState) {
            this(id, clientId, accountId, templateId, sku, parentSku, role, title, data, fields, contentHash, ownerAccountId,
                    status, source, clonedFrom, version, createdAt, updatedAt, deletedAt, marketplaceState, null);
        }

        /** The same listing with this text on the product; the content hash is the caller's, made with the same text. */
        public Listing withDesignText(String text) {
            return new Listing(id, clientId, accountId, templateId, sku, parentSku, role, title, data, fields, contentHash, ownerAccountId,
                    status, source, clonedFrom, version, createdAt, updatedAt, deletedAt, marketplaceState, text);
        }

        public Listing(UUID id, UUID clientId, UUID accountId, UUID templateId, String sku, String parentSku, ListingRole role,
                       String title, Map<String, String> data, JsonNode fields, String contentHash, UUID ownerAccountId,
                       ListingStatus status, ListingSource source, UUID clonedFrom, long version, Instant createdAt,
                       Instant updatedAt, Instant deletedAt) {
            this(id, clientId, accountId, templateId, sku, parentSku, role, title, data, fields, contentHash, ownerAccountId,
                    status, source, clonedFrom, version, createdAt, updatedAt, deletedAt, MarketplaceState.EMPTY);
        }

        public Listing {
            data = java.util.Collections.unmodifiableMap(new LinkedHashMap<>(data));
        }
    }

    /** What the list shows of a listing. */
    public record ListingSummary(UUID id, UUID accountId, String accountName, Marketplace marketplace, String sku, String parentSku,
                                 ListingRole role, String title, ListingStatus status, UUID ownerAccountId, Instant updatedAt) {
    }

    /** A page of the list. */
    public record Page<T>(List<T> items, long total, int page, int pageSize) {

        public int pages() {
            return (int) Math.max(1, (total + pageSize - 1) / pageSize);
        }
    }

    /** The filters of the list; every field is optional. {@code owner} is an account id, or {@code none} for no one. */
    public record ListingFilter(UUID accountId, Marketplace marketplace, ListingStatus status, UUID owner, boolean noOwner, String query,
                                java.util.Set<UUID> projectIds) {

        /**
         * A filter without a project scope: what every filter was before the projects (ADR-066). {@code projectIds} null reads every
         * project; a set reads only the accounts of those projects, so an empty set matches nothing.
         */
        public ListingFilter(UUID accountId, Marketplace marketplace, ListingStatus status, UUID owner, boolean noOwner, String query) {
            this(accountId, marketplace, status, owner, noOwner, query, null);
        }

        public static ListingFilter none() {
            return new ListingFilter(null, null, null, null, false, "");
        }

        /** The same filter limited to the accounts of these projects. */
        public ListingFilter within(java.util.Set<UUID> projects) {
            return new ListingFilter(accountId, marketplace, status, owner, noOwner, query, projects == null ? null : java.util.Set.copyOf(projects));
        }
    }

    /** A refusal of the workspace; the {@code code} is the tail of a {@code workspace.error.<code>} message of the console. */
    public static class WorkspaceException extends RuntimeException {

        /** The code for a listing, or what belongs to it, that the person may not see: a page answers it as "not found". */
        public static final String UNKNOWN_LISTING = "listing.unknown";

        private final String code;

        public WorkspaceException(String code) {
            super(code);
            this.code = code;
        }

        public String code() {
            return code;
        }
    }
}
