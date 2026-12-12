package com.custoking.ims.operationsservice.persistence;

import com.custoking.ims.operationsservice.application.whatsapp.OrderDateAlertEvent;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import java.time.ZoneOffset;

@Repository
public class OrderDateAlertRepository {
    private final JdbcClient jdbc;
    private final String table;
    public OrderDateAlertRepository(JdbcClient jdbc,@Value("${workflow.db.schema:workflow}") String schema) {
        if (!schema.matches("[A-Za-z_][A-Za-z0-9_]*")) throw new IllegalArgumentException("Invalid workflow schema");
        this.jdbc=jdbc;this.table=schema+".order_date_alerts";
    }
    /** Caller holds the same tracker transaction which saved this version; failures roll back both writes. */
    public void record(long instanceId, OrderDateAlertEvent event) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) throw new IllegalStateException("Date alert must share the date save transaction");
        jdbc.sql("INSERT INTO "+table+" (event_id,instance_id,school_id,order_id,category_code,step_order,step_title,step_version,old_date,new_date,actor_id,occurred_at,next_attempt_at) "
                        +"VALUES (:event,:instance,:school,:order,:category,:step,:title,:version,:before,:after,:actor,:at,:at)")
                .param("event",event.eventId()).param("instance",instanceId).param("school",event.schoolId()).param("order",event.orderId())
                .param("category",event.categoryCode()).param("step",event.stepOrder()).param("title",event.stepTitle())
                .param("version",event.stepVersion()).param("before",event.oldDate()).param("after",event.newDate())
                .param("actor",event.actorId()).param("at",event.occurredAt().atOffset(ZoneOffset.UTC)).update();
    }
}
