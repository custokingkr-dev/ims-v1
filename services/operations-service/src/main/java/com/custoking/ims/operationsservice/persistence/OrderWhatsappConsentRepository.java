package com.custoking.ims.operationsservice.persistence;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

@Repository
public class OrderWhatsappConsentRepository {
    public record Consent(boolean enabled,String phoneHash,long version,OffsetDateTime consentedAt) { }
    public record Identity(String key,String role,Long userId) { }
    private final JdbcClient jdbc;
    private final String schema;
    public OrderWhatsappConsentRepository(JdbcClient jdbc,@Value("${workflow.db.schema:workflow}") String schema) {
        if(!schema.matches("[A-Za-z_][A-Za-z0-9_]*")) throw new IllegalArgumentException("Invalid workflow schema");
        this.jdbc=jdbc;this.schema=schema;
    }
    public Consent find(long instance) {
        return jdbc.sql("SELECT enabled,phone_hash,version,consented_at FROM "+schema+".order_school_whatsapp_consent WHERE instance_id=:id")
                .param("id",instance).query((rs,n)->new Consent(rs.getBoolean(1),rs.getString(2),rs.getLong(3),rs.getObject(4,OffsetDateTime.class)))
                .optional().orElse(new Consent(false,null,0,null));
    }
    /** Tracker lock serializes first consent creation and updates. */
    public void save(long instance,long school,boolean enabled,String hash,long actor) {
        jdbc.sql("INSERT INTO "+schema+".order_school_whatsapp_consent(instance_id,school_id,enabled,phone_hash,version,consented_by,consented_at) "
                +"VALUES(:id,:school,:enabled,:hash,1,:actor,CASE WHEN :enabled THEN now() ELSE NULL END) ON CONFLICT(instance_id) DO UPDATE "
                +"SET enabled=EXCLUDED.enabled,phone_hash=EXCLUDED.phone_hash,version=order_school_whatsapp_consent.version+1,consented_by=EXCLUDED.consented_by,consented_at=EXCLUDED.consented_at")
                .param("id",instance).param("school",school).param("enabled",enabled).param("hash",hash).param("actor",actor).update();
    }
    public void invalidate(long instance) {
        jdbc.sql("UPDATE "+schema+".order_school_whatsapp_consent SET enabled=false,version=version+1,consented_at=NULL WHERE instance_id=:id AND enabled")
                .param("id",instance).update();
    }
    public List<Identity> freeze(UUID event,long school,List<Identity> proposed) {
        boolean resolved=jdbc.sql("SELECT recipients_resolved FROM "+schema+".order_date_alerts WHERE event_id=:id FOR UPDATE")
                .param("id",event).query(Boolean.class).single();
        if(!resolved) {
            for(Identity identity:proposed) jdbc.sql("INSERT INTO "+schema+".order_date_alert_identities(event_id,school_id,recipient_key,recipient_role,user_id) VALUES(:event,:school,:key,:role,:user)")
                    .param("event",event).param("school",school).param("key",identity.key()).param("role",identity.role()).param("user",identity.userId()).update();
            jdbc.sql("UPDATE "+schema+".order_date_alerts SET recipients_resolved=true WHERE event_id=:id").param("id",event).update();
        }
        return jdbc.sql("SELECT recipient_key,recipient_role,user_id FROM "+schema+".order_date_alert_identities WHERE event_id=:id ORDER BY CASE WHEN recipient_key='SCHOOL' THEN 0 ELSE 1 END,recipient_key")
                .param("id",event).query((rs,n)->new Identity(rs.getString(1),rs.getString(2),rs.getObject(3,Long.class))).list();
    }
}
