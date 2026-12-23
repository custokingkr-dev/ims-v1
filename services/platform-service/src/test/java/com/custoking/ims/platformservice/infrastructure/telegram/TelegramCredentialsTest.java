package com.custoking.ims.platformservice.infrastructure.telegram;

import com.custoking.ims.platformservice.application.telegram.Telegram.Settings;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class TelegramCredentialsTest {
    @Test void disconnectedDoesNotFallBackAndManagedReadsOnlyPinnedVersion(){
        var legacy=new TelegramConfiguration("123456:"+"a".repeat(35),true);var vault=mock(TelegramSecretStore.class);var credentials=new TelegramCredentials(legacy,vault);
        var disconnected=new Settings("DISABLED",1,null,null,null,null,null,100,3,null,null,null,"DISCONNECTED",null);
        assertFalse(credentials.configured(disconnected));assertFalse(credentials.snapshot(disconnected).configured());verifyNoInteractions(vault);
        String version="projects/1087017280590/secrets/company-bot/versions/7";var managed=new TelegramConfiguration("987654:"+"b".repeat(35),true);
        var state=new Settings("DISABLED",2,987654L,"CompanyOpsBot",managed.fingerprint(),null,null,100,3,null,null,null,"MANAGED",version);
        when(vault.owns(version)).thenReturn(true);when(vault.access(version,true)).thenReturn(managed);
        assertTrue(credentials.configured(state));verify(vault,never()).access(any(),anyBoolean());assertSame(managed,credentials.snapshot(state));verify(vault).access(version,true);
        when(vault.access(version,true)).thenReturn(legacy);assertThrows(TelegramBotClient.Failure.class,()->credentials.snapshot(state));
    }
}
