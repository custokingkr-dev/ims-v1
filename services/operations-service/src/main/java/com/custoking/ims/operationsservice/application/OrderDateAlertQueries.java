package com.custoking.ims.operationsservice.application;

import com.custoking.ims.operationsservice.infrastructure.PlatformDateAlertClient;
import com.custoking.ims.operationsservice.persistence.OrderDateAlertRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import java.time.Instant;
import java.util.*;

/** Public order scope is checked before any privileged Platform read or explicit retry. */
@Service
public class OrderDateAlertQueries {
    public record AlertView(UUID eventId,String orderId,int stepOrder,String stepTitle,long stepVersion,String oldDate,String newDate,
                             Instant occurredAt,String handoffStatus,String handoffReason,PlatformDateAlertClient.EventStatus delivery) { }
    public record TelegramAlertView(UUID eventId,String orderId,int stepOrder,String stepTitle,long stepVersion,String oldDate,String newDate,
                             Instant occurredAt,String handoffStatus,String handoffReason,PlatformDateAlertClient.TelegramEventStatus delivery) { }
    private final OrderWorkflowAccess access;
    private final OrderWorkflowService workflows;
    private final OrderDateAlertRepository alerts;
    private final PlatformDateAlertClient platform;
    private final TransactionTemplate tx;
    public OrderDateAlertQueries(OrderWorkflowAccess access,OrderWorkflowService workflows,OrderDateAlertRepository alerts,PlatformDateAlertClient platform,TransactionTemplate tx) {
        this.access=access;this.workflows=workflows;this.alerts=alerts;this.platform=platform;this.tx=tx;
    }
    public List<AlertView> history(String order) {
        List<OrderDateAlertRepository.Entry> entries=tx.execute(status->{access.require(order,false);return alerts.history(order);});
        List<UUID> relayed=entries.stream().filter(e->"RELAYED".equals(e.handoffStatus())).map(e->e.event().eventId()).toList();
        Map<UUID,PlatformDateAlertClient.EventStatus> statuses=new HashMap<>();boolean unavailable=false;
        if(!relayed.isEmpty()) {
            try {for(var status:platform.statuses(order,relayed)) statuses.put(status.eventId(),status);}
            catch(RuntimeException failure) {unavailable=true;}
        }
        boolean failed=unavailable;
        return entries.stream().map(entry->{
            var event=entry.event();String reason=failed && "RELAYED".equals(entry.handoffStatus())?"STATUS_UNAVAILABLE":entry.reason();
            return new AlertView(event.eventId(),event.orderId(),event.stepOrder(),event.stepTitle(),event.stepVersion(),event.oldDate(),event.newDate(),event.occurredAt(),
                    entry.handoffStatus(),reason,statuses.get(event.eventId()));
        }).toList();
    }
    public List<TelegramAlertView> telegramHistory(String order){
        List<OrderDateAlertRepository.Entry> entries=tx.execute(status->{access.require(order,false);return alerts.history(order);});
        var relayed=entries.stream().filter(e->"RELAYED".equals(e.handoffStatus())).map(e->e.event().eventId()).toList();
        Map<UUID,PlatformDateAlertClient.TelegramEventStatus> statuses=new HashMap<>();boolean unavailable=false;
        if(!relayed.isEmpty())try{for(var status:platform.telegramStatuses(order,relayed))statuses.put(status.eventId(),status);}catch(RuntimeException failure){unavailable=true;}
        boolean failed=unavailable;
        return entries.stream().map(entry->{var event=entry.event();return new TelegramAlertView(event.eventId(),event.orderId(),event.stepOrder(),event.stepTitle(),event.stepVersion(),event.oldDate(),event.newDate(),event.occurredAt(),entry.handoffStatus(),
            failed&&"RELAYED".equals(entry.handoffStatus())?"STATUS_UNAVAILABLE":entry.reason(),statuses.get(event.eventId()));}).toList();
    }
    public PlatformDateAlertClient.RetryResult retry(String order,UUID event) {
        workflows.authorizeDateAlertRetry(order,event);
        return platform.retry(order,event);
    }
}
