package com.custoking.ims.identityservice.persistence;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.annotation.Transactional;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties={"app.jwt-secret=integration-test-jwt-secret-AAAABBBBCCCC1234","identity.introspection-token=it-token","identity.tenant-school.base-url=http://localhost:19999","identity.tenant-school.token=it-ts-token"})
@org.springframework.test.annotation.DirtiesContext(classMode=org.springframework.test.annotation.DirtiesContext.ClassMode.AFTER_CLASS)
@Testcontainers(disabledWithoutDocker=true)
@Transactional
class TelegramAuthorityIntegrationTest {
    @Container static final PostgreSQLContainer<?> PG=new PostgreSQLContainer<>("postgres:16").withUsername("owner").withPassword("owner");
    @DynamicPropertySource static void datasource(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url",PG::getJdbcUrl);r.add("spring.datasource.username",PG::getUsername);r.add("spring.datasource.password",PG::getPassword);
        r.add("spring.flyway.url",PG::getJdbcUrl);r.add("spring.flyway.user",PG::getUsername);r.add("spring.flyway.password",PG::getPassword);
    }
    @Autowired JdbcClient jdbc;
    @Autowired TelegramAuthorityRepository authority;
    private long user(String role) {return jdbc.sql("INSERT INTO identity.app_users(full_name,email,password_hash,role,created_at) VALUES('Synthetic Telegram',:email,'not-a-login',:role,now()) RETURNING id")
            .param("email",UUID.randomUUID()+"@example.invalid").param("role",role).query(Long.class).single();}
    private long assign(long user,String role,Long school) {return jdbc.sql("INSERT INTO identity.user_role_assignments(user_id,role_id,school_id) SELECT :user,id,:school FROM identity.roles WHERE name=:role RETURNING id")
            .param("user",user).param("school",school,java.sql.Types.BIGINT).param("role",role).query(Long.class).single();}
    @Test void operatorNeedsCurrentPrimaryRoleAssignmentAndExplicitSendGrant() {
        long u=user("OPERATIONS");assertFalse(authority.allowed(u,"OPERATIONS","telegram:send"));assign(u,"OPERATIONS",1L);
        assertTrue(authority.allowed(u,"OPERATIONS","telegram:read"));assertTrue(authority.allowed(u,"OPERATIONS","telegram:send"));assertFalse(authority.allowed(u,"OPERATIONS","telegram:manage"));
        jdbc.sql("DELETE FROM identity.role_permissions WHERE role_id=(SELECT id FROM identity.roles WHERE name='OPERATIONS') AND permission_id=(SELECT id FROM identity.permissions WHERE code='telegram:send')").update();
        assertFalse(authority.allowed(u,"OPERATIONS","telegram:send"));
    }
    @Test void revokedExpiredFutureAndInactiveAssignmentsCannotSend() {
        long u=user("OPERATIONS"),a=assign(u,"OPERATIONS",1L);
        for(String change:new String[]{"active=false","active=true,revoked_at=now()","revoked_at=null,valid_until=now()-interval '1 second'","valid_until=null,valid_from=now()+interval '1 day'"}) {
            jdbc.sql("UPDATE identity.user_role_assignments SET "+change+" WHERE id=:id").param("id",a).update();assertFalse(authority.allowed(u,"OPERATIONS","telegram:send"));
        }
    }
    @Test void superadminAndSchoolRolesCannotBorrowAnOperatorAssignment() {
        for(String role:new String[]{"SUPERADMIN","ADMIN"}) {long u=user(role);assign(u,"OPERATIONS",1L);assertFalse(authority.allowed(u,"OPERATIONS","telegram:send"));}
    }
    @Test void osaRequiresAnUnscopedActiveAssignmentAndDisabledAccountsFailClosed() {
        long u=user("OPERATOR_SUPERADMIN"),a=assign(u,"OPERATOR_SUPERADMIN",null);
        assertTrue(authority.allowed(u,"OPERATOR_SUPERADMIN","telegram:manage"));
        jdbc.sql("SAVEPOINT invalid_scope").update();
        assertThrows(org.springframework.dao.DataAccessException.class,()->jdbc.sql("UPDATE identity.user_role_assignments SET school_id=1 WHERE id=:id").param("id",a).update());
        jdbc.sql("ROLLBACK TO SAVEPOINT invalid_scope").update();
        assertTrue(authority.allowed(u,"OPERATOR_SUPERADMIN","telegram:send"));
        jdbc.sql("UPDATE identity.app_users SET deleted_at=now() WHERE id=:id").param("id",u).update();assertFalse(authority.allowed(u,"OPERATOR_SUPERADMIN","telegram:send"));
    }
    @Test void unrelatedPermissionsAndRolesAreNeverAnAuthorityOracle() {
        long u=user("OPERATOR_SUPERADMIN");assign(u,"OPERATOR_SUPERADMIN",null);
        assertFalse(authority.allowed(u,"OPERATOR_SUPERADMIN","user:create"));assertFalse(authority.allowed(u,"SUPERADMIN","telegram:read"));assertFalse(authority.allowed(0,"OPERATIONS","telegram:send"));
    }
}
