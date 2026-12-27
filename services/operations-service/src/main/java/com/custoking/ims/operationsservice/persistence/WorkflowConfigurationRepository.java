package com.custoking.ims.operationsservice.persistence;

import com.custoking.ims.operationsservice.application.orderworkflow.configuration.*;
import com.custoking.ims.operationsservice.application.orderworkflow.configuration.WorkflowConfigurationModel.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;
import java.sql.*;
import java.time.OffsetDateTime;
import java.util.*;

/** All methods run inside the caller's owner transaction. No peer calls occur here. */
@Repository
public class WorkflowConfigurationRepository {
    private final JdbcClient jdbc; private final ObjectMapper json; private final String schema;
    private final WorkflowRevisionTimingRepository timings;
    public WorkflowConfigurationRepository(JdbcClient jdbc,ObjectMapper json,@Value("${workflow.db.schema:workflow}") String schema) {
        if (!schema.matches("[A-Za-z_][A-Za-z0-9_]*")) throw new IllegalArgumentException("Invalid schema");
        this.jdbc=jdbc;this.json=json;this.schema=schema;this.timings=new WorkflowRevisionTimingRepository(jdbc,schema);
    }
    public WorkflowRevisionTimingRepository timings(){return timings;}
    public void aware(){jdbc.sql("SET LOCAL app.workflow_configuration='v1'").update();}
    /** Startup-only owner transaction; SET LOCAL expires before any request obtains the connection. */
    public void startupOwner(){aware();jdbc.sql("SET LOCAL app.bypass_rls='on'").update();}
    public void bootstrap(WorkflowConfigurationCompiler compiler){
        startupOwner();
        for(var seed:WorkflowConfigurationPolicy.bootstrapSeeds()){
            var compiled=compiler.bootstrap(seed.scope(),seed.legacy());String hash=WorkflowConfigurationCompiler.contentHash(compiled);
            scope("INSERT INTO "+table("config_revisions")+"(id,definition_id,category_code,notebook_variant,protection,revision_number,physical_definition_id,compiled,content_hash,published_at,published_by,builtin) VALUES(:id,:definition,:category,:variant,'FULL',0,:definition,CAST(:compiled AS jsonb),:hash,'1970-01-01T00:00:00Z',0,true) ON CONFLICT(id) DO NOTHING",seed.scope())
                    .param("id",seed.id()).param("compiled",json.writeValueAsString(compiled)).param("hash",hash).update();
            if(!revision(seed.id()).contentHash().equals(hash))throw new IllegalStateException("Immutable bootstrap revision has changed: "+seed.key());
        }
    }
    private String table(String name){return schema+".workflow_"+name;}
    private static final String SCOPE="definition_id=:definition AND category_code=:category AND notebook_variant=:variant";
    private JdbcClient.StatementSpec scope(String sql,Scope s){return jdbc.sql(sql).param("definition",s.definitionId()).param("category",s.categoryCode()).param("variant",s.variant());}
    public void lockScope(Scope s){aware();jdbc.sql("SELECT pg_advisory_xact_lock(hashtextextended(:key,0))").param("key",s.lockKey()).query((r,n)->0).single();}
    public String databaseIdentity(){return hash(jdbc.sql("SELECT current_database()||'|'||coalesce(inet_server_addr()::text,'local')||'|'||coalesce(inet_server_port()::text,'local')").query(String.class).single());}
    public DraftView create(Scope scope,Document document,Protection protection,long actor){
        return create(UUID.randomUUID(),scope,document,protection,actor);
    }
    private DraftView create(UUID id,Scope scope,Document document,Protection protection,long actor){
        aware();limit(document);
        scope("INSERT INTO "+table("config_drafts")+"(id,definition_id,category_code,notebook_variant,protection,document,updated_by) VALUES(:id,:definition,:category,:variant,:protection,CAST(:document AS jsonb),:actor)",scope)
                .param("id",id).param("protection",protection.name()).param("document",json.writeValueAsString(document)).param("actor",actor).update();
        audit(id,null,"CREATED",actor,Map.of("draftVersion",0));return get(id,false);
    }
    public DraftView creation(UUID id,long actor,String requestHash){
        aware();lockCreation(id);
        return jdbc.sql("SELECT actor_id,request_hash FROM "+table("creation_receipts")+" WHERE id=:id").param("id",id).query((r,n)->{
            if(r.getLong("actor_id")!=actor||!requestHash.equals(r.getString("request_hash")))throw conflict("Creation operation belongs to a different request");return true;
        }).optional().isPresent()?get(id,false):null;
    }
    /**
     * Whether the creation operation already belongs to a different actor or request: the case {@link #creation} refuses
     * with 409, answered without throwing. It takes the same lock, so the answer holds for the rest of the transaction.
     */
    public boolean foreignCreation(UUID id,long actor,String requestHash){
        aware();lockCreation(id);
        return jdbc.sql("SELECT actor_id,request_hash FROM "+table("creation_receipts")+" WHERE id=:id").param("id",id)
                .query((r,n)->r.getLong("actor_id")!=actor||!requestHash.equals(r.getString("request_hash"))).optional().orElse(false);
    }
    private void lockCreation(UUID id){jdbc.sql("SELECT pg_advisory_xact_lock(hashtextextended(:key,0))").param("key","workflow-create|"+id).query((r,n)->0).single();}
    public DraftView createOnce(UUID id,Scope scope,Document document,Protection protection,long actor,String requestHash){
        var existing=creation(id,actor,requestHash);if(existing!=null)return existing;
        var draft=create(id,scope,document,protection,actor);
        jdbc.sql("INSERT INTO "+table("creation_receipts")+"(id,actor_id,request_hash) VALUES(:id,:actor,:hash)").param("id",id).param("actor",actor).param("hash",requestHash).update();return draft;
    }
    public List<DraftView> list(Scope scope){aware();return scope(draftSelect()+" WHERE "+SCOPE+" ORDER BY updated_at DESC,id",scope).query(this::draft).list();}
    private String draftSelect(){return "SELECT d.*,(SELECT a.revision_id FROM "+table("config_assignments")+" a WHERE a.definition_id=d.definition_id AND a.category_code=d.category_code AND a.notebook_variant=d.notebook_variant ORDER BY a.effective_at DESC LIMIT 1) AS assigned_revision FROM "+table("config_drafts")+" d";}
    public DraftView get(UUID id,boolean lock){aware();return jdbc.sql(draftSelect()+" WHERE d.id=:id"+(lock?" FOR UPDATE OF d":"")).param("id",id).query(this::draft).optional().orElseThrow(WorkflowConfigurationRepository::missing);}
    public DraftView save(UUID id,long expected,Document document,long actor){
        aware();limit(document);get(id,false);
        int rows=jdbc.sql("UPDATE "+table("config_drafts")+" SET document=CAST(:document AS jsonb),draft_version=draft_version+1,updated_by=:actor,updated_at=clock_timestamp() WHERE id=:id AND draft_version=:expected")
                .param("document",json.writeValueAsString(document)).param("actor",actor).param("id",id).param("expected",expected).update();
        if(rows!=1)throw conflict("Draft changed; reload and compare your edits");
        audit(id,null,"DRAFT_SAVED",actor,Map.of("draftVersion",expected+1));return get(id,false);
    }
    public RevisionView publish(UUID id,long expected,UUID expectedAssignment,long actor,WorkflowConfigurationCompiler compiler){
        aware();var draft=get(id,true);if(draft.draftVersion()!=expected)throw conflict("Draft changed; reload before publishing");
        lockScope(draft.scope());var current=assigned(draft.scope(),null);
        if(!Objects.equals(expectedAssignment,current.map(RevisionView::id).orElse(null)))throw conflict("Assigned workflow changed; reload before publishing");
        var compiled=compiler.compile(draft.scope(),draft.document(),draft.protection());
        UUID revision=UUID.randomUUID();String physical="CFG_"+revision.toString().replace("-","").toUpperCase(Locale.ROOT);
        jdbc.sql("INSERT INTO "+table("definitions")+"(id,name,description,active) VALUES(:id,:name,'Private compiled item workflow',true)").param("id",physical).param("name",draft.document().name()).update();
        for(var step:compiled.template().steps())jdbc.sql("INSERT INTO "+table("steps")+"(definition_id,step_order,step_name,step_code,phase,customised_only,default_sla_value,default_sla_unit) VALUES(:definition,:position,:name,:code,:phase,false,:sla,:unit)")
                .param("definition",physical).param("position",step.order()).param("name",step.title()).param("code",step.code()).param("phase",step.phase().name())
                .param("sla",step.defaultSla()==null?null:step.defaultSla().value()).param("unit",step.defaultSla()==null?null:step.defaultSla().unit().name()).update();
        var at=scope("SELECT greatest(clock_timestamp(),coalesce(max(effective_at)+interval '1 microsecond','-infinity'::timestamptz)) FROM "+table("config_assignments")+" WHERE "+SCOPE,draft.scope()).query(OffsetDateTime.class).single();
        int number=jdbc.sql("SELECT coalesce(max(revision_number),0)+1 FROM "+table("config_revisions")+" WHERE workflow_id=:id").param("id",id).query(Integer.class).single();
        String hash=WorkflowConfigurationCompiler.contentHash(compiled);
        scope("INSERT INTO "+table("config_revisions")+"(id,workflow_id,definition_id,category_code,notebook_variant,protection,revision_number,physical_definition_id,compiled,content_hash,published_at,published_by) VALUES(:revision,:workflow,:definition,:category,:variant,:protection,:number,:physical,CAST(:compiled AS jsonb),:hash,:at,:actor)",draft.scope())
                .param("revision",revision).param("workflow",id).param("protection",draft.protection().name()).param("number",number).param("physical",physical)
                .param("compiled",json.writeValueAsString(compiled)).param("hash",hash).param("at",at).param("actor",actor).update();
        scope("INSERT INTO "+table("config_assignments")+"(definition_id,category_code,notebook_variant,revision_id,effective_at,assigned_by) VALUES(:definition,:category,:variant,:revision,:at,:actor)",draft.scope())
                .param("revision",revision).param("at",at).param("actor",actor).update();
        jdbc.sql("UPDATE "+table("config_drafts")+" SET draft_version=draft_version+1,updated_at=:at,updated_by=:actor WHERE id=:id").param("at",at).param("actor",actor).param("id",id).update();
        var published=revision(revision);var source=current.orElseGet(()->revision(WorkflowConfigurationPolicy.bootstrapSeed(draft.scope(),false).id()));
        timings.initialize(draft.scope(),published,source,actor);
        audit(id,revision,"PUBLISHED",actor,Map.of("draftVersion",expected,"contentHash",hash));return published;
    }
    public RevisionView revision(UUID id){aware();return jdbc.sql("SELECT * FROM "+table("config_revisions")+" WHERE id=:id").param("id",id).query(this::revisionRow).optional().orElseThrow(WorkflowConfigurationRepository::missing);}
    public List<RevisionView> versions(UUID workflowId){aware();return jdbc.sql("SELECT * FROM "+table("config_revisions")+" WHERE workflow_id=:id ORDER BY revision_number DESC").param("id",workflowId).query(this::revisionRow).list();}
    private record OpenRevision(UUID id,boolean legacy,long count) { }
    public List<TimingRevision> timingRevisions(Scope s){
        aware();var original=WorkflowConfigurationPolicy.bootstrapSeed(s,false).id();UUID assigned=assigned(s,null).map(RevisionView::id).orElse(original);
        var rows=jdbc.sql("SELECT i.workflow_revision_id,NOT t.customised AND t.definition_id='NOTEBOOK_ORDER_TRACKER' AND EXISTS(SELECT 1 FROM "+table("instance_steps")+" w WHERE w.instance_id=i.id AND w.retired_at IS NULL AND w.step_order BETWEEN 6 AND 9) AS legacy,count(*) AS open_orders FROM "+table("notebook_trackers")+" t JOIN "+table("instances")+" i ON i.id=t.instance_id WHERE t.definition_id=:definition AND t.category_code=:category AND (:notebook=false OR t.customised=:customised) AND i.status='IN_PROGRESS' GROUP BY i.workflow_revision_id,legacy")
                .param("definition",s.definitionId()).param("category",s.categoryCode()).param("notebook",com.custoking.ims.operationsservice.application.orderworkflow.template.WorkflowTemplates.NOTEBOOK.equals(s.definitionId())).param("customised",Boolean.TRUE.equals(s.customised()))
                .query((r,n)->new OpenRevision(r.getObject("workflow_revision_id",UUID.class),r.getBoolean("legacy"),r.getLong("open_orders"))).list();
        var counts=new HashMap<UUID,Long>();for(var row:rows){UUID id=row.id()==null?WorkflowConfigurationPolicy.bootstrapSeed(s,row.legacy()).id():row.id();counts.merge(id,row.count(),Long::sum);}
        var ids=new LinkedHashSet<UUID>();ids.add(assigned);ids.add(original);ids.addAll(counts.keySet());
        return ids.stream().map(this::revision).sorted(Comparator.comparing((RevisionView r)->!r.id().equals(assigned)).thenComparing(RevisionView::builtin).thenComparing(RevisionView::publishedAt,Comparator.reverseOrder()))
                .map(r->new TimingRevision(r.id(),r.compiled().document().name(),r.revisionNumber(),r.builtin(),r.builtin()&&Boolean.FALSE.equals(s.customised())&&r.id().equals(WorkflowConfigurationPolicy.bootstrapSeed(s,true).id()),r.id().equals(assigned),counts.getOrDefault(r.id(),0L))).toList();
    }
    /** null time means latest assignment; otherwise use trusted placement time, including delayed creation retries. */
    public Optional<RevisionView> assigned(Scope s,OffsetDateTime at){
        aware();var statement=scope("SELECT r.* FROM "+table("config_revisions")+" r WHERE r.id=(SELECT revision_id FROM "+table("config_assignments")+" WHERE "+SCOPE+(at==null?"":" AND effective_at<=:at")+" ORDER BY effective_at DESC LIMIT 1)",s);
        if(at!=null)statement=statement.param("at",at);return statement.query(this::revisionRow).optional();
    }
    public void audit(UUID id,UUID revision,String action,long actor,Map<String,Object> details){
        jdbc.sql("INSERT INTO "+table("config_audit")+"(workflow_id,revision_id,action,actor_id,details) VALUES(:id,:revision,:action,:actor,CAST(:details AS jsonb))")
                .param("id",id).param("revision",revision).param("action",action).param("actor",actor).param("details",json.writeValueAsString(details)).update();
    }
    private DraftView draft(ResultSet r,int n)throws SQLException{return new DraftView(r.getObject("id",UUID.class),scope(r),Protection.valueOf(r.getString("protection")),r.getLong("draft_version"),json.readValue(r.getString("document"),Document.class),r.getObject("assigned_revision",UUID.class),r.getObject("updated_at",OffsetDateTime.class),r.getLong("updated_by"));}
    private RevisionView revisionRow(ResultSet r,int n)throws SQLException{return new RevisionView(r.getObject("id",UUID.class),r.getObject("workflow_id",UUID.class),scope(r),Protection.valueOf(r.getString("protection")),r.getInt("revision_number"),r.getString("physical_definition_id"),json.readValue(r.getString("compiled"),Compiled.class),r.getString("content_hash"),r.getObject("published_at",OffsetDateTime.class),r.getLong("published_by"),r.getBoolean("builtin"));}
    private static Scope scope(ResultSet r)throws SQLException{String v=r.getString("notebook_variant");return new Scope(r.getString("definition_id"),r.getString("category_code"),v.equals("STANDARD")?null:v.equals("CUSTOMISED"));}
    private void limit(Document d){if(d==null || json.writeValueAsBytes(d).length>512*1024)throw WorkflowConfigurationModel.bad("Draft exceeds 512 KiB or is missing");}
    public static String hash(String text){try{return HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(text.getBytes(java.nio.charset.StandardCharsets.UTF_8)));}catch(java.security.NoSuchAlgorithmException e){throw new IllegalStateException(e);}}
    public static ResponseStatusException conflict(String message){return new ResponseStatusException(HttpStatus.CONFLICT,message);}
    public static ResponseStatusException missing(){return new ResponseStatusException(HttpStatus.NOT_FOUND,"Workflow configuration not found");}
}
