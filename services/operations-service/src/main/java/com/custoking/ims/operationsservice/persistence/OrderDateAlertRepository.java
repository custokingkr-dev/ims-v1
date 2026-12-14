package com.custoking.ims.operationsservice.persistence;

import com.custoking.ims.operationsservice.application.whatsapp.OrderDateAlertEvent;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import java.time.ZoneOffset;

@Repository
public class OrderDateAlertRepository {
    private final JdbcClient jdbc;
    private final String table;
    public OrderDateAlertRepository(JdbcClient jdbc,@Value("${workflow.db.schema:workflow}") String schema) {
        if (!schema.matches("[A-Za-z_][A-Za-z0-9_]*")) throw new IllegalArgumentException("Invalid workflow schema");
        this.jdbc=jdbc;this.table=schema+".order_date_alerts";
    }
    /** Caller holds the same tracker transaction which saved this version; failures roll back both writes. */
    public void record(long instanceId, OrderDateAlertEvent event) {
        record(instanceId,event,"STAGE_DATA");
    }
    public void recordTiming(long instanceId,OrderDateAlertEvent event){record(instanceId,event,"SLA_TIMING");}
    private void record(long instanceId,OrderDateAlertEvent event,String source){
        if (!TransactionSynchronizationManager.isActualTransactionActive()) throw new IllegalStateException("Date alert must share the date save transaction");
        jdbc.sql("INSERT INTO "+table+" (event_id,instance_id,school_id,order_id,category_code,step_order,step_title,step_version,old_date,new_date,actor_id,occurred_at,next_attempt_at,source) "
                        +"VALUES (:event,:instance,:school,:order,:category,:step,:title,:version,:before,:after,:actor,:at,:at,:source)")
                .param("event",event.eventId()).param("instance",instanceId).param("school",event.schoolId()).param("order",event.orderId())
                .param("category",event.categoryCode()).param("step",event.stepOrder()).param("title",event.stepTitle())
                .param("version",event.stepVersion()).param("before",event.oldDate()).param("after",event.newDate())
                .param("actor",event.actorId()).param("at",event.occurredAt().atOffset(ZoneOffset.UTC)).param("source",source).update();
    }
    public java.util.Optional<OrderDateAlertEvent> find(String order,java.util.UUID event) {
        return entry(order,event).map(Entry::event);
    }
    public record Entry(OrderDateAlertEvent event,String handoffStatus,String reason) { }
    public java.util.Optional<Entry> entry(String order,java.util.UUID event) {
        return jdbc.sql("SELECT * FROM "+table+" WHERE order_id=:order AND event_id=:event").param("order",order).param("event",event)
                .query((rs,n)->new Entry(facts(rs),rs.getString("status"),rs.getString("last_error_code"))).optional();
    }
    public java.util.List<Entry> history(String order) {
        return jdbc.sql("SELECT * FROM "+table+" WHERE order_id=:order ORDER BY event_sequence DESC LIMIT 20").param("order",order)
                .query((rs,n)->new Entry(facts(rs),rs.getString("status"),rs.getString("last_error_code"))).list();
    }
    private static OrderDateAlertEvent facts(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new OrderDateAlertEvent(rs.getObject("event_id",java.util.UUID.class),rs.getString("order_id"),rs.getLong("school_id"),
                rs.getString("category_code"),rs.getInt("step_order"),rs.getString("step_title"),rs.getLong("step_version"),
                rs.getString("old_date"),rs.getString("new_date"),rs.getLong("actor_id"),rs.getObject("occurred_at",java.time.OffsetDateTime.class).toInstant());
    }
    public record Claim(OrderDateAlertEvent event,java.util.UUID token) { }
    /** Caller applies transaction-local machine bypass; one pending predecessor blocks its order's later changes. */
    public java.util.Optional<Claim> claim() {
        jdbc.sql("UPDATE "+table+" SET status='EXPIRED',claim_token=NULL,claim_until=NULL,last_error_code='EVENT_EXPIRED' "
                +"WHERE status='PENDING' AND occurred_at<=now()-interval '24 hours'").update();
        java.util.UUID token=java.util.UUID.randomUUID();
        return jdbc.sql("WITH due AS (SELECT a.event_id FROM "+table+" a WHERE a.status='PENDING' AND a.next_attempt_at<=now() "
                +"AND (a.claim_until IS NULL OR a.claim_until<now()) AND NOT EXISTS (SELECT 1 FROM "+table+" prior "
                +"WHERE prior.order_id=a.order_id AND prior.status='PENDING' AND prior.event_sequence<a.event_sequence) "
                +"ORDER BY a.event_sequence LIMIT 1 FOR UPDATE OF a SKIP LOCKED) UPDATE "+table+" a "
                +"SET claim_token=:token,claim_until=now()+interval '60 seconds',attempts=attempts+1 FROM due WHERE a.event_id=due.event_id RETURNING a.*")
                .param("token",token).query((rs,n)->new Claim(facts(rs),token)).optional();
    }
    public void finish(Claim claim,boolean accepted) {
        jdbc.sql("UPDATE "+table+" SET status=CASE WHEN :accepted THEN 'RELAYED' WHEN attempts>=48 THEN 'EXPIRED' ELSE 'PENDING' END, "
                +"relayed_at=CASE WHEN :accepted THEN now() ELSE NULL END,claim_token=NULL,claim_until=NULL, "
                +"next_attempt_at=now()+make_interval(secs=>LEAST(900,CAST(power(2,LEAST(attempts,9)) AS integer)*2)), "
                +"last_error_code=CASE WHEN :accepted THEN NULL WHEN attempts>=48 THEN 'RELAY_RETRY_LIMIT' ELSE 'PEER_UNAVAILABLE' END "
                +"WHERE event_id=:event AND claim_token=:token AND status='PENDING'")
                .param("accepted",accepted).param("event",claim.event().eventId()).param("token",claim.token()).update();
    }
}
