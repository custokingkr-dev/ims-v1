package com.custoking.ims.operationsservice.persistence;

import com.custoking.ims.operationsservice.application.orderworkflow.configuration.WorkflowConfigurationModel.*;
import com.custoking.ims.operationsservice.application.orderworkflow.configuration.WorkflowConfigurationPolicy;
import com.custoking.ims.operationsservice.application.orderworkflow.rules.Sla;
import com.custoking.ims.operationsservice.application.orderworkflow.template.StepSpec;
import com.custoking.ims.operationsservice.application.orderworkflow.template.WorkflowTemplates;
import com.custoking.ims.operationsservice.application.orderworkflow.timing.WorkflowTimingScope;
import com.custoking.ims.operationsservice.persistence.WorkflowTimingRepository.Slot;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import java.sql.Types;
import java.util.*;
import static com.custoking.ims.operationsservice.application.orderworkflow.configuration.WorkflowConfigurationModel.bad;

/** Version-specific values; existing active due_at is never touched. All methods require the owner transaction. */
public final class WorkflowRevisionTimingRepository {
    private final JdbcClient jdbc;private final WorkflowTimingRepository legacy;
    private final WorkflowTimingAlertCapture alerts;
    private final String profiles,defaults,schools,legacyDefaults,legacySchools,sharedSchools;
    public WorkflowRevisionTimingRepository(JdbcClient jdbc,String schema){
        if(!schema.matches("[A-Za-z_][A-Za-z0-9_]*"))throw new IllegalArgumentException("Invalid schema");this.jdbc=jdbc;legacy=new WorkflowTimingRepository(jdbc,schema);alerts=new WorkflowTimingAlertCapture(jdbc,schema);
        profiles=schema+".workflow_revision_timing_profiles";defaults=schema+".workflow_revision_step_sla";schools=schema+".workflow_revision_school_sla";
        legacyDefaults=schema+".workflow_category_step_sla";legacySchools=schema+".workflow_category_school_sla";sharedSchools=schema+".workflow_school_step_sla";
    }
    private void aware(){
        if(!TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("Version timings require an owner transaction");
        jdbc.sql("SET LOCAL app.workflow_configuration='v1'").update();jdbc.sql("SET LOCAL app.workflow_timing_profiles='on'").update();jdbc.sql("SET LOCAL app.workflow_revision_timings='v1'").update();
        // Profile materialization/publication also inserts timers, preserving their effective values.
        jdbc.sql("SET LOCAL app.workflow_sla_date_capture='v1'").update();
    }
    private JdbcClient.StatementSpec query(String sql,Scope scope,UUID revision){return jdbc.sql(sql).param("revision",revision).param("category",scope.categoryCode());}
    private JdbcClient.StatementSpec legacyQuery(String sql,Scope s){return jdbc.sql(sql).param("definition",s.definitionId()).param("category",s.categoryCode()).param("variant",s.variant());}
    public void validate(Scope scope,RevisionView revision){
        if(!scope.definitionId().equals(revision.scope().definitionId())||!scope.variant().equals(revision.scope().variant()))throw bad("Workflow revision belongs to a different timing scope");
        if(!revision.builtin()){if(!scope.equals(revision.scope()))throw bad("Workflow revision belongs to a different category");}
        else{
            boolean valid=WorkflowConfigurationPolicy.bootstrapSeed(scope,false).id().equals(revision.id());
            if(WorkflowTemplates.NOTEBOOK.equals(scope.definitionId())&&Boolean.FALSE.equals(scope.customised()))valid|=WorkflowConfigurationPolicy.bootstrapSeed(scope,true).id().equals(revision.id());
            if(!valid)throw bad("Original revision does not match this category policy");
        }
    }
    private List<StepSpec> path(Scope scope,RevisionView revision){return revision.compiled().template().pathFor(!Boolean.FALSE.equals(scope.customised()));}
    private String key(RevisionView revision,int order){return revision.compiled().stageKeys().get(order);}
    private int step(Scope scope,RevisionView revision,String stageKey){return path(scope,revision).stream().filter(s->Objects.equals(key(revision,s.order()),stageKey)).findFirst().orElseThrow(()->bad("Stage does not belong to this workflow path")).order();}
    private Optional<Long> existingVersion(Scope scope,RevisionView revision,boolean lock){
        return query("SELECT version FROM "+profiles+" WHERE revision_id=:revision AND category_code=:category"+(lock?" FOR UPDATE":""),scope,revision.id()).query(Long.class).optional();
    }
    public long version(Scope scope,RevisionView revision){aware();validate(scope,revision);return existingVersion(scope,revision,false).orElseThrow(()->new IllegalStateException("Timing profile is not initialized"));}
    public long versionIfPresent(Scope scope,RevisionView revision){aware();validate(scope,revision);return existingVersion(scope,revision,false).orElse(-1L);}
    public long readVersion(Scope scope,RevisionView revision){
        aware();validate(scope,revision);return query("SELECT version FROM "+profiles+" WHERE revision_id=:revision AND category_code=:category FOR SHARE",scope,revision.id()).query(Long.class).single();
    }
    private void lock(Scope s){
        jdbc.sql("SELECT pg_advisory_xact_lock(hashtextextended(:key,0))").param("key",s.lockKey()).query((r,n)->0).single();
        jdbc.sql("SELECT pg_advisory_xact_lock(hashtextextended(:key,0))").param("key","workflow-timing-shared|"+s.definitionId()).query((r,n)->0).single();
        jdbc.sql("SELECT pg_advisory_xact_lock(hashtextextended(:key,0))").param("key","workflow-timing|"+new WorkflowTimingScope(s.definitionId(),s.categoryCode(),s.customised()).lockKey()).query((r,n)->0).single();
    }
    /** Setup reads materialize only the selected original profile, preserving every effective value and override. */
    public void ensure(Scope scope,RevisionView revision,long actor){
        aware();validate(scope,revision);if(existingVersion(scope,revision,false).isPresent())return;
        if(!revision.builtin())throw new IllegalStateException("Published revision has no timing profile");initialize(scope,revision,revision,actor);
    }
    private record SchoolValue(long school,String stageKey,Optional<Sla> sla) { }
    private record Snapshot(Map<String,Optional<Sla>> defaults,List<SchoolValue> schools) { }
    private Snapshot snapshot(Scope scope,RevisionView revision){
        var byPosition=new HashMap<Integer,String>();path(scope,revision).forEach(s->byPosition.put(s.order(),key(revision,s.order())));
        var values=new LinkedHashMap<String,Optional<Sla>>();var overrides=new ArrayList<SchoolValue>();
        if(existingVersion(scope,revision,false).isPresent()){
            query("SELECT stage_key,sla_value,sla_unit FROM "+defaults+" WHERE revision_id=:revision AND category_code=:category",scope,revision.id())
                    .query((r,n)->{values.put(r.getString("stage_key"),Sla.ofNullable(r.getObject("sla_value",Integer.class),r.getString("sla_unit")));return 0;}).list();
            overrides.addAll(query("SELECT school_id,stage_key,sla_value,sla_unit FROM "+schools+" WHERE revision_id=:revision AND category_code=:category",scope,revision.id())
                    .query((r,n)->new SchoolValue(r.getLong("school_id"),r.getString("stage_key"),Sla.ofNullable(r.getObject("sla_value",Integer.class),r.getString("sla_unit")))).list());
        }else{
            if(!revision.builtin())throw new IllegalStateException("Source revision has no timing profile");
            legacy.slots(new WorkflowTimingScope(scope.definitionId(),scope.categoryCode(),scope.customised()),null).forEach(s->{if(byPosition.containsKey(s.step()))values.put(byPosition.get(s.step()),s.defaultSla());});
            boolean scoped=legacyQuery("SELECT EXISTS(SELECT 1 FROM "+legacyDefaults+" WHERE definition_id=:definition AND category_code=:category AND notebook_variant=:variant)",scope).query(Boolean.class).single();
            String sql="SELECT school_id,step_order,sla_value,sla_unit FROM "+(scoped?legacySchools:sharedSchools)+" WHERE definition_id=:definition"+(scoped?" AND category_code=:category AND notebook_variant=:variant":"");
            var statement=scoped?legacyQuery(sql,scope):jdbc.sql(sql).param("definition",scope.definitionId());
            statement.query((r,n)->{String key=byPosition.get(r.getInt("step_order"));if(key!=null)overrides.add(new SchoolValue(r.getLong("school_id"),key,Sla.ofNullable(r.getObject("sla_value",Integer.class),r.getString("sla_unit"))));return 0;}).list();
        }
        return new Snapshot(values,overrides);
    }
    /** Called after the immutable target row exists, in its publication transaction and before assignment is visible. */
    public void initialize(Scope scope,RevisionView target,RevisionView source,long actor){
        aware();validate(scope,target);validate(scope,source);lock(scope);if(existingVersion(scope,target,false).isPresent())return;
        var snapshot=snapshot(scope,source);
        query("INSERT INTO "+profiles+"(revision_id,category_code,definition_id,notebook_variant,source_revision_id,updated_by) VALUES(:revision,:category,:definition,:variant,:source,:actor)",scope,target.id())
                .param("definition",scope.definitionId()).param("variant",scope.variant()).param("source",source.id()).param("actor",actor).update();
        var keys=new HashSet<String>();
        for(var stage:path(scope,target)){
            String key=key(target,stage.order());keys.add(key);var sla=snapshot.defaults().getOrDefault(key,Optional.ofNullable(stage.defaultSla())).orElse(null);
            query("INSERT INTO "+defaults+"(revision_id,category_code,stage_key,step_order,sla_value,sla_unit,updated_by) VALUES(:revision,:category,:key,:step,:value,:unit,:actor)",scope,target.id())
                    .param("key",key).param("step",stage.order()).param("value",sla==null?null:Math.toIntExact(sla.value()),Types.INTEGER).param("unit",sla==null?null:sla.unit().name(),Types.VARCHAR).param("actor",actor).update();
        }
        for(var row:snapshot.schools())if(keys.contains(row.stageKey()))upsertSchool(scope,target,row.school(),row.stageKey(),row.sla().orElse(null),actor);
    }
    public List<Slot> slots(Scope scope,RevisionView revision,Long school){
        aware();validate(scope,revision);
        if(existingVersion(scope,revision,false).isEmpty()){
            if(!revision.builtin())throw new IllegalStateException("Published revision has no timing profile");
            var applicable=new HashSet<Integer>();path(scope,revision).forEach(s->applicable.add(s.order()));
            return legacy.slots(new WorkflowTimingScope(scope.definitionId(),scope.categoryCode(),scope.customised()),school).stream().filter(s->applicable.contains(s.step())).toList();
        }
        return query("SELECT d.step_order,d.sla_value AS default_value,d.sla_unit AS default_unit,s.school_id IS NOT NULL AS overridden,s.sla_value,s.sla_unit FROM "+defaults+" d LEFT JOIN "+schools+" s ON s.revision_id=d.revision_id AND s.category_code=d.category_code AND s.stage_key=d.stage_key AND s.school_id=:school WHERE d.revision_id=:revision AND d.category_code=:category ORDER BY d.step_order",scope,revision.id())
                .param("school",school,Types.BIGINT).query((r,n)->new Slot(r.getInt("step_order"),Sla.ofNullable(r.getObject("default_value",Integer.class),r.getString("default_unit")),r.getBoolean("overridden"),Sla.ofNullable(r.getObject("sla_value",Integer.class),r.getString("sla_unit")))).list();
    }
    private void prepareWrite(Scope scope,RevisionView revision,String key,long expected,long actor){
        ensure(scope,revision,actor);lock(scope);step(scope,revision,key);
        if(existingVersion(scope,revision,true).orElseThrow()!=expected)throw WorkflowConfigurationRepository.conflict("Timing profile changed; reload and compare your edits");
    }
    private long changed(Scope scope,RevisionView revision,long actor){return query("UPDATE "+profiles+" SET version=version+1,updated_by=:actor,updated_at=clock_timestamp() WHERE revision_id=:revision AND category_code=:category RETURNING version",scope,revision.id()).param("actor",actor).query(Long.class).single();}
    public long setDefault(Scope scope,RevisionView revision,String key,long expected,Sla sla,long actor){
        alerts.serialize();
        prepareWrite(scope,revision,key,expected,actor);
        var batch=alerts.before(scope.definitionId(),scope.categoryCode(),scope.customised(),revision.id(),null,step(scope,revision,key),actor);
        query("UPDATE "+defaults+" SET sla_value=:value,sla_unit=:unit,updated_by=:actor,updated_at=clock_timestamp() WHERE revision_id=:revision AND category_code=:category AND stage_key=:key",scope,revision.id())
                .param("key",key).param("value",sla==null?null:Math.toIntExact(sla.value()),Types.INTEGER).param("unit",sla==null?null:sla.unit().name(),Types.VARCHAR).param("actor",actor).update();alerts.after(batch);return changed(scope,revision,actor);
    }
    private void upsertSchool(Scope scope,RevisionView revision,long school,String key,Sla sla,long actor){
        query("INSERT INTO "+schools+"(revision_id,category_code,stage_key,school_id,sla_value,sla_unit,updated_by) VALUES(:revision,:category,:key,:school,:value,:unit,:actor) ON CONFLICT(revision_id,category_code,stage_key,school_id) DO UPDATE SET sla_value=EXCLUDED.sla_value,sla_unit=EXCLUDED.sla_unit,updated_by=EXCLUDED.updated_by,updated_at=clock_timestamp()",scope,revision.id())
                .param("key",key).param("school",school).param("value",sla==null?null:Math.toIntExact(sla.value()),Types.INTEGER).param("unit",sla==null?null:sla.unit().name(),Types.VARCHAR).param("actor",actor).update();
    }
    public long setSchool(Scope scope,RevisionView revision,long school,String key,long expected,Sla sla,long actor){
        if(school<=0)throw bad("Choose a school");alerts.serialize();prepareWrite(scope,revision,key,expected,actor);
        var batch=alerts.before(scope.definitionId(),scope.categoryCode(),scope.customised(),revision.id(),school,step(scope,revision,key),actor);
        upsertSchool(scope,revision,school,key,sla,actor);alerts.after(batch);return changed(scope,revision,actor);
    }
    public long clearSchool(Scope scope,RevisionView revision,long school,String key,long expected,long actor){
        if(school<=0)throw bad("Choose a school");alerts.serialize();prepareWrite(scope,revision,key,expected,actor);
        var batch=alerts.before(scope.definitionId(),scope.categoryCode(),scope.customised(),revision.id(),school,step(scope,revision,key),actor);
        query("DELETE FROM "+schools+" WHERE revision_id=:revision AND category_code=:category AND stage_key=:key AND school_id=:school",scope,revision.id()).param("key",key).param("school",school).update();alerts.after(batch);return changed(scope,revision,actor);
    }
}
