package com.custoking.ims.platformservice.application.telegram;

import com.custoking.ims.platformservice.application.telegram.Telegram.*;
import com.custoking.ims.platformservice.infrastructure.telegram.*;
import com.custoking.ims.platformservice.persistence.TelegramRepository;
import com.custoking.ims.platformservice.security.*;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.*;

@Service
public class TelegramService {
    public record ModeChange(String mode,Integer dailyLimit,Long expectedVersion) { }
    public record MessageChange(UUID requestId,UUID destinationId,String text,Instant dueAt,Boolean draft,Long expectedVersion) { }
    public record DestinationChange(String label,Long schoolId,Long vendorId,Boolean active,List<Long> grantedUserIds,Long expectedVersion) { }
    public record Version(Long expectedVersion) { }
    public record SettingsView(String mode,int dailyLimit,long version,String username,boolean configured,boolean verified,boolean liveAdmission,List<String> readiness,String lastFailure) { }
    public record DestinationView(UUID id,String kind,String bindingType,Long subjectId,String label,String chatTitle,Long schoolId,Long vendorId,boolean active,long version,List<Long> grantedUserIds) { }
    public record MessageView(UUID id,long sequence,long actorId,UUID destinationId,String text,Instant dueAt,String state,String mode,UUID eventId,String orderId,long version,int attempts,String reason,Long telegramMessageId,Instant createdAt) { }
    public record Invitation(String url,Instant expiresAt,String kind,String label) { }
    private final TelegramStore store;
    private final TelegramRepository ledger;
    private final TelegramConfiguration config;
    private final TelegramBotClient bot;
    private final TelegramPoller poller;
    private final SecureRandom random=new SecureRandom();
    public TelegramService(TelegramStore store,TelegramRepository ledger,TelegramConfiguration config,TelegramBotClient bot,TelegramPoller poller){this.store=store;this.ledger=ledger;this.config=config;this.bot=bot;this.poller=poller;}
    public static Actor authorize(String permission,boolean manager){
        var context=TenantContext.get();String role=context.role();
        if(context.userId()==null||context.userId()<=0||!Set.of("OPERATIONS","OPERATOR_SUPERADMIN").contains(role==null?"":role)||manager&&!context.isOperatorSuperAdmin())
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,"Authorized operational account required");
        TenantScope.requirePermission(permission);return new Actor(context.userId(),role);
    }
    private static long version(Long value){if(value==null||value<0)throw TelegramRepository.bad("Current version required");return value;}
    public SettingsView settings(){authorize("telegram:read",false);return store.db(()->view(ledger.settings()));}
    private SettingsView view(Settings state){
        boolean configured=config.configured(),verified=configured&&state.botId()!=null&&Objects.equals(config.fingerprint(),state.fingerprint());List<String> readiness=new ArrayList<>();
        if(!configured)readiness.add("Create the company bot in @BotFather and configure its server token");
        if(!verified)readiness.add("Verify the configured bot before registering destinations");
        if(!config.liveAdmission())readiness.add("Live sending is disabled in deployment settings");
        return new SettingsView(state.mode(),state.dailyLimit(),state.version(),state.username(),configured,verified,config.liveAdmission(),List.copyOf(readiness),state.lastFailure());
    }
    public SettingsView changeMode(ModeChange change){
        var actor=authorize("telegram:manage",true);if(change==null||change.dailyLimit()==null)throw TelegramRepository.bad("Mode, daily limit and version required");long expected=version(change.expectedVersion());
        if("LIVE".equals(change.mode())&&(!config.configured()||!config.liveAdmission()||!store.db(()->view(ledger.settings())).verified()))throw new ResponseStatusException(HttpStatus.CONFLICT,"Complete bot verification and deployment admission before enabling LIVE");
        return store.db(()->view(ledger.changeMode(change.mode(),change.dailyLimit(),expected,actor.userId(),config.fingerprint())));
    }
    public SettingsView verify(long expected){
        var actor=authorize("telegram:manage",true);if(expected<0)throw TelegramRepository.bad("Current version required");if(!config.configured())throw new ResponseStatusException(HttpStatus.CONFLICT,"Configure the server token first");
        return store.outside(()->{
            try{var identity=bot.identity();if(!bot.hasNoWebhook())throw new ResponseStatusException(HttpStatus.CONFLICT,"This bot already has a webhook. Use a dedicated company bot for this environment.");
                return store.db(()->view(ledger.verifyBot(identity.id(),identity.username(),config.fingerprint(),expected,actor.userId())));
            }catch(TelegramBotClient.Failure unavailable){throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,"Bot verification unavailable; check server configuration and retry");}
        });
    }
    public int sync(){authorize("telegram:manage",true);return poller.sync();}
    public List<DestinationView> destinations(){var actor=authorize("telegram:read",false);return store.db(()->ledger.destinations(actor).stream().map(d->view(actor,d)).toList());}
    private DestinationView view(Actor actor,Destination d){return new DestinationView(d.id(),d.kind(),d.bindingType(),d.subjectId(),d.label(),d.chatTitle(),d.schoolId(),d.vendorId(),d.active(),d.version(),actor.admin()?ledger.grants(actor,d.id()):List.of());}
    public DestinationView updateDestination(UUID id,DestinationChange change){
        var actor=authorize("telegram:manage",true);if(change==null||change.active()==null||change.grantedUserIds()==null||change.grantedUserIds().size()>200)throw TelegramRepository.bad("Destination details and current version required");
        if(change.grantedUserIds().stream().anyMatch(Objects::isNull))throw TelegramRepository.bad("Valid Operator IDs required");long expected=version(change.expectedVersion());
        return store.db(()->view(actor,ledger.updateDestination(actor,id,expected,change.label(),change.schoolId(),change.vendorId(),change.active(),new HashSet<>(change.grantedUserIds()))));
    }
    public Invitation invite(LinkSpec spec){
        var actor=authorize("telegram:send",false);if(spec==null)throw TelegramRepository.bad("Registration details required");
        boolean own="STAFF".equals(spec.bindingType())&&Objects.equals(spec.subjectId(),actor.userId())&&Objects.equals(spec.subjectRole(),actor.role())&&spec.schoolId()==null&&spec.vendorId()==null;
        if(!own)authorize("telegram:manage",true);
        var state=store.db(ledger::settings);if(!config.configured()||state.botId()==null||!Objects.equals(config.fingerprint(),state.fingerprint()))throw new ResponseStatusException(HttpStatus.CONFLICT,"Verify the current bot first");
        byte[] nonce=new byte[24];random.nextBytes(nonce);String secret=Base64.getUrlEncoder().withoutPadding().encodeToString(nonce);
        var link=store.db(()->ledger.issueLink(actor,spec,TelegramRepository.hash(secret)));
        return new Invitation("https://t.me/"+state.username()+(spec.kind().equals("GROUP")?"?startgroup=":"?start=")+secret,link.expiresAt(),spec.kind(),spec.label());
    }
    public List<MessageView> history(long before){var actor=authorize("telegram:read",false);return store.db(()->ledger.history(actor,before).stream().map(TelegramService::view).toList());}
    public MessageView message(UUID id){var actor=authorize("telegram:read",false);return store.db(()->view(ledger.visible(actor,id)));}
    public MessageView create(MessageChange change){
        var actor=authorize("telegram:send",false);if(change==null||change.draft()==null)throw TelegramRepository.bad("Message details required");
        return store.db(()->view(ledger.create(actor,change.requestId(),change.destinationId(),change.text(),change.dueAt(),change.draft())));
    }
    public MessageView edit(UUID id,MessageChange change){
        var actor=authorize("telegram:send",false);if(change==null||change.draft()==null||change.destinationId()==null)throw TelegramRepository.bad("Message details required");long expected=version(change.expectedVersion());
        return store.db(()->view(ledger.edit(actor,id,expected,change.destinationId(),change.text(),change.dueAt(),change.draft())));
    }
    public MessageView cancel(UUID id,Version change){var actor=authorize("telegram:send",false);long expected=version(change==null?null:change.expectedVersion());return store.db(()->view(ledger.cancel(actor,id,expected)));}
    private static MessageView view(Message m){return new MessageView(m.id(),m.sequence(),m.actorId(),m.destinationId(),m.text(),m.dueAt(),m.state(),m.mode(),m.eventId(),m.orderId(),m.version(),m.attempts(),m.reason(),m.telegramMessageId(),m.createdAt());}
}
