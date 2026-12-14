package com.custoking.ims.operationsservice.persistence;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.ObjectMapper;
import com.custoking.ims.operationsservice.application.orderworkflow.rules.Sla;
import java.time.*;
import java.util.*;

@Repository
public class WorkflowSlaDateChangeRepository {
    private final JdbcClient jdbc;
    private final ObjectMapper json;
    private final String table;
    public WorkflowSlaDateChangeRepository(JdbcClient jdbc,ObjectMapper json,@Value("${workflow.db.schema:workflow}") String schema){
        if(!schema.matches("[A-Za-z_][A-Za-z0-9_]*"))throw new IllegalArgumentException("Invalid schema");
        this.jdbc=jdbc;this.json=json;this.table=schema+".workflow_sla_date_changes";
    }
    public record Claim(long id,UUID eventId,UUID token,long instanceId,long schoolId,String orderId,String categoryCode,
                        int step,String title,Instant placedAt,ZoneId zone,List<Sla> before,List<Sla> after,long actor,Instant occurredAt) { }
    public record Timer(Integer value,String unit) { }
    private List<Sla> timers(String value){
        return Arrays.stream(json.readValue(value,Timer[].class)).map(t->Sla.ofNullable(t.value(),t.unit()).orElse(null)).toList();
    }
    public Optional<Claim> claim(){
        jdbc.sql("UPDATE "+table+" SET status='EXPIRED',claim_token=NULL,claim_until=NULL,reason='EVENT_EXPIRED' WHERE status='PENDING' AND occurred_at<=clock_timestamp()-interval '24 hours'").update();
        UUID token=UUID.randomUUID();
        return jdbc.sql("WITH due AS (SELECT q.id FROM "+table+" q WHERE q.status='PENDING' AND q.next_attempt_at<=clock_timestamp() "
                +"AND (q.claim_until IS NULL OR q.claim_until<clock_timestamp()) AND NOT EXISTS(SELECT 1 FROM "+table+" prior WHERE prior.instance_id=q.instance_id AND prior.status='PENDING' AND prior.id<q.id) "
                +"ORDER BY q.id LIMIT 1 FOR UPDATE OF q SKIP LOCKED) UPDATE "+table+" q SET claim_token=:token,claim_until=clock_timestamp()+interval '60 seconds',attempts=attempts+1 "
                +"FROM due WHERE q.id=due.id RETURNING q.*").param("token",token).query((r,n)->new Claim(r.getLong("id"),r.getObject("event_id",UUID.class),token,
                        r.getLong("instance_id"),r.getLong("school_id"),r.getString("order_id"),r.getString("category_code"),r.getInt("step_order"),r.getString("step_title"),
                        r.getObject("placed_at",OffsetDateTime.class).toInstant(),ZoneId.of(r.getString("time_zone")),timers(r.getString("before_slas")),timers(r.getString("after_slas")),
                        r.getLong("actor_id"),r.getObject("occurred_at",OffsetDateTime.class).toInstant())).optional();
    }
    /** Lock before inserting an immutable event, so an expired/replaced claim cannot publish twice. */
    public boolean current(Claim claim){
        return jdbc.sql("SELECT id FROM "+table+" WHERE id=:id AND claim_token=:token AND status='PENDING' AND claim_until>clock_timestamp() FOR UPDATE")
                .param("id",claim.id()).param("token",claim.token()).query(Long.class).optional().isPresent();
    }
    public void finish(Claim claim,String status,String reason){
        jdbc.sql("UPDATE "+table+" SET status=:status,reason=:reason,claim_token=NULL,claim_until=NULL WHERE id=:id AND claim_token=:token AND status='PENDING'")
                .param("id",claim.id()).param("token",claim.token()).param("status",status).param("reason",reason).update();
    }
    public void retry(Claim claim){
        jdbc.sql("UPDATE "+table+" SET status=CASE WHEN attempts>=48 THEN 'EXPIRED' ELSE 'PENDING' END,reason=CASE WHEN attempts>=48 THEN 'RESOLUTION_RETRY_LIMIT' ELSE 'CATALOGUE_UNAVAILABLE' END,"
                +"claim_token=NULL,claim_until=NULL,next_attempt_at=clock_timestamp()+make_interval(secs=>LEAST(900,CAST(power(2,LEAST(attempts,9)) AS integer)*2)) "
                +"WHERE id=:id AND claim_token=:token AND status='PENDING'").param("id",claim.id()).param("token",claim.token()).update();
    }
}
