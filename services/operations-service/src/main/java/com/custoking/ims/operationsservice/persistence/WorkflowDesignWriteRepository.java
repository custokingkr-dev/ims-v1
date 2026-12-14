package com.custoking.ims.operationsservice.persistence;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import java.time.OffsetDateTime;
import java.util.*;

@Repository
public class WorkflowDesignWriteRepository {
    private final JdbcClient jdbc; private final String schema,table;
    public WorkflowDesignWriteRepository(JdbcClient jdbc,@Value("${workflow.db.schema:workflow}") String schema){
        if(!schema.matches("[A-Za-z_][A-Za-z0-9_]*"))throw new IllegalArgumentException("Invalid schema");
        this.jdbc=jdbc;this.schema=schema;this.table=schema+".workflow_design_writes";
    }
    public record Receipt(UUID requestId,long instanceId,String orderId,long userId,String role,UUID workflowRevision,String state,Long generation,UUID token) { }
    private Receipt row(java.sql.ResultSet r,int n)throws java.sql.SQLException{return new Receipt(r.getObject("request_id",UUID.class),r.getLong("instance_id"),r.getString("order_id"),r.getLong("user_id"),r.getString("actor_role"),r.getObject("workflow_revision",UUID.class),r.getString("state"),r.getObject("generation",Long.class),r.getObject("claim_token",UUID.class));}
    public Optional<Receipt> find(UUID id){return jdbc.sql("SELECT * FROM "+table+" WHERE request_id=:id FOR UPDATE").param("id",id).query(this::row).optional();}
    public boolean pending(long instance){return jdbc.sql("SELECT EXISTS(SELECT 1 FROM "+table+" WHERE instance_id=:id AND state='PENDING')").param("id",instance).query(Boolean.class).single();}
    public void reserve(UUID id,OrderWorkflowRepository.TrackerRow t,long user,String role,UUID revision){
        jdbc.sql("INSERT INTO "+table+"(request_id,instance_id,school_id,order_id,user_id,actor_role,workflow_revision) VALUES(:id,:instance,:school,:order,:user,:role,:revision)")
            .param("id",id).param("instance",t.instanceId()).param("school",t.schoolId()).param("order",t.orderId()).param("user",user).param("role",role).param("revision",revision,java.sql.Types.OTHER).update();
    }
    public void allowFinish(){jdbc.sql("SET LOCAL app.workflow_design_finish='v1'").update();}
    public void finish(Receipt r,String state,long generation){jdbc.sql("UPDATE "+table+" SET state=:state,generation=:generation,finished_at=clock_timestamp(),claim_token=NULL,claim_until=NULL WHERE request_id=:id AND state='PENDING'")
            .param("id",r.requestId()).param("state",state).param("generation",generation).update();}
    public boolean advanceGeneration(long instance,long generation){return jdbc.sql("UPDATE "+schema+".workflow_instances SET design_generation=:generation WHERE id=:id AND design_generation<:generation")
            .param("generation",generation).param("id",instance).update()>0;}
    public void touchSteps(long instance){jdbc.sql("UPDATE "+schema+".workflow_instance_steps SET version=version+1 WHERE instance_id=:id AND retired_at IS NULL").param("id",instance).update();}
    public Optional<Receipt> claim(){UUID token=UUID.randomUUID();return jdbc.sql("WITH due AS (SELECT request_id FROM "+table+" WHERE state='PENDING' AND resolve_after<=clock_timestamp() AND (claim_until IS NULL OR claim_until<clock_timestamp()) ORDER BY resolve_after LIMIT 1 FOR UPDATE SKIP LOCKED) UPDATE "+table+" w SET claim_token=:token,claim_until=clock_timestamp()+interval '60 seconds' FROM due WHERE w.request_id=due.request_id RETURNING w.*")
            .param("token",token).query(this::row).optional();}
    public void retry(Receipt r){jdbc.sql("UPDATE "+table+" SET resolve_after=clock_timestamp()+interval '1 minute',claim_token=NULL,claim_until=NULL WHERE request_id=:id AND state='PENDING' AND claim_token=:token")
            .param("id",r.requestId()).param("token",r.token()).update();}
}
