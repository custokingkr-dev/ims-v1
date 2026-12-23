package com.custoking.ims.platformservice.application.telegram;

import com.custoking.ims.platformservice.application.telegram.Telegram.*;
import com.custoking.ims.platformservice.application.whatsapp.OperationalWhatsapp.DateAlertEvent;
import com.custoking.ims.platformservice.infrastructure.whatsapp.OperationsDateAlertPolicyClient;
import com.custoking.ims.platformservice.persistence.TelegramRepository;
import org.junit.jupiter.api.*;
import org.springframework.web.server.ResponseStatusException;
import java.time.Instant;
import java.util.*;
import java.util.function.Supplier;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class TelegramDateAlertsTest {
    TelegramStore store;TelegramRepository ledger;OperationsDateAlertPolicyClient policy;TelegramDateAlerts dates;
    DateAlertEvent event=new DateAlertEvent(UUID.randomUUID(),"CK-1",1,"TIES",5,"Planning",1,"2026-12-15","2026-12-18",99,Instant.now());
    @BeforeEach void setup(){
        store=mock(TelegramStore.class);ledger=mock(TelegramRepository.class);policy=mock(OperationsDateAlertPolicyClient.class);
        when(store.db(any())).thenAnswer(i->((Supplier<?>)i.getArgument(0)).get());when(store.outside(any())).thenAnswer(i->((Supplier<?>)i.getArgument(0)).get());dates=new TelegramDateAlerts(store,ledger,policy);
    }
    @Test void captureValidatesImmutableFactsBeforeOwnerWrite(){
        assertThrows(ResponseStatusException.class,()->dates.capture(null));verifyNoInteractions(ledger);
        when(ledger.captureDate(event)).thenReturn("QUEUED");assertEquals("QUEUED",dates.capture(event));verify(ledger).captureDate(event);
    }
    @Test void aPriorActivationCannotResolveRecipientsOrPrepareMessages(){
        var c=new DateClaim(event,"LIVE",UUID.randomUUID(),123456L,UUID.randomUUID());when(ledger.claimDate()).thenReturn(Optional.of(c),Optional.empty());when(ledger.dateAdmitted(c)).thenReturn(false);
        assertEquals(0,dates.prepareBatch());verifyNoInteractions(policy);verify(ledger).releaseDate(c);
    }
    @Test void unavailablePolicyDefersOnlyTheUnpreparedEvent(){
        var c=new DateClaim(event,"LIVE",UUID.randomUUID(),123456L,UUID.randomUUID());when(ledger.claimDate()).thenReturn(Optional.of(c),Optional.empty());when(ledger.dateAdmitted(c)).thenReturn(true);when(policy.resolve(event)).thenThrow(new IllegalStateException("unavailable"));
        assertEquals(0,dates.prepareBatch());verify(ledger,never()).prepareDate(any(),any());verify(ledger).releaseDate(c);
    }
}
