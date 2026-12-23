package com.custoking.ims.platformservice.application.projection;

import com.custoking.ims.platformservice.application.telegram.TelegramAutomations;
import com.custoking.ims.platformservice.application.telegram.TelegramAutomation.Event;
import com.custoking.ims.platformservice.persistence.ReportingEventInboxRepository.ReportingEventInboxProjectionRow;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;
import java.util.Set;

/** Only explicit owner occurrences enter rule evaluation. Arrival of a reporting upsert is never a trigger. */
@Component
public class OrderAutomationProjector implements ReportingEventProjector {
    private final TelegramAutomations automations;private final ObjectMapper json;
    public OrderAutomationProjector(TelegramAutomations automations,ObjectMapper json){this.automations=automations;this.json=json;}
    public Set<String> handledEventTypes(){return Set.of("order.automation.v1");}
    public boolean feedWorthy(){return false;}
    public void project(ReportingEventInboxProjectionRow row){
        Event event=json.readValue(row.payload(),Event.class);
        if(event==null||!event.orderId().equals(row.aggregateId())||row.schoolId()!=null&&event.schoolId()!=row.schoolId())throw new IllegalStateException("Order occurrence envelope scope mismatch");
        automations.capture(event);
    }
}
