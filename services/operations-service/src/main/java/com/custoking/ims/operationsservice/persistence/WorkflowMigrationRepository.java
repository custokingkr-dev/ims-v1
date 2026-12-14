package com.custoking.ims.operationsservice.persistence;

import com.custoking.ims.operationsservice.application.orderworkflow.configuration.*;
import com.custoking.ims.operationsservice.application.orderworkflow.configuration.WorkflowConfigurationModel.*;
import com.custoking.ims.operationsservice.application.orderworkflow.configuration.WorkflowMigrationModel.*;
import com.custoking.ims.operationsservice.application.orderworkflow.configuration.WorkflowMigrationPlanner.Plan;
import com.custoking.ims.operationsservice.persistence.OrderWorkflowRepository.TrackerRow;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import java.time.OffsetDateTime;
import java.util.*;
import static com.custoking.ims.operationsservice.persistence.WorkflowConfigurationRepository.*;

/** Immutable previews, history and receipts. Called only in the owner transaction with caller scope applied. */
@Repository
public class WorkflowMigrationRepository {
    private final JdbcClient jdbc;private final ObjectMapper json;private final String schema;
    public WorkflowMigrationRepository(JdbcClient jdbc,ObjectMapper json,@Value("${workflow.db.schema:workflow}")String schema){
        if(!schema.matches("[A-Za-z_][A-Za-z0-9_]*"))throw new IllegalArgumentException("Invalid schema");this.jdbc=jdbc;this.json=json;this.schema=schema;
    }
    private String table(String name){return schema+".workflow_"+name;}
    public OffsetDateTime now(){return jdbc.sql("SELECT clock_timestamp()").query(OffsetDateTime.class).single();}
    public void save(Preview preview){jdbc.sql("INSERT INTO "+table("migration_previews")+"(id,target_revision_id,actor_id,created_at,expires_at,preview) VALUES(:id,:target,:actor,:at,:expiry,CAST(:body AS jsonb))")
            .param("id",preview.id()).param("target",preview.targetRevisionId()).param("actor",preview.actorId()).param("at",preview.createdAt()).param("expiry",preview.expiresAt()).param("body",json.writeValueAsString(preview)).update();}
    public Preview preview(UUID id,long actor){return jdbc.sql("SELECT preview::text FROM "+table("migration_previews")+" WHERE id=:id AND actor_id=:actor").param("id",id).param("actor",actor).query(String.class).optional().map(s->json.readValue(s,Preview.class)).orElseThrow(WorkflowConfigurationRepository::missing);}
    public boolean expired(UUID id){return jdbc.sql("SELECT expires_at<=clock_timestamp() FROM "+table("migration_previews")+" WHERE id=:id").param("id",id).query(Boolean.class).single();}
    public Receipt receipt(UUID id,long actor){return jdbc.sql("SELECT receipt::text FROM "+table("migration_receipts")+" WHERE preview_id=:id AND actor_id=:actor").param("id",id).param("actor",actor).query(String.class).optional().map(s->json.readValue(s,Receipt.class)).orElse(null);}
    public void save(Receipt receipt){jdbc.sql("INSERT INTO "+table("migration_receipts")+"(preview_id,actor_id,applied_at,receipt) VALUES(:id,:actor,:at,CAST(:body AS jsonb))")
            .param("id",receipt.previewId()).param("actor",receipt.actorId()).param("at",receipt.appliedAt()).param("body",json.writeValueAsString(receipt)).update();}
    public Map<String,Object> epoch(long instance){
        var result=new LinkedHashMap<String,Object>();for(String name:List.of("actions","internal_notes","call_logs","follow_ups"))result.put(name,jdbc.sql("SELECT count(*) AS count,coalesce(max(id),0) AS last_id FROM "+table(name)+" WHERE instance_id=:instance").param("instance",instance).query().singleRow());return result;
    }
    public List<Map<String,Object>> callbacks(long instance){
        return jdbc.sql("SELECT c.*,h.origin_stage_key,h.current_step,h.origin_title FROM(SELECT DISTINCT ON(contacted) * FROM "+table("call_logs")+" WHERE instance_id=:instance ORDER BY contacted,created_at DESC,id DESC)c LEFT JOIN LATERAL "+schema+".stage_history(c.instance_id,c.workflow_revision_id,c.workflow_stage_key,c.step_order)h ON true WHERE c.outcome='CALLBACK_REQUESTED' ORDER BY c.contacted")
                .param("instance",instance).query().listOfRows();
    }
    public Map<String,Object> snapshot(TrackerRow tracker){
        String raw=jdbc.sql("SELECT jsonb_build_object('tracker',to_jsonb(t),'instance',to_jsonb(i),'steps',(SELECT coalesce(jsonb_agg(to_jsonb(s) ORDER BY s.step_order),'[]'::jsonb) FROM "+table("instance_steps")+" s WHERE s.instance_id=i.id))::text FROM "+table("notebook_trackers")+" t JOIN "+table("instances")+" i ON i.id=t.instance_id WHERE i.id=:instance")
                .param("instance",tracker.instanceId()).query(String.class).single();return json.readValue(raw,new TypeReference<Map<String,Object>>(){});
    }
    public void install(TrackerRow tracker,RevisionView source,RevisionView target,UUID initial,Plan plan,UUID preview,long actor,Map<String,Object> snapshot){
        snapshot=new LinkedHashMap<>(snapshot);snapshot.put("sourceWorkflow",source.compiled());
        long fence=jdbc.sql("SELECT coalesce(max(version),0)+1 FROM "+table("instance_steps")+" WHERE instance_id=:instance").param("instance",tracker.instanceId()).query(Long.class).single();
        jdbc.sql("INSERT INTO "+table("migration_history")+"(preview_id,instance_id,school_id,source_revision_id,target_revision_id,actor_id,snapshot,plan) VALUES(:preview,:instance,:school,:source,:target,:actor,CAST(:snapshot AS jsonb),CAST(:plan AS jsonb))")
                .param("preview",preview).param("instance",tracker.instanceId()).param("school",tracker.schoolId()).param("source",source.id()).param("target",target.id()).param("actor",actor).param("snapshot",json.writeValueAsString(snapshot)).param("plan",json.writeValueAsString(plan)).update();
        jdbc.sql("SELECT set_config('app.workflow_migration_preview',:preview,true)").param("preview",preview.toString()).query(String.class).single();
        jdbc.sql("DELETE FROM "+table("instance_steps")+" WHERE instance_id=:instance").param("instance",tracker.instanceId()).update();
        int active=plan.stages().stream().filter(s->s.row().status().equals("ACTIVE")).findFirst().orElseThrow().row().stepOrder();
        jdbc.sql("UPDATE "+table("instances")+" SET definition_id=:physical,workflow_initial_revision_id=coalesce(workflow_initial_revision_id,:initial),workflow_revision_id=:revision,workflow_configured=true,current_step=:step WHERE id=:instance")
                .param("physical",target.physicalDefinitionId()).param("initial",initial).param("revision",target.id()).param("step",active).param("instance",tracker.instanceId()).update();
        jdbc.sql("SET LOCAL app.workflow_revision_timings='v1'").update();jdbc.sql("SET LOCAL app.workflow_timing_profiles='on'").update();
        for(var mapped:plan.stages()){
            var s=mapped.row();jdbc.sql("INSERT INTO "+table("instance_steps")+"(instance_id,school_id,definition_id,step_order,status,assignee_user_id,assigned_at,started_at,due_at,completed_at,completed_by,data,data_saved_at,data_saved_by,version) VALUES(:instance,:school,:definition,:step,:status,:assignee,:assigned,:started,:due,:completed,:completedBy,CAST(:data AS jsonb),:saved,:savedBy,:version)")
                    .param("instance",tracker.instanceId()).param("school",tracker.schoolId()).param("definition",target.physicalDefinitionId()).param("step",s.stepOrder()).param("status",s.status())
                    .param("assignee",s.assigneeUserId()).param("assigned",s.assignedAt()).param("started",s.startedAt()).param("due",s.dueAt()).param("completed",s.completedAt()).param("completedBy",s.completedBy()).param("data",json.writeValueAsString(s.data())).param("saved",s.dataSavedAt()).param("savedBy",s.dataSavedBy()).param("version",fence).update();
        }
    }
    public List<History> history(long instance){return jdbc.sql("SELECT * FROM "+table("migration_history")+" WHERE instance_id=:instance ORDER BY at DESC,preview_id")
            .param("instance",instance).query((r,n)->new History(r.getObject("preview_id",UUID.class),r.getObject("source_revision_id",UUID.class),r.getObject("target_revision_id",UUID.class),r.getLong("actor_id"),r.getObject("at",OffsetDateTime.class),json.readValue(r.getString("snapshot"),new TypeReference<Map<String,Object>>(){}),json.readValue(r.getString("plan"),Plan.class))).list();}
    public Candidates candidates(Scope scope,UUID target,int offset){
        String where="t.definition_id=:definition AND t.category_code=:category AND(:standard OR t.customised=:customised) AND i.status='IN_PROGRESS' AND i.workflow_revision_id IS DISTINCT FROM :target";
        String from=" FROM "+table("notebook_trackers")+" t JOIN "+table("instances")+" i ON i.id=t.instance_id";
        var base=jdbc.sql("SELECT count(*)"+from+" WHERE "+where);bind(base,scope,target);long count=base.query(Long.class).single();
        var rows=jdbc.sql("SELECT t.order_id,t.order_number,t.school_id,t.school_name,i.workflow_revision_id,i.current_step,i.version,ws.step_name"+from+" LEFT JOIN "+table("steps")+" ws ON ws.definition_id=i.definition_id AND ws.step_order=i.current_step WHERE "+where+" ORDER BY t.order_id LIMIT 25 OFFSET :offset").param("offset",offset);bind(rows,scope,target);
        return new Candidates(rows.query((r,n)->new Candidate(r.getString("order_id"),r.getString("order_number"),r.getLong("school_id"),r.getString("school_name"),r.getObject("workflow_revision_id",UUID.class),r.getInt("current_step"),r.getString("step_name"),r.getLong("version"))).list(),count,offset,25);
    }
    private static void bind(JdbcClient.StatementSpec q,Scope scope,UUID target){q.param("definition",scope.definitionId()).param("category",scope.categoryCode()).param("standard",scope.customised()==null).param("customised",Boolean.TRUE.equals(scope.customised())).param("target",target);}
}
