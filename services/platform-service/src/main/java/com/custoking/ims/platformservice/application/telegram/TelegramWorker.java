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
        int attempted=0;long started=nanoTime.getAsLong();
        for(int i=0;i<10&&nanoTime.getAsLong()-started<java.time.Duration.ofSeconds(20).toNanos();i++){
            var next=store.db(ledger::claim);if(next.isEmpty())break;var claim=next.get();
            try{
                if(claim.mode().equals("LIVE")&&(!config.configured()||!config.liveAdmission())){store.db(()->{ledger.pauseForDeployment(claim);return null;});continue;}
                java.util.Optional<com.custoking.ims.platformservice.application.telegram.Telegram.Attempt> reserved;
                if(claim.eventId()!=null){
                    if(dates==null)continue;
                    var keys=claim.mode().equals("DRY_RUN")?java.util.Set.<String>of():dates.currentKeys(claim);
                    reserved=store.db(()->ledger.reserveDate(claim,keys,claim.botId(),config.fingerprint()));
                }else{
                    boolean allowed=claim.mode().equals("DRY_RUN")||identity.allowed(claim.actorId(),claim.actorRole(),"telegram:send");
                    reserved=store.db(()->ledger.reserve(claim,allowed,claim.botId(),config.fingerprint()));
                }
                if(reserved.isEmpty())continue;
                attempted++;var attempt=reserved.get();TelegramBotClient.Outcome result;
                try{result=bot.send(attempt.chatId(),attempt.text(),attempt.botId());}catch(RuntimeException uncertain){result=new TelegramBotClient.Outcome("UNKNOWN",null,"SUBMISSION_UNCONFIRMED",0);}
                var outcome=result;store.db(()->{ledger.finish(attempt.id(),outcome);return null;});
            }catch(TelegramBotClient.Failure unavailable){/* Retry only when no submission has been reserved. */}
            finally{store.db(()->{ledger.release(claim);return null;});}
        }
        return attempted;
    });}
}
