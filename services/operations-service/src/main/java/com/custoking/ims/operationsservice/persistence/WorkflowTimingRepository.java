package com.custoking.ims.operationsservice.persistence;

import com.custoking.ims.operationsservice.application.orderworkflow.rules.Sla;
import com.custoking.ims.operationsservice.application.orderworkflow.timing.WorkflowTimingScope;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import java.sql.Types;
import java.util.List;
import java.util.Optional;

/** Owner-local timing configuration; callers retain setup/order authority and the existing transaction scope. */
public final class WorkflowTimingRepository {
    private final JdbcClient jdbc;
    private final WorkflowTimingAlertCapture alerts;
    private final String steps,sharedSchool,defaults,schools,versionProfiles;
    public WorkflowTimingRepository(JdbcClient jdbc,String schema){
        if(!schema.matches("[A-Za-z_][A-Za-z0-9_]*"))throw new IllegalArgumentException("Invalid schema name");
        this.jdbc=jdbc;this.alerts=new WorkflowTimingAlertCapture(jdbc,schema);steps=schema+".workflow_steps";sharedSchool=schema+".workflow_school_step_sla";
        defaults=schema+".workflow_category_step_sla";schools=schema+".workflow_category_school_sla";
        versionProfiles=schema+".workflow_revision_timing_profiles";
    }
    public record Slot(int step,Optional<Sla> defaultSla,boolean overridden,Optional<Sla> override){
        public Optional<Sla> effective(){return overridden?override:defaultSla;}
    }
    private JdbcClient.StatementSpec scoped(String sql,WorkflowTimingScope scope){
        return jdbc.sql(sql).param("definition",scope.definitionId()).param("category",scope.categoryCode(),Types.VARCHAR).param("variant",scope.variant());
    }
    /** One SQL snapshot chooses either the complete category profile or the old shared configuration, never a mixture. */
    public List<Slot> slots(WorkflowTimingScope scope,Long school){
        if(TransactionSynchronizationManager.isActualTransactionActive())
            jdbc.sql("SELECT set_config('app.workflow_timing_profiles','on',true)").query(String.class).single();
        return scoped("""
            SELECT s.step_order,
                CASE WHEN d.step_order IS NULL THEN s.default_sla_value ELSE d.sla_value END AS default_value,
                CASE WHEN d.step_order IS NULL THEN s.default_sla_unit ELSE d.sla_unit END AS default_unit,
                CASE WHEN d.step_order IS NULL THEN old.step_order IS NOT NULL ELSE local.step_order IS NOT NULL END AS overridden,
                CASE WHEN d.step_order IS NULL THEN old.sla_value ELSE local.sla_value END AS school_value,
                CASE WHEN d.step_order IS NULL THEN old.sla_unit ELSE local.sla_unit END AS school_unit
            FROM %s s
            LEFT JOIN %s d ON d.definition_id=s.definition_id AND d.step_order=s.step_order AND d.category_code=:category AND d.notebook_variant=:variant
            LEFT JOIN %s local ON local.definition_id=d.definition_id AND local.category_code=d.category_code
                AND local.notebook_variant=d.notebook_variant AND local.step_order=d.step_order AND local.school_id=:school
            LEFT JOIN %s old ON old.definition_id=s.definition_id AND old.step_order=s.step_order AND old.school_id=:school
            WHERE s.definition_id=:definition ORDER BY s.step_order
            """.formatted(steps,defaults,schools,sharedSchool),scope).param("school",school,Types.BIGINT)
                .query((r,n)->new Slot(r.getInt("step_order"),Sla.ofNullable(r.getObject("default_value",Integer.class),r.getString("default_unit")),
                        r.getBoolean("overridden"),Sla.ofNullable(r.getObject("school_value",Integer.class),r.getString("school_unit")))).list();
    }
    private void initialize(WorkflowTimingScope scope){
        if(!scope.scoped())throw new IllegalArgumentException("A category timing profile is required");
        if(!TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("Timing writes require an owner transaction");
        jdbc.sql("SELECT pg_advisory_xact_lock(hashtextextended(:key,0))").param("key","workflow-timing|"+scope.lockKey()).query((r,n)->1).single();
        boolean versioned=scoped("SELECT EXISTS(SELECT 1 FROM "+versionProfiles+" WHERE definition_id=:definition AND category_code=:category AND notebook_variant=:variant)",scope).query(Boolean.class).single();
        if(versioned)throw WorkflowConfigurationRepository.conflict("Choose a workflow revision before editing timings");
        boolean exists=scoped("SELECT EXISTS(SELECT 1 FROM "+defaults+" WHERE definition_id=:definition AND category_code=:category AND notebook_variant=:variant)",scope).query(Boolean.class).single();
        if(exists)return;
        scoped("INSERT INTO "+defaults+"(definition_id,category_code,notebook_variant,step_order,sla_value,sla_unit,updated_by,updated_at) "
                +"SELECT definition_id,:category,:variant,step_order,default_sla_value,default_sla_unit,updated_by,COALESCE(updated_at,now()) FROM "+steps+" WHERE definition_id=:definition",scope).update();
        scoped("INSERT INTO "+schools+"(definition_id,category_code,notebook_variant,step_order,school_id,sla_value,sla_unit,updated_by,updated_at) "
                +"SELECT definition_id,:category,:variant,step_order,school_id,sla_value,sla_unit,updated_by,COALESCE(updated_at,now()) FROM "+sharedSchool+" WHERE definition_id=:definition",scope).update();
    }
    public void requireLegacyShared(String definition){
        jdbc.sql("SELECT pg_advisory_xact_lock(hashtextextended(:key,0))").param("key","workflow-timing-shared|"+definition).query((r,n)->0).single();
        if(jdbc.sql("SELECT EXISTS(SELECT 1 FROM "+versionProfiles+" WHERE definition_id=:definition)").param("definition",definition).query(Boolean.class).single())
            throw WorkflowConfigurationRepository.conflict("Choose a category and workflow revision before editing timings");
    }
    public void setDefault(WorkflowTimingScope scope,int step,Sla sla,long user){
        alerts.serialize();
        initialize(scope);
        var batch=alerts.before(scope.definitionId(),scope.categoryCode(),scope.customised(),null,null,step,user);
        int changed=scoped("UPDATE "+defaults+" SET sla_value=:value,sla_unit=:unit,updated_by=:user,updated_at=now() WHERE definition_id=:definition AND category_code=:category AND notebook_variant=:variant AND step_order=:step",scope)
                .param("step",step).param("value",sla==null?null:Math.toIntExact(sla.value()),Types.INTEGER).param("unit",sla==null?null:sla.unit().name(),Types.VARCHAR).param("user",user).update();
        if(changed!=1)throw new IllegalArgumentException("Unknown timing step");
        alerts.after(batch);
    }
    public void setSchool(WorkflowTimingScope scope,long school,int step,Sla sla,long user){
        alerts.serialize();
        initialize(scope);
        var batch=alerts.before(scope.definitionId(),scope.categoryCode(),scope.customised(),null,school,step,user);
        scoped("INSERT INTO "+schools+"(definition_id,category_code,notebook_variant,step_order,school_id,sla_value,sla_unit,updated_by,updated_at) VALUES (:definition,:category,:variant,:step,:school,:value,:unit,:user,now()) "
                +"ON CONFLICT(definition_id,category_code,notebook_variant,step_order,school_id) DO UPDATE SET sla_value=EXCLUDED.sla_value,sla_unit=EXCLUDED.sla_unit,updated_by=EXCLUDED.updated_by,updated_at=now()",scope)
                .param("step",step).param("school",school).param("value",sla==null?null:Math.toIntExact(sla.value()),Types.INTEGER).param("unit",sla==null?null:sla.unit().name(),Types.VARCHAR).param("user",user).update();
        alerts.after(batch);
    }
    public void clearSchool(WorkflowTimingScope scope,long school,int step,long user){
        alerts.serialize();
        initialize(scope);
        var batch=alerts.before(scope.definitionId(),scope.categoryCode(),scope.customised(),null,school,step,user);
        scoped("DELETE FROM "+schools+" WHERE definition_id=:definition AND category_code=:category AND notebook_variant=:variant AND step_order=:step AND school_id=:school",scope).param("step",step).param("school",school).update();
        alerts.after(batch);
    }
}
