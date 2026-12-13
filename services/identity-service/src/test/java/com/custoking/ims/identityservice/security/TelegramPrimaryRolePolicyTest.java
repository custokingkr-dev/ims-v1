package com.custoking.ims.identityservice.security;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class TelegramPrimaryRolePolicyTest {
    @Test void onlyOperationalRolesMayHoldTelegramCapabilities() {
        for(String role:new String[]{"SUPERADMIN","ADMIN","TEACHER","ACCOUNTANT","ZONE_ADMIN"})
            for(String permission:new String[]{"telegram:read","telegram:send","telegram:manage"}) assertFalse(PrimaryRolePolicy.allows(role,permission),role+" "+permission);
        assertTrue(PrimaryRolePolicy.allows("OPERATIONS","telegram:read"));assertTrue(PrimaryRolePolicy.allows("OPERATIONS","telegram:send"));
        assertFalse(PrimaryRolePolicy.allows("OPERATIONS","telegram:manage"));assertTrue(PrimaryRolePolicy.allows("OPERATOR_SUPERADMIN","telegram:manage"));
        assertFalse(PrimaryRolePolicy.allows("OPERATOR_SUPERADMIN","telegram:unknown"));
    }
}
