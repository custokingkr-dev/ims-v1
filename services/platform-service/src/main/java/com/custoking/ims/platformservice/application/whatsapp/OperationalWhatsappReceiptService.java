package com.custoking.ims.platformservice.application.whatsapp;

import com.custoking.ims.platformservice.infrastructure.whatsapp.MetaWhatsappReports.Receipt;
import com.custoking.ims.platformservice.infrastructure.whatsapp.MetaWhatsappErrors;
import com.custoking.ims.platformservice.persistence.OperationalWhatsappRepository;
import com.custoking.ims.platformservice.security.ProjectorRls;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import java.util.List;

/** Authentication and bounded parsing precede this atomic write. No unknown receipt creates delivery work. */
@Service
public class OperationalWhatsappReceiptService {
    private final OperationalWhatsappRepository ledger;
    private final JdbcClient jdbc;
    private final TransactionTemplate transaction;
    public OperationalWhatsappReceiptService(OperationalWhatsappRepository ledger,JdbcClient jdbc,PlatformTransactionManager manager) {
        this.ledger=ledger;this.jdbc=jdbc;transaction=new TransactionTemplate(manager);transaction.setTimeout(10);
        transaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }
    public void record(List<Receipt> receipts) {
        if(receipts==null || receipts.size()>1000) throw new IllegalArgumentException("Invalid receipt batch");
        if(receipts.isEmpty()) return;
        transaction.executeWithoutResult(status->{
            ProjectorRls.allow(jdbc);
            if(receipts.stream().anyMatch(receipt->MetaWhatsappErrors.configurationRejected(receipt.errorCode()))) ledger.lockSettingsForProviderReports();
            for(Receipt receipt:receipts) ledger.receiptAndPause(receipt.attemptId(),receipt.providerId(),receipt.accountId(),receipt.senderId(),receipt.recipient(),receipt.status(),receipt.at(),
                    MetaWhatsappErrors.configurationRejected(receipt.errorCode()));
        });
    }
}
