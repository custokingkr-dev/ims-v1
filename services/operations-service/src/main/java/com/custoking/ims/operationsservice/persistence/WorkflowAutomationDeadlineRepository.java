package com.custoking.ims.operationsservice.persistence;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import java.time.*;
import java.util.*;

@Repository
public class WorkflowAutomationDeadlineRepository {
    private final JdbcClient jdbc;private final String table,occurrences;
    public WorkflowAutomationDeadlineRepository(JdbcClient jdbc,@Value("${workflow.db.schema:workflow}")String schema){
        if(!schema.matches("[A-Za-z_][A-Za-z0-9_]*"))throw new IllegalArgumentException("Invalid schema");
        this.jdbc=jdbc;table=schema+".workflow_automation_deadlines";occurrences=schema+".workflow_automation_occurrences";
    }
    public record Claim(long instance,long school,String order,long revision,LocalDate date,String zone,Instant due,boolean initialized,boolean allowInitial,Instant changed,UUID token) { }
    public Optional<Claim> claim(){UUID token=UUID.randomUUID();return jdbc.sql("WITH due AS (SELECT instance_id FROM "+table+" WHERE refresh_at<=clock_timestamp() AND (claim_until IS NULL OR claim_until<clock_timestamp()) ORDER BY refresh_at,instance_id LIMIT 1 FOR UPDATE SKIP LOCKED) UPDATE "+table+" q SET claim_token=:token,claim_until=clock_timestamp()+interval '60 seconds' FROM due WHERE q.instance_id=due.instance_id RETURNING q.*")
        .param("token",token).query((r,n)->new Claim(r.getLong("instance_id"),r.getLong("school_id"),r.getString("order_id"),r.getLong("revision"),r.getObject("completion_date",LocalDate.class),r.getString("time_zone"),instant(r,"due_at"),r.getBoolean("initialized"),r.getBoolean("allow_initial_overdue"),instant(r,"changed_at"),token)).optional();}
    private static Instant instant(java.sql.ResultSet r,String key)throws java.sql.SQLException{var at=r.getObject(key,OffsetDateTime.class);return at==null?null:at.toInstant();}
    public boolean current(Claim q){return jdbc.sql("SELECT instance_id FROM "+table+" WHERE instance_id=:id AND revision=:revision AND claim_token=:token AND claim_until>clock_timestamp() FOR UPDATE")
        .param("id",q.instance()).param("revision",q.revision()).param("token",q.token()).query(Long.class).optional().isPresent();}
    /** A compatibility hint may accelerate a check, but supplies no evidence of a new dated occurrence. */
    public void refresh(String order){jdbc.sql("UPDATE "+table+" SET revision=revision+1,refresh_at=LEAST(refresh_at,clock_timestamp()) WHERE order_id=:order").param("order",order).update();}
    /** Original source time survives delayed relays, response loss and out-of-order source hints. */
    public void refresh(String order,long sourceVersion,Instant changedAt){
        jdbc.sql("UPDATE "+table+" SET revision=revision+1,catalog_source_version=:sourceVersion,allow_initial_overdue=true,refresh_at=clock_timestamp(),changed_at=:changedAt WHERE order_id=:order AND catalog_source_version<:sourceVersion")
            .param("order",order).param("sourceVersion",sourceVersion).param("changedAt",changedAt.atOffset(ZoneOffset.UTC)).update();
    }
    public boolean exists(String order){return jdbc.sql("SELECT EXISTS(SELECT 1 FROM "+table+" WHERE order_id=:order)").param("order",order).query(Boolean.class).single();}
    public Optional<Long> occurrence(Claim q,UUID event,LocalDate date,String zone,Instant at){return jdbc.sql("INSERT INTO "+occurrences+"(event_id,instance_id,school_id,completion_date,time_zone,occurred_at) VALUES(:event,:id,:school,:date,:zone,:at) ON CONFLICT(instance_id,completion_date) DO NOTHING RETURNING source_version")
        .param("event",event).param("id",q.instance()).param("school",q.school()).param("date",date).param("zone",zone).param("at",at.atOffset(ZoneOffset.UTC)).query(Long.class).optional();}
    public void finish(Claim q,LocalDate date,String zone,Instant due,Instant next){jdbc.sql("UPDATE "+table+" SET completion_date=:date,time_zone=:zone,due_at=:due,initialized=true,allow_initial_overdue=false,refresh_at=:next,claim_token=NULL,claim_until=NULL WHERE instance_id=:id AND claim_token=:token")
        .param("date",date,java.sql.Types.DATE).param("zone",zone).param("due",due==null?null:due.atOffset(ZoneOffset.UTC),java.sql.Types.TIMESTAMP_WITH_TIMEZONE).param("next",next.atOffset(ZoneOffset.UTC)).param("id",q.instance()).param("token",q.token()).update();}
    public void retry(Claim q){jdbc.sql("UPDATE "+table+" SET refresh_at=clock_timestamp()+interval '30 seconds',claim_token=NULL,claim_until=NULL WHERE instance_id=:id AND claim_token=:token AND revision=:revision")
        .param("id",q.instance()).param("token",q.token()).param("revision",q.revision()).update();}
}
