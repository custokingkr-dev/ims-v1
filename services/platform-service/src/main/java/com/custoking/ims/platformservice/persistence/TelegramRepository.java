package com.custoking.ims.platformservice.persistence;

import com.custoking.ims.platformservice.application.telegram.Telegram.*;
import com.custoking.ims.platformservice.infrastructure.telegram.TelegramBotClient.Outcome;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.server.ResponseStatusException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.*;
import java.time.*;
import java.util.*;
import com.custoking.ims.platformservice.application.whatsapp.OperationalWhatsapp.DateAlertEvent;
import com.custoking.ims.platformservice.application.whatsapp.OperationalWhatsapp.DateAlertPolicy;
import tools.jackson.databind.json.JsonMapper;

/** All methods require a transaction with explicit operational owner RLS scope. No network here. */
@Repository
public class TelegramRepository {
    private final JdbcClient jdbc;
    private final Clock clock;
    private static final JsonMapper JSON=JsonMapper.builder().build();
    @Autowired public TelegramRepository(JdbcClient jdbc){this(jdbc,Clock.systemUTC());}
    public TelegramRepository(JdbcClient jdbc,Clock clock){this.jdbc=jdbc;this.clock=clock;}
    private Instant now(){return clock.instant();}
    private static OffsetDateTime sqlTime(Instant value){return value==null?null:value.atOffset(ZoneOffset.UTC);}
    private static Instant instant(ResultSet r,String name)throws SQLException {var t=r.getTimestamp(name);return t==null?null:t.toInstant();}
    private static void transaction(){if(!TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("Telegram owner transaction required");}
    public static ResponseStatusException bad(String text){return new ResponseStatusException(HttpStatus.BAD_REQUEST,text);}
    public static ResponseStatusException conflict(){return new ResponseStatusException(HttpStatus.CONFLICT,"Telegram data changed. Refresh and review before trying again.");}
    private static ResponseStatusException denied(){return new ResponseStatusException(HttpStatus.FORBIDDEN,"This Telegram destination is not available to this account");}
    private static ResponseStatusException missing(){return new ResponseStatusException(HttpStatus.NOT_FOUND,"Telegram record not found");}
    public static String hash(String value){try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));}catch(java.security.NoSuchAlgorithmException e){throw new IllegalStateException("SHA-256 unavailable");}}
    public Settings settings(){return settings(false);}
    public Settings lockSettings(){return settings(true);}
    public void stopUnsubmitted(Message claim,String state,String reason){
        transaction();var current=get(claim.id(),true);
        if("CLAIMED".equals(current.state())&&Objects.equals(current.claimToken(),claim.claimToken()))state(current.id(),state,reason,null);
    }
    private Settings settings(boolean lock){
        transaction();return jdbc.sql("SELECT * FROM notification.telegram_settings WHERE singleton=1"+(lock?" FOR UPDATE":""))
                .query((r,n)->new Settings(r.getString("mode"),r.getLong("version"),r.getObject("bot_id",Long.class),r.getString("username"),r.getString("token_fingerprint"),
                        r.getObject("activation_id",UUID.class),instant(r,"live_since"),r.getInt("daily_limit"),r.getLong("poll_offset"),r.getObject("poll_token",UUID.class),instant(r,"poll_until"),r.getString("last_failure"),r.getString("credential_source"),r.getString("secret_version"))).single();
    }
    public Settings verifyBot(long id,String username,String fingerprint,long expectedVersion,long actor){
        if(id<=0||username==null||!username.matches("[A-Za-z0-9_]{5,32}")||fingerprint==null||!fingerprint.matches("[a-f0-9]{64}"))throw bad("Verified bot identity required");
        var before=settings(true);if(before.version()!=expectedVersion)throw conflict();
        boolean botChanged=!Objects.equals(before.botId(),id),changed=botChanged||!Objects.equals(before.fingerprint(),fingerprint);
        jdbc.sql("""
                UPDATE notification.telegram_settings SET bot_id=:bot,username=:username,token_fingerprint=:fingerprint,
                 mode=CASE WHEN :changed THEN 'DISABLED' ELSE mode END,
                 activation_id=CASE WHEN :changed THEN NULL ELSE activation_id END,live_since=CASE WHEN :changed THEN NULL ELSE live_since END,
                 poll_offset=CASE WHEN :botChanged THEN 0 ELSE poll_offset END,poll_token=NULL,poll_until=NULL,last_failure=NULL,version=version+1 WHERE singleton=1
                """).param("bot",id).param("username",username).param("fingerprint",fingerprint).param("changed",changed).param("botChanged",botChanged).update();
        audit(actor,"VERIFY_BOT",Long.toString(id));return settings();
    }
    public Settings changeMode(String mode,int daily,long expectedVersion,long actor,String fingerprint){
        if(!Set.of("DISABLED","DRY_RUN","LIVE").contains(mode==null?"":mode)||daily<1||daily>10000)throw bad("A valid mode and daily limit from 1 to 10000 are required");
        var before=settings(true);if(before.version()!=expectedVersion)throw conflict();
        if(mode.equals("LIVE")&&(before.botId()==null||!Objects.equals(before.fingerprint(),fingerprint)))throw conflict();
        UUID activation=mode.equals("LIVE")?(before.mode().equals("LIVE")?before.activationId():UUID.randomUUID()):null;
        Instant since=mode.equals("LIVE")?(before.mode().equals("LIVE")?before.liveSince():now()):null;
        jdbc.sql("UPDATE notification.telegram_settings SET mode=:mode,daily_limit=:daily,activation_id=:activation,live_since=:since,last_failure=NULL,version=version+1 WHERE singleton=1")
                .param("mode",mode).param("daily",daily).param("activation",activation,Types.OTHER).param("since",sqlTime(since),Types.TIMESTAMP_WITH_TIMEZONE).update();
        audit(actor,"CHANGE_MODE",mode);return settings();
    }
    public Settings connectBot(long id,String username,String fingerprint,String secretVersion,long expectedVersion,long actor){
        if(secretVersion==null||!secretVersion.matches("projects/[a-z0-9-]{6,63}/secrets/[A-Za-z0-9_-]{1,255}/versions/[1-9][0-9]{0,18}"))throw bad("Pinned managed bot credential required");
        verifyBot(id,username,fingerprint,expectedVersion,actor);
        jdbc.sql("UPDATE notification.telegram_settings SET credential_source='MANAGED',secret_version=:secret,mode='DISABLED',activation_id=NULL,live_since=NULL WHERE singleton=1")
                .param("secret",secretVersion).update();
        audit(actor,"CONNECT_BOT",Long.toString(id));return settings();
    }
    public Settings disconnectBot(long expectedVersion,long actor){
        var before=settings(true);if(before.version()!=expectedVersion)throw conflict();
        jdbc.sql("UPDATE notification.telegram_settings SET credential_source='DISCONNECTED',secret_version=NULL,mode='DISABLED',bot_id=NULL,username=NULL,token_fingerprint=NULL,activation_id=NULL,live_since=NULL,poll_token=NULL,poll_until=NULL,last_failure=NULL,version=version+1 WHERE singleton=1").update();
        audit(actor,"DISCONNECT_BOT",before.botId()==null?null:Long.toString(before.botId()));return settings();
    }
    public void audit(Long actor,String action,String entity){
        transaction();jdbc.sql("INSERT INTO notification.telegram_audit(actor_id,action,entity_id,created_at) VALUES(:actor,:action,:entity,:now)")
                .param("actor",actor,Types.BIGINT).param("action",action).param("entity",entity,Types.VARCHAR).param("now",sqlTime(now())).update();
    }
    private static Destination destination(ResultSet r,int n)throws SQLException{
        return new Destination(r.getObject("id",UUID.class),r.getString("chat_id"),r.getLong("bot_id"),r.getString("kind"),r.getString("binding_type"),r.getObject("subject_id",Long.class),
                r.getString("label"),r.getString("chat_title"),r.getObject("school_id",Long.class),r.getObject("vendor_id",Long.class),r.getBoolean("active"),r.getLong("binding_version"),r.getLong("version"),r.getLong("created_by"));
    }
    public Destination destination(UUID id){transaction();return jdbc.sql("SELECT * FROM notification.telegram_destinations WHERE id=:id").param("id",id).query(TelegramRepository::destination).optional().orElseThrow(TelegramRepository::missing);}
    public boolean access(Actor actor,Destination target){
        transaction();return actor.admin()||target.bindingType().equals("STAFF")&&Objects.equals(target.subjectId(),actor.userId())
                ||jdbc.sql("SELECT EXISTS(SELECT 1 FROM notification.telegram_grants WHERE destination_id=:id AND user_id=:user)").param("id",target.id()).param("user",actor.userId()).query(Boolean.class).single();
    }
    private Destination allowed(Actor actor,UUID id,boolean active){var d=destination(id);if(!access(actor,d)||active&&!d.active())throw denied();return d;}
    public Message create(Actor actor,UUID requestId,UUID destinationId,String text,Instant due,boolean draft){
        transaction();validate(text,null);if(requestId==null||destinationId==null)throw bad("Request identity and destination required");
        var settings=settings(true);String fingerprint=hash(destinationId+"|"+text.length()+":"+text+"|"+(due==null?"NOW":due.toString())+"|"+draft);
        var existing=jdbc.sql("SELECT * FROM notification.telegram_messages WHERE actor_id=:actor AND request_id=:key").param("actor",actor.userId()).param("key",requestId).query(TelegramRepository::message).optional();
        if(existing.isPresent()){
            String previous=jdbc.sql("SELECT fingerprint FROM notification.telegram_messages WHERE id=:id").param("id",existing.get().id()).query(String.class).single();
            if(!previous.equals(fingerprint))throw conflict();return existing.get();
        }
        validate(text,due);var target=allowed(actor,destinationId,!draft);if(!draft&&(settings.mode().equals("DISABLED")||!Objects.equals(settings.botId(),target.botId())))throw conflict();
        Instant when=due==null?now():due;String state=draft?"DRAFT":when.isAfter(now())?"SCHEDULED":"QUEUED";UUID id=UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO notification.telegram_messages(id,actor_id,actor_role,request_id,fingerprint,destination_id,chat_id,destination_version,bot_id,text,due_at,state,mode,activation_id,next_attempt_at,created_at,updated_at)
                VALUES(:id,:actor,:role,:key,:fingerprint,:destination,:chat,:version,:bot,:text,:due,:state,:mode,:activation,:due,:now,:now)
                """).param("id",id).param("actor",actor.userId()).param("role",actor.role()).param("key",requestId).param("fingerprint",fingerprint)
                .param("destination",target.id()).param("chat",Long.parseLong(target.chatId())).param("version",target.bindingVersion()).param("bot",target.botId())
                .param("text",text).param("due",sqlTime(when)).param("state",state).param("mode",settings.mode()).param("activation",settings.activationId(),Types.OTHER).param("now",sqlTime(now())).update();
        audit(actor.userId(),draft?"SAVE_DRAFT":"QUEUE_MESSAGE",id.toString());return get(id,false);
    }
    private void validate(String text,Instant due){
        if(text==null||text.isBlank()||text.codePointCount(0,text.length())>4096||text.indexOf('\0')>=0)throw bad("A message from 1 to 4096 characters is required");
        if(due!=null&&(due.isBefore(now())||due.isAfter(now().plus(Duration.ofDays(90)))))throw bad("Choose a future schedule within 90 days");
    }
    private static Message message(ResultSet r,int n)throws SQLException{
        return new Message(r.getObject("id",UUID.class),r.getLong("sequence"),r.getLong("actor_id"),r.getString("actor_role"),r.getObject("request_id",UUID.class),r.getObject("destination_id",UUID.class),r.getString("chat_id"),
                r.getLong("destination_version"),r.getString("text"),instant(r,"due_at"),r.getString("state"),r.getString("mode"),r.getObject("activation_id",UUID.class),r.getLong("bot_id"),r.getObject("event_id",UUID.class),
                r.getString("order_id"),r.getString("bindings"),r.getLong("version"),r.getObject("claim_token",UUID.class),instant(r,"claim_until"),r.getInt("attempts"),instant(r,"next_attempt_at"),r.getString("reason"),
                r.getObject("telegram_message_id",Long.class),instant(r,"created_at"),instant(r,"updated_at"));
    }
    private Message get(UUID id,boolean lock){transaction();return jdbc.sql("SELECT * FROM notification.telegram_messages WHERE id=:id"+(lock?" FOR UPDATE":"")).param("id",id).query(TelegramRepository::message).optional().orElseThrow(TelegramRepository::missing);}
    public Message visible(Actor actor,UUID id){var m=get(id,false);if(!actor.admin()&&m.actorId()!=actor.userId()&&!(m.eventId()!=null&&access(actor,destination(m.destinationId()))))throw missing();return m;}
    public Message edit(Actor actor,UUID id,long expected,UUID dest,String text,Instant due,boolean draft){
        transaction();validate(text,due);var settings=settings(true);var m=get(id,true);owned(actor,m);
        if(m.version()!=expected||m.eventId()!=null||!Set.of("DRAFT","QUEUED","SCHEDULED","CLAIMED","PAUSED").contains(m.state()))throw conflict();
        var target=allowed(actor,dest,!draft);if(!draft&&(settings.mode().equals("DISABLED")||!Objects.equals(settings.botId(),target.botId())))throw conflict();
        Instant when=due==null?now():due;String state=draft?"DRAFT":when.isAfter(now())?"SCHEDULED":"QUEUED";
        jdbc.sql("""
                UPDATE notification.telegram_messages SET destination_id=:dest,chat_id=:chat,destination_version=:binding,bot_id=:bot,text=:text,due_at=:due,next_attempt_at=:due,
                state=:state,mode=:mode,activation_id=:activation,claim_token=NULL,claim_until=NULL,reason=NULL,version=version+1,updated_at=:now WHERE id=:id
                """).param("dest",dest).param("chat",Long.parseLong(target.chatId())).param("binding",target.bindingVersion()).param("bot",target.botId()).param("text",text).param("due",sqlTime(when))
                .param("state",state).param("mode",settings.mode()).param("activation",settings.activationId(),Types.OTHER).param("now",sqlTime(now())).param("id",id).update();
        audit(actor.userId(),"EDIT_MESSAGE",id.toString());return get(id,false);
    }
    private static void owned(Actor actor,Message message){if(!actor.admin()&&message.actorId()!=actor.userId())throw missing();}
    public Message cancel(Actor actor,UUID id,long expected){
        var m=get(id,true);owned(actor,m);if(m.version()!=expected||m.eventId()!=null||!Set.of("DRAFT","SCHEDULED","QUEUED","CLAIMED","PAUSED").contains(m.state()))throw conflict();
        state(id,"CANCELLED","CANCELLED_BY_USER",null);audit(actor.userId(),"CANCEL_MESSAGE",id.toString());return get(id,false);
    }
    private void state(UUID id,String state,String reason,Instant next){
        jdbc.sql("UPDATE notification.telegram_messages SET state=:state,reason=:reason,next_attempt_at=coalesce(:next,next_attempt_at),claim_token=NULL,claim_until=NULL,version=version+1,updated_at=:now WHERE id=:id")
                .param("state",state).param("reason",reason,Types.VARCHAR).param("next",sqlTime(next),Types.TIMESTAMP_WITH_TIMEZONE).param("now",sqlTime(now())).param("id",id).update();
    }
    public Optional<Message> claim(){
        transaction();
        jdbc.sql("""
                UPDATE notification.telegram_attempts a SET state='UNKNOWN',reason='SUBMISSION_LEASE_EXPIRED',finished_at=:now
                 FROM notification.telegram_messages m WHERE a.message_id=m.id AND a.state='SUBMITTING' AND m.state='SUBMITTING' AND m.claim_until<=:now
                """).param("now",sqlTime(now())).update();
        jdbc.sql("UPDATE notification.telegram_messages SET state='UNKNOWN',reason='SUBMISSION_LEASE_EXPIRED',claim_token=NULL,claim_until=NULL,version=version+1,updated_at=:now WHERE state='SUBMITTING' AND claim_until<=:now").param("now",sqlTime(now())).update();
        jdbc.sql("UPDATE notification.telegram_messages SET state='QUEUED',claim_token=NULL,claim_until=NULL,version=version+1 WHERE state='CLAIMED' AND claim_until<=:now").param("now",sqlTime(now())).update();
        var candidate=jdbc.sql("SELECT * FROM notification.telegram_messages WHERE state IN ('QUEUED','SCHEDULED') AND next_attempt_at<=:now ORDER BY sequence LIMIT 1 FOR UPDATE SKIP LOCKED")
                .param("now",sqlTime(now())).query(TelegramRepository::message).optional();if(candidate.isEmpty())return Optional.empty();
        var id=candidate.get().id();jdbc.sql("UPDATE notification.telegram_messages SET state='CLAIMED',claim_token=:token,claim_until=:until,version=version+1,updated_at=:now WHERE id=:id")
                .param("token",UUID.randomUUID()).param("until",sqlTime(now().plusSeconds(30))).param("now",sqlTime(now())).param("id",id).update();return Optional.of(get(id,false));
    }
    public Optional<Attempt> reserve(Message claim,boolean authority,long bot,String fingerprint){
        return reserve(claim,authority,bot,fingerprint,null);
    }
    public Optional<Attempt> reserveDate(Message claim,Set<String> eligibleKeys,long bot,String fingerprint){
        if(claim.eventId()==null)throw bad("A date-event message is required");
        return reserve(claim,true,bot,fingerprint,eligibleKeys==null?Set.of():eligibleKeys);
    }
    private Optional<Attempt> reserve(Message claim,boolean authority,long bot,String fingerprint,Set<String> eligibleKeys){
        var settings=settings(true);var m=get(claim.id(),true);
        if(!m.state().equals("CLAIMED")||!Objects.equals(m.claimToken(),claim.claimToken())||m.claimUntil()==null||!m.claimUntil().isAfter(now()))return Optional.empty();
        if(m.mode().equals("DRY_RUN")){state(m.id(),"DRY_RUN","RECORDED_DRY_RUN",null);return Optional.empty();}
        if(m.dueAt().plusSeconds(900).isBefore(now())){state(m.id(),"PAUSED","SCHEDULE_MISSED",null);return Optional.empty();}
        if(!m.mode().equals("LIVE")||!settings.mode().equals("LIVE")||!Objects.equals(m.activationId(),settings.activationId())||m.botId()!=bot
                ||!Objects.equals(settings.botId(),bot)||!Objects.equals(settings.fingerprint(),fingerprint)){state(m.id(),"PAUSED","ACTIVATION_CHANGED",null);return Optional.empty();}
        if(!authority){state(m.id(),"SUPPRESSED","ACTOR_NO_LONGER_AUTHORIZED",null);return Optional.empty();}
        Destination target;
        if(m.eventId()!=null){
            var eligible=eligibleDateTarget(m,eligibleKeys);if(eligible.isEmpty()){state(m.id(),"SUPPRESSED","DATE_RECIPIENT_OR_BINDING_CHANGED",null);return Optional.empty();}target=eligible.get();
        }else{
            target=destination(m.destinationId());
            if(!target.active()||target.botId()!=m.botId()||target.bindingVersion()!=m.destinationVersion()||!target.chatId().equals(m.chatId())
                    ||!access(new Actor(m.actorId(),m.actorRole()),target)){state(m.id(),"SUPPRESSED","DESTINATION_OR_ACCESS_CHANGED",null);return Optional.empty();}
        }
        if(m.attempts()>=5){state(m.id(),"REJECTED","RETRY_LIMIT",null);return Optional.empty();}
        LocalDate day=now().atZone(ZoneId.of("Asia/Kolkata")).toLocalDate();
        jdbc.sql("INSERT INTO notification.telegram_usage(day) VALUES(:day) ON CONFLICT DO NOTHING").param("day",day).update();
        int used=jdbc.sql("SELECT attempts FROM notification.telegram_usage WHERE day=:day FOR UPDATE").param("day",day).query(Integer.class).single();
        if(used>=settings.dailyLimit()){state(m.id(),"PAUSED","DAILY_LIMIT",null);return Optional.empty();}
        Instant global=rate("bot:"+bot),chat=rate("chat:"+bot+":"+m.chatId());Instant after=global.isAfter(chat)?global:chat;
        if(after.isAfter(now())){state(m.id(),"QUEUED","RATE_LIMIT_WAIT",after);return Optional.empty();}
        setRate("bot:"+bot,now().plusMillis(100));setRate("chat:"+bot+":"+m.chatId(),now().plusSeconds(target.kind().equals("GROUP")?3:1));
        jdbc.sql("UPDATE notification.telegram_usage SET attempts=attempts+1 WHERE day=:day").param("day",day).update();
        UUID attempt=UUID.randomUUID();int number=m.attempts()+1;
        jdbc.sql("INSERT INTO notification.telegram_attempts(id,message_id,number,state,started_at) VALUES(:id,:message,:number,'SUBMITTING',:now)")
                .param("id",attempt).param("message",m.id()).param("number",number).param("now",sqlTime(now())).update();
        jdbc.sql("UPDATE notification.telegram_messages SET state='SUBMITTING',attempts=:number,claim_until=:until,version=version+1,updated_at=:now WHERE id=:id")
                .param("number",number).param("until",sqlTime(now().plusSeconds(90))).param("now",sqlTime(now())).param("id",m.id()).update();
        return Optional.of(new Attempt(attempt,m.id(),m.chatId(),m.text(),m.botId(),number));
    }
    private Instant rate(String scope){
        jdbc.sql("INSERT INTO notification.telegram_rates(scope,next_at) VALUES(:scope,:now) ON CONFLICT DO NOTHING").param("scope",scope).param("now",sqlTime(now())).update();
        return jdbc.sql("SELECT next_at FROM notification.telegram_rates WHERE scope=:scope FOR UPDATE").param("scope",scope).query((r,n)->instant(r,"next_at")).single();
    }
    private void setRate(String scope,Instant at){jdbc.sql("UPDATE notification.telegram_rates SET next_at=:at WHERE scope=:scope").param("at",sqlTime(at)).param("scope",scope).update();}
    public void finish(UUID attempt,Outcome outcome){
        // Match reservation's settings -> message order before touching an outcome. A late failure
        // may update settings, so reversing that lock order could deadlock another reservation.
        var current=settings(true);var row=jdbc.sql("SELECT message_id,state FROM notification.telegram_attempts WHERE id=:id FOR UPDATE").param("id",attempt).query((r,n)->Map.entry(r.getObject("message_id",UUID.class),r.getString("state"))).optional();
        if(row.isEmpty()||!row.get().getValue().equals("SUBMITTING"))return;var m=get(row.get().getKey(),true);
        String state=switch(outcome.kind()){case "ACCEPTED"->"SENT";case "RATE_LIMIT"->"RATE_LIMIT";case "REJECTED"->"REJECTED";default->"UNKNOWN";};
        String reason=outcome.reason()!=null&&outcome.reason().matches("[A-Z][A-Z0-9_]{1,63}")?outcome.reason():"SUBMISSION_UNCONFIRMED";
        Long provider=state.equals("SENT")?Long.valueOf(outcome.messageId()):null;
        jdbc.sql("UPDATE notification.telegram_attempts SET state=:state,telegram_message_id=:provider,reason=:reason,finished_at=:now WHERE id=:id")
                .param("state",state).param("provider",provider,Types.BIGINT).param("reason",reason).param("now",sqlTime(now())).param("id",attempt).update();
        state(m.id(),state.equals("RATE_LIMIT")?"QUEUED":state,reason,state.equals("RATE_LIMIT")?now().plusSeconds(Math.max(1,Math.min(86400,outcome.retryAfterSeconds()))):null);
        if(state.equals("RATE_LIMIT"))jdbc.sql("UPDATE notification.telegram_rates SET next_at=greatest(next_at,:next) WHERE scope=:scope")
            .param("next",sqlTime(now().plusSeconds(Math.max(1,Math.min(86400,outcome.retryAfterSeconds()))))).param("scope","bot:"+m.botId()).update();
        if(provider!=null)jdbc.sql("UPDATE notification.telegram_messages SET telegram_message_id=:provider WHERE id=:id").param("provider",provider).param("id",m.id()).update();
        if(reason.equals("BOT_UNAUTHORIZED")&&Objects.equals(current.activationId(),m.activationId())&&Objects.equals(current.botId(),m.botId())){
            jdbc.sql("UPDATE notification.telegram_settings SET mode='DISABLED',activation_id=NULL,live_since=NULL,last_failure='BOT_UNAUTHORIZED',version=version+1 WHERE bot_id=:bot").param("bot",m.botId()).update();
        }
        if(Set.of("DESTINATION_REJECTED","CHAT_MIGRATED").contains(reason)){
            var bindings=m.eventId()==null?List.of(new DateBinding(m.destinationId(),m.destinationVersion(),"MANUAL")):bindings(m);
            for(var binding:bindings)jdbc.sql("UPDATE notification.telegram_destinations SET active=false,binding_version=binding_version+1,version=version+1,updated_at=:now WHERE bot_id=:bot AND chat_id=:chat AND id=:id AND binding_version=:binding")
                .param("now",sqlTime(now())).param("bot",m.botId()).param("chat",Long.parseLong(m.chatId())).param("id",binding.destinationId()).param("binding",binding.version()).update();
        }
    }
    public void release(Message claim){
        transaction();var m=get(claim.id(),true);if(m.state().equals("CLAIMED")&&Objects.equals(m.claimToken(),claim.claimToken()))state(m.id(),"QUEUED","RECHECK_REQUIRED",now().plusSeconds(60));
    }
    public void pauseForDeployment(Message claim){
        transaction();var m=get(claim.id(),true);if(m.state().equals("CLAIMED")&&Objects.equals(m.claimToken(),claim.claimToken()))state(m.id(),"PAUSED","DEPLOYMENT_DISABLED",null);
    }
    public List<Destination> destinations(Actor actor){
        transaction();return jdbc.sql("""
            SELECT d.* FROM notification.telegram_destinations d WHERE :admin OR (d.binding_type='STAFF' AND d.subject_id=:user)
              OR EXISTS(SELECT 1 FROM notification.telegram_grants g WHERE g.destination_id=d.id AND g.user_id=:user)
            ORDER BY d.label,d.id LIMIT 200
            """).param("admin",actor.admin()).param("user",actor.userId()).query(TelegramRepository::destination).list();
    }
    public List<Long> grants(Actor actor,UUID id){
        transaction();if(!actor.admin())throw denied();destination(id);
        return jdbc.sql("SELECT user_id FROM notification.telegram_grants WHERE destination_id=:id ORDER BY user_id").param("id",id).query(Long.class).list();
    }
    public Destination updateDestination(Actor actor,UUID id,long expected,String label,Long school,Long vendor,boolean active,Set<Long> grants){
        transaction();if(!actor.admin())throw denied();validateLabel(label);positive(school);positive(vendor);
        if(grants==null||grants.size()>200||grants.stream().anyMatch(i->i==null||i<=0))throw bad("Valid Operator account IDs required");
        settings(true);var d=destination(id);if(d.version()!=expected||active&&!d.active())throw conflict();
        if(d.bindingType().equals("SCHOOL")&&school!=null&&!Objects.equals(school,d.subjectId()))throw bad("Use a new invitation to change the enrolled school");
        Long effectiveSchool=d.bindingType().equals("SCHOOL")?d.subjectId():school;
        // Reactivation and mapping edits always invalidate previous queued bindings.
        jdbc.sql("UPDATE notification.telegram_destinations SET label=:label,school_id=:school,vendor_id=:vendor,active=:active,binding_version=binding_version+1,version=version+1,updated_at=:now WHERE id=:id")
            .param("label",label).param("school",effectiveSchool,Types.BIGINT).param("vendor",vendor,Types.BIGINT).param("active",active).param("now",sqlTime(now())).param("id",id).update();
        jdbc.sql("DELETE FROM notification.telegram_grants WHERE destination_id=:id").param("id",id).update();
        for(long user:grants)jdbc.sql("INSERT INTO notification.telegram_grants(destination_id,user_id) VALUES(:id,:user)").param("id",id).param("user",user).update();
        audit(actor.userId(),"EDIT_DESTINATION",id.toString());return destination(id);
    }
    public List<Message> history(Actor actor,long before){
        transaction();return jdbc.sql("SELECT m.* FROM notification.telegram_messages m WHERE (:admin OR actor_id=:actor OR (event_id IS NOT NULL AND EXISTS(SELECT 1 FROM notification.telegram_destinations d WHERE d.id=m.destination_id AND ((d.binding_type='STAFF' AND d.subject_id=:actor) OR EXISTS(SELECT 1 FROM notification.telegram_grants g WHERE g.destination_id=d.id AND g.user_id=:actor))))) AND sequence<:before ORDER BY sequence DESC LIMIT 50")
            .param("admin",actor.admin()).param("actor",actor.userId()).param("before",before<=0?Long.MAX_VALUE:before).query(TelegramRepository::message).list();
    }
    private static void validateLabel(String label){if(label==null||label.isBlank()||label.length()>120||label.indexOf('\0')>=0)throw bad("A label from 1 to 120 characters is required");}
    private static void positive(Long value){if(value!=null&&value<=0)throw bad("Positive school, vendor and account IDs required");}
    public Link issueLink(Actor actor,LinkSpec spec,String secretHash){
        return issueLink(actor,spec,secretHash,-1);
    }
    public Link issueLink(Actor actor,LinkSpec spec,String secretHash,long expectedSettingsVersion){
        transaction();if(spec==null)throw bad("Registration details required");validateLabel(spec.label());positive(spec.schoolId());positive(spec.vendorId());
        String type=spec.bindingType(),kind=spec.kind();
        if(!Set.of("GROUP","STAFF","SCHOOL","CONTACT").contains(type==null?"":type)||!Set.of("GROUP","PERSON").contains(kind==null?"":kind)
            ||kind.equals("GROUP")!=type.equals("GROUP")||Set.of("STAFF","SCHOOL").contains(type)!=(spec.subjectId()!=null)
            ||spec.subjectId()!=null&&spec.subjectId()<=0||type.equals("STAFF")&&!Set.of("OPERATIONS","OPERATOR_SUPERADMIN").contains(spec.subjectRole()==null?"":spec.subjectRole())
            ||secretHash==null||!secretHash.matches("[a-f0-9]{64}"))throw bad("Invalid registration type");
        if(!actor.admin()&&(!type.equals("STAFF")||!Objects.equals(spec.subjectId(),actor.userId())||!Objects.equals(spec.subjectRole(),actor.role())||spec.schoolId()!=null||spec.vendorId()!=null))throw denied();
        if(type.equals("SCHOOL")&&spec.schoolId()!=null&&!Objects.equals(spec.schoolId(),spec.subjectId()))throw bad("The invitation must match its enrolled school");
        LinkSpec normalized=type.equals("SCHOOL")?new LinkSpec(kind,type,spec.subjectId(),spec.subjectRole(),spec.label(),spec.subjectId(),spec.vendorId()):spec;
        var s=settings(true);if(s.botId()==null||expectedSettingsVersion>=0&&s.version()!=expectedSettingsVersion)throw conflict();
        var link=new Link(UUID.randomUUID(),s.botId(),normalized,actor.userId(),actor.role(),now().plusSeconds(1800));
        jdbc.sql("""
            INSERT INTO notification.telegram_links(id,secret_hash,bot_id,kind,binding_type,subject_id,subject_role,label,school_id,vendor_id,issued_by,issuer_role,expires_at,created_at)
            VALUES(:id,:hash,:bot,:kind,:binding,:subject,:role,:label,:school,:vendor,:issuer,:issuerRole,:expires,:now)
            """).param("id",link.id()).param("hash",secretHash).param("bot",s.botId()).param("kind",kind).param("binding",type).param("subject",spec.subjectId(),Types.BIGINT)
            .param("role",spec.subjectRole(),Types.VARCHAR).param("label",spec.label()).param("school",normalized.schoolId(),Types.BIGINT).param("vendor",spec.vendorId(),Types.BIGINT)
            .param("issuer",actor.userId()).param("issuerRole",actor.role()).param("expires",sqlTime(link.expiresAt())).param("now",sqlTime(now())).update();
        audit(actor.userId(),"ISSUE_REGISTRATION",link.id().toString());return link;
    }
    private static Link link(ResultSet r,int n)throws SQLException{
        return new Link(r.getObject("id",UUID.class),r.getLong("bot_id"),new LinkSpec(r.getString("kind"),r.getString("binding_type"),r.getObject("subject_id",Long.class),
            r.getString("subject_role"),r.getString("label"),r.getObject("school_id",Long.class),r.getObject("vendor_id",Long.class)),r.getLong("issued_by"),r.getString("issuer_role"),instant(r,"expires_at"));
    }
    public Optional<Link> link(String hash,long bot){
        transaction();return jdbc.sql("SELECT * FROM notification.telegram_links WHERE secret_hash=:hash AND bot_id=:bot AND consumed_at IS NULL AND expires_at>:now")
            .param("hash",hash).param("bot",bot).param("now",sqlTime(now())).query(TelegramRepository::link).optional();
    }
    public Optional<Settings> beginPoll(long bot,String fingerprint){
        var s=settings(true);if(!Objects.equals(s.botId(),bot)||!Objects.equals(s.fingerprint(),fingerprint)||s.pollUntil()!=null&&s.pollUntil().isAfter(now()))return Optional.empty();
        jdbc.sql("UPDATE notification.telegram_settings SET poll_token=:token,poll_until=:until WHERE singleton=1").param("token",UUID.randomUUID()).param("until",sqlTime(now().plusSeconds(180))).update();
        return Optional.of(settings());
    }
    private boolean pollCurrent(Settings poll){var s=settings(true);return Objects.equals(s.botId(),poll.botId())&&Objects.equals(s.fingerprint(),poll.fingerprint())&&Objects.equals(s.pollToken(),poll.pollToken())&&s.pollUntil()!=null&&s.pollUntil().isAfter(now());}
    private boolean duplicate(Settings poll,long update){return jdbc.sql("SELECT EXISTS(SELECT 1 FROM notification.telegram_updates WHERE bot_id=:bot AND update_id=:id)").param("bot",poll.botId()).param("id",update).query(Boolean.class).single();}
    public String recordUpdate(Settings poll,long update,String outcome){
        if(update<0||update==Long.MAX_VALUE)throw bad("Invalid update identity");
        if(!pollCurrent(poll))return "POLL_EXPIRED";
        if(duplicate(poll,update)){
            jdbc.sql("UPDATE notification.telegram_settings SET poll_offset=greatest(poll_offset,:offset) WHERE singleton=1").param("offset",update+1).update();return "DUPLICATE";
        }
        jdbc.sql("INSERT INTO notification.telegram_updates(bot_id,update_id,outcome,processed_at) VALUES(:bot,:id,:outcome,:now)")
            .param("bot",poll.botId()).param("id",update).param("outcome",outcome).param("now",sqlTime(now())).update();
        // A provider-confirmed unseen ID may begin a lower sequence after a quiet week.
        // Persist its handling and its next cursor together; a stale lease cannot change either.
        jdbc.sql("UPDATE notification.telegram_settings SET poll_offset=:offset WHERE singleton=1").param("offset",update+1).update();return outcome;
    }
    public String register(Settings poll,long update,Link link,String chat,String title,boolean authority){
        if(!pollCurrent(poll))return "POLL_EXPIRED";if(duplicate(poll,update))return recordUpdate(poll,update,"DUPLICATE");
        var stored=jdbc.sql("SELECT * FROM notification.telegram_links WHERE id=:id AND consumed_at IS NULL AND expires_at>:now FOR UPDATE").param("id",link.id()).param("now",sqlTime(now())).query(TelegramRepository::link).optional();
        if(stored.isEmpty()||!stored.get().equals(link)||!Objects.equals(poll.botId(),link.botId()))return recordUpdate(poll,update,"LINK_UNAVAILABLE");
        boolean group=link.spec().kind().equals("GROUP");
        if(chat==null||!chat.matches(group?"-[1-9][0-9]{0,18}":"[1-9][0-9]{0,18}")||title==null||title.isBlank()||title.length()>255)return recordUpdate(poll,update,"INVALID_REGISTRATION");
        long chatId;try{chatId=Long.parseLong(chat);}catch(NumberFormatException invalid){return recordUpdate(poll,update,"INVALID_REGISTRATION");}
        if(!authority)return recordUpdate(poll,update,"AUTHORITY_REVOKED");
        var spec=link.spec();
        // Replacing an enrolled person invalidates every old event/message snapshot.
        if(Set.of("STAFF","SCHOOL").contains(spec.bindingType()))jdbc.sql("UPDATE notification.telegram_destinations SET active=false,binding_version=binding_version+1,version=version+1,updated_at=:now WHERE binding_type=:binding AND subject_id=:subject AND active")
            .param("now",sqlTime(now())).param("binding",spec.bindingType()).param("subject",spec.subjectId()).update();
        var existing=jdbc.sql("SELECT id FROM notification.telegram_destinations WHERE bot_id=:bot AND chat_id=:chat AND binding_type=:binding AND coalesce(subject_id,0)=:subject")
            .param("bot",link.botId()).param("chat",chatId).param("binding",spec.bindingType()).param("subject",spec.subjectId()==null?0:spec.subjectId()).query(UUID.class).optional();
        UUID id=existing.orElseGet(UUID::randomUUID);
        if(existing.isPresent())jdbc.sql("UPDATE notification.telegram_destinations SET active=true,chat_title=:title,binding_version=binding_version+1,version=version+1,updated_at=:now WHERE id=:id")
            .param("title",title).param("now",sqlTime(now())).param("id",id).update();
        else jdbc.sql("""
            INSERT INTO notification.telegram_destinations(id,chat_id,bot_id,kind,binding_type,subject_id,label,chat_title,school_id,vendor_id,active,created_by,created_at,updated_at)
            VALUES(:id,:chat,:bot,:kind,:binding,:subject,:label,:title,:school,:vendor,true,:issuer,:now,:now)
            """).param("id",id).param("chat",chatId).param("bot",link.botId()).param("kind",spec.kind()).param("binding",spec.bindingType()).param("subject",spec.subjectId(),Types.BIGINT)
            .param("label",spec.label()).param("title",title).param("school",spec.schoolId(),Types.BIGINT).param("vendor",spec.vendorId(),Types.BIGINT).param("issuer",link.issuedBy()).param("now",sqlTime(now())).update();
        jdbc.sql("UPDATE notification.telegram_links SET consumed_at=:now,consumed_update_id=:update WHERE id=:id").param("now",sqlTime(now())).param("update",update).param("id",link.id()).update();
        audit(link.issuedBy(),"REGISTER_DESTINATION",id.toString());return recordUpdate(poll,update,"REGISTERED");
    }
    public void stop(Settings poll,long update,String chat){
        if(!pollCurrent(poll))return;if(duplicate(poll,update)){recordUpdate(poll,update,"DUPLICATE");return;}
        jdbc.sql("UPDATE notification.telegram_destinations SET active=false,binding_version=binding_version+1,version=version+1,updated_at=:now WHERE bot_id=:bot AND chat_id=:chat AND active")
            .param("now",sqlTime(now())).param("bot",poll.botId()).param("chat",Long.parseLong(chat)).update();recordUpdate(poll,update,"DESTINATION_STOPPED");
    }
    public void endPoll(Settings poll,String failure){
        transaction();jdbc.sql("UPDATE notification.telegram_settings SET poll_token=NULL,poll_until=NULL,last_failure=:failure WHERE singleton=1 AND poll_token=:token")
            .param("failure",failure,Types.VARCHAR).param("token",poll.pollToken()).update();
    }
    public String captureDate(DateAlertEvent event){
        var s=settings(true);String fingerprint=hash(JSON.writeValueAsString(event));
        var existing=jdbc.sql("SELECT fingerprint,state FROM notification.telegram_date_events WHERE event_id=:id").param("id",event.eventId()).query((r,n)->Map.entry(r.getString("fingerprint"),r.getString("state"))).optional();
        if(existing.isPresent()){if(!fingerprint.equals(existing.get().getKey()))throw conflict();return existing.get().getValue();}
        boolean old=s.mode().equals("LIVE")&&(s.liveSince()==null||event.occurredAt().isBefore(s.liveSince()));
        String mode=old?"DISABLED":s.mode(),state=mode.equals("DISABLED")?"SUPPRESSED":mode.equals("LIVE")&&event.occurredAt().plusSeconds(900).isBefore(now())?"PAUSED":"QUEUED";
        jdbc.sql("""
            INSERT INTO notification.telegram_date_events(event_id,fingerprint,order_id,school_id,category_code,step_order,step_title,step_version,old_date,new_date,actor_id,occurred_at,
              mode,activation_id,bot_id,state,next_attempt_at,reason,created_at,updated_at)
            VALUES(:id,:fingerprint,:order,:school,:category,:step,:title,:version,:old,:new,:actor,:occurred,:mode,:activation,:bot,:state,:now,:reason,:now,:now)
            """).param("id",event.eventId()).param("fingerprint",fingerprint).param("order",event.orderId()).param("school",event.schoolId()).param("category",event.categoryCode())
            .param("step",event.stepOrder()).param("title",event.stepTitle()).param("version",event.stepVersion()).param("old",event.oldDate(),Types.VARCHAR).param("new",event.newDate(),Types.VARCHAR)
            .param("actor",event.actorId()).param("occurred",sqlTime(event.occurredAt())).param("mode",mode).param("activation",mode.equals("LIVE")?s.activationId():null,Types.OTHER)
            .param("bot",s.botId(),Types.BIGINT).param("state",state).param("reason",state.equals("SUPPRESSED")?"DELIVERY_DISABLED":state.equals("PAUSED")?"SCHEDULE_MISSED":null,Types.VARCHAR).param("now",sqlTime(now())).update();return state;
    }
    private static DateClaim dateClaim(ResultSet r,int n)throws SQLException{
        return new DateClaim(new DateAlertEvent(r.getObject("event_id",UUID.class),r.getString("order_id"),r.getLong("school_id"),r.getString("category_code"),r.getInt("step_order"),r.getString("step_title"),r.getLong("step_version"),r.getString("old_date"),r.getString("new_date"),r.getLong("actor_id"),instant(r,"occurred_at")),
            r.getString("mode"),r.getObject("activation_id",UUID.class),r.getObject("bot_id",Long.class),r.getObject("claim_token",UUID.class));
    }
    public String dateState(UUID id){transaction();return jdbc.sql("SELECT state FROM notification.telegram_date_events WHERE event_id=:id").param("id",id).query(String.class).single();}
    public DateStatus dateStatus(UUID id,String order){
        transaction();var stored=jdbc.sql("SELECT * FROM notification.telegram_date_events WHERE event_id=:id AND order_id=:order").param("id",id).param("order",order)
            .query((r,n)->new DateStatus(id,order,r.getString("mode"),r.getString("state"),r.getString("reason"),List.of())).optional();
        if(stored.isEmpty()){
            boolean known=jdbc.sql("SELECT EXISTS(SELECT 1 FROM notification.order_date_alert_events WHERE event_id=:id AND order_id=:order)").param("id",id).param("order",order).query(Boolean.class).single();
            if(!known)throw missing();return new DateStatus(id,order,"NOT_RECORDED","NOT_RECORDED","NO_TELEGRAM_RECORD",List.of());
        }
        var base=stored.get();
        var messages=jdbc.sql("SELECT * FROM notification.telegram_messages WHERE event_id=:id AND order_id=:order ORDER BY sequence LIMIT 202").param("id",id).param("order",order).query(TelegramRepository::message).list();
        return new DateStatus(id,order,base.recordedMode(),base.status(),base.reason(),messages.stream().map(m->new DateMessageStatus(m.id(),bindings(m).stream().map(DateBinding::key).distinct().toList(),m.state(),m.reason(),m.attempts(),m.updatedAt())).toList());
    }
    public DateAlertEvent dateEvent(UUID id){transaction();return jdbc.sql("SELECT * FROM notification.telegram_date_events WHERE event_id=:id").param("id",id).query(TelegramRepository::dateClaim).single().event();}
    public Optional<DateClaim> claimDate(){
        transaction();jdbc.sql("UPDATE notification.telegram_date_events SET state='QUEUED',claim_token=NULL,claim_until=NULL WHERE state='CLAIMED' AND claim_until<=:now").param("now",sqlTime(now())).update();
        var row=jdbc.sql("SELECT * FROM notification.telegram_date_events WHERE state='QUEUED' AND next_attempt_at<=:now ORDER BY created_at,event_id LIMIT 1 FOR UPDATE SKIP LOCKED").param("now",sqlTime(now())).query(TelegramRepository::dateClaim).optional();
        if(row.isEmpty())return Optional.empty();var candidate=row.get();UUID token=UUID.randomUUID();
        jdbc.sql("UPDATE notification.telegram_date_events SET state='CLAIMED',claim_token=:token,claim_until=:until,updated_at=:now WHERE event_id=:id")
            .param("token",token).param("until",sqlTime(now().plusSeconds(30))).param("now",sqlTime(now())).param("id",candidate.event().eventId()).update();
        return Optional.of(new DateClaim(candidate.event(),candidate.mode(),candidate.activationId(),candidate.botId(),token));
    }
    private boolean current(DateClaim claim){
        return jdbc.sql("SELECT event_id FROM notification.telegram_date_events WHERE event_id=:id AND state='CLAIMED' AND claim_token=:token AND claim_until>:now FOR UPDATE")
            .param("id",claim.event().eventId()).param("token",claim.token()).param("now",sqlTime(now())).query(UUID.class).optional().isPresent();
    }
    private void dateState(DateClaim claim,String state,String reason){
        jdbc.sql("UPDATE notification.telegram_date_events SET state=:state,reason=:reason,claim_token=NULL,claim_until=NULL,updated_at=:now WHERE event_id=:id AND claim_token=:token")
            .param("state",state).param("reason",reason,Types.VARCHAR).param("now",sqlTime(now())).param("id",claim.event().eventId()).param("token",claim.token()).update();
    }
    public void releaseDate(DateClaim claim){
        transaction();jdbc.sql("UPDATE notification.telegram_date_events SET state='QUEUED',claim_token=NULL,claim_until=NULL,next_attempt_at=:next,reason='POLICY_RECHECK_REQUIRED',updated_at=:now WHERE event_id=:id AND state='CLAIMED' AND claim_token=:token")
            .param("next",sqlTime(now().plusSeconds(60))).param("now",sqlTime(now())).param("id",claim.event().eventId()).param("token",claim.token()).update();
    }
    public boolean dateAdmitted(DateClaim claim){
        var s=settings(true);if(!current(claim))return false;
        if(claim.mode().equals("DRY_RUN"))return true;
        if(claim.event().occurredAt().plusSeconds(900).isBefore(now())){dateState(claim,"PAUSED","SCHEDULE_MISSED");return false;}
        if(claim.mode().equals("LIVE")&&s.mode().equals("LIVE")&&Objects.equals(claim.activationId(),s.activationId())&&Objects.equals(claim.botId(),s.botId()))return true;
        dateState(claim,"PAUSED","ACTIVATION_CHANGED");return false;
    }
    public static Set<String> eligibleKeys(DateAlertPolicy policy){
        if(policy==null||!"ACTIVE".equals(policy.disposition())||policy.recipients()==null)return Set.of();Set<String> keys=new HashSet<>();
        for(var r:policy.recipients()){
            if(r==null||!r.identityEligible())continue;
            if("SCHOOL".equals(r.role())&&r.userId()==null&&"SCHOOL".equals(r.key()))keys.add(r.key());
            else if(r.userId()!=null&&r.userId()>0&&Set.of("OPERATOR","OPERATOR_SUPERADMIN").contains(r.role())&&(r.role()+":"+r.userId()).equals(r.key()))keys.add(r.key());
        }return Set.copyOf(keys);
    }
    public int prepareDate(DateClaim claim,DateAlertPolicy policy){
        if(!dateAdmitted(claim))return 0;var event=claim.event();
        if(policy==null||!event.eventId().equals(policy.eventId())||!event.orderId().equals(policy.orderId())||event.schoolId()!=policy.schoolId())throw bad("Date policy scope mismatch");
        if(!"ACTIVE".equals(policy.disposition())){dateState(claim,"SUPPRESSED","ORDER_NO_LONGER_ELIGIBLE");return 0;}
        var eligible=eligibleKeys(policy);Map<String,List<DateBinding>> targets=new LinkedHashMap<>();Map<String,Destination> primary=new HashMap<>();
        for(var r:policy.recipients())if(eligible.contains(r.key())){
            String type=r.role().equals("SCHOOL")?"SCHOOL":"STAFF";long subject=r.role().equals("SCHOOL")?event.schoolId():r.userId();
            var destination=jdbc.sql("SELECT * FROM notification.telegram_destinations WHERE active AND kind='PERSON' AND bot_id=:bot AND binding_type=:type AND subject_id=:subject AND updated_at<=:event")
                .param("bot",claim.botId(),Types.BIGINT).param("type",type).param("subject",subject).param("event",sqlTime(event.occurredAt())).query(TelegramRepository::destination).optional();
            if(destination.isPresent()){var d=destination.get();targets.computeIfAbsent(d.chatId(),ignored->new ArrayList<>()).add(new DateBinding(d.id(),d.bindingVersion(),r.key()));primary.putIfAbsent(d.chatId(),d);}
        }
        String text="Order "+brief(policy.orderNumber())+" for "+brief(policy.schoolName())+"\nCompletion date at "+brief(event.stepTitle())+" changed from "+dateText(event.oldDate())+" to "+dateText(event.newDate())+".\nUpdated by "+brief(policy.actorName())+". Please review the order plan.";
        for(var entry:targets.entrySet()){
            var d=primary.get(entry.getKey());String bindings=JSON.writeValueAsString(entry.getValue());UUID key=UUID.nameUUIDFromBytes((event.eventId()+":"+entry.getKey()).getBytes(StandardCharsets.UTF_8));
            jdbc.sql("""
                INSERT INTO notification.telegram_messages(id,actor_id,actor_role,request_id,fingerprint,destination_id,chat_id,destination_version,bot_id,text,due_at,state,mode,activation_id,event_id,order_id,bindings,next_attempt_at,created_at,updated_at)
                VALUES(:id,:actor,'SYSTEM',:key,:fingerprint,:destination,:chat,:version,:bot,:text,:due,'QUEUED',:mode,:activation,:event,:order,CAST(:bindings AS jsonb),:now,:now,:now)
                ON CONFLICT(event_id,chat_id) WHERE event_id IS NOT NULL DO NOTHING
                """).param("id",UUID.randomUUID()).param("actor",event.actorId()).param("key",key).param("fingerprint",hash(event.eventId()+":"+bindings)).param("destination",d.id()).param("chat",Long.parseLong(d.chatId()))
                .param("version",d.bindingVersion()).param("bot",d.botId()).param("text",text).param("due",sqlTime(event.occurredAt())).param("now",sqlTime(now())).param("mode",claim.mode()).param("activation",claim.activationId(),Types.OTHER)
                .param("event",event.eventId()).param("order",event.orderId()).param("bindings",bindings).update();
        }
        dateState(claim,targets.isEmpty()?"SUPPRESSED":"PREPARED",targets.isEmpty()?"NO_ENROLLED_RECIPIENTS":null);return targets.size();
    }
    private static String brief(String value){if(value==null||value.isBlank())return "Not specified";String text=value.replaceAll("[\\p{Cntrl}]"," ");return text.length()>200?text.substring(0,200):text;}
    private static String dateText(String value){return value==null?"Not set":value;}
    private static List<DateBinding> bindings(Message message){
        var array=JSON.readTree(message.bindings());if(!array.isArray()||array.size()>402)throw new IllegalStateException("Invalid fixed Telegram bindings");List<DateBinding> result=new ArrayList<>();
        for(var node:array)result.add(new DateBinding(UUID.fromString(node.path("destinationId").asText()),node.path("version").asLong(-1),node.path("key").asText()));return List.copyOf(result);
    }
    private Optional<Destination> eligibleDateTarget(Message m,Set<String> eligible){
        if(eligible==null)return Optional.empty();
        for(var b:bindings(m))if(eligible.contains(b.key())){
            var d=destination(b.destinationId());if(d.active()&&d.botId()==m.botId()&&d.chatId().equals(m.chatId())&&d.bindingVersion()==b.version())return Optional.of(d);
        }return Optional.empty();
    }
}
