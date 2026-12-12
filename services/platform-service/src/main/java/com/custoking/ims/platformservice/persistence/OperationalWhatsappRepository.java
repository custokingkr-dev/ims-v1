package com.custoking.ims.platformservice.persistence;

import com.custoking.ims.platformservice.application.whatsapp.OperationalWhatsapp.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.*;
import java.util.*;

/** Short runtime-role transactions only. Callers explicitly apply machine RLS bypass after admission. */
@Repository
public class OperationalWhatsappRepository {
    private static final String P="notification.order_date_alert_";
    private static final ZoneId CALENDAR=ZoneId.of("Asia/Kolkata");
    private final JdbcClient jdbc;
    private final ObjectMapper json;
    private final Clock clock;
    @Autowired public OperationalWhatsappRepository(JdbcClient jdbc,ObjectMapper json) {this(jdbc,json,Clock.systemUTC());}
    public OperationalWhatsappRepository(JdbcClient jdbc,ObjectMapper json,Clock clock) {this.jdbc=jdbc;this.json=json;this.clock=clock;}
    private OffsetDateTime now() {return clock.instant().atOffset(ZoneOffset.UTC);}
    private static void transaction() {
        if(!TransactionSynchronizationManager.isActualTransactionActive()) throw new IllegalStateException("Operational alert transaction required");
    }
    public SettingsState settings() {return settings(false);}
    private SettingsState settings(boolean lock) {
        transaction();
        return jdbc.sql("SELECT * FROM "+P+"settings WHERE singleton=1"+(lock?" FOR UPDATE":""))
                .query((rs,n)->new SettingsState(Mode.valueOf(rs.getString("mode")),rs.getInt("daily_limit"),rs.getLong("monthly_budget_units"),rs.getLong("version"),
                        instant(rs.getObject("live_since",OffsetDateTime.class)),rs.getObject("activation_id",UUID.class),rs.getString("last_provider_failure"))).single();
    }
    public SettingsState changeSettings(Mode mode,int daily,long budget,Long expectedVersion,long actor) {
        SettingsState before=settings(true);
        if(expectedVersion==null) throw new ResponseStatusException(HttpStatus.PRECONDITION_REQUIRED,"Read settings and supply expectedVersion");
        if(expectedVersion!=before.version()) throw new ResponseStatusException(HttpStatus.CONFLICT,"Settings changed; reread before saving");
        if(mode==null || daily<1 || daily>10000 || budget<1 || budget>100000000 || actor<=0)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Positive bounded spending limits are required");
        Instant activation=mode==Mode.LIVE?(before.mode()==Mode.LIVE?before.liveSince():clock.instant()):null;
        UUID activationId=mode==Mode.LIVE?(before.mode()==Mode.LIVE?before.activationId():UUID.randomUUID()):null;
        jdbc.sql("UPDATE "+P+"settings SET mode=:mode,daily_limit=:daily,monthly_budget_units=:budget,version=version+1,live_since=:live,activation_id=:activation,last_provider_failure=:failure WHERE singleton=1")
                .param("mode",mode.name()).param("daily",daily).param("budget",budget).param("live",activation==null?null:activation.atOffset(ZoneOffset.UTC)).param("activation",activationId)
                .param("failure",mode==Mode.LIVE?null:before.lastProviderFailure()).update();
        jdbc.sql("INSERT INTO "+P+"settings_audit(actor_id,previous_mode,mode,daily_limit,monthly_budget_units,version,changed_at) VALUES(:actor,:old,:mode,:daily,:budget,:version,:now)")
                .param("actor",actor).param("old",before.mode().name()).param("mode",mode.name()).param("daily",daily).param("budget",budget).param("version",before.version()+1).param("now",now()).update();
        return settings();
    }
    public Enqueued enqueue(DateAlertEvent event) {
        SettingsState current=settings(true);
        String payload=json.writeValueAsString(event),hash=hash(payload);
        Mode admitted=current.mode();
        if(admitted==Mode.LIVE && event.occurredAt().isBefore(current.liveSince())) admitted=Mode.DISABLED;
        String state=event.occurredAt().isBefore(clock.instant().minus(Duration.ofHours(24)))?"EXPIRED":admitted==Mode.DISABLED?"DISABLED":"QUEUED";
        jdbc.sql("INSERT INTO "+P+"events(event_id,order_id,school_id,payload,payload_hash,occurred_at,admitted_mode,live_since,activation_id,state,next_attempt_at,updated_at) "
                +"VALUES(:id,:order,:school,CAST(:payload AS jsonb),:hash,:at,:mode,:live,:activation,:state,:now,:now) ON CONFLICT(event_id) DO NOTHING")
                .param("id",event.eventId()).param("order",event.orderId()).param("school",event.schoolId()).param("payload",payload).param("hash",hash)
                .param("at",event.occurredAt().atOffset(ZoneOffset.UTC)).param("mode",admitted.name()).param("live",current.liveSince()==null?null:current.liveSince().atOffset(ZoneOffset.UTC))
                .param("activation",current.activationId())
                .param("state",state).param("now",now()).update();
        var saved=jdbc.sql("SELECT payload_hash,state FROM "+P+"events WHERE event_id=:id").param("id",event.eventId()).query().singleRow();
        if(!hash.equals(saved.get("payload_hash"))) throw new ResponseStatusException(HttpStatus.CONFLICT,"Event already exists with different facts");
        return new Enqueued(event.eventId(),(String)saved.get("state"));
    }
    public Optional<EventClaim> claim() {
        transaction();
        // An abandoned request is uncertain even when it died before the socket write. Never repeat it automatically.
        var abandoned=jdbc.sql("SELECT event_id FROM "+P+"events e WHERE claim_until<:now AND EXISTS(SELECT 1 FROM "+P+"attempts a "
                +"WHERE a.event_id=e.event_id AND a.state='SUBMITTING') ORDER BY occurred_at LIMIT 10 FOR UPDATE SKIP LOCKED")
                .param("now",now()).query(UUID.class).list();
        for(UUID event:abandoned) {
            var attempts=jdbc.sql("SELECT attempt_id FROM "+P+"attempts WHERE event_id=:id AND state='SUBMITTING'").param("id",event).query(UUID.class).list();
            for(UUID attempt:attempts) complete(attempt,new Outcome("UNKNOWN",null,"WORKER_LOST"));
            jdbc.sql("UPDATE "+P+"events SET claim_token=NULL,claim_until=NULL WHERE event_id=:id").param("id",event).update();
        }
        jdbc.sql("UPDATE "+P+"recipients r SET state='EXPIRED',reason='EVENT_EXPIRED',updated_at=:now FROM "+P+"events e "
                +"WHERE r.event_id=e.event_id AND e.occurred_at<=:cutoff AND r.state IN ('QUEUED','BLOCKED')")
                .param("now",now()).param("cutoff",now().minusHours(24)).update();
        jdbc.sql("UPDATE "+P+"events SET state='EXPIRED',reason='EVENT_EXPIRED',claim_token=NULL,claim_until=NULL,updated_at=:now "
                +"WHERE occurred_at<=:cutoff AND state IN ('QUEUED','BLOCKED')")
                .param("now",now()).param("cutoff",now().minusHours(24)).update();
        UUID token=UUID.randomUUID();
        return jdbc.sql("WITH due AS (SELECT candidate.event_id FROM "+P+"events candidate WHERE candidate.state='QUEUED' AND candidate.next_attempt_at<=:now "
                +"AND (candidate.claim_until IS NULL OR candidate.claim_until<:now) AND NOT EXISTS (SELECT 1 FROM "+P+"events prior WHERE prior.order_id=candidate.order_id "
                +"AND prior.event_sequence<candidate.event_sequence AND prior.state IN ('QUEUED','SUBMITTING')) "
                +"ORDER BY candidate.event_sequence LIMIT 1 FOR UPDATE OF candidate SKIP LOCKED) "
                +"UPDATE "+P+"events e SET claim_token=:token,claim_until=:until FROM due WHERE e.event_id=due.event_id RETURNING e.*")
                .param("now",now()).param("until",now().plusSeconds(90)).param("token",token)
                .query((rs,n)->new EventClaim(json.readValue(rs.getString("payload"),DateAlertEvent.class),Mode.valueOf(rs.getString("admitted_mode")),token)).optional();
    }
    private record EventRow(String state,Mode admitted,UUID activation,boolean prepared,boolean due) { }
    private Optional<EventRow> locked(EventClaim claim) {
        transaction();
        return jdbc.sql("SELECT * FROM "+P+"events WHERE event_id=:id AND claim_token=:token AND claim_until>=:now FOR UPDATE")
                .param("id",claim.event().eventId()).param("token",claim.token()).param("now",now())
                .query((rs,n)->new EventRow(rs.getString("state"),Mode.valueOf(rs.getString("admitted_mode")),rs.getObject("activation_id",UUID.class),
                        rs.getBoolean("recipients_prepared"),!rs.getObject("next_attempt_at",OffsetDateTime.class).toInstant().isAfter(clock.instant()))).optional();
    }
    public boolean enforceAdmission(EventClaim claim) {
        if(claim.mode()!=Mode.LIVE) return true;
        SettingsState current=settings(true);var saved=locked(claim);if(saved.isEmpty()) return false;
        if(current.mode()==Mode.LIVE && Objects.equals(current.activationId(),saved.get().activation())) return true;
        UUID id=claim.event().eventId();pending(id,"DISABLED","MODE_CHANGED");
        jdbc.sql("UPDATE "+P+"events SET state='DISABLED',reason='MODE_CHANGED',updated_at=:now WHERE event_id=:id").param("now",now()).param("id",id).update();
        aggregate(id);return false;
    }
    /** Locks settings before events, just like a reservation. Only the episode which produced the error may pause. */
    public void pauseForProviderFailure(UUID event) {
        SettingsState current=settings(true);
        UUID activation=jdbc.sql("SELECT activation_id FROM "+P+"events WHERE event_id=:id").param("id",event).query(UUID.class).optional().orElse(null);
        if(current.mode()!=Mode.LIVE || activation==null || !Objects.equals(current.activationId(),activation)) return;
        jdbc.sql("UPDATE "+P+"settings SET mode='DISABLED',live_since=NULL,activation_id=NULL,version=version+1,last_provider_failure='PROVIDER_CONFIGURATION_REJECTED' WHERE singleton=1").update();
        jdbc.sql("INSERT INTO "+P+"settings_audit(actor_id,previous_mode,mode,daily_limit,monthly_budget_units,version,changed_at,change_source,reason) "
                +"VALUES(0,'LIVE','DISABLED',:daily,:budget,:version,:now,'SYSTEM','PROVIDER_CONFIGURATION_REJECTED')")
                .param("daily",current.dailyLimit()).param("budget",current.monthlyBudgetUnits()).param("version",current.version()+1).param("now",now()).update();
    }
    public void prepare(EventClaim claim,DateAlertPolicy policy) {
        var saved=locked(claim);if(saved.isEmpty()) return;
        validatePolicy(claim.event(),policy);
        if("SUPPRESSED".equals(policy.disposition())) {suppress(claim.event().eventId(),"ORDER_CLOSED");return;}
        if(saved.get().prepared()) return;
        for(Recipient recipient:policy.recipients()) {
            boolean eligible=eligible(recipient);
            String state=!eligible?"BLOCKED":saved.get().admitted()==Mode.DRY_RUN?"DRY_RUN":"QUEUED";
            jdbc.sql("INSERT INTO "+P+"recipients(event_id,recipient_key,recipient_role,user_id,phone,contact_version,state,reason,updated_at) VALUES(:event,:key,:role,:user,:phone,:version,:state,:reason,:now)")
                    .param("event",claim.event().eventId()).param("key",recipient.key()).param("role",recipient.role()).param("user",recipient.userId())
                    .param("phone",canonical(recipient.phone())).param("version",recipient.contactVersion()).param("state",state)
                    .param("reason",eligible?(state.equals("DRY_RUN")?"DRY_RUN":null):safeReason(recipient.reason(),"INELIGIBLE")).param("now",now()).update();
        }
        jdbc.sql("UPDATE "+P+"events SET recipients_prepared=true,updated_at=:now WHERE event_id=:id").param("now",now()).param("id",claim.event().eventId()).update();
        aggregate(claim.event().eventId());
    }
    private record Bound(String key,String role,Long userId,String phone,long version,String state) { }
    private List<Bound> bound(UUID event) {
        return jdbc.sql("SELECT * FROM "+P+"recipients WHERE event_id=:id ORDER BY recipient_key").param("id",event)
                .query((rs,n)->new Bound(rs.getString("recipient_key"),rs.getString("recipient_role"),rs.getObject("user_id",Long.class),rs.getString("phone"),rs.getLong("contact_version"),rs.getString("state"))).list();
    }
    public Optional<Attempt> reserve(EventClaim claim,String key,DateAlertPolicy policy,long fee,String account,String sender) {
        SettingsState current=settings(true); // One global lock serializes the cap checks and activation changes.
        var saved=locked(claim);if(saved.isEmpty() || !saved.get().due()) return Optional.empty();
        validatePolicy(claim.event(),policy);
        UUID event=claim.event().eventId();
        if("SUPPRESSED".equals(policy.disposition())) {suppress(event,"ORDER_CLOSED");return Optional.empty();}
        if(current.mode()!=Mode.LIVE || saved.get().admitted()!=Mode.LIVE || !Objects.equals(current.activationId(),saved.get().activation())) {
            pending(event,"DISABLED","MODE_CHANGED");aggregate(event);return Optional.empty();
        }
        if(fee<=0 || fee>100000000 || account==null || !account.matches("[0-9]{1,40}") || sender==null || !sender.matches("[0-9]{1,40}"))
            throw new IllegalArgumentException("Invalid provider reservation configuration");
        List<Bound> bindings=bound(event);
        Bound selected=bindings.stream().filter(b->b.key().equals(key) && "QUEUED".equals(b.state())).findFirst().orElse(null);
        if(selected==null || selected.phone()==null) return Optional.empty();
        List<Bound> group=bindings.stream().filter(b->Objects.equals(b.phone(),selected.phone()) && "QUEUED".equals(b.state())).toList();
        int eligible=0;
        for(Bound binding:group) {
            Recipient fresh=policy.recipients().stream().filter(r->r.key().equals(binding.key())).findFirst().orElse(null);
            if(fresh!=null && eligible(fresh) && binding.phone().equals(fresh.phone()) && binding.version()==fresh.contactVersion()
                    && binding.role().equals(fresh.role()) && Objects.equals(binding.userId(),fresh.userId())) eligible++;
            else jdbc.sql("UPDATE "+P+"recipients SET state='SUPPRESSED',reason='CONTACT_OR_ELIGIBILITY_CHANGED',updated_at=:now WHERE event_id=:id AND recipient_key=:key")
                    .param("now",now()).param("id",event).param("key",binding.key()).update();
        }
        if(eligible==0) {aggregate(event);return Optional.empty();}
        var previous=jdbc.sql("SELECT state,attempt_number FROM "+P+"attempts WHERE event_id=:id AND phone=:phone ORDER BY attempt_number DESC LIMIT 1")
                .param("id",event).param("phone",selected.phone()).query().listOfRows();
        int number=previous.isEmpty()?1:((Number)previous.getFirst().get("attempt_number")).intValue()+1;
        if(!previous.isEmpty() && !"REJECTED".equals(previous.getFirst().get("state")) || number>5) return Optional.empty();
        Usage usage=usage();
        String limit=usage.attempts()>=current.dailyLimit()?"DAILY_LIMIT":usage.reservedUnits()+fee>current.monthlyBudgetUnits()?"MONTHLY_BUDGET":null;
        if(limit!=null) {pending(event,"BLOCKED",limit);aggregate(event);return Optional.empty();}
        LocalDate day=clock.instant().atZone(CALENDAR).toLocalDate(),month=day.withDayOfMonth(1);
        jdbc.sql("INSERT INTO "+P+"usage(period_kind,period_start,attempts) VALUES('DAY',:day,1) ON CONFLICT(period_kind,period_start) DO UPDATE SET attempts=order_date_alert_usage.attempts+1")
                .param("day",day).update();
        jdbc.sql("INSERT INTO "+P+"usage(period_kind,period_start,reserved_units) VALUES('MONTH',:month,:fee) ON CONFLICT(period_kind,period_start) DO UPDATE SET reserved_units=order_date_alert_usage.reserved_units+:fee")
                .param("month",month).param("fee",fee).update();
        UUID id=UUID.randomUUID();
        jdbc.sql("INSERT INTO "+P+"attempts(attempt_id,event_id,phone,attempt_number,fee_units,budget_month,account_id,sender_id,state,started_at,updated_at) "
                +"VALUES(:id,:event,:phone,:number,:fee,:month,:account,:sender,'SUBMITTING',:now,:now)")
                .param("id",id).param("event",event).param("phone",selected.phone()).param("number",number).param("fee",fee).param("month",month)
                .param("account",account).param("sender",sender).param("now",now()).update();
        recipientsForPhone(event,selected.phone(),"SUBMITTING",null);aggregate(event);
        jdbc.sql("UPDATE "+P+"events SET claim_until=:until WHERE event_id=:id AND claim_token=:token")
                .param("until",now().plusSeconds(30)).param("id",event).param("token",claim.token()).update();
        return Optional.of(new Attempt(id,event,selected.phone(),number,fee,account,sender));
    }
    public Optional<String> nextQueued(EventClaim claim) {
        var event=locked(claim);if(event.isEmpty() || !event.get().due()) return Optional.empty();
        return bound(claim.event().eventId()).stream().filter(r->"QUEUED".equals(r.state())).map(Bound::key).findFirst();
    }
    public void block(EventClaim claim,String reason) {
        if(locked(claim).isEmpty()) return;
        pending(claim.event().eventId(),"BLOCKED",safeReason(reason,"PROVIDER_NOT_READY"));
        jdbc.sql("UPDATE "+P+"events SET state='BLOCKED',reason=:reason,updated_at=:now WHERE event_id=:id")
                .param("reason",safeReason(reason,"PROVIDER_NOT_READY")).param("now",now()).param("id",claim.event().eventId()).update();
        aggregate(claim.event().eventId());
    }
    public void release(EventClaim claim) {
        transaction();jdbc.sql("UPDATE "+P+"events e SET claim_token=NULL,claim_until=NULL,policy_failures=0 WHERE event_id=:id AND claim_token=:token "
                +"AND NOT EXISTS(SELECT 1 FROM "+P+"attempts a WHERE a.event_id=e.event_id AND a.state='SUBMITTING')")
                .param("id",claim.event().eventId()).param("token",claim.token()).update();
    }
    public void defer(EventClaim claim) {
        if(locked(claim).isEmpty()) return;
        int failures=jdbc.sql("UPDATE "+P+"events SET policy_failures=policy_failures+1,claim_token=NULL,claim_until=NULL,reason='POLICY_UNAVAILABLE', "
                +"next_attempt_at=:now+make_interval(secs=>LEAST(900,CAST(power(2,LEAST(policy_failures,8)) AS integer)*30)),updated_at=:now "
                +"WHERE event_id=:id RETURNING policy_failures").param("now",now()).param("id",claim.event().eventId()).query(Integer.class).single();
        if(failures>=48) {
            pending(claim.event().eventId(),"BLOCKED","POLICY_RETRY_LIMIT");
            jdbc.sql("UPDATE "+P+"events SET state='BLOCKED',reason='POLICY_RETRY_LIMIT' WHERE event_id=:id").param("id",claim.event().eventId()).update();
        }
    }
    public Usage usage() {
        transaction();LocalDate day=clock.instant().atZone(CALENDAR).toLocalDate();
        int daily=jdbc.sql("SELECT attempts FROM "+P+"usage WHERE period_kind='DAY' AND period_start=:date").param("date",day).query(Integer.class).optional().orElse(0);
        long month=jdbc.sql("SELECT reserved_units FROM "+P+"usage WHERE period_kind='MONTH' AND period_start=:date").param("date",day.withDayOfMonth(1)).query(Long.class).optional().orElse(0L);
        return new Usage(daily,month);
    }
    private record StoredAttempt(UUID event,String phone,int number,long fee,LocalDate month,String account,String sender,String state,String providerId) { }
    private Optional<StoredAttempt> attempt(UUID id) {
        transaction();
        var event=jdbc.sql("SELECT event_id FROM "+P+"attempts WHERE attempt_id=:id").param("id",id).query(UUID.class).optional();
        if(event.isEmpty()) return Optional.empty();
        jdbc.sql("SELECT event_id FROM "+P+"events WHERE event_id=:id FOR UPDATE").param("id",event.get()).query(UUID.class).single();
        return jdbc.sql("SELECT * FROM "+P+"attempts WHERE attempt_id=:id FOR UPDATE").param("id",id)
                .query((rs,n)->new StoredAttempt(rs.getObject("event_id",UUID.class),rs.getString("phone"),rs.getInt("attempt_number"),rs.getLong("fee_units"),
                        rs.getObject("budget_month",LocalDate.class),rs.getString("account_id"),rs.getString("sender_id"),rs.getString("state"),rs.getString("provider_id"))).optional();
    }
    public void complete(UUID id,Outcome outcome) {
        var stored=attempt(id);if(stored.isEmpty()) return;
        StoredAttempt a=stored.get();
        boolean knownLateAcceptance="UNKNOWN".equals(a.state()) && "ACCEPTED".equals(outcome.kind()) && providerId(outcome.providerId())
                && (a.providerId()==null || a.providerId().equals(outcome.providerId()));
        if(!"SUBMITTING".equals(a.state()) && !knownLateAcceptance) return;
        boolean accepted="ACCEPTED".equals(outcome.kind()) && providerId(outcome.providerId());
        boolean rejected="RATE_LIMIT".equals(outcome.kind()) || "REJECTED".equals(outcome.kind());
        String state=accepted?"ACCEPTED":rejected?"REJECTED":"UNKNOWN";
        String reason=safeReason(outcome.reason(),state);
        jdbc.sql("UPDATE "+P+"attempts SET state=:state,provider_id=:provider,reason=:reason,fee_released=:released,updated_at=:now WHERE attempt_id=:id")
                .param("state",state).param("provider",accepted?outcome.providerId():null).param("reason",reason).param("released",rejected).param("now",now()).param("id",id).update();
        if(rejected) jdbc.sql("UPDATE "+P+"usage SET reserved_units=reserved_units-:fee WHERE period_kind='MONTH' AND period_start=:month")
                .param("fee",a.fee()).param("month",a.month()).update();
        boolean retry="RATE_LIMIT".equals(outcome.kind()) && a.number()<5;
        recipientsForPhone(a.event(),a.phone(),retry?"QUEUED":rejected?"BLOCKED":state,reason);
        if(retry) jdbc.sql("UPDATE "+P+"events SET next_attempt_at=:next WHERE event_id=:id")
                .param("next",now().plusSeconds(30L*(1L<<a.number()))).param("id",a.event()).update();
        aggregate(a.event());
    }
    public boolean receipt(UUID id,String provider,String account,String sender,String recipient,String status,Instant at) {
        var stored=attempt(id);if(stored.isEmpty()) return false;StoredAttempt a=stored.get();
        if(!providerId(provider) || !a.account().equals(account) || !a.sender().equals(sender) || !a.phone().substring(1).equals(recipient)
                || a.providerId()!=null && !a.providerId().equals(provider) || "REJECTED".equals(a.state())) return false;
        boolean duplicate=jdbc.sql("SELECT EXISTS(SELECT 1 FROM "+P+"attempts WHERE provider_id=:provider AND attempt_id<>:id)")
                .param("provider",provider).param("id",id).query(Boolean.class).single();if(duplicate) return false;
        String incoming=switch(status) {case "sent"->"ACCEPTED";case "delivered"->"DELIVERED";case "read"->"READ";case "failed"->"DELIVERY_FAILED";default->null;};
        if(incoming==null) return false;
        String next=rank(a.state())>rank(incoming) || "DELIVERY_FAILED".equals(a.state()) && "ACCEPTED".equals(incoming)?a.state():incoming;
        jdbc.sql("UPDATE "+P+"attempts SET provider_id=:provider,provider_at=CASE WHEN state<>:state OR provider_at IS NULL THEN :at ELSE provider_at END, "
                +"state=:state,reason=:reason,updated_at=:now WHERE attempt_id=:id")
                .param("provider",provider).param("at",at.atOffset(ZoneOffset.UTC)).param("state",next).param("reason","DELIVERY_FAILED".equals(next)?"PROVIDER_DELIVERY_FAILED":null).param("now",now()).param("id",id).update();
        recipientsForPhone(a.event(),a.phone(),next,"DELIVERY_FAILED".equals(next)?"PROVIDER_DELIVERY_FAILED":null);aggregate(a.event());return true;
    }
    public boolean receiptAndPause(UUID id,String provider,String account,String sender,String recipient,String status,Instant at,boolean configurationFailure) {
        if(configurationFailure) settings(true);
        boolean matched=receipt(id,provider,account,sender,recipient,status,at);
        if(matched && configurationFailure) {
            var current=attempt(id);
            if(current.isPresent() && "DELIVERY_FAILED".equals(current.get().state())) pauseForProviderFailure(current.get().event());
        }
        return matched;
    }
    /** A mixed batch must establish this order before an earlier non-error receipt locks an event. */
    public void lockSettingsForProviderReports() {settings(true);}
    private record StatusHead(String order,Mode recordedMode,String state) { }
    public EventStatus status(UUID event) {
        transaction();StatusHead head=jdbc.sql("SELECT order_id,admitted_mode,state FROM "+P+"events WHERE event_id=:id").param("id",event)
                .query((rs,n)->new StatusHead(rs.getString(1),Mode.valueOf(rs.getString(2)),rs.getString(3))).optional()
                .orElseThrow(()->new ResponseStatusException(HttpStatus.NOT_FOUND,"Date alert not found"));
        var recipients=jdbc.sql("SELECT r.*,(SELECT count(*) FROM "+P+"attempts a WHERE a.event_id=r.event_id AND a.phone=r.phone) AS attempts "
                +"FROM "+P+"recipients r WHERE event_id=:id ORDER BY recipient_key").param("id",event)
                .query((rs,n)->new RecipientStatus(rs.getString("recipient_key"),rs.getString("recipient_role"),rs.getString("state"),mask(rs.getString("phone")),
                        rs.getString("reason"),rs.getInt("attempts"),rs.getObject("updated_at",OffsetDateTime.class).toInstant())).list();
        return new EventStatus(event,head.order(),head.recordedMode(),head.state(),recipients);
    }
    public DateAlertEvent event(UUID id,String order) {
        transaction();
        return jdbc.sql("SELECT payload FROM "+P+"events WHERE event_id=:id AND order_id=:order").param("id",id).param("order",order)
                .query((rs,n)->json.readValue(rs.getString(1),DateAlertEvent.class)).optional()
                .orElseThrow(()->new ResponseStatusException(HttpStatus.NOT_FOUND,"Date alert not found"));
    }
    private record RetryGate(Mode admitted,UUID activation,Instant occurred,Instant lease,boolean prepared) { }
    /** Repeated inside the final retry transaction after the peer check. No mode/history promotion is possible. */
    public DateAlertEvent retryable(UUID id,String order) {
        SettingsState current=settings(true);
        RetryGate row=jdbc.sql("SELECT * FROM "+P+"events WHERE event_id=:id AND order_id=:order FOR UPDATE").param("id",id).param("order",order)
                .query((rs,n)->new RetryGate(Mode.valueOf(rs.getString("admitted_mode")),rs.getObject("activation_id",UUID.class),
                        instant(rs.getObject("occurred_at",OffsetDateTime.class)),instant(rs.getObject("claim_until",OffsetDateTime.class)),rs.getBoolean("recipients_prepared")))
                .optional().orElseThrow(()->new ResponseStatusException(HttpStatus.NOT_FOUND,"Date alert not found"));
        if(current.mode()!=Mode.LIVE || row.admitted()!=Mode.LIVE || row.activation()==null || !Objects.equals(current.activationId(),row.activation())
                || !row.occurred().isAfter(clock.instant().minus(Duration.ofHours(24))))
            throw new ResponseStatusException(HttpStatus.CONFLICT,"This event cannot acquire live sending or be retried after expiry");
        if(row.lease()!=null && row.lease().isAfter(clock.instant())) throw new ResponseStatusException(HttpStatus.CONFLICT,"Alert is processing; reread its status");
        List<Bound> recipients=bound(id);
        if(row.prepared() && recipients.stream().noneMatch(r->Set.of("BLOCKED","SUPPRESSED").contains(r.state())))
            throw new ResponseStatusException(HttpStatus.CONFLICT,"No unsubmitted blocked recipients can be retried");
        if(jdbc.sql("SELECT EXISTS(SELECT 1 FROM "+P+"attempts WHERE event_id=:id AND state='SUBMITTING')").param("id",id).query(Boolean.class).single())
            throw new ResponseStatusException(HttpStatus.CONFLICT,"Submission is processing; reread its status");
        return event(id,order);
    }
    public RetryResult retry(UUID id,String order,DateAlertPolicy policy) {
        DateAlertEvent facts=retryable(id,order);validatePolicy(facts,policy);
        if("SUPPRESSED".equals(policy.disposition())) {suppress(id,"ORDER_CLOSED");return new RetryResult(id,0,status(id));}
        UUID token=UUID.randomUUID();
        jdbc.sql("UPDATE "+P+"events SET claim_token=:token,claim_until=:until,next_attempt_at=:now,policy_failures=0,reason=NULL WHERE event_id=:id")
                .param("token",token).param("until",now().plusSeconds(90)).param("now",now()).param("id",id).update();
        EventClaim claim=new EventClaim(facts,Mode.LIVE,token);
        prepare(claim,policy); // Only a never-prepared event may establish its first recipient set.
        int queued=0;
        for(Bound binding:bound(id)) {
            if(!Set.of("BLOCKED","SUPPRESSED").contains(binding.state())) continue;
            Recipient fresh=policy.recipients().stream().filter(r->r.key().equals(binding.key()) && r.role().equals(binding.role()) && Objects.equals(r.userId(),binding.userId())).findFirst().orElse(null);
            if(fresh==null || !eligible(fresh)) continue;
            boolean submitted=jdbc.sql("SELECT EXISTS(SELECT 1 FROM "+P+"attempts WHERE event_id=:id AND (phone=:before OR phone=:after) AND state<>'REJECTED')")
                    .param("id",id).param("before",binding.phone()).param("after",fresh.phone()).query(Boolean.class).single();
            int attempts=jdbc.sql("SELECT count(*) FROM "+P+"attempts WHERE event_id=:id AND phone=:phone").param("id",id).param("phone",fresh.phone()).query(Integer.class).single();
            String state=submitted?"SUPPRESSED":attempts>=5?"BLOCKED":"QUEUED";
            String reason=submitted?"DESTINATION_ALREADY_SUBMITTED":attempts>=5?"RETRY_LIMIT":null;
            // Existing identity/role columns are immutable. Only a safe explicit pre-submission retry may rebind a contact.
            jdbc.sql("UPDATE "+P+"recipients SET phone=:phone,contact_version=:version,state=:state,reason=:reason,updated_at=:now WHERE event_id=:id AND recipient_key=:key")
                    .param("phone",submitted && binding.phone()!=null?binding.phone():fresh.phone()).param("version",submitted?binding.version():fresh.contactVersion())
                    .param("state",state).param("reason",reason).param("now",now()).param("id",id).param("key",binding.key()).update();
            if("QUEUED".equals(state)) queued++;
        }
        // First-time preparation can already have eligible queued rows.
        queued=Math.max(queued,(int)bound(id).stream().filter(r->"QUEUED".equals(r.state())).count());
        aggregate(id);release(claim);return new RetryResult(id,queued,status(id));
    }
    private void recipientsForPhone(UUID event,String phone,String state,String reason) {
        jdbc.sql("UPDATE "+P+"recipients SET state=:state,reason=:reason,updated_at=:now WHERE event_id=:id AND phone=:phone AND state NOT IN ('SUPPRESSED','EXPIRED','DISABLED','DRY_RUN','BLOCKED')")
                .param("state",state).param("reason",reason).param("now",now()).param("id",event).param("phone",phone).update();
    }
    private void suppress(UUID event,String reason) {pending(event,"SUPPRESSED",reason);jdbc.sql("UPDATE "+P+"events SET state='SUPPRESSED',reason=:reason,updated_at=:now WHERE event_id=:id")
            .param("reason",reason).param("now",now()).param("id",event).update();}
    private void pending(UUID event,String state,String reason) {
        jdbc.sql("UPDATE "+P+"recipients SET state=:state,reason=:reason,updated_at=:now WHERE event_id=:id "
                +"AND (state='QUEUED' OR (state='BLOCKED' AND :state IN ('SUPPRESSED','EXPIRED','DISABLED')))")
                .param("state",state).param("reason",reason).param("now",now()).param("id",event).update();
    }
    private void aggregate(UUID event) {
        List<String> states=bound(event).stream().map(Bound::state).toList();if(states.isEmpty()) return;
        String state;
        if(states.contains("QUEUED")) state="QUEUED";
        else if(states.contains("SUBMITTING")) state="SUBMITTING";
        else if(states.contains("UNKNOWN")) state="UNKNOWN";
        else if(states.contains("BLOCKED")) state="BLOCKED";
        else if(states.stream().allMatch("READ"::equals)) state="READ";
        else if(states.stream().allMatch(s->Set.of("READ","DELIVERED").contains(s))) state="DELIVERED";
        else if(states.contains("DELIVERY_FAILED")) state="DELIVERY_FAILED";
        else if(states.stream().anyMatch(s->Set.of("ACCEPTED","DELIVERED","READ").contains(s))) state="ACCEPTED";
        else if(states.contains("DRY_RUN")) state="DRY_RUN";
        else if(states.contains("EXPIRED")) state="EXPIRED";
        else if(states.contains("DISABLED")) state="DISABLED";
        else state="SUPPRESSED";
        jdbc.sql("UPDATE "+P+"events SET state=:state,updated_at=:now WHERE event_id=:id").param("state",state).param("now",now()).param("id",event).update();
    }
    private static void validatePolicy(DateAlertEvent event,DateAlertPolicy policy) {
        if(policy==null || !event.eventId().equals(policy.eventId()) || !event.orderId().equals(policy.orderId()) || event.schoolId()!=policy.schoolId()
                || !Set.of("ACTIVE","SUPPRESSED").contains(policy.disposition()==null?"":policy.disposition()) || policy.recipients()==null || policy.recipients().size()>202)
            throw new IllegalStateException("Invalid operational policy");
        Set<String> keys=new HashSet<>();
        for(Recipient r:policy.recipients()) if(r==null || r.key()==null || !r.key().matches("[A-Z_]+(?::[A-Za-z0-9_]+)?") || r.key().length()>80 || !keys.add(r.key())
                || !Set.of("SCHOOL","OPERATOR","OPERATOR_SUPERADMIN").contains(r.role()==null?"":r.role()) || r.contactVersion()<0)
            throw new IllegalStateException("Invalid operational recipient");
    }
    private static boolean eligible(Recipient recipient) {return recipient.enabled() && recipient.reason()==null && canonical(recipient.phone())!=null;}
    private static String canonical(String phone) {return phone!=null && phone.matches("\\+[1-9][0-9]{7,14}")?phone:null;}
    private static String mask(String phone) {return phone==null?null:"+********"+phone.substring(phone.length()-4);}
    private static boolean providerId(String value) {return value!=null && value.matches("[A-Za-z0-9._:=+/-]{1,512}");}
    private static String safeReason(String value,String fallback) {return value!=null && value.matches("[A-Z_]{1,64}")?value:fallback;}
    private static int rank(String state) {return "READ".equals(state)?3:"DELIVERED".equals(state)?2:Set.of("ACCEPTED","DELIVERY_FAILED").contains(state)?1:0;}
    private static Instant instant(OffsetDateTime value) {return value==null?null:value.toInstant();}
    private static String hash(String value) {
        try {return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));}
        catch(java.security.NoSuchAlgorithmException impossible) {throw new IllegalStateException(impossible);}
    }
}
