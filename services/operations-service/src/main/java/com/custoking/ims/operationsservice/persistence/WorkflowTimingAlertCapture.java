package com.custoking.ims.operationsservice.persistence;

import com.custoking.ims.operationsservice.application.orderworkflow.configuration.WorkflowConfigurationPolicy;
import com.custoking.ims.operationsservice.application.orderworkflow.template.WorkflowTemplates;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import java.sql.Types;
import java.util.UUID;

/** Local SQL fan-out; no order list or peer request is held in application memory during a profile save. */
public final class WorkflowTimingAlertCapture {
    private final JdbcClient jdbc;
    private final String schema;
    public WorkflowTimingAlertCapture(JdbcClient jdbc,String schema){this.jdbc=jdbc;this.schema=schema;}
    public void serialize(){
        if(!TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("Timing capture requires an owner transaction");
        jdbc.sql("SELECT pg_advisory_xact_lock(hashtextextended('workflow-sla-date-capture',0))").query((r,n)->0).single();
        jdbc.sql("SET LOCAL app.workflow_configuration='v1'").update();
        jdbc.sql("SET LOCAL app.workflow_revision_timings='v1'").update();
        jdbc.sql("SET LOCAL app.workflow_sla_date_capture='v1'").update();
    }
    private String table(String name){return schema+".workflow_"+name;}

    /** Resolve the same immutable original revision as WorkflowRuntimeResolver.inspect for an unpinned order. */
    private static String originalRevision(){
        var sql=new StringBuilder("CASE ");
        var seeds=WorkflowConfigurationPolicy.bootstrapSeeds();
        for(var seed:seeds){
            var scope=seed.scope();
            if(!scope.categoryCode().equals("DEFAULT")){
                sql.append("WHEN t.definition_id='").append(scope.definitionId()).append("'");
                if(WorkflowTemplates.NOTEBOOK.equals(scope.definitionId())){
                    sql.append(scope.customised()?" AND t.customised":" AND NOT t.customised");
                    if(!scope.customised())sql.append(seed.legacy()?" AND ":" AND NOT ").append("EXISTS(SELECT 1 FROM %s.workflow_instance_steps legacy WHERE legacy.instance_id=t.instance_id AND legacy.retired_at IS NULL AND legacy.step_order BETWEEN 6 AND 9)");
                }else sql.append(" AND t.category_code='").append(scope.categoryCode()).append("'");
                sql.append(" THEN '").append(seed.id()).append("'::uuid ");
            }
        }
        for(var seed:seeds)if(seed.scope().categoryCode().equals("DEFAULT"))sql.append("WHEN t.definition_id='").append(seed.scope().definitionId()).append("' THEN '").append(seed.id()).append("'::uuid ");
        return sql.append("END").toString();
    }
    private String effectiveRevision(){return "coalesce(t.workflow_revision_id,"+originalRevision().replace("%s",schema)+")";}
    /** Snapshot the full actual path, including completed stages, explicit no-timer overrides and pinned revisions. */
    private String snapshot(){
        String value="CASE WHEN rd.step_order IS NOT NULL THEN CASE WHEN rs.school_id IS NOT NULL THEN rs.sla_value ELSE rd.sla_value END "
                +"WHEN d.step_order IS NOT NULL THEN CASE WHEN local.school_id IS NOT NULL THEN local.sla_value ELSE d.sla_value END "
                +"ELSE CASE WHEN shared.school_id IS NOT NULL THEN shared.sla_value ELSE s.default_sla_value END END";
        String unit=value.replace("sla_value","sla_unit");
        return "SELECT jsonb_agg(jsonb_build_object('value',"+value+",'unit',"+unit+") ORDER BY p.step_order) AS slas FROM "+table("instance_steps")+" p "
                +"JOIN "+table("steps")+" s ON s.definition_id=p.definition_id AND s.step_order=p.step_order "
                +"LEFT JOIN "+table("revision_step_sla")+" rd ON rd.revision_id="+effectiveRevision()+" AND rd.category_code=t.category_code AND rd.step_order=p.step_order "
                +"LEFT JOIN "+table("revision_school_sla")+" rs ON rs.revision_id=rd.revision_id AND rs.category_code=rd.category_code AND rs.stage_key=rd.stage_key AND rs.school_id=t.school_id "
                +"LEFT JOIN "+table("category_step_sla")+" d ON d.definition_id=t.definition_id AND d.category_code=t.category_code AND d.notebook_variant=CASE WHEN t.definition_id='NOTEBOOK_ORDER_TRACKER' THEN CASE WHEN t.customised THEN 'CUSTOMISED' ELSE 'NON_CUSTOMISED' END ELSE 'STANDARD' END AND d.step_order=p.step_order "
                +"LEFT JOIN "+table("category_school_sla")+" local ON local.definition_id=d.definition_id AND local.category_code=d.category_code AND local.notebook_variant=d.notebook_variant AND local.step_order=d.step_order AND local.school_id=t.school_id "
                +"LEFT JOIN "+table("school_step_sla")+" shared ON shared.definition_id=t.definition_id AND shared.step_order=p.step_order AND shared.school_id=t.school_id WHERE p.instance_id=t.instance_id AND p.retired_at IS NULL";
    }
    public UUID before(String definition,String category,Boolean customised,UUID revision,Long school,int step,long actor){
        UUID batch=UUID.randomUUID();
        jdbc.sql("WITH locked AS MATERIALIZED (SELECT t.*,i.workflow_revision_id FROM "+table("notebook_trackers")+" t JOIN "+table("instances")+" i ON i.id=t.instance_id "
                +"WHERE i.status='IN_PROGRESS' AND t.definition_id=:definition AND (:category IS NULL OR t.category_code=:category) "
                +"AND (:customised IS NULL OR t.customised=:customised) AND (:school IS NULL OR t.school_id=:school) "
                +"AND EXISTS(SELECT 1 FROM "+table("instance_steps")+" path WHERE path.instance_id=t.instance_id AND path.retired_at IS NULL AND path.step_order=:step) "
                +"ORDER BY t.instance_id FOR UPDATE OF t,i) INSERT INTO "+table("sla_date_changes")
                +"(batch_id,instance_id,school_id,order_id,category_code,step_order,step_title,placed_at,time_zone,before_slas,actor_id) "
                +"SELECT :batch,t.instance_id,t.school_id,t.order_id,t.category_code,:step,left(s.step_name,200),t.placed_at,t.time_zone,snapshot.slas,:actor FROM locked t "
                +"JOIN "+table("instance_steps")+" p ON p.instance_id=t.instance_id AND p.retired_at IS NULL AND p.step_order=:step JOIN "+table("steps")+" s ON s.definition_id=p.definition_id AND s.step_order=p.step_order "
                +"CROSS JOIN LATERAL ("+snapshot()+") snapshot WHERE (CAST(:revision AS uuid) IS NULL OR "+effectiveRevision()+"=CAST(:revision AS uuid)) ORDER BY t.instance_id")
                .param("definition",definition).param("category",category,Types.VARCHAR).param("customised",customised,Types.BOOLEAN)
                .param("revision",revision,Types.OTHER).param("school",school,Types.BIGINT).param("step",step).param("actor",actor).param("batch",batch).update();
        return batch;
    }
    public void after(UUID batch){
        jdbc.sql("WITH snapshots AS (SELECT q.id,snapshot.slas FROM "+table("sla_date_changes")+" q JOIN "+table("notebook_trackers")+" tracker ON tracker.instance_id=q.instance_id "
                +"JOIN "+table("instances")+" i ON i.id=q.instance_id CROSS JOIN LATERAL (SELECT tracker.*,i.workflow_revision_id) t "
                +"CROSS JOIN LATERAL ("+snapshot()+") snapshot WHERE q.batch_id=:batch) UPDATE "+table("sla_date_changes")
                +" q SET after_slas=s.slas,status=CASE WHEN q.before_slas=s.slas THEN 'SKIPPED' ELSE 'PENDING' END,reason=CASE WHEN q.before_slas=s.slas THEN 'TIMINGS_UNCHANGED' ELSE NULL END FROM snapshots s WHERE q.id=s.id")
                .param("batch",batch).update();
        jdbc.sql("UPDATE "+table("automation_deadlines")+" d SET revision=d.revision+1,allow_initial_overdue=true,refresh_at=clock_timestamp(),changed_at=clock_timestamp() FROM "+table("sla_date_changes")+" q WHERE q.batch_id=:batch AND q.instance_id=d.instance_id AND q.before_slas IS DISTINCT FROM q.after_slas")
                .param("batch",batch).update();
    }
}
