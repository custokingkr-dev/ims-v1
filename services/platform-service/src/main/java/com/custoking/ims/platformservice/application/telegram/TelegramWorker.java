package com.custoking.ims.platformservice.application.telegram;

import com.custoking.ims.platformservice.infrastructure.telegram.*;
import com.custoking.ims.platformservice.persistence.TelegramRepository;
import org.springframework.stereotype.Service;
import org.springframework.beans.factory.annotation.Autowired;
import java.util.function.LongSupplier;

@Service
public class TelegramWorker {
    private final TelegramStore store;
    private final TelegramRepository ledger;
    private final TelegramIdentityClient identity;
    private final TelegramBotClient bot;
    private final TelegramConfiguration config;
    private final LongSupplier nanoTime;
    private TelegramDateAlerts dates;
    private TelegramCredentials credentials;
    private TelegramAutomations automations;
    @Autowired public void configureAutomations(TelegramAutomations automations){this.automations=automations;}
    @Autowired public void configureCredentials(TelegramCredentials credentials){this.credentials=credentials;}
    @Autowired public void configureDateAlerts(TelegramDateAlerts dates){this.dates=dates;}
    @Autowired
    public TelegramWorker(TelegramStore store,TelegramRepository ledger,TelegramIdentityClient identity,TelegramBotClient bot,TelegramConfiguration config){
        this(store,ledger,identity,bot,config,System::nanoTime);
    }
    TelegramWorker(TelegramStore store,TelegramRepository ledger,TelegramIdentityClient identity,TelegramBotClient bot,TelegramConfiguration config,LongSupplier nanoTime){
        this.store=store;this.ledger=ledger;this.identity=identity;this.bot=bot;this.config=config;this.nanoTime=nanoTime;
    }
    public int drainBatch(){return store.outside(()->{
        if(dates!=null)dates.prepareBatch();
        if(automations!=null)automations.prepareBatch();
        int attempted=0;long started=nanoTime.getAsLong();
        for(int i=0;i<10&&nanoTime.getAsLong()-started<java.time.Duration.ofSeconds(20).toNanos();i++){
            var next=store.db(ledger::claim);if(next.isEmpty())break;var claim=next.get();
            try{
                var snapshot=credentials==null||claim.mode().equals("DRY_RUN")?config:credentials.snapshot(store.db(ledger::settings));
                var client=credentials==null||claim.mode().equals("DRY_RUN")?bot:bot.using(snapshot);
                if(claim.mode().equals("LIVE")&&(!snapshot.configured()||!snapshot.liveAdmission())){store.db(()->{ledger.pauseForDeployment(claim);return null;});continue;}
                java.util.Optional<com.custoking.ims.platformservice.application.telegram.Telegram.Attempt> reserved;
                if(claim.eventId()!=null){
                    var automation=automations==null?java.util.Optional.<com.custoking.ims.platformservice.application.telegram.TelegramAutomation.Work>empty():automations.forMessage(claim);
                    if(automation.isPresent())reserved=automations.reserve(automation.get(),claim,claim.botId(),snapshot.fingerprint());
                    else{
                        if(dates==null)continue;
                        var keys=claim.mode().equals("DRY_RUN")?java.util.Set.<String>of():dates.currentKeys(claim);
                        reserved=store.db(()->ledger.reserveDate(claim,keys,claim.botId(),snapshot.fingerprint()));
                    }
                }else{
                    boolean allowed=claim.mode().equals("DRY_RUN")||identity.allowed(claim.actorId(),claim.actorRole(),"telegram:send");
                    reserved=store.db(()->ledger.reserve(claim,allowed,claim.botId(),snapshot.fingerprint()));
                }
                if(reserved.isEmpty())continue;
                attempted++;var attempt=reserved.get();TelegramBotClient.Outcome result;
                try{result=client.send(attempt.chatId(),attempt.text(),attempt.botId());}catch(RuntimeException uncertain){result=new TelegramBotClient.Outcome("UNKNOWN",null,"SUBMISSION_UNCONFIRMED",0);}
                var outcome=result;store.db(()->{ledger.finish(attempt.id(),outcome);return null;});
            }catch(TelegramBotClient.Failure unavailable){/* Retry only when no submission has been reserved. */}
            finally{store.db(()->{ledger.release(claim);return null;});}
        }
        return attempted;
    });}
}
