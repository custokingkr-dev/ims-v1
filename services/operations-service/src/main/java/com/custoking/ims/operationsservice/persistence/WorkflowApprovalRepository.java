package com.custoking.ims.operationsservice.persistence;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.ObjectMapper;
import java.time.OffsetDateTime;
import java.util.*;

/** Append-only decision evidence, under the order access lock and its normal RLS scope. */
@Repository
public class WorkflowApprovalRepository {
    private final JdbcClient jdbc;private final ObjectMapper json;private final String table;
    public WorkflowApprovalRepository(JdbcClient jdbc,ObjectMapper json,@Value("${workflow.db.schema:workflow}")String schema){
        if(!schema.matches("[A-Za-z_][A-Za-z0-9_]*"))throw new IllegalArgumentException("Invalid schema");this.jdbc=jdbc;this.json=json;table=schema+".workflow_stage_approvals";
    }
    public void record(long instance,long school,UUID revision,String stageKey,int step,String decision,long actor,String role,OffsetDateTime at,String comment,Map<String,Object> proof){
        jdbc.sql("INSERT INTO "+table+"(instance_id,school_id,revision_id,stage_key,step_order,decision,actor_id,actor_role,at,comment,proof) VALUES(:instance,:school,:revision,:key,:step,:decision,:actor,:role,:at,:comment,CAST(:proof AS jsonb))")
                .param("instance",instance).param("school",school).param("revision",revision).param("key",stageKey).param("step",step).param("decision",decision).param("actor",actor).param("role",role).param("at",at).param("comment",comment).param("proof",json.writeValueAsString(proof)).update();
    }
}
