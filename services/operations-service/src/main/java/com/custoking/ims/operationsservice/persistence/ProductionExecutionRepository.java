package com.custoking.ims.operationsservice.persistence;

import com.custoking.ims.operationsservice.application.production.ProductionExecution.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.json.JsonMapper;
import java.time.*;
import java.util.*;

@Repository
public class ProductionExecutionRepository {
    private final JdbcClient jdbc;private final JsonMapper json;private final String orders,profiles;
    public ProductionExecutionRepository(JdbcClient jdbc,JsonMapper json,@Value("${workflow.db.schema:workflow}") String schema){
        if(!schema.matches("[A-Za-z_][A-Za-z0-9_]*"))throw new IllegalArgumentException("Invalid schema");this.jdbc=jdbc;this.json=json;orders=schema+".workflow_production_orders";profiles=schema+".workflow_production_profiles";
    }
    public void aware(){jdbc.sql("SET LOCAL app.production_execution='v1'").update();}
    public void bypass(){aware();jdbc.sql("SET LOCAL app.bypass_rls='on'").update();}
    public void school(long school){aware();jdbc.sql("SELECT set_config('app.current_school_id',:s,true)").param("s",String.valueOf(school)).query(String.class).single();}
    public void creationLock(String order){jdbc.sql("SELECT pg_advisory_xact_lock(hashtextextended(:order,40))").param("order",order).query().singleRow();}
    public Optional<Group> find(String order,boolean lock){aware();return jdbc.sql("SELECT document::text FROM "+orders+" WHERE order_id=:o"+(lock?" FOR UPDATE":"")).param("o",order).query(String.class).optional().map(s->json.readValue(s,Group.class));}
    public List<Group> list(){aware();return jdbc.sql("SELECT document::text FROM "+orders+" ORDER BY placed_at DESC,order_id").query(String.class).list().stream().map(s->json.readValue(s,Group.class)).toList();}
    public void insert(Group g){aware();jdbc.sql("INSERT INTO "+orders+" (order_id,school_id,category_code,placed_at,version,document) VALUES (:o,:s,:c,:at,:v,CAST(:doc AS jsonb))").param("o",g.orderId).param("s",g.schoolId).param("c",g.categoryCode).param("at",OffsetDateTime.ofInstant(g.placedAt,ZoneOffset.UTC)).param("v",g.version).param("doc",json.writeValueAsString(g)).update();}
    public void save(Group g){aware();jdbc.sql("UPDATE "+orders+" SET version=:v,document=CAST(:doc AS jsonb),updated_at=clock_timestamp() WHERE order_id=:o").param("o",g.orderId).param("v",g.version).param("doc",json.writeValueAsString(g)).update();}
    public List<Profile> effective(Instant at,long school){return jdbc.sql("SELECT DISTINCT ON(profile_key) document::text FROM "+profiles+" WHERE effective_at<=:at AND school_id IN (0,:school) ORDER BY profile_key,school_id DESC,version DESC").param("at",OffsetDateTime.ofInstant(at,ZoneOffset.UTC)).param("school",school).query(String.class).list().stream().map(s->json.readValue(s,Profile.class)).toList();}
    public void seed(List<Profile> defaults){for(var p:defaults)jdbc.sql("INSERT INTO "+profiles+" (profile_key,school_id,version,revision_id,effective_at,document) VALUES (:key,0,0,:id,'epoch',CAST(:doc AS jsonb)) ON CONFLICT DO NOTHING").param("key",p.key()).param("id",p.revisionId()).param("doc",json.writeValueAsString(p)).update();}
    public record Published(Profile profile,String identity) { }
    public Optional<Published> published(UUID request){return jdbc.sql("SELECT document::text,request_identity FROM "+profiles+" WHERE request_id=:r").param("r",request).query((rs,n)->new Published(json.readValue(rs.getString(1),Profile.class),rs.getString(2))).optional();}
    public Optional<Profile> revision(UUID id,long school){return jdbc.sql("SELECT document::text FROM "+profiles+" WHERE revision_id=:id AND school_id IN (0,:school)").param("id",id).param("school",school).query(String.class).optional().map(value->json.readValue(value,Profile.class));}
    public void publish(Profile profile,long school,Instant at,UUID request,String identity){jdbc.sql("INSERT INTO "+profiles+" (profile_key,school_id,version,revision_id,effective_at,document,request_id,request_identity) VALUES (:key,:school,:v,:id,:at,CAST(:doc AS jsonb),:r,:identity)").param("key",profile.key()).param("school",school).param("v",profile.version()).param("id",profile.revisionId()).param("at",OffsetDateTime.ofInstant(at,ZoneOffset.UTC)).param("doc",json.writeValueAsString(profile)).param("r",request).param("identity",identity).update();}
    public List<String> pendingDesignOrders(int limit){bypass();return jdbc.sql("SELECT order_id FROM "+orders+" WHERE jsonb_path_exists(document,'$.designWrites.* ? (@.state == \"PENDING\")') ORDER BY updated_at LIMIT :limit").param("limit",limit).query(String.class).list();}
    public List<String> pendingDateOrders(int limit){bypass();return jdbc.sql("SELECT order_id FROM "+orders+" WHERE jsonb_path_exists(document,'$.dateAlerts.* ? (@.state == \"PENDING\")') ORDER BY updated_at LIMIT :limit").param("limit",limit).query(String.class).list();}
    public List<String> due(int limit){bypass();return jdbc.sql("SELECT order_id FROM "+orders+" WHERE (document->>'refreshAt')::timestamptz<=clock_timestamp() ORDER BY updated_at LIMIT :limit").param("limit",limit).query(String.class).list();}
}
