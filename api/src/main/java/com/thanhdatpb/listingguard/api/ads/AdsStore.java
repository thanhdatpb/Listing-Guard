package com.thanhdatpb.listingguard.api.ads;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.core.type.TypeReference;
import java.util.*;
import java.sql.ResultSet;
import java.sql.SQLException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import static com.thanhdatpb.listingguard.api.ads.AdsModels.*;

/** Every statement is scoped by client and seller account. Callers hold the account lock for writes. */
@Repository
@AdsEnabled
public class AdsStore {
    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;
    public AdsStore(JdbcTemplate jdbc, ObjectMapper mapper) { this.jdbc = jdbc; this.mapper = mapper; }
    String json(Object value) {
        try { return mapper.writeValueAsString(value); }
        catch (com.fasterxml.jackson.core.JsonProcessingException e) { throw new IllegalStateException("Ads serialization failed"); }
    }
    <T> T read(String value, Class<T> type) {
        try { return mapper.readValue(value, type); }
        catch (java.io.IOException e) { throw new IllegalStateException("Ads stored data is invalid"); }
    }
    public void lock(UUID client, UUID account) {
        if (jdbc.query("SELECT id FROM workspace_account WHERE client_id=? AND id=? FOR UPDATE", (rs,n)->rs.getObject(1,UUID.class),client,account).isEmpty()) {
            throw AdsFailure.missing();
        }
    }
    public UUID template(UUID client, UUID account, UUID actor, Product product, Template template) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO ads_template(id,client_id,account_id,created_by,product,schema) VALUES(?,?,?,?,?,?::jsonb)",id,client,account,actor,product.name(),json(template));
        return id;
    }
    public UUID latestTemplate(UUID client, UUID account, Product product) {
        return currentTemplate(client,account,product).map(Stored::id).orElseThrow(()->AdsFailure.invalid("template-required"));
    }
    /** The template new batches take, with when it was uploaded. */
    public record Stored(UUID id, Template template, java.time.Instant uploadedAt) {}
    public Optional<Stored> currentTemplate(UUID client, UUID account, Product product) {
        return jdbc.query("SELECT id,schema,created_at FROM ads_template WHERE client_id=? AND account_id=? AND product=? ORDER BY created_at DESC,id DESC LIMIT 1",
            (rs,n)->new Stored(rs.getObject(1,UUID.class),read(rs.getString(2),Template.class),instant(rs,"created_at")),client,account,product.name()).stream().findFirst();
    }
    public Template template(UUID client, UUID account, UUID batch) {
        return jdbc.query("SELECT t.schema FROM ads_template t JOIN ads_batch b ON b.template_id=t.id AND b.client_id=t.client_id AND b.account_id=t.account_id "
            + "WHERE b.client_id=? AND b.account_id=? AND b.id=?", (rs,n)->read(rs.getString(1),Template.class),client,account,batch)
            .stream().findFirst().orElseThrow(AdsFailure::missing);
    }
    public Policy policy(UUID client, UUID account, Policy defaults) {
        return jdbc.query("SELECT policy FROM ads_policy WHERE client_id=? AND account_id=?",(rs,n)->read(rs.getString(1),Policy.class),client,account)
            .stream().findFirst().orElse(defaults);
    }
    public void savePolicy(UUID client, UUID account, Policy policy) {
        jdbc.update("INSERT INTO ads_policy(client_id,account_id,policy) VALUES(?,?,?::jsonb) ON CONFLICT(client_id,account_id) DO UPDATE SET policy=EXCLUDED.policy",
            client,account,json(policy));
    }
    public void replaceIndex(UUID client, UUID account, Product product, List<Indexed> entries) {
        jdbc.update("DELETE FROM ads_entity_index WHERE client_id=? AND account_id=? AND product=?",client,account,product.name());
        for (var i:entries) {
            jdbc.update("INSERT INTO ads_entity_index(client_id,account_id,product,identity,entity,negative,campaign,ad_group,keyword,match_type,sku,campaign_id,ad_group_id,entity_id,state) "
                + "VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",client,account,product.name(),indexKey(i),i.entity().name(),i.negative(),i.campaign(),i.adGroup(),i.keyword(),i.matchType(),i.sku(),
                i.campaignId(),i.adGroupId(),i.entityId(),i.state());
        }
    }
    public int indexSize(UUID client, UUID account, Product product) {
        return jdbc.queryForObject("SELECT count(*) FROM ads_entity_index WHERE client_id=? AND account_id=? AND product=?",Integer.class,client,account,product.name());
    }
    private static String indexKey(Indexed entry) {
        try {
            return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
                .digest(AdsSheets.identity(entry).getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }
    public Map<String,Indexed> index(UUID client, UUID account, Product product) {
        var result = new LinkedHashMap<String,Indexed>();
        jdbc.query("SELECT * FROM ads_entity_index WHERE client_id=? AND account_id=? AND product=?",(org.springframework.jdbc.core.RowCallbackHandler) rs -> {
            var i = new Indexed(Entity.valueOf(rs.getString("entity")),rs.getBoolean("negative"),rs.getString("campaign"),rs.getString("ad_group"),rs.getString("keyword"),rs.getString("match_type"),
                rs.getString("sku"),rs.getString("campaign_id"),rs.getString("ad_group_id"),rs.getString("entity_id"),rs.getString("state"));
            result.put(AdsSheets.identity(i),i);
        },client,account,product.name());
        return result;
    }
    /** Replaces the suggested bids of the account: a new file is the whole truth, as the entity index is. */
    public void replaceBids(UUID client, UUID account, List<Bid> bids) {
        jdbc.update("DELETE FROM ads_bid_suggestion WHERE client_id=? AND account_id=?",client,account);
        jdbc.batchUpdate("INSERT INTO ads_bid_suggestion(client_id,account_id,keyword_key,match_key,keyword,match_type,low,suggested,high) VALUES(?,?,?,?,?,?,?,?,?)",
            bids.stream().map(b->new Object[]{client,account,AdsBids.keywordKey(b.keyword()),AdsBids.matchKey(b.matchType()),b.keyword(),b.matchType(),b.low(),b.suggested(),b.high()}).toList());
    }
    public Map<String,Bid> bids(UUID client, UUID account) {
        var result=new HashMap<String,Bid>();
        jdbc.query("SELECT keyword,match_type,low,suggested,high FROM ads_bid_suggestion WHERE client_id=? AND account_id=?",
            (org.springframework.jdbc.core.RowCallbackHandler) rs -> {
                var bid=new Bid(rs.getString(1),rs.getString(2),rs.getBigDecimal(3),rs.getBigDecimal(4),rs.getBigDecimal(5));
                result.put(AdsBids.key(bid.keyword(),bid.matchType()),bid);
            },client,account);
        return result;
    }
    public record BidFileSummary(int count, java.time.Instant uploadedAt) {}
    public Optional<BidFileSummary> bidSummary(UUID client, UUID account) {
        return jdbc.query("SELECT count(*),max(uploaded_at) FROM ads_bid_suggestion WHERE client_id=? AND account_id=?",
            (rs,n)->rs.getInt(1)==0 ? null : new BidFileSummary(rs.getInt(1),rs.getObject(2,java.time.OffsetDateTime.class).toInstant()),client,account)
            .stream().filter(Objects::nonNull).findFirst();
    }
    public UUID create(UUID client, UUID account, UUID actor, Draft draft) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO ads_batch(id,client_id,account_id,template_id,product,name,marketplace,status,created_by,bid_level) VALUES(?,?,?,?,?,?,?,'DRAFT',?,?)",
            id,client,account,latestTemplate(client,account,draft.product()),draft.product().name(),draft.name(),draft.marketplace(),actor,draft.bidLevel()==null?null:draft.bidLevel().name());
        writeRows(client,account,id,draft.rows());
        return id;
    }
    public void save(UUID client, UUID account, UUID id, long version, Draft draft) {
        if (jdbc.update("UPDATE ads_batch SET name=?,marketplace=?,bid_level=?,version=version+1 WHERE client_id=? AND account_id=? AND id=? AND version=? AND status='DRAFT'",
                draft.name(),draft.marketplace(),draft.bidLevel()==null?null:draft.bidLevel().name(),client,account,id,version) != 1) {
            throw new AdsFailure(org.springframework.http.HttpStatus.CONFLICT,"batch-changed");
        }
        for (Entity entity : Entity.values()) { jdbc.update("DELETE FROM " + table(entity) + " WHERE client_id=? AND account_id=? AND batch_id=?",client,account,id); }
        writeRows(client,account,id,draft.rows());
    }
    /** Assignment changes who sees the batch, not its plan: the version stays, so an open editor can still save. */
    public void assign(UUID client, UUID account, UUID batch, UUID assignee) {
        if (jdbc.update("UPDATE ads_batch SET assigned_to=? WHERE client_id=? AND account_id=? AND id=?",assignee,client,account,batch) != 1) {
            throw AdsFailure.missing();
        }
    }
    private void writeRows(UUID client, UUID account, UUID batch, List<Row> rows) {
        int n = 0;
        for (Row r:rows) {
            jdbc.update("INSERT INTO " + table(r.entity()) + "(id,client_id,account_id,batch_id,position,operation,campaign,ad_group,sku,keyword,match_type,negative,bid,budget,"
                + "start_date,end_date,targeting,bidding_strategy,state,extra) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?::jsonb)",r.id(),client,account,batch,n++,r.operation().name(),
                r.campaign(),r.adGroup(),r.sku(),r.keyword(),r.matchType(),r.negative(),r.bid(),r.budget(),r.startDate(),r.endDate(),
                r.targeting()==null?null:r.targeting().name(),r.biddingStrategy(),r.state()==null?null:r.state().name(),r.extra().isEmpty()?null:json(r.extra()));
        }
    }
    private static String table(Entity e) { return "ads_" + e.name().toLowerCase(Locale.ROOT); }
    public Batch batch(UUID client, UUID account, UUID id) {
        Batch b = jdbc.query("SELECT * FROM ads_batch WHERE client_id=? AND account_id=? AND id=?",(rs,n)->new Batch(id,account,rs.getString("name"),
            rs.getString("marketplace"),Status.valueOf(rs.getString("status")),rs.getLong("version"),List.of(),
            rs.getString("bid_level")==null?null:BidLevel.valueOf(rs.getString("bid_level")),rs.getObject("created_by",UUID.class),rs.getObject("assigned_to",UUID.class),
            Product.valueOf(rs.getString("product"))),
            client,account,id).stream().findFirst().orElseThrow(AdsFailure::missing);
        record Positioned(int position, Row row) {}
        var rows = new ArrayList<Positioned>();
        for(Entity e:Entity.values()) {
            rows.addAll(jdbc.query("SELECT * FROM " + table(e) + " WHERE client_id=? AND account_id=? AND batch_id=?",(rs,n)->new Positioned(rs.getInt("position"),row(rs,e)),client,account,id));
        }
        rows.sort(Comparator.comparingInt(Positioned::position));
        return new Batch(id,account,b.name(),b.marketplace(),b.status(),b.version(),rows.stream().map(Positioned::row).toList(),b.bidLevel(),b.createdBy(),b.assignedTo(),b.product());
    }
    /** Summaries without row reads, newest first, at most 200. {@code only} keeps the batches a person made or was given; null keeps all. */
    public List<Summary> list(UUID client, UUID account, UUID only) {
        String mine = only == null ? "" : " AND (b.created_by=? OR b.assigned_to=?)";
        var args = new ArrayList<Object>(List.of(client,account));
        if (only != null) { args.add(only); args.add(only); }
        return jdbc.query("SELECT b.id,b.name,b.marketplace,b.status,b.version,b.created_at,b.created_by,b.assigned_to,b.product,c.email AS author,a.email AS assignee "
            + "FROM ads_batch b LEFT JOIN account c ON c.id=b.created_by LEFT JOIN account a ON a.id=b.assigned_to "
            + "WHERE b.client_id=? AND b.account_id=?" + mine + " ORDER BY b.created_at DESC,b.id DESC LIMIT 200",
            (rs,n)->new Summary(rs.getObject("id",UUID.class),rs.getString("name"),rs.getString("marketplace"),Status.valueOf(rs.getString("status")),rs.getLong("version"),
                instant(rs,"created_at"),rs.getObject("created_by",UUID.class),rs.getObject("assigned_to",UUID.class),rs.getString("author"),rs.getString("assignee"),
                Product.valueOf(rs.getString("product"))),
            args.toArray());
    }
    private static java.time.Instant instant(ResultSet rs, String column) throws SQLException {
        return rs.getObject(column,java.time.OffsetDateTime.class).toInstant();
    }
    private Row row(ResultSet rs, Entity e) throws SQLException {
        String targeting=rs.getString("targeting"),state=rs.getString("state");
        return new Row(rs.getObject("id",UUID.class),e,Operation.valueOf(rs.getString("operation")),rs.getString("campaign"),rs.getString("ad_group"),
            rs.getString("sku"),rs.getString("keyword"),rs.getString("match_type"),rs.getBoolean("negative"),rs.getBigDecimal("bid"),rs.getBigDecimal("budget"),
            rs.getObject("start_date",java.time.LocalDate.class),rs.getObject("end_date",java.time.LocalDate.class),targeting==null?null:Targeting.valueOf(targeting),
            rs.getString("bidding_strategy"),state==null?null:State.valueOf(state),extra(rs.getString("extra")));
    }
    private Map<String,String> extra(String value) {
        if (value == null) { return Map.of(); }
        try { return mapper.readValue(value,new TypeReference<>() {}); }
        catch (java.io.IOException e) { throw new IllegalStateException("Ads stored data is invalid"); }
    }
    public void exported(UUID client, UUID account, Batch b, Map<String,Indexed> index, int campaigns, UUID actor) {
        jdbc.update("UPDATE ads_batch SET status='EXPORTED',version=version+1,export_index=?::jsonb WHERE client_id=? AND account_id=? AND id=? AND status='DRAFT'",
            json(index),client,account,b.id());
        jdbc.update("INSERT INTO ads_export_log(id,client_id,account_id,batch_id,campaign_count,row_count,exported_by) VALUES(?,?,?,?,?,?,?)",UUID.randomUUID(),client,account,b.id(),campaigns,b.rows().size(),actor);
    }
    /** An exported batch with the latest results file uploaded for it; {@code result} null: none yet. */
    public record ExportedFile(UUID account, UUID batch, java.time.Instant at, UUID exportedBy, UUID createdBy, UUID assignedTo, int rows, UUID result, int errors) {}
    /** The newest ads exports of these accounts, in one statement. */
    public List<ExportedFile> exportedFiles(UUID client, List<UUID> accounts, int limit) {
        if(accounts.isEmpty()) { return List.of(); }
        return jdbc.query("SELECT l.account_id,l.batch_id,l.created_at,l.exported_by,b.created_by,b.assigned_to,l.row_count,r.id AS result_id,"
            + "(SELECT count(*) FROM ads_upload_result_row x WHERE x.client_id=l.client_id AND x.account_id=l.account_id AND x.result_id=r.id) AS errors "
            + "FROM ads_export_log l JOIN ads_batch b ON b.id=l.batch_id AND b.client_id=l.client_id AND b.account_id=l.account_id "
            + "LEFT JOIN LATERAL (SELECT id FROM ads_upload_result u WHERE u.client_id=l.client_id AND u.account_id=l.account_id AND u.batch_id=l.batch_id "
            + "ORDER BY u.created_at DESC,u.id DESC LIMIT 1) r ON TRUE WHERE l.client_id=? AND l.account_id=ANY(?) ORDER BY l.created_at DESC LIMIT ?",
            (rs,n)->new ExportedFile(rs.getObject("account_id",UUID.class),rs.getObject("batch_id",UUID.class),
                rs.getObject("created_at",java.time.OffsetDateTime.class).toInstant(),rs.getObject("exported_by",UUID.class),rs.getObject("created_by",UUID.class),
                rs.getObject("assigned_to",UUID.class),rs.getInt("row_count"),rs.getObject("result_id",UUID.class),rs.getInt("errors")),
            client,accounts.toArray(UUID[]::new),limit);
    }
    public Map<String,Indexed> exportedIndex(UUID client, UUID account, UUID batch) {
        String value = jdbc.queryForObject("SELECT export_index FROM ads_batch WHERE client_id=? AND account_id=? AND id=?",String.class,client,account,batch);
        try { return mapper.readValue(value,new TypeReference<>() {}); }
        catch (java.io.IOException e) { throw new IllegalStateException("Ads export index is invalid"); }
    }
    public UploadResult results(UUID client, UUID account, UUID batch, UUID actor, List<ResultRow> rows) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO ads_upload_result(id,client_id,account_id,batch_id,created_by) VALUES(?,?,?,?,?)",id,client,account,batch,actor);
        for(var r:rows) {
            jdbc.update("INSERT INTO ads_upload_result_row(id,client_id,account_id,result_id,file_row,row_id,code,message,resolution) VALUES(?,?,?,?,?,?,?,?,?)",
                UUID.randomUUID(),client,account,id,r.fileRow(),r.rowId(),r.code(),r.message(),r.resolution());
        }
        return new UploadResult(id,rows);
    }
    public Optional<UUID> latestResult(UUID client, UUID account, UUID batch) {
        return jdbc.query("SELECT id FROM ads_upload_result WHERE client_id=? AND account_id=? AND batch_id=? ORDER BY created_at DESC,id DESC LIMIT 1",
            (rs,n)->rs.getObject(1,UUID.class),client,account,batch).stream().findFirst();
    }
    public UploadResult results(UUID client, UUID account, UUID batch, UUID result) {
        if (jdbc.queryForObject("SELECT count(*) FROM ads_upload_result WHERE client_id=? AND account_id=? AND batch_id=? AND id=?",Integer.class,client,account,batch,result) != 1) {
            throw AdsFailure.missing();
        }
        return new UploadResult(result,jdbc.query("SELECT file_row,row_id,code,message,resolution FROM ads_upload_result_row WHERE client_id=? AND account_id=? AND result_id=? ORDER BY file_row",
            (rs,n)->new ResultRow(rs.getInt(1),rs.getObject(2,UUID.class),rs.getString(3),rs.getString(4),rs.getString(5)),client,account,result));
    }
    /** The SKUs of these that the account stopped selling (ADR-099 and the listing's own "stop"): they are not live. */
    public Set<String> discontinued(UUID client, UUID account, Collection<String> skus) {
        return skus(client,"account_id=? AND discontinued_at IS NOT NULL",List.of(account),skus);
    }
    /** The SKUs of these that another of {@code accounts} holds. */
    public Set<String> inAccounts(UUID client, Collection<UUID> accounts, Collection<String> skus) {
        if (accounts.isEmpty()) { return Set.of(); }
        return skus(client,"account_id IN (" + String.join(",",Collections.nCopies(accounts.size(),"?")) + ")",new ArrayList<>(accounts),skus);
    }
    private Set<String> skus(UUID client, String condition, List<?> conditionArgs, Collection<String> skus) {
        if (skus.isEmpty()) { return Set.of(); }
        var args=new ArrayList<Object>();
        args.add(client);
        args.addAll(conditionArgs);
        args.addAll(skus);
        return new HashSet<>(jdbc.query("SELECT sku FROM workspace_listing WHERE client_id=? AND deleted_at IS NULL AND " + condition
            + " AND sku IN (" + String.join(",",Collections.nCopies(skus.size(),"?")) + ")",(rs,n)->rs.getString(1),args.toArray()));
    }
}
