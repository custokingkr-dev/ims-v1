package com.custoking.ims.platformservice.application.whatsapp;

import com.custoking.ims.platformservice.application.whatsapp.OperationalWhatsapp.*;
import com.custoking.ims.platformservice.infrastructure.whatsapp.*;
import com.custoking.ims.platformservice.persistence.OperationalWhatsappRepository;
import com.custoking.ims.platformservice.security.ProjectorRls;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import java.util.function.Supplier;

/** Request-driven, at most10 total provider calls per trigger. No HTTP while a SQL transaction is open. */
@Service
public class OperationalWhatsappWorker {
    private final OperationalWhatsappRepository ledger;
    private final JdbcClient jdbc;
    private final OperationsDateAlertPolicyClient policy;
    private final MetaWhatsappClient provider;
    private final MetaWhatsappConfiguration configuration;
    private final TransactionTemplate step,outside;
    private record Work(int attempted,int used) { }
    public OperationalWhatsappWorker(OperationalWhatsappRepository ledger,JdbcClient jdbc,PlatformTransactionManager manager,
            OperationsDateAlertPolicyClient policy,MetaWhatsappClient provider,MetaWhatsappConfiguration configuration) {
        this.ledger=ledger;this.jdbc=jdbc;this.policy=policy;this.provider=provider;this.configuration=configuration;
        step=new TransactionTemplate(manager);step.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);step.setTimeout(10);
        outside=new TransactionTemplate(manager);outside.setPropagationBehavior(TransactionDefinition.PROPAGATION_NOT_SUPPORTED);
    }
    private <T>T db(Supplier<T> action) {return step.execute(status->{ProjectorRls.allow(jdbc);return action.get();});}
    public int drainBatch() {
        Integer result=outside.execute(ignored->{
            int work=0,attempted=0;
            while(work<10) {
                var claimed=db(ledger::claim);if(claimed.isEmpty()) break;
                EventClaim claim=claimed.get();
                try {
                    Work processed=process(claim,10-work);attempted+=processed.attempted();work+=processed.used();
                } finally {db(()->{ledger.release(claim);return null;});}
            }
            return attempted;
        });return result==null?0:result;
    }
    private Work process(EventClaim claim,int allowance) {
        if(!db(()->ledger.enforceAdmission(claim))) return new Work(0,1);
        DateAlertPolicy first;
        try {first=policy.resolve(claim.event());}
        catch(RuntimeException unavailable) {db(()->{ledger.defer(claim);return null;});return new Work(0,1);}
        db(()->{ledger.prepare(claim,first);return null;});
        if(claim.mode()!=Mode.LIVE || "SUPPRESSED".equals(first.disposition())) return new Work(0,1);
        if(!configuration.ready()) {db(()->{ledger.block(claim,"PROVIDER_NOT_READY");return null;});return new Work(0,1);}
        int attempted=0,checked=0;
        // Suppressed logical recipients also consume bounded work, so a pathological policy cannot spin forever.
        while(checked<allowance) {
            var key=db(()->ledger.nextQueued(claim));if(key.isEmpty()) break;
            checked++;
            DateAlertPolicy current;
            try {current=policy.resolve(claim.event());}
            catch(RuntimeException unavailable) {db(()->{ledger.defer(claim);return null;});break;}
            var reserved=db(()->ledger.reserve(claim,key.get(),current,configuration.feeUnits(),configuration.accountId(),configuration.senderId()));
            if(reserved.isEmpty()) {
                var next=db(()->ledger.nextQueued(claim));
                if(next.isPresent() && next.get().equals(key.get())) break;
                continue;
            }
            attempted++;
            Outcome outcome;
            try {outcome=provider.submit(reserved.get(),claim.event(),current);}
            catch(RuntimeException uncertain) {outcome=new Outcome("UNKNOWN",null,"SUBMISSION_UNCERTAIN");}
            if(outcome==null) outcome=new Outcome("UNKNOWN",null,"SUBMISSION_UNCERTAIN");
            Outcome observed=outcome;
            boolean configurationFailure="REJECTED".equals(observed.kind()) && "PROVIDER_CONFIGURATION_REJECTED".equals(observed.reason());
            db(()->{
                if(configurationFailure) {ledger.pauseForProviderFailure(claim.event().eventId());ledger.block(claim,"PROVIDER_CONFIGURATION_REJECTED");}
                ledger.complete(reserved.get().attemptId(),observed);return null;
            });
            if(configurationFailure) break;
        }
        return new Work(attempted,Math.max(1,checked));
    }
}
