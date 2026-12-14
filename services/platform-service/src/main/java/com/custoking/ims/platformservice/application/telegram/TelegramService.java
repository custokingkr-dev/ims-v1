package com.custoking.ims.platformservice.application.telegram;

import com.custoking.ims.platformservice.application.telegram.Telegram.*;
import com.custoking.ims.platformservice.infrastructure.telegram.*;
import com.custoking.ims.platformservice.persistence.TelegramRepository;
import com.custoking.ims.platformservice.security.*;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.beans.factory.annotation.Autowired;
import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonIgnore;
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
    public record SettingsView(String mode,int dailyLimit,long version,String username,boolean configured,boolean verified,boolean liveAdmission,List<String> readiness,String lastFailure,boolean setupAvailable) { }
    /** Write-only request. Never make this a record or include the token in diagnostics. */
    public static final class BotChange {
        private final String token;private final Long expectedVersion;
        @JsonCreator public BotChange(@JsonProperty(value="token",access=JsonProperty.Access.WRITE_ONLY) String token,@JsonProperty("expectedVersion") Long expectedVersion){this.token=token;this.expectedVersion=expectedVersion;}
        @JsonIgnore public String token(){return token;}
        public Long expectedVersion(){return expectedVersion;}
        @Override public String toString(){return "TelegramBotChange[redacted]";}
    }
    public record DestinationView(UUID id,String kind,String bindingType,Long subjectId,String label,String chatTitle,Long schoolId,Long vendorId,boolean active,long version,List<Long> grantedUserIds) { }
    public record MessageView(UUID id,long sequence,long actorId,UUID destinationId,String text,Instant dueAt,String state,String mode,UUID eventId,String orderId,long version,int attempts,String reason,Long telegramMessageId,Instant createdAt) { }
    public record Invitation(String url,Instant expiresAt,String kind,String label) { }
    private final TelegramStore store;
    private final TelegramRepository ledger;
    private final TelegramConfiguration config;
    private final TelegramBotClient bot;
    private final TelegramPoller poller;
    private TelegramCredentials credentials;
    private TelegramIdentityClient authority;
    @Autowired public void configureCredentials(TelegramCredentials credentials,TelegramIdentityClient authority){this.credentials=credentials;this.authority=authority;}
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
        boolean configured=credentials==null?config.configured():credentials.configured(state),verified=configured&&state.botId()!=null&&Objects.equals(fingerprint(state),state.fingerprint());List<String> readiness=new ArrayList<>();
        if(!configured)readiness.add("Create the company bot in @BotFather and connect its token here");
        if(credentials!=null&&!credentials.setupAvailable())readiness.add("Secure bot setup infrastructure is not provisioned for this environment");
        if(!verified)readiness.add("Verify the configured bot before registering destinations");
        if(!config.liveAdmission())readiness.add("Live sending is disabled in deployment settings");
        return new SettingsView(state.mode(),state.dailyLimit(),state.version(),state.username(),configured,verified,config.liveAdmission(),List.copyOf(readiness),state.lastFailure(),credentials!=null&&credentials.setupAvailable());
    }
    private String fingerprint(Settings state){return credentials==null?config.fingerprint():credentials.fingerprint(state);}
    private void currentAuthority(Actor actor){if(authority!=null&&!authority.allowed(actor.userId(),actor.role(),"telegram:manage"))throw new ResponseStatusException(HttpStatus.FORBIDDEN,"Current Telegram management authority required");}
    public SettingsView changeMode(ModeChange change){
        var actor=authorize("telegram:manage",true);if(change==null||change.dailyLimit()==null)throw TelegramRepository.bad("Mode, daily limit and version required");long expected=version(change.expectedVersion());
        return store.outside(()->{var state=store.db(ledger::settings);
            if("LIVE".equals(change.mode())&&(!config.liveAdmission()||!view(state).verified()))throw new ResponseStatusException(HttpStatus.CONFLICT,"Complete bot verification and deployment admission before enabling LIVE");
            currentAuthority(actor);return store.db(()->view(ledger.changeMode(change.mode(),change.dailyLimit(),expected,actor.userId(),fingerprint(state))));});
    }
    public SettingsView verify(long expected){
        var actor=authorize("telegram:manage",true);if(expected<0)throw TelegramRepository.bad("Current version required");
        return store.outside(()->{
            try{var state=store.db(ledger::settings);var snapshot=credentials==null?config:credentials.snapshot(state);if(!snapshot.configured())throw new ResponseStatusException(HttpStatus.CONFLICT,"Connect the company bot token first");
                var client=credentials==null?bot:bot.using(snapshot);var identity=client.identity();if(!client.hasNoWebhook())throw new ResponseStatusException(HttpStatus.CONFLICT,"This bot already has a webhook. Use a dedicated company bot for this environment.");
                currentAuthority(actor);return store.db(()->view(ledger.verifyBot(identity.id(),identity.username(),snapshot.fingerprint(),expected,actor.userId())));
            }catch(TelegramBotClient.Failure unavailable){throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,"Bot verification unavailable; check server configuration and retry");}
        });
    }
    public SettingsView connectBot(BotChange change){
        var actor=authorize("telegram:manage",true);if(change==null)throw TelegramRepository.bad("Bot token and current version required");long expected=version(change.expectedVersion());
        if(credentials==null||!credentials.setupAvailable())throw new ResponseStatusException(HttpStatus.CONFLICT,"Secure bot setup infrastructure is not provisioned for this environment");
        // Reject before creating any HTTP request, including JDK wire logging for managed credentials.
        var candidate=new TelegramConfiguration(change.token(),config.liveAdmission());if(!candidate.configured())throw TelegramRepository.bad("Enter a valid BotFather token");
        return store.outside(()->{
            try {
                var before=store.db(ledger::settings);if(before.version()!=expected)throw TelegramRepository.conflict();currentAuthority(actor);
                var client=bot.using(candidate);var identity=client.identity();if(!client.hasNoWebhook())throw new ResponseStatusException(HttpStatus.CONFLICT,"This bot already has a webhook. Use a dedicated company bot for this environment.");
                String reference=credentials.save(candidate);
                currentAuthority(actor);
                return store.db(()->view(ledger.connectBot(identity.id(),identity.username(),candidate.fingerprint(),reference,expected,actor.userId())));
            }catch(TelegramBotClient.Failure unavailable){throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,"Bot setup could not be confirmed. Refresh bot setup before trying again.");}
        });
    }
    public SettingsView disconnectBot(Version change){
        var actor=authorize("telegram:manage",true);long expected=version(change==null?null:change.expectedVersion());
        return store.outside(()->{currentAuthority(actor);return store.db(()->view(ledger.disconnectBot(expected,actor.userId())));});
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
        var state=store.db(ledger::settings);if(!view(state).verified())throw new ResponseStatusException(HttpStatus.CONFLICT,"Verify the current bot first");
        byte[] nonce=new byte[24];random.nextBytes(nonce);String secret=Base64.getUrlEncoder().withoutPadding().encodeToString(nonce);
        var link=store.db(()->ledger.issueLink(actor,spec,TelegramRepository.hash(secret),state.version()));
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
