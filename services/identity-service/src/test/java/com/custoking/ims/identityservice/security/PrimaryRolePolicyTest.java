package com.custoking.ims.identityservice.security;

import org.junit.jupiter.api.Test;
import java.util.List;
import static org.assertj.core.api.Assertions.assertThat;

class PrimaryRolePolicyTest {
    @Test void categoryManagementBelongsOnlyToTheTwoPlatformPrimaryRolesEvenWithStaleGrants() {
        for (String role : List.of("SUPERADMIN", "OPERATOR_SUPERADMIN")) {
            assertThat(PrimaryRolePolicy.allows(role, "vendor-category:manage")).as(role).isTrue();
        }
        for (String role : List.of("OPERATIONS", "ADMIN", "ZONE_ADMIN", "TEACHER", "VIEWER")) {
            assertThat(PrimaryRolePolicy.allows(role, "vendor-category:manage")).as(role).isFalse();
        }
        assertThat(PrimaryRolePolicy.allows("SUPERADMIN", "workflow:setup")).isFalse();
        assertThat(PrimaryRolePolicy.allows("OPERATOR_SUPERADMIN", "operator-superadmin:create")).isFalse();
    }
}
