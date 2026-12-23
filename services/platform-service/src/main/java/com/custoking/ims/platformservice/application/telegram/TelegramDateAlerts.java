package com.custoking.ims.platformservice.application.telegram;

import com.custoking.ims.platformservice.application.telegram.Telegram.Message;
import com.custoking.ims.platformservice.application.whatsapp.OperationalWhatsapp.DateAlertEvent;
import com.custoking.ims.platformservice.application.whatsapp.OperationalWhatsappCommands;
import com.custoking.ims.platformservice.infrastructure.telegram.TelegramBotClient;
import com.custoking.ims.platformservice.infrastructure.whatsapp.OperationsDateAlertPolicyClient;
import com.custoking.ims.platformservice.persistence.TelegramRepository;
import org.springframework.stereotype.Service;
import java.time.Duration;
import java.util.Set;
import java.util.List;
import java.util.UUID;
import java.util.Objects;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** Independent Telegram copy of the existing signed date-change event. No second date detector. */
@Service
public class TelegramDateAlerts {
    private final TelegramStore store;
    private final TelegramRepository ledger;
    private final OperationsDateAlertPolicyClient policy;
    public TelegramDateAlerts(TelegramStore store,TelegramRepository ledger,OperationsDateAlertPolicyClient policy){this.store=store;this.ledger=ledger;this.policy=policy;}
    public String capture(DateAlertEvent event){OperationalWhatsappCommands.validateEvent(event);return store.db(()->ledger.captureDate(event));}
    public List<Telegram.DateStatus> statuses(String order,List<UUID> ids){
        if(order==null||!order.matches("[A-Za-z0-9_-]{1,255}")||ids==null||ids.isEmpty()||ids.size()>20||ids.stream().anyMatch(Objects::isNull)||ids.stream().distinct().count()!=ids.size())
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Order and 1 to 20 distinct event IDs required");
        return store.db(()->ids.stream().map(id->ledger.dateStatus(id,order)).toList());
    }
    public int prepareBatch(){return store.outside(()->{
        int prepared=0;long started=System.nanoTime();
        for(int i=0;i<10&&System.nanoTime()-started<Duration.ofSeconds(10).toNanos();i++){
            var next=store.db(ledger::claimDate);if(next.isEmpty())break;var claim=next.get();
            try{
                if(!store.db(()->ledger.dateAdmitted(claim)))continue;
                var current=policy.resolve(claim.event());prepared+=store.db(()->ledger.prepareDate(claim,current));
            }catch(IllegalStateException unavailable){/* No submission exists; retry policy later. */}
            finally{store.db(()->{ledger.releaseDate(claim);return null;});}
        }
        return prepared;
    });}
    public Set<String> currentKeys(Message message){
        try{
            var event=store.db(()->ledger.dateEvent(message.eventId()));
            if(!event.orderId().equals(message.orderId()))throw new TelegramBotClient.Failure("DATE_POLICY_UNAVAILABLE");
            return TelegramRepository.eligibleKeys(policy.resolve(event));
        }catch(RuntimeException unavailable){throw new TelegramBotClient.Failure("DATE_POLICY_UNAVAILABLE");}
    }
}
