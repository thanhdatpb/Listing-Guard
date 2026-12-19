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
    public UUID template(UUID client, UUID account, UUID actor, Template template) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO ads_template(id,client_id,account_id,created_by,schema) VALUES(?,?,?,?,?::jsonb)",id,client,account,actor,json(template));
        return id;
    }
    public UUID latestTemplate(UUID client, UUID account) {
        return jdbc.query("SELECT id FROM ads_template WHERE client_id=? AND account_id=? ORDER BY created_at DESC,id DESC LIMIT 1",
            (rs,n)->rs.getObject(1,UUID.class),client,account).stream().findFirst().orElseThrow(()->AdsFailure.invalid("template-required"));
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
    public void replaceIndex(UUID client, UUID account, List<Indexed> entries) {
        jdbc.update("DELETE FROM ads_entity_index WHERE client_id=? AND account_id=?",client,account);
        for (var i:entries) {
            jdbc.update("INSERT INTO ads_entity_index(client_id,account_id,identity,entity,negative,campaign,ad_group,keyword,match_type,sku,campaign_id,ad_group_id,entity_id,state) "
                + "VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?)",client,account,indexKey(i),i.entity().name(),i.negative(),i.campaign(),i.adGroup(),i.keyword(),i.matchType(),i.sku(),
                i.campaignId(),i.adGroupId(),i.entityId(),i.state());
        }
    }
    private static String indexKey(Indexed entry) {
        try {
            return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
                .digest(AdsSheets.identity(entry).getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }
    public Map<String,Indexed> index(UUID client, UUID account) {
        var result = new LinkedHashMap<String,Indexed>();
        jdbc.query("SELECT * FROM ads_entity_index WHERE client_id=? AND account_id=?",(org.springframework.jdbc.core.RowCallbackHandler) rs -> {
            var i = new Indexed(Entity.valueOf(rs.getString("entity")),rs.getBoolean("negative"),rs.getString("campaign"),rs.getString("ad_group"),rs.getString("keyword"),rs.getString("match_type"),
                rs.getString("sku"),rs.getString("campaign_id"),rs.getString("ad_group_id"),rs.getString("entity_id"),rs.getString("state"));
            result.put(AdsSheets.identity(i),i);
        },client,account);
        return result;
    }
    public UUID create(UUID client, UUID account, UUID actor, Draft draft) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO ads_batch(id,client_id,account_id,template_id,name,marketplace,status,created_by) VALUES(?,?,?,?,?,?,'DRAFT',?)",
            id,client,account,latestTemplate(client,account),draft.name(),draft.marketplace(),actor);
        writeRows(client,account,id,draft.rows());
        return id;
    }
    public void save(UUID client, UUID account, UUID id, long version, Draft draft) {
        if (jdbc.update("UPDATE ads_batch SET name=?,marketplace=?,version=version+1 WHERE client_id=? AND account_id=? AND id=? AND version=? AND status='DRAFT'",
                draft.name(),draft.marketplace(),client,account,id,version) != 1) { throw new AdsFailure(org.springframework.http.HttpStatus.CONFLICT,"batch-changed"); }
        for (Entity entity : Entity.values()) { jdbc.update("DELETE FROM " + table(entity) + " WHERE client_id=? AND account_id=? AND batch_id=?",client,account,id); }
        writeRows(client,account,id,draft.rows());
    }
    private void writeRows(UUID client, UUID account, UUID batch, List<Row> rows) {
        int n = 0;
        for (Row r:rows) {
            jdbc.update("INSERT INTO " + table(r.entity()) + "(id,client_id,account_id,batch_id,position,operation,campaign,ad_group,sku,keyword,match_type,negative,bid,budget,"
                + "start_date,end_date,targeting,bidding_strategy,state) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",r.id(),client,account,batch,n++,r.operation().name(),
                r.campaign(),r.adGroup(),r.sku(),r.keyword(),r.matchType(),r.negative(),r.bid(),r.budget(),r.startDate(),r.endDate(),
                r.targeting()==null?null:r.targeting().name(),r.biddingStrategy(),r.state()==null?null:r.state().name());
        }
    }
    private static String table(Entity e) { return "ads_" + e.name().toLowerCase(Locale.ROOT); }
    public Batch batch(UUID client, UUID account, UUID id) {
        Batch b = jdbc.query("SELECT * FROM ads_batch WHERE client_id=? AND account_id=? AND id=?",(rs,n)->new Batch(id,account,rs.getString("name"),
            rs.getString("marketplace"),Status.valueOf(rs.getString("status")),rs.getLong("version"),List.of()),client,account,id).stream().findFirst().orElseThrow(AdsFailure::missing);
        record Positioned(int position, Row row) {}
        var rows = new ArrayList<Positioned>();
        for(Entity e:Entity.values()) {
            rows.addAll(jdbc.query("SELECT * FROM " + table(e) + " WHERE client_id=? AND account_id=? AND batch_id=?",(rs,n)->new Positioned(rs.getInt("position"),row(rs,e)),client,account,id));
        }
        rows.sort(Comparator.comparingInt(Positioned::position));
        return new Batch(id,account,b.name(),b.marketplace(),b.status(),b.version(),rows.stream().map(Positioned::row).toList());
    }
    public List<Batch> list(UUID client, UUID account) {
        // Deliberately summaries, no N+1 row reads. Bounded until pagination is needed by the later screen.
        return jdbc.query("SELECT id,name,marketplace,status,version FROM ads_batch WHERE client_id=? AND account_id=? ORDER BY created_at DESC,id DESC LIMIT 200",
            (rs,n)->new Batch(rs.getObject("id",UUID.class),account,rs.getString("name"),rs.getString("marketplace"),Status.valueOf(rs.getString("status")),rs.getLong("version"),List.of()),client,account);
    }
    private Row row(ResultSet rs, Entity e) throws SQLException {
        String targeting=rs.getString("targeting"),state=rs.getString("state");
        return new Row(rs.getObject("id",UUID.class),e,Operation.valueOf(rs.getString("operation")),rs.getString("campaign"),rs.getString("ad_group"),
            rs.getString("sku"),rs.getString("keyword"),rs.getString("match_type"),rs.getBoolean("negative"),rs.getBigDecimal("bid"),rs.getBigDecimal("budget"),
            rs.getObject("start_date",java.time.LocalDate.class),rs.getObject("end_date",java.time.LocalDate.class),targeting==null?null:Targeting.valueOf(targeting),
            rs.getString("bidding_strategy"),state==null?null:State.valueOf(state));
    }
    public void exported(UUID client, UUID account, Batch b, Map<String,Indexed> index, int campaigns) {
        jdbc.update("UPDATE ads_batch SET status='EXPORTED',version=version+1,export_index=?::jsonb WHERE client_id=? AND account_id=? AND id=? AND status='DRAFT'",
            json(index),client,account,b.id());
        jdbc.update("INSERT INTO ads_export_log(id,client_id,account_id,batch_id,campaign_count,row_count) VALUES(?,?,?,?,?,?)",UUID.randomUUID(),client,account,b.id(),campaigns,b.rows().size());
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
    public UploadResult results(UUID client, UUID account, UUID batch, UUID result) {
        if (jdbc.queryForObject("SELECT count(*) FROM ads_upload_result WHERE client_id=? AND account_id=? AND batch_id=? AND id=?",Integer.class,client,account,batch,result) != 1) {
            throw AdsFailure.missing();
        }
        return new UploadResult(result,jdbc.query("SELECT file_row,row_id,code,message,resolution FROM ads_upload_result_row WHERE client_id=? AND account_id=? AND result_id=? ORDER BY file_row",
            (rs,n)->new ResultRow(rs.getInt(1),rs.getObject(2,UUID.class),rs.getString(3),rs.getString(4),rs.getString(5)),client,account,result));
    }
}
