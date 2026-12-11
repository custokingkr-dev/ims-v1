package com.custoking.ims.identityservice.api;

import com.custoking.ims.identityservice.api.compat.IdentityPublicCompatibilityController;
import com.custoking.ims.identityservice.application.OperatorDirectory;
import com.custoking.ims.identityservice.infrastructure.TenantSchoolClient;
import com.custoking.ims.identityservice.persistence.*;
import com.custoking.ims.identityservice.security.TenantContextFilter;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;

class PlatformRoleAuthorizationTest {
    private final IdentityUserProvisioningRepository provisioning = mock(IdentityUserProvisioningRepository.class);
    private final RbacCommandRepository commands = mock(RbacCommandRepository.class);
    private final RbacReadRepository reads = mock(RbacReadRepository.class);
    private final UserDirectoryReadRepository users = mock(UserDirectoryReadRepository.class);
    private final OperatorDirectory operators = mock(OperatorDirectory.class);
    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(
            new IdentityProvisioningController(provisioning, "token"),
            new IdentityPublicCompatibilityController(provisioning, "token"),
            new RbacReadController(reads, commands, mock(TenantSchoolClient.class), "token"),
            new UserDirectoryController(users, "token"),
            new OperatorScopeController(commands, operators, "token"))
            .addFilters(new TenantContextFilter()).build();

    private MockHttpServletRequestBuilder as(MockHttpServletRequestBuilder request, String role, String permissions) {
        return request.header("X-Identity-Service-Token", "token")
                .header("X-Authenticated-User-Id", "7")
                .header("X-Authenticated-Role", role)
                .header("X-Authenticated-Permissions", permissions)
                .contentType(MediaType.APPLICATION_JSON);
    }

    @Test
    void superadminCannotAdministerAccountsRbacOrAliasesEvenWithStaleGrants() throws Exception {
        mvc.perform(as(post("/api/v1/users/provisioning/schools/4/users/ADMIN"), "SUPERADMIN", "user:create").content("{}"))
                .andExpect(status().isForbidden());
        mvc.perform(as(post("/api/v1/schools/4/operations-user"), "SUPERADMIN", "user:create").content("{}"))
                .andExpect(status().isForbidden());
        mvc.perform(as(post("/api/v1/rbac/users/9/roles/platform"), "SUPERADMIN", "role:assign").content("{\"role\":\"OPERATOR_SUPERADMIN\"}"))
                .andExpect(status().isForbidden());
        mvc.perform(as(patch("/api/v1/users/9"), "SUPERADMIN", "user:update").content("{\"fullName\":\"changed\"}"))
                .andExpect(status().isForbidden());
        mvc.perform(as(get("/api/v1/users"), "SUPERADMIN", "user:read")).andExpect(status().isForbidden());
        mvc.perform(as(get("/api/v1/rbac/roles"), "SUPERADMIN", "role:read")).andExpect(status().isForbidden());
        verifyNoInteractions(provisioning, commands, reads, users);
    }

    @Test
    void operatorSuperadminAdministersAccountsWithExplicitPermissionOnly() throws Exception {
        mvc.perform(as(post("/api/v1/users/provisioning/schools/4/users/ADMIN"), "OPERATOR_SUPERADMIN", "user:create").content("{}"))
                .andExpect(status().isCreated());
        mvc.perform(as(post("/api/v1/users/provisioning/zones/2/admin"), "OPERATOR_SUPERADMIN", "user:create").content("{}"))
                .andExpect(status().isCreated());
        mvc.perform(as(post("/api/v1/users/provisioning/platform/operator-superadmin"), "OPERATOR_SUPERADMIN", "user:create").content("{}"))
                .andExpect(status().isForbidden());
        mvc.perform(as(post("/api/v1/users/provisioning/schools/4/users/ADMIN"), "OPERATOR_SUPERADMIN", "").content("{}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void retainedSuperadminOperatorLookupDoesNotRequireGeneralRbacRead() throws Exception {
        when(operators.list(null, null)).thenReturn(java.util.List.of(new OperatorDirectoryRepository.OperatorRow(
                1, 19, "Order Operator", "private@example.com", 4, "NOTEBOOKS")));
        mvc.perform(as(get("/api/v1/rbac/operators"), "SUPERADMIN", "operator:read"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].userId").value(19))
                .andExpect(jsonPath("$[0].email").doesNotExist());
        verify(operators).list(null, null);
    }

    @Test
    void ordinaryOperatorCannotProvisionPlatformRole() throws Exception {
        mvc.perform(as(post("/api/v1/users/provisioning/platform/operator-superadmin"), "OPERATIONS", "user:create").content("{}"))
                .andExpect(status().isForbidden());
        verifyNoInteractions(provisioning);
    }

    @Test
    void onlySuperadminWithItsSpecificGrantCanCreateAnOperatorSuperadmin() throws Exception {
        when(provisioning.provisionOperatorSuperAdmin(anyMap())).thenReturn(java.util.Map.of(
                "userId", 91L, "email", "operator@example.com", "role", "OPERATOR_SUPERADMIN"));
        mvc.perform(as(post("/api/v1/users/provisioning/platform/operator-superadmin"), "SUPERADMIN", "operator-superadmin:create")
                .content("{\"fullName\":\"Operator\",\"email\":\"operator@example.com\",\"assignedBy\":999}"))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.userId").value(91));
        verify(provisioning).provisionOperatorSuperAdmin(argThat(body -> Long.valueOf(7).equals(body.get("assignedBy"))));
    }

    @Test
    void genericOrForgedCreationGrantsDoNotAuthorizeOtherPrincipals() throws Exception {
        for (String role : java.util.List.of("SUPERADMIN", "OPERATOR_SUPERADMIN", "ADMIN", "OPERATIONS")) {
            String grant = role.equals("SUPERADMIN") ? "user:create" : "user:create,operator-superadmin:create";
            mvc.perform(as(post("/api/v1/users/provisioning/platform/operator-superadmin"), role, grant).content("{}"))
                    .andExpect(status().isForbidden());
        }
        verifyNoInteractions(provisioning);
    }
}
