package com.custoking.ims.platformservice.application.telegram;

import com.custoking.ims.platformservice.application.telegram.TelegramAutomation.*;
import com.custoking.ims.platformservice.infrastructure.telegram.*;
import com.custoking.ims.platformservice.persistence.*;
import org.springframework.stereotype.Service;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import java.time.*;
import java.util.*;

@Service
public class TelegramAutomations {
    private final TelegramStore store;private final TelegramAutomationRepository rules;private final TelegramRepository ledger;
    private final OperationsAutomationPolicyClient policy;private final TelegramIdentityClient identity;private final TelegramConfiguration config;private final TelegramCredentials credentials;
    public TelegramAutomations(TelegramStore store,TelegramAutomationRepository rules,TelegramRepository ledger,OperationsAutomationPolicyClient policy,TelegramIdentityClient identity,TelegramConfiguration config,TelegramCredentials credentials){
        this.store=store;this.rules=rules;this.ledger=ledger;this.policy=policy;this.identity=identity;this.config=config;this.credentials=credentials;
    }
    private Telegram.Actor manager(){var actor=TelegramService.authorize("telegram:manage",true);if(!identity.allowed(actor.userId(),actor.role(),"telegram:manage"))throw new ResponseStatusException(HttpStatus.FORBIDDEN,"Current Telegram management authority required");return actor;}
    public List<Rule> list(){return store.outside(()->{manager();return store.db(rules::rules);});}
    public Rule save(UUID id,Change raw){return store.outside(()->{
        var actor=manager();var c=TelegramAutomationRules.validate(raw);Long admitted=null;
        if("LIVE".equals(c.mode())){
            var settings=store.db(ledger::settings);if(!"LIVE".equals(settings.mode())||!config.liveAdmission()||!credentials.configured(settings)||settings.botId()==null||!Objects.equals(credentials.fingerprint(settings),settings.fingerprint()))
                throw new ResponseStatusException(HttpStatus.CONFLICT,"Verify the bot and global LIVE admission before saving a LIVE rule");admitted=settings.version();
        }
        Long expectedSettings=admitted;manager();return store.db(()->rules.save(actor.userId(),id,c,expectedSettings));
    });}
    public History history(UUID id){return store.outside(()->{manager();return store.db(()->rules.history(id));});}
    public Preview preview(PreviewRequest request){return store.outside(()->{
        manager();if(request==null)throw TelegramRepository.bad("Rule and order required");var c=TelegramAutomationRules.validate(request.rule());var now=Instant.now();var rule=TelegramAutomationRules.rule(UUID.randomUUID(),0,now,now,c);
        var sample=store.db(()->rules.previewEvent(request.orderId(),rule));var current=policy.resolve(sample);
        var event=new Event(sample.eventId(),sample.eventType(),sample.orderId(),sample.schoolId(),sample.categoryCode(),sample.orderNumber(),sample.schoolName(),sample.itemLabel(),sample.occurredAt(),sample.actorId(),sample.actorRole(),sample.sourceVersion(),sample.uploadNumber(),sample.uploadNumberWithAdmins(),sample.subItem(),sample.filename(),current.completionDate(),current.timeZone(),sample.subItemUploadNumber(),sample.subItemUploadNumberWithAdmins());
        String text=TelegramAutomationRules.render(rule,event,current);
        var targets=store.db(()->rules.targets(rule,event,current,ledger.settings().botId()));boolean eligible=TelegramAutomationRules.eligible(event,current);
        boolean filter=(rule.categoryCodes().isEmpty()||rule.categoryCodes().contains(event.categoryCode()))&&(rule.schoolIds().isEmpty()||rule.schoolIds().contains(event.schoolId()));
        var recipients=targets.preview().stream().map(t->!filter?new Target(t.key(),t.label(),false,"RULE_FILTER_EXCLUDES_ORDER"):eligible?t:new Target(t.key(),t.label(),false,"ORDER_NO_LONGER_ELIGIBLE")).toList();
        return new Preview(text,recipients,event.occurredAt().plusSeconds(rule.delayMinutes()*60L),"Image ordinals count trusted successful Operations raster uploads recorded after this feature begins tracking, per order or per Sub Item as the rule chooses. Historical files are not counted, and shared artwork is not counted for a Sub Item. Preview uses a sample upload and never sends.");
    });}
    public String capture(Event event){TelegramAutomationRules.validate(event);return store.db(()->rules.capture(event));}
    public int prepareBatch(){return store.outside(()->{
        int prepared=0;long started=System.nanoTime();for(int i=0;i<10&&System.nanoTime()-started<Duration.ofSeconds(10).toNanos();i++){
            var candidate=store.db(rules::claim);if(candidate.isEmpty())break;var work=candidate.get();
            try{
                long publisher=store.db(()->rules.publisher(work));boolean allowed=identity.allowed(publisher,"OPERATOR_SUPERADMIN","telegram:manage");
                if(!store.db(()->rules.admitted(work,allowed)))continue;
                var current=policy.resolve(work.event());boolean stillAllowed=identity.allowed(publisher,"OPERATOR_SUPERADMIN","telegram:manage");prepared+=store.db(()->rules.prepare(work,current,stillAllowed));
            }catch(IllegalStateException|TelegramBotClient.Failure unavailable){/* No provider reservation; durable bounded retry retains original due time. */}
            finally{store.db(()->{rules.release(work);return null;});}
        }return prepared;
    });}
    public Optional<Work> forMessage(Telegram.Message message){return store.db(()->rules.forMessage(message.id()));}
    public Optional<Telegram.Attempt> reserve(Work work,Telegram.Message claim,long bot,String fingerprint){
        try{
            var current=policy.resolve(work.event());long publisher=store.db(()->rules.publisher(work));boolean allowed=identity.allowed(publisher,"OPERATOR_SUPERADMIN","telegram:manage");
            return store.db(()->rules.reserve(work,claim,current,allowed,bot,fingerprint));
        }catch(IllegalStateException unavailable){throw new TelegramBotClient.Failure("AUTOMATION_POLICY_UNAVAILABLE");}
    }
}
