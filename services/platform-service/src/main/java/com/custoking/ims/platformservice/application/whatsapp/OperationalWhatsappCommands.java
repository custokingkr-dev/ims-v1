package com.custoking.ims.platformservice.application.whatsapp;

import com.custoking.ims.platformservice.application.whatsapp.OperationalWhatsapp.*;
import com.custoking.ims.platformservice.infrastructure.whatsapp.*;
import com.custoking.ims.platformservice.persistence.OperationalWhatsappRepository;
import com.custoking.ims.platformservice.security.ProjectorRls;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.server.ResponseStatusException;
import java.time.Instant;
import java.util.*;
import java.util.function.Supplier;

/** Used only by the exact Operations-caller routes. Browser order scope stays in Operations. */
@Service
public class OperationalWhatsappCommands {
    private final OperationalWhatsappRepository ledger;
    private final JdbcClient jdbc;
    private final TransactionTemplate tx;
    private final OperationsDateAlertPolicyClient policy;
    private final MetaWhatsappConfiguration configuration;
    public OperationalWhatsappCommands(OperationalWhatsappRepository ledger,JdbcClient jdbc,PlatformTransactionManager manager,OperationsDateAlertPolicyClient policy,MetaWhatsappConfiguration configuration) {
        this.ledger=ledger;this.jdbc=jdbc;this.policy=policy;this.configuration=configuration;tx=new TransactionTemplate(manager);tx.setTimeout(10);
    }
    private <T>T db(Supplier<T> action) {return tx.execute(status->{ProjectorRls.allow(jdbc);return action.get();});}
    public Enqueued enqueue(DateAlertEvent event) {
        validateEvent(event);return db(()->ledger.enqueue(event));
    }
    public static void validateEvent(DateAlertEvent event) {
        if(event==null || event.eventId()==null || event.orderId()==null || !event.orderId().matches("[A-Za-z0-9_-]{1,255}") || event.schoolId()<=0
                || event.categoryCode()==null || !event.categoryCode().matches("[A-Z][A-Z0-9_]{1,59}") || event.stepOrder()<1 || event.stepOrder()>99
                || event.stepTitle()==null || event.stepTitle().isBlank() || event.stepTitle().length()>200 || event.stepVersion()<=0 || event.actorId()<=0
                || event.occurredAt()==null || event.occurredAt().isAfter(Instant.now().plusSeconds(120)) || !date(event.oldDate()) || !date(event.newDate()) || Objects.equals(event.oldDate(),event.newDate()))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Invalid immutable order date-change facts");
    }
    public List<EventStatus> statuses(String order,List<UUID> ids) {
        requireOrder(order);
        if(ids==null || ids.isEmpty() || ids.size()>20 || ids.stream().anyMatch(Objects::isNull) || new HashSet<>(ids).size()!=ids.size())
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Supply1 to20 distinct event ids");
        return db(()->ids.stream().map(id->{
            EventStatus status=ledger.status(id);
            if(!order.equals(status.orderId())) throw new ResponseStatusException(HttpStatus.NOT_FOUND,"Date alert not found");
            return status;
        }).toList());
    }
    public RetryResult retry(UUID id,String order) {
        requireOrder(order);if(id==null) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Event id is required");
        if(TransactionSynchronizationManager.isActualTransactionActive()) throw new IllegalStateException("Retry policy HTTP must run outside SQL transactions");
        if(!configuration.ready()) throw new ResponseStatusException(HttpStatus.CONFLICT,"Live provider setup is incomplete");
        DateAlertEvent event=db(()->ledger.retryable(id,order));
        DateAlertPolicy current;
        try {current=policy.resolve(event);}catch(RuntimeException unavailable) {throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,"Recipient policy unavailable; retry after rereading");}
        return db(()->ledger.retry(id,order,current));
    }
    private static void requireOrder(String order) {if(order==null || !order.matches("[A-Za-z0-9_-]{1,255}")) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Invalid order id");}
    private static boolean date(String value) {return value==null || value.matches("[0-9]{4}-(0[1-9]|1[0-2])-[0-9]{2}");}
}
