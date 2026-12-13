package com.custoking.ims.identityservice.persistence;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import java.util.Set;

@Repository
public class TelegramAuthorityRepository {
    private final JdbcClient jdbc;
    public TelegramAuthorityRepository(JdbcClient jdbc) {this.jdbc=jdbc;}
    public boolean allowed(long userId,String role,String permission) {
        if(userId<=0||role==null||permission==null||!Set.of("OPERATIONS","OPERATOR_SUPERADMIN").contains(role)
                ||!Set.of("telegram:read","telegram:send","telegram:manage").contains(permission)
                ||role.equals("OPERATIONS")&&permission.equals("telegram:manage")) return false;
        return Boolean.TRUE.equals(jdbc.sql("""
                SELECT EXISTS (
                  SELECT 1 FROM identity.app_users u
                  JOIN identity.user_role_assignments a ON a.user_id=u.id
                  JOIN identity.roles r ON r.id=a.role_id AND upper(r.name)=:role
                  JOIN identity.role_permissions rp ON rp.role_id=r.id
                  JOIN identity.permissions p ON p.id=rp.permission_id AND p.code=:permission
                  WHERE u.id=:id AND u.deleted_at IS NULL AND upper(u.role)=:role
                    AND a.active AND a.revoked_at IS NULL
                    AND (a.valid_from IS NULL OR a.valid_from<=now())
                    AND (a.valid_until IS NULL OR a.valid_until>=now())
                    AND a.zone_id IS NULL
                    AND ((:role='OPERATOR_SUPERADMIN' AND a.school_id IS NULL)
                      OR (:role='OPERATIONS' AND a.school_id IS NOT NULL))
                )
                """).param("id",userId).param("role",role).param("permission",permission).query(Boolean.class).single());
    }
}
