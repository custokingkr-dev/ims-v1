package com.custoking.ims.platformservice.infrastructure.telegram;

import com.custoking.ims.platformservice.application.telegram.Telegram.Settings;
import org.springframework.stereotype.Component;
import java.util.Objects;

/** A snapshot is pinned to a database version; no mutable process-local bot selection. */
@Component
public class TelegramCredentials {
    private final TelegramConfiguration legacy;
    private final TelegramSecretStore secrets;
    public TelegramCredentials(TelegramConfiguration legacy,TelegramSecretStore secrets){this.legacy=legacy;this.secrets=secrets;}
    public boolean setupAvailable(){return secrets.available();}
    public boolean configured(Settings settings){return "MANAGED".equals(settings.credentialSource())?secrets.owns(settings.secretVersion()):"LEGACY".equals(settings.credentialSource())&&legacy.configured();}
    public String fingerprint(Settings settings){return "MANAGED".equals(settings.credentialSource())?settings.fingerprint():"LEGACY".equals(settings.credentialSource())?legacy.fingerprint():"";}
    /** Must be called outside SQL: accessing the exact managed version may require HTTP. */
    public TelegramConfiguration snapshot(Settings settings){
        if(!configured(settings))return new TelegramConfiguration("",legacy.liveAdmission());
        if("LEGACY".equals(settings.credentialSource()))return legacy;
        var value=secrets.access(settings.secretVersion(),legacy.liveAdmission());
        if(!Objects.equals(value.fingerprint(),settings.fingerprint()))throw new TelegramBotClient.Failure("BOT_CREDENTIAL_MISMATCH");return value;
    }
    public String save(TelegramConfiguration candidate){return secrets.add(candidate);}
}
