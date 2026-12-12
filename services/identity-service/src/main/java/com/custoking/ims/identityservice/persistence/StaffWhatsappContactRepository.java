package com.custoking.ims.identityservice.persistence;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

/** Identity owns staff destinations; these fields never enter authentication/introspection responses. */
@Repository
public class StaffWhatsappContactRepository {
    private final JdbcClient jdbc;
    public StaffWhatsappContactRepository(JdbcClient jdbc) { this.jdbc=jdbc; }
    public record Contact(long userId, String fullName, String role, String phone, boolean enabled,
                          long version, OffsetDateTime consentedAt) { }
    private static final String SELECT = """
            SELECT u.id AS user_id,u.full_name,u.role,c.phone,COALESCE(c.enabled,false) AS enabled,
                   COALESCE(c.version,0) AS version,c.consented_at
            FROM identity.app_users u LEFT JOIN identity.staff_whatsapp_contacts c ON c.user_id=u.id
            WHERE u.deleted_at IS NULL
            """;
    public Optional<Contact> find(long userId) {
        return jdbc.sql(SELECT+" AND u.id=:id").param("id",userId).query(Contact.class).optional();
    }
    /** A separate first statement serializes contact writers before their fresh READ COMMITTED read. */
    public boolean lock(long userId) {
        return jdbc.sql("SELECT id FROM identity.app_users WHERE id=:id AND deleted_at IS NULL FOR UPDATE")
                .param("id",userId).query(Long.class).optional().isPresent();
    }
    public List<Contact> managed(long actorId, int limit) {
        return jdbc.sql(SELECT+" AND (upper(u.role)='OPERATIONS' OR u.id=:actor) ORDER BY u.full_name,u.id LIMIT :limit")
                .param("actor",actorId).param("limit",limit).query(Contact.class).list();
    }
    private static final String ACTIVE_OPERATOR_SUPERADMINS = """
                SELECT u.id FROM identity.app_users u
                WHERE u.deleted_at IS NULL AND upper(u.role)='OPERATOR_SUPERADMIN'
                  AND EXISTS (SELECT 1 FROM identity.user_role_assignments a JOIN identity.roles r ON r.id=a.role_id
                              WHERE a.user_id=u.id AND upper(r.name)='OPERATOR_SUPERADMIN'
                                AND a.active AND a.revoked_at IS NULL
                                AND (a.valid_from IS NULL OR a.valid_from<=now())
                                AND (a.valid_until IS NULL OR a.valid_until>=now()))
                """;
    public List<Long> activeOperatorSuperadmins() {
        return jdbc.sql(ACTIVE_OPERATOR_SUPERADMINS+" ORDER BY u.id LIMIT 201").query(Long.class).list();
    }
    public long activeOptedInOperatorSuperadminCount() {
        return jdbc.sql("SELECT count(*) FROM ("+ACTIVE_OPERATOR_SUPERADMINS+") a JOIN identity.staff_whatsapp_contacts c ON c.user_id=a.id "
                +"WHERE c.enabled AND c.consented_at IS NOT NULL AND c.phone ~ '^[+][1-9][0-9]{7,14}$'").query(Long.class).single();
    }
    public Contact save(long userId, String phone, boolean enabled, long nextVersion, Long actor) {
        jdbc.sql("""
                INSERT INTO identity.staff_whatsapp_contacts
                    (user_id,phone,enabled,version,consented_at,consented_by,updated_by)
                VALUES (:id,:phone,:enabled,:version,CASE WHEN :enabled THEN now() ELSE NULL END,
                        CASE WHEN :enabled THEN CAST(:actor AS bigint) ELSE NULL END,:actor)
                ON CONFLICT(user_id) DO UPDATE SET phone=excluded.phone,enabled=excluded.enabled,
                    version=excluded.version,consented_at=excluded.consented_at,consented_by=excluded.consented_by,
                    updated_at=now(),updated_by=excluded.updated_by
                """).param("id",userId).param("phone",phone).param("enabled",enabled)
                .param("version",nextVersion).param("actor",actor).update();
        jdbc.sql("""
                INSERT INTO identity.rbac_audit_log(event_type,actor_user_id,target_user_id,old_value,new_value)
                VALUES ('STAFF_WHATSAPP_CONTACT_UPDATED',:actor,:target,NULL,:summary)
                """).param("actor",actor).param("target",userId)
                .param("summary","enabled="+enabled+",version="+nextVersion).update();
        return find(userId).orElseThrow();
    }
}
