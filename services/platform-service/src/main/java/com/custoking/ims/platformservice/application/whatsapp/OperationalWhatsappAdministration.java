package com.custoking.ims.platformservice.application.whatsapp;

import com.custoking.ims.platformservice.application.whatsapp.OperationalWhatsapp.*;
import com.custoking.ims.platformservice.infrastructure.whatsapp.MetaWhatsappConfiguration;
import com.custoking.ims.platformservice.persistence.OperationalWhatsappRepository;
import com.custoking.ims.platformservice.security.*;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.function.Supplier;

@Service
public class OperationalWhatsappAdministration {
    public record SettingsChange(Mode mode,Integer dailyAttemptLimit,BigDecimal monthlyBudgetInr,Long expectedVersion) { }
    public record SettingsView(Mode mode,int dailyAttemptLimit,BigDecimal monthlyBudgetInr,long version,Instant liveSince,
                               BigDecimal estimatedUnitFeeInr,List<String> readiness,int attemptsToday,BigDecimal estimatedReservedThisMonthInr,boolean liveAdmission,String lastProviderFailure) { }
    private final OperationalWhatsappRepository ledger;
    private final JdbcClient jdbc;
    private final TransactionTemplate tx;
    private final MetaWhatsappConfiguration configuration;
    public OperationalWhatsappAdministration(OperationalWhatsappRepository ledger,JdbcClient jdbc,PlatformTransactionManager manager,MetaWhatsappConfiguration configuration) {
        this.ledger=ledger;this.jdbc=jdbc;this.configuration=configuration;tx=new TransactionTemplate(manager);tx.setTimeout(10);
    }
    private <T>T db(Supplier<T> action) {return tx.execute(status->{ProjectorRls.allow(jdbc);return action.get();});}
    private static void authorize(String permission) {
        TenantScope.requireOperatorSuperAdmin();TenantScope.requirePermission(permission);
        if(TenantContext.get().userId()==null || TenantContext.get().userId()<=0) throw new ResponseStatusException(HttpStatus.FORBIDDEN,"Authenticated Operator Superadmin required");
    }
    public SettingsView settings() {authorize("notification:read");return db(()->view(ledger.settings(),ledger.usage()));}
    public SettingsView update(SettingsChange change) {
        authorize("notification:send");
        if(change==null || change.mode()==null || change.dailyAttemptLimit()==null || change.monthlyBudgetInr()==null)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Mode and positive spending limits are required");
        long units;
        try {units=change.monthlyBudgetInr().movePointRight(4).longValueExact();}
        catch(ArithmeticException invalid) {throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Invalid monthly budget precision");}
        if(change.mode()==Mode.LIVE && !configuration.ready()) throw new ResponseStatusException(HttpStatus.CONFLICT,"Complete provider setup and deployment admission before enabling LIVE");
        return db(()->view(ledger.changeSettings(change.mode(),change.dailyAttemptLimit(),units,change.expectedVersion(),TenantContext.get().userId()),ledger.usage()));
    }
    private SettingsView view(SettingsState state,Usage usage) {
        BigDecimal rate=configuration.feeUnits()>0 && configuration.feeUnits()<=100000000?BigDecimal.valueOf(configuration.feeUnits(),4):null;
        return new SettingsView(state.mode(),state.dailyLimit(),BigDecimal.valueOf(state.monthlyBudgetUnits(),4),state.version(),state.liveSince(),rate,
                configuration.readiness(),usage.attempts(),BigDecimal.valueOf(usage.reservedUnits(),4),configuration.liveAdmission(),state.lastProviderFailure());
    }
}
