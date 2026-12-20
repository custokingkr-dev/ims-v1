package com.custoking.ims.platformservice.persistence;

import com.custoking.ims.platformservice.application.telegram.Telegram;
import com.custoking.ims.platformservice.application.telegram.TelegramAutomation.*;
import com.custoking.ims.platformservice.application.telegram.TelegramAutomationRules;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.json.JsonMapper;
import java.sql.*;
import java.time.*;
import java.util.*;
import static com.custoking.ims.platformservice.persistence.TelegramRepository.*;
import static com.custoking.ims.platformservice.application.telegram.TelegramAutomation.PREVIEW_NOT_READY;

/** Owner-only SQL. HTTP, current Identity grants and Operations policy are resolved outside these transactions. */
@Repository
public class TelegramAutomationRepository {
    private static final JsonMapper JSON=JsonMapper.builder().build();
    private final JdbcClient jdbc;private final TelegramRepository telegram;private final Clock clock;
    @Autowired public TelegramAutomationRepository(JdbcClient jdbc,TelegramRepository telegram){this(jdbc,telegram,Clock.systemUTC());}
    public TelegramAutomationRepository(JdbcClient jdbc,TelegramRepository telegram,Clock clock){this.jdbc=jdbc;this.telegram=telegram;this.clock=clock;}
    private Instant now(){return clock.instant();}
    private static OffsetDateTime sql(Instant value){return value==null?null:value.atOffset(ZoneOffset.UTC);}
    private static Instant instant(ResultSet r,String field)throws SQLException{var t=r.getTimestamp(field);return t==null?null:t.toInstant();}
    private static void transaction(){if(!TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("Telegram owner transaction required");}
    private static Rule rule(ResultSet r,int row)throws SQLException{return JSON.readValue(r.getString("definition"),Rule.class);}
    public List<Rule> rules(){transaction();return jdbc.sql("SELECT v.definition FROM notification.telegram_automation_rules r JOIN notification.telegram_automation_versions v ON v.rule_id=r.id AND v.version=r.version ORDER BY r.created_at,r.id LIMIT 100").query(TelegramAutomationRepository::rule).list();}
    public Rule rule(UUID id){transaction();return jdbc.sql("SELECT v.definition FROM notification.telegram_automation_rules r JOIN notification.telegram_automation_versions v ON v.rule_id=r.id AND v.version=r.version WHERE r.id=:id").param("id",id).query(TelegramAutomationRepository::rule).optional().orElseThrow(()->new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.NOT_FOUND,"Automation not found"));}
    public Rule save(long actor,UUID id,Change raw,Long admittedSettingsVersion){
        transaction();Change c=TelegramAutomationRules.validate(raw);var settings=telegram.lockSettings();
        if("LIVE".equals(c.mode())&&(admittedSettingsVersion==null||settings.version()!=admittedSettingsVersion||!"LIVE".equals(settings.mode())||settings.botId()==null))throw conflict();
        for(UUID destination:c.destinationIds()){
            var selected=telegram.destination(destination);
            if(c.enabled()&&(!selected.active()||!Objects.equals(settings.botId(),selected.botId())))throw bad("Enabled rules require active destinations enrolled with the current bot");
        }
        Instant created=now();long version=1;
        if(id==null){
            if(c.requestId()==null)throw bad("Stable request identity required");
            String fingerprint=hash(JSON.writeValueAsString(c));
            var previous=jdbc.sql("SELECT id,request_fingerprint FROM notification.telegram_automation_rules WHERE actor_id=:actor AND request_id=:request").param("actor",actor).param("request",c.requestId()).query((r,n)->Map.entry(r.getObject("id",UUID.class),r.getString("request_fingerprint"))).optional();
            if(previous.isPresent()){if(!fingerprint.equals(previous.get().getValue()))throw conflict();return jdbc.sql("SELECT definition FROM notification.telegram_automation_versions WHERE rule_id=:id AND version=1").param("id",previous.get().getKey()).query(TelegramAutomationRepository::rule).single();}
            if(c.enabled()||!"DRY_RUN".equals(c.mode()))throw bad("Create rules disabled in DRY_RUN, then review and enable");
            if(rules().size()>=100)throw bad("At most 100 automation rules are supported");
            id=UUID.randomUUID();jdbc.sql("INSERT INTO notification.telegram_automation_rules(id,actor_id,request_id,request_fingerprint,version,created_at,updated_at) VALUES(:id,:actor,:request,:fingerprint,1,:now,:now)")
                .param("id",id).param("actor",actor).param("request",c.requestId()).param("fingerprint",fingerprint).param("now",sql(created)).update();
        }else{
            var before=rule(id);if(c.expectedVersion()==null||c.expectedVersion()!=before.version())throw conflict();
            created=before.createdAt();version=before.version()+1;
            jdbc.sql("UPDATE notification.telegram_automation_rules SET version=:version,updated_at=:now WHERE id=:id").param("id",id).param("version",version).param("now",sql(now())).update();
        }
        var published=TelegramAutomationRules.rule(id,version,created,now(),c);
        jdbc.sql("INSERT INTO notification.telegram_automation_versions(rule_id,version,actor_id,definition,created_at) VALUES(:id,:version,:actor,CAST(:definition AS jsonb),:now)")
            .param("id",id).param("version",version).param("actor",actor).param("definition",JSON.writeValueAsString(published)).param("now",sql(now())).update();
        telegram.audit(actor,"PUBLISH_AUTOMATION",id+":"+version);return published;
    }
    public String capture(Event event){
        transaction();TelegramAutomationRules.validate(event);var settings=telegram.lockSettings();String fingerprint=hash(JSON.writeValueAsString(event));
        var prior=jdbc.sql("SELECT fingerprint FROM notification.telegram_automation_events WHERE event_id=:id").param("id",event.eventId()).query(String.class).optional();
        if(prior.isPresent()){if(!fingerprint.equals(prior.get()))throw conflict();return "DUPLICATE";}
        // Stable source versions and first lifecycle transitions cannot fan out under a new UUID.
        int inserted=jdbc.sql("INSERT INTO notification.telegram_automation_events(event_id,fingerprint,order_id,event_type,source_version,occurred_at,payload,created_at) VALUES(:id,:fingerprint,:order,:type,:version,:occurred,CAST(:payload AS jsonb),:now) ON CONFLICT DO NOTHING")
            .param("id",event.eventId()).param("fingerprint",fingerprint).param("order",event.orderId()).param("type",event.eventType()).param("version",event.sourceVersion()).param("occurred",sql(event.occurredAt())).param("payload",JSON.writeValueAsString(event)).param("now",sql(now())).update();
        if(inserted==0)return "SOURCE_REPLAY";
        for(var rule:rules())if(TelegramAutomationRules.matches(rule,event)){
            Instant due=event.occurredAt().plusSeconds(rule.delayMinutes()*60L);
            boolean old="LIVE".equals(settings.mode())&&(settings.liveSince()==null||event.occurredAt().isBefore(settings.liveSince()));
            String mode="DISABLED".equals(settings.mode())||old?"DISABLED":"DRY_RUN".equals(rule.mode())||"DRY_RUN".equals(settings.mode())?"DRY_RUN":"LIVE";
            String state="DISABLED".equals(mode)?"SUPPRESSED":due.plusSeconds(900).isBefore(now())?"PAUSED":"QUEUED";
            jdbc.sql("""
                INSERT INTO notification.telegram_automation_work(id,event_id,rule_id,rule_version,mode,activation_id,bot_id,due_at,state,reason,next_attempt_at,created_at,updated_at)
                VALUES(:id,:event,:rule,:version,:mode,:activation,:bot,:due,:state,:reason,:now,:now,:now)
                ON CONFLICT(event_id,rule_id,rule_version) DO NOTHING
                """).param("id",UUID.randomUUID()).param("event",event.eventId()).param("rule",rule.id()).param("version",rule.version()).param("mode",mode)
                .param("activation","LIVE".equals(mode)?settings.activationId():null,Types.OTHER).param("bot",settings.botId(),Types.BIGINT).param("due",sql(due)).param("state",state)
                .param("reason","SUPPRESSED".equals(state)?"DELIVERY_DISABLED":"PAUSED".equals(state)?"SCHEDULE_MISSED":null,Types.VARCHAR).param("now",sql(now())).update();
        }return "RECORDED";
    }
    private static final String WORK="SELECT w.*,e.payload,v.definition FROM notification.telegram_automation_work w JOIN notification.telegram_automation_events e ON e.event_id=w.event_id JOIN notification.telegram_automation_versions v ON v.rule_id=w.rule_id AND v.version=w.rule_version ";
    private static Work work(ResultSet r,int n)throws SQLException{return new Work(r.getObject("id",UUID.class),JSON.readValue(r.getString("payload"),Event.class),JSON.readValue(r.getString("definition"),Rule.class),r.getString("mode"),r.getObject("activation_id",UUID.class),r.getObject("bot_id",Long.class),instant(r,"due_at"),r.getObject("claim_token",UUID.class));}
    public Optional<Work> claim(){
        transaction();jdbc.sql("UPDATE notification.telegram_automation_work SET state='QUEUED',claim_token=NULL,claim_until=NULL WHERE state='CLAIMED' AND claim_until<=:now").param("now",sql(now())).update();
        var candidate=jdbc.sql(WORK+"WHERE w.state='QUEUED' AND w.next_attempt_at<=:now AND NOT EXISTS(SELECT 1 FROM notification.telegram_automation_work earlier JOIN notification.telegram_automation_events source ON source.event_id=earlier.event_id WHERE earlier.state IN ('QUEUED','CLAIMED') AND source.order_id=e.order_id AND (source.occurred_at,source.source_version,source.event_id)<(e.occurred_at,e.source_version,e.event_id)) ORDER BY e.occurred_at,e.source_version,w.created_at LIMIT 1 FOR UPDATE OF w SKIP LOCKED")
            .param("now",sql(now())).query(TelegramAutomationRepository::work).optional();
        if(candidate.isEmpty())return candidate;var work=candidate.get();UUID token=UUID.randomUUID();
        jdbc.sql("UPDATE notification.telegram_automation_work SET state='CLAIMED',claim_token=:token,claim_until=:until,attempts=attempts+1,updated_at=:now WHERE id=:id").param("token",token).param("until",sql(now().plusSeconds(30))).param("now",sql(now())).param("id",work.id()).update();
        return Optional.of(new Work(work.id(),work.event(),work.rule(),work.mode(),work.activationId(),work.botId(),work.dueAt(),token));
    }
    private boolean current(Work work){return jdbc.sql("SELECT id FROM notification.telegram_automation_work WHERE id=:id AND state='CLAIMED' AND claim_token=:token AND claim_until>:now FOR UPDATE").param("id",work.id()).param("token",work.token()).param("now",sql(now())).query(UUID.class).optional().isPresent();}
    private void state(Work work,String state,String reason){jdbc.sql("UPDATE notification.telegram_automation_work SET state=:state,reason=:reason,claim_token=NULL,claim_until=NULL,updated_at=:now WHERE id=:id AND claim_token=:token").param("state",state).param("reason",reason,Types.VARCHAR).param("now",sql(now())).param("id",work.id()).param("token",work.token()).update();}
    public void release(Work work){transaction();jdbc.sql("UPDATE notification.telegram_automation_work SET state=CASE WHEN attempts>=48 OR due_at+interval '15 minutes'<:now THEN 'PAUSED' ELSE 'QUEUED' END,reason=CASE WHEN due_at+interval '15 minutes'<:now THEN 'SCHEDULE_MISSED' WHEN attempts>=48 THEN 'POLICY_RETRY_LIMIT' ELSE 'POLICY_RECHECK_REQUIRED' END,claim_token=NULL,claim_until=NULL,next_attempt_at=:next,updated_at=:now WHERE id=:id AND state='CLAIMED' AND claim_token=:token")
        .param("now",sql(now())).param("next",sql(now().plusSeconds(60))).param("id",work.id()).param("token",work.token()).update();}
    public boolean admitted(Work work,boolean authority){
        var settings=telegram.lockSettings();var latest=rule(work.rule().id());if(!current(work))return false;
        if(!authority){state(work,"SUPPRESSED","RULE_MANAGER_NO_LONGER_AUTHORIZED");return false;}
        if(latest.version()!=work.rule().version()||!latest.enabled()){state(work,"SUPPRESSED","RULE_VERSION_CHANGED");return false;}
        if(work.dueAt().plusSeconds(900).isBefore(now())){state(work,"PAUSED","SCHEDULE_MISSED");return false;}
        if("LIVE".equals(work.mode())&&(!"LIVE".equals(settings.mode())||!Objects.equals(settings.activationId(),work.activationId())||!Objects.equals(settings.botId(),work.botId()))){state(work,"PAUSED","ACTIVATION_CHANGED");return false;}
        return true;
    }
    public long publisher(Work work){transaction();return jdbc.sql("SELECT actor_id FROM notification.telegram_automation_versions WHERE rule_id=:rule AND version=:version").param("rule",work.rule().id()).param("version",work.rule().version()).query(Long.class).single();}
    public record Targets(Map<String,List<Telegram.DateBinding>> bindings,Map<String,Telegram.Destination> primary,List<Target> preview) { }
    public Targets targets(Rule rule,Event event,Policy policy,Long bot){
        transaction();Map<String,List<Telegram.DateBinding>> bindings=new LinkedHashMap<>();Map<String,Telegram.Destination> primary=new LinkedHashMap<>();List<Target> preview=new ArrayList<>();
        for(UUID id:rule.destinationIds()){
            Telegram.Destination d=telegram.destination(id);addTarget("DESTINATION:"+id,d.label(),d,event,bot,bindings,primary,preview);
        }
        var eligible=TelegramAutomationRules.keys(policy);
        for(var r:policy.recipients())if(rule.recipientRoles().contains(r.role())){
            String type="SCHOOL".equals(r.role())?"SCHOOL":"STAFF";Long subject="SCHOOL".equals(r.role())?event.schoolId():r.userId();
            var id=eligible.contains(r.key())?jdbc.sql("SELECT id FROM notification.telegram_destinations WHERE active AND binding_type=:type AND subject_id=:subject AND bot_id=:bot LIMIT 1").param("type",type).param("subject",subject,Types.BIGINT).param("bot",bot,Types.BIGINT).query(UUID.class).optional():Optional.<UUID>empty();
            addTarget(r.key(),r.key(),id.map(telegram::destination).orElse(null),event,bot,bindings,primary,preview);
        }
        for(String role:rule.recipientRoles())if(policy.recipients().stream().noneMatch(r->role.equals(r.role())))preview.add(new Target(role,role,false,"NO_CURRENT_RECIPIENT"));
        return new Targets(bindings,primary,List.copyOf(preview));
    }
    private void addTarget(String key,String label,Telegram.Destination d,Event e,Long bot,Map<String,List<Telegram.DateBinding>> bindings,Map<String,Telegram.Destination> primary,List<Target> preview){
        boolean enrolled=d!=null&&d.active()&&Objects.equals(d.botId(),bot)&&jdbc.sql("SELECT updated_at<=:anchor FROM notification.telegram_destinations WHERE id=:id").param("anchor",sql(e.occurredAt())).param("id",d.id()).query(Boolean.class).single();
        preview.add(new Target(key,label,enrolled,enrolled?null:"NOT_ENROLLED_AT_OCCURRENCE"));
        if(enrolled){String physical=d.botId()+":"+d.chatId();bindings.computeIfAbsent(physical,k->new ArrayList<>()).add(new Telegram.DateBinding(d.id(),d.bindingVersion(),key));primary.putIfAbsent(physical,d);}
    }
    public int prepare(Work work,Policy policy,boolean authority){
        if(!admitted(work,authority))return 0;
        if(!TelegramAutomationRules.eligible(work.event(),policy)){state(work,"SUPPRESSED","ORDER_NO_LONGER_ELIGIBLE");return 0;}
        String text;
        try{text=TelegramAutomationRules.render(work.rule(),work.event(),policy);}catch(org.springframework.web.server.ResponseStatusException oversize){state(work,"SUPPRESSED","RENDERED_TEXT_TOO_LONG");return 0;}
        var targets=targets(work.rule(),work.event(),policy,work.botId());
        for(var entry:targets.bindings().entrySet()){
            var d=targets.primary().get(entry.getKey());String bindings=JSON.writeValueAsString(entry.getValue());UUID key=UUID.nameUUIDFromBytes((work.id()+":"+entry.getKey()).getBytes(java.nio.charset.StandardCharsets.UTF_8));UUID id=UUID.randomUUID();
            jdbc.sql("""
                INSERT INTO notification.telegram_messages(id,actor_id,actor_role,request_id,fingerprint,destination_id,chat_id,destination_version,bot_id,text,due_at,state,mode,activation_id,event_id,order_id,bindings,next_attempt_at,created_at,updated_at)
                VALUES(:id,:actor,'SYSTEM',:key,:fingerprint,:destination,:chat,:version,:bot,:text,:due,'QUEUED',:mode,:activation,:work,:order,CAST(:bindings AS jsonb),:due,:now,:now)
                ON CONFLICT(event_id,chat_id) WHERE event_id IS NOT NULL DO NOTHING
                """).param("id",id).param("actor",publisher(work)).param("key",key).param("fingerprint",hash(work.id()+":"+bindings)).param("destination",d.id()).param("chat",Long.parseLong(d.chatId())).param("version",d.bindingVersion()).param("bot",d.botId())
                .param("text",text).param("due",sql(work.dueAt())).param("mode",work.mode()).param("activation",work.activationId(),Types.OTHER).param("work",work.id()).param("order",work.event().orderId()).param("bindings",bindings).param("now",sql(now())).update();
            jdbc.sql("INSERT INTO notification.telegram_automation_messages(message_id,work_id) SELECT id,:work FROM notification.telegram_messages WHERE event_id=:work AND chat_id=:chat ON CONFLICT DO NOTHING").param("work",work.id()).param("chat",Long.parseLong(d.chatId())).update();
        }
        boolean missing=targets.preview().stream().anyMatch(t->!t.eligible());state(work,targets.primary().isEmpty()?"SUPPRESSED":"PREPARED",targets.primary().isEmpty()?"NO_ENROLLED_RECIPIENTS":missing?"SOME_RECIPIENTS_UNAVAILABLE":null);return targets.primary().size();
    }
    public Optional<Work> forMessage(UUID id){transaction();return jdbc.sql(WORK+"JOIN notification.telegram_automation_messages am ON am.work_id=w.id WHERE am.message_id=:id").param("id",id).query(TelegramAutomationRepository::work).optional();}
    public Event previewEvent(String order,Rule rule){
        transaction();if(order==null||!order.matches("[A-Za-z0-9_-]{1,255}"))throw bad("Choose an order to preview current recipients");
        return jdbc.sql("SELECT id,school_id,category,order_number,required_by_date FROM reporting.fact_catalog_order WHERE id=:id").param("id",order)
            .query((r,n)->new Event(UUID.randomUUID(),rule.trigger(),order,r.getLong("school_id"),r.getString("category"),r.getString("order_number"),null,null,now(),null,"OPERATIONS",0,
                rule.nthUpload()==null?null:rule.nthUpload().longValue(),rule.nthUpload()==null?null:rule.nthUpload().longValue(),"Sub Item 1","example-design.png",r.getString("required_by_date"),null,
                rule.nthUpload()==null?null:rule.nthUpload().longValue(),rule.nthUpload()==null?null:rule.nthUpload().longValue())).optional()
            .orElseThrow(()->new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.CONFLICT,PREVIEW_NOT_READY));
    }
    /** Lock order matches all writers: settings -> rule head -> message. Same transaction as SUBMITTING. */
    public Optional<Telegram.Attempt> reserve(Work work,Telegram.Message claim,Policy policy,boolean authority,long bot,String fingerprint){
        telegram.lockSettings();var current=rule(work.rule().id());
        if(current.version()!=work.rule().version()||!current.enabled()){telegram.stopUnsubmitted(claim,"SUPPRESSED","RULE_VERSION_CHANGED");return Optional.empty();}
        if(!authority){telegram.stopUnsubmitted(claim,"SUPPRESSED","RULE_MANAGER_NO_LONGER_AUTHORIZED");return Optional.empty();}
        if(!TelegramAutomationRules.eligible(work.event(),policy)){telegram.stopUnsubmitted(claim,"SUPPRESSED","ORDER_NO_LONGER_ELIGIBLE");return Optional.empty();}
        Set<String> keys=new HashSet<>(TelegramAutomationRules.keys(policy));for(UUID fixed:work.rule().destinationIds())keys.add("DESTINATION:"+fixed);
        return telegram.reserveDate(claim,keys,bot,fingerprint);
    }
    public History history(UUID id){
        rule(id);var versions=jdbc.sql("SELECT definition FROM notification.telegram_automation_versions WHERE rule_id=:id ORDER BY version DESC LIMIT 100").param("id",id).query(TelegramAutomationRepository::rule).list();
        var occurrences=jdbc.sql("SELECT w.*,e.order_id,e.event_type FROM notification.telegram_automation_work w JOIN notification.telegram_automation_events e ON e.event_id=w.event_id WHERE w.rule_id=:id ORDER BY w.created_at DESC,w.id LIMIT 100").param("id",id)
            .query((r,n)->new Occurrence(r.getObject("id",UUID.class),r.getObject("event_id",UUID.class),r.getString("order_id"),r.getString("event_type"),r.getLong("rule_version"),instant(r,"due_at"),r.getString("state"),r.getString("reason"),List.of())).list();
        return new History(versions,occurrences.stream().map(o->new Occurrence(o.id(),o.eventId(),o.orderId(),o.trigger(),o.ruleVersion(),o.dueAt(),o.state(),o.reason(),jdbc.sql("SELECT m.id,m.destination_id,m.bindings,m.text,m.state,m.reason,m.attempts FROM notification.telegram_messages m JOIN notification.telegram_automation_messages am ON am.message_id=m.id WHERE am.work_id=:id ORDER BY m.sequence LIMIT 402").param("id",o.id()).query((r,n)->new Delivery(r.getObject("id",UUID.class),r.getObject("destination_id",UUID.class),recipientKeys(r.getString("bindings")),r.getString("text"),r.getString("state"),r.getString("reason"),r.getInt("attempts"))).list())).toList());
    }
    private static List<String> recipientKeys(String bindings){List<String> keys=new ArrayList<>();for(var binding:JSON.readTree(bindings))keys.add(binding.path("key").asText());return keys.stream().distinct().toList();}
}
