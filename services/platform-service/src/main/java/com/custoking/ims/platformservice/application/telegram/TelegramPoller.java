package com.custoking.ims.platformservice.application.telegram;

import com.custoking.ims.platformservice.application.telegram.Telegram.*;
import com.custoking.ims.platformservice.infrastructure.telegram.*;
import com.custoking.ims.platformservice.persistence.TelegramRepository;
import org.springframework.stereotype.Service;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;
import java.util.*;
import java.util.regex.Pattern;
import java.util.function.LongSupplier;

/** Records onboarding, stop and membership facts; arbitrary incoming messages are discarded. */
@Service
public class TelegramPoller {
    private static final Pattern START=Pattern.compile("^/start(?:@([A-Za-z0-9_]{5,32}))? ([A-Za-z0-9_-]{32})$");
    private final TelegramStore store;
    private final TelegramRepository ledger;
    private final TelegramConfiguration config;
    private final TelegramBotClient bot;
    private final TelegramIdentityClient identity;
    private final LongSupplier nanoTime;
    private TelegramCredentials credentials;
    @Autowired public void configureCredentials(TelegramCredentials credentials){this.credentials=credentials;}
    @Autowired
    public TelegramPoller(TelegramStore store,TelegramRepository ledger,TelegramConfiguration config,TelegramBotClient bot,TelegramIdentityClient identity){
        this(store,ledger,config,bot,identity,System::nanoTime);
    }
    TelegramPoller(TelegramStore store,TelegramRepository ledger,TelegramConfiguration config,TelegramBotClient bot,TelegramIdentityClient identity,LongSupplier nanoTime){
        this.store=store;this.ledger=ledger;this.config=config;this.bot=bot;this.identity=identity;this.nanoTime=nanoTime;
    }
    public int sync(){return store.outside(()->{
        var settings=store.db(ledger::settings);var snapshot=credentials==null?config:credentials.snapshot(settings);if(!snapshot.configured())return 0;
        if(settings.botId()==null||!Objects.equals(settings.fingerprint(),snapshot.fingerprint()))return 0;
        var client=credentials==null?bot:bot.using(snapshot);
        var leased=store.db(()->ledger.beginPoll(settings.botId(),snapshot.fingerprint()));if(leased.isEmpty())return 0;
        var poll=leased.get();String failure=null;int processed=0;long started=nanoTime.getAsLong();
        try{
            if(!client.hasNoWebhook()){failure="EXISTING_WEBHOOK";return 0;}
            var updates=new ArrayList<>(client.updates(poll.pollOffset()));updates.sort(Comparator.comparingLong(u->u.path("update_id").asLong()));
            for(var update:updates){
                if(processed>0&&nanoTime.getAsLong()-started>=java.time.Duration.ofSeconds(15).toNanos())break;
                handle(poll,update,client);processed++;
            }
        }catch(RuntimeException unavailable){failure="REGISTRATION_SYNC_UNAVAILABLE";}
        finally{String reason=failure;store.db(()->{ledger.endPoll(poll,reason);return null;});}
        return processed;
    });}
    private void handle(Settings poll,JsonNode update,TelegramBotClient client){
        long id=update.path("update_id").asLong();
        var member=update.path("my_chat_member");var status=member.path("new_chat_member");
        if(status.path("user").path("id").asLong(0)==poll.botId()&&status.path("user").path("is_bot").asBoolean()
            &&Set.of("left","kicked").contains(status.path("status").asText(""))){
            String chat=chat(member.path("chat"));if(chat!=null){store.db(()->{ledger.stop(poll,id,chat);return null;});return;}
        }
        var message=update.path("message");var sender=message.path("from");var room=message.path("chat");String chat=chat(room);long user=sender.path("id").asLong(0);
        boolean person="private".equals(room.path("type").asText())&&chat!=null&&chat.equals(Long.toString(user));
        boolean group=Set.of("group","supergroup").contains(room.path("type").asText(""))&&chat!=null&&chat.startsWith("-");
        if(chat==null||user<=0||sender.path("is_bot").asBoolean()||!person&&!group){ignored(poll,id,"IGNORED_UPDATE");return;}
        String text=message.path("text").asText("");
        if(person&&(text.equals("/stop")||text.equalsIgnoreCase("/stop@"+poll.username()))){store.db(()->{ledger.stop(poll,id,chat);return null;});return;}
        var match=START.matcher(text);
        if(!match.matches()||match.group(1)!=null&&!match.group(1).equalsIgnoreCase(poll.username())){ignored(poll,id,"IGNORED_MESSAGE");return;}
        var found=store.db(()->ledger.link(TelegramRepository.hash(match.group(2)),poll.botId()));
        if(found.isEmpty()){ignored(poll,id,"LINK_UNAVAILABLE");return;}var link=found.get();
        if(person!=link.spec().kind().equals("PERSON")){ignored(poll,id,"WRONG_CHAT_TYPE");return;}
        boolean own=link.spec().bindingType().equals("STAFF")&&Objects.equals(link.spec().subjectId(),link.issuedBy());
        boolean eligible=identity.allowed(link.issuedBy(),link.issuerRole(),own?"telegram:send":"telegram:manage");
        if(eligible&&link.spec().bindingType().equals("STAFF"))eligible=identity.allowed(link.spec().subjectId(),link.spec().subjectRole(),"telegram:read");
        if(eligible&&group)eligible=client.isGroupAdmin(chat,user);
        String title=person?sender.path("first_name").asText("Telegram contact"):room.path("title").asText("Telegram group");
        if(title.isBlank())title="Telegram destination";if(title.length()>255)title=title.substring(0,255);
        String label=title;boolean authorized=eligible;store.db(()->ledger.register(poll,id,link,chat,label,authorized));
    }
    private void ignored(Settings poll,long id,String reason){store.db(()->ledger.recordUpdate(poll,id,reason));}
    private static String chat(JsonNode room){
        var value=room.path("id");if(!value.isIntegralNumber())return null;String text=value.asText();
        try{return Long.parseLong(text)!=0?text:null;}catch(NumberFormatException invalid){return null;}
    }
}
