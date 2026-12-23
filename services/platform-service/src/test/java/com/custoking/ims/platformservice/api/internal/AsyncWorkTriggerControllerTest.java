package com.custoking.ims.platformservice.api.internal;

import com.custoking.ims.platformservice.application.NotificationInboxRetryService;
import com.custoking.ims.platformservice.application.ReportingEventInboxProcessor;
import com.custoking.ims.platformservice.application.BroadcastDeliveryWorker;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AsyncWorkTriggerControllerTest {
    @Test void drainUsesTheBoundedOperationalWhatsappWorker() {
        var dates=mock(com.custoking.ims.platformservice.application.whatsapp.OperationalWhatsappWorker.class);when(dates.drainBatch()).thenReturn(2);
        var controller=new AsyncWorkTriggerController(mock(ReportingEventInboxProcessor.class),mock(NotificationInboxRetryService.class),mock(BroadcastDeliveryWorker.class));
        controller.configureDateAlerts(dates);assertThat(controller.drain()).containsEntry("orderDateAlertAttempts",2);
    }
    @Test
    void drain_runsBothDurableQueues() {
        ReportingEventInboxProcessor reporting = mock(ReportingEventInboxProcessor.class);
        NotificationInboxRetryService notifications = mock(NotificationInboxRetryService.class);
        BroadcastDeliveryWorker broadcasts = mock(BroadcastDeliveryWorker.class);
        when(reporting.processBatch()).thenReturn(11);
        when(notifications.retryFailedEvents()).thenReturn(2);
        when(broadcasts.drainBatch()).thenReturn(3);

        assertThat(new AsyncWorkTriggerController(reporting, notifications, broadcasts).drain())
                .containsEntry("reportingProjected", 11)
                .containsEntry("notificationRetriesAttempted", 2)
                .containsEntry("broadcastChecksAttempted", 3);
    }
}
