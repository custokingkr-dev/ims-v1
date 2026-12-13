package com.custoking.ims.platformservice.application.telegram;

import com.custoking.ims.platformservice.security.ProjectorRls;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import java.util.function.Supplier;

/** Explicit owner scope, bounded transactions; HTTP callers use outside(). */
@Component
public class TelegramStore {
    private final TransactionTemplate transaction,outside;
    private final JdbcClient jdbc;
    public TelegramStore(JdbcClient jdbc,PlatformTransactionManager manager){
        this.jdbc=jdbc;transaction=new TransactionTemplate(manager);transaction.setTimeout(10);transaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        outside=new TransactionTemplate(manager);outside.setPropagationBehavior(TransactionDefinition.PROPAGATION_NOT_SUPPORTED);
    }
    public <T>T db(Supplier<T> action){return transaction.execute(status->{ProjectorRls.allow(jdbc);return action.get();});}
    public <T>T outside(Supplier<T> action){return outside.execute(status->action.get());}
}
