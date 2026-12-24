package com.custoking.ims.identityservice.api;

import com.custoking.ims.identityservice.infrastructure.TenantSchoolClient;
import com.custoking.ims.identityservice.persistence.IdentityUserProvisioningRepository;
import com.custoking.ims.identityservice.persistence.RbacCommandRepository;
import com.custoking.ims.identityservice.persistence.RbacReadRepository;
import com.custoking.ims.identityservice.persistence.UserDirectoryReadRepository;
import com.custoking.ims.identityservice.security.TenantContext;
import com.custoking.ims.identityservice.security.TenantContextFilter;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;
import java.util.Map;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * School Admins create and manage their own school's Accountant, Teacher and Viewer logins (owner
 * decision 2026-12-24). The controllers decide who may administer accounts and which school role a
 * School Admin may create; which existing account they may change is checked by the repository
 * (see SchoolAdminStaffLoginsIntegrationTest).
 */
class SchoolStaffLoginsAuthorizationTest {

    private static final String TOKEN = "identity-token";
    private static final String ADMIN_GRANTS = "user:read,user:create,user:update,user:disable,user:reset_password,role:read";

    private final IdentityUserProvisioningRepository provisioning = mock(IdentityUserProvisioningRepository.class);
    private final UserDirectoryReadRepository directory = mock(UserDirectoryReadRepository.class);
    private final RbacReadRepository rbac = mock(RbacReadRepository.class);
    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(
                    new IdentityProvisioningController(provisioning, TOKEN),
                    new UserDirectoryController(directory, TOKEN),
                    new RbacReadController(rbac, mock(RbacCommandRepository.class), mock(TenantSchoolClient.class), TOKEN))
            .addFilters(new TenantContextFilter())
            .build();

    @AfterEach void cleanup() { TenantContext.clear(); }

    private MockHttpServletRequestBuilder as(MockHttpServletRequestBuilder request, String role, String school, String permissions) {
        request.header("X-Identity-Service-Token", TOKEN).header("X-Authenticated-User-Id", "7")
                .header("X-Authenticated-Email", "admin@school.example").header("X-Authenticated-Role", role)
                .header("X-Authenticated-Permissions", permissions);
        return school == null ? request : request.header("X-Authenticated-School-Id", school);
    }

    private MockHttpServletRequestBuilder create(String path) {
        return post(path).contentType(MediaType.APPLICATION_JSON)
                .content("{\"fullName\":\"Staff\",\"email\":\"staff@school.example\",\"temporaryPassword\":\"Staff!Login2026x\"}");
    }

    @ParameterizedTest
    @ValueSource(strings = {"ACCOUNTANT", "TEACHER", "VIEWER"})
    void aSchoolAdminCreatesAStaffLoginInTheirOwnSchool(String role) throws Exception {
        when(provisioning.provisionSchoolUser(eq(4L), eq(role), any())).thenReturn(Map.of("userId", 21));
        mvc.perform(as(create("/api/v1/users/provisioning/schools/4/users/" + role), "ADMIN", "4", ADMIN_GRANTS))
                .andExpect(status().isCreated());
        verify(provisioning).provisionSchoolUser(eq(4L), eq(role), any());
    }

    @Test
    void theOlderSchoolAdminRoleMayCreateStaffLoginsToo() throws Exception {
        when(provisioning.provisionSchoolUser(eq(4L), eq("teacher"), any())).thenReturn(Map.of("userId", 22));
        mvc.perform(as(create("/api/v1/users/provisioning/schools/4/users/teacher"), "SCHOOL_ADMIN", "4", ADMIN_GRANTS))
                .andExpect(status().isCreated());
    }

    @ParameterizedTest
    @ValueSource(strings = {"ADMIN", "SCHOOL_ADMIN", "OPERATIONS", "ZONE_ADMIN", "OPERATOR_SUPERADMIN", "SUPERADMIN"})
    void aSchoolAdminCannotCreateAnyOtherRole(String role) throws Exception {
        mvc.perform(as(create("/api/v1/users/provisioning/schools/4/users/" + role), "ADMIN", "4", ADMIN_GRANTS))
                .andExpect(status().isForbidden());
        verify(provisioning, never()).provisionSchoolUser(any(), any(), any());
    }

    @Test
    void aSchoolAdminCannotCreateLoginsForAnotherSchool() throws Exception {
        mvc.perform(as(create("/api/v1/users/provisioning/schools/5/users/TEACHER"), "ADMIN", "4", ADMIN_GRANTS))
                .andExpect(status().isForbidden());
        mvc.perform(as(create("/api/v1/users/provisioning/schools/5/users/TEACHER"), "ADMIN", null, ADMIN_GRANTS))
                .andExpect(status().isForbidden());
        verify(provisioning, never()).provisionSchoolUser(any(), any(), any());
    }

    @Test
    void otherSchoolRolesAndAdminsWithoutUserCreateCannotCreateLogins() throws Exception {
        for (String role : List.of("TEACHER", "ACCOUNTANT", "VIEWER", "OPERATIONS", "ZONE_ADMIN")) {
            mvc.perform(as(create("/api/v1/users/provisioning/schools/4/users/TEACHER"), role, "4", ADMIN_GRANTS))
                    .andExpect(status().isForbidden());
        }
        mvc.perform(as(create("/api/v1/users/provisioning/schools/4/users/TEACHER"), "ADMIN", "4", "user:read"))
                .andExpect(status().isForbidden());
        verify(provisioning, never()).provisionSchoolUser(any(), any(), any());
    }

    @Test
    void aSchoolAdminReachesTheAccountActionsWhichThenCheckTheTarget() throws Exception {
        mvc.perform(as(patch("/api/v1/users/21").contentType(MediaType.APPLICATION_JSON).content("{\"fullName\":\"Renamed\"}"),
                "ADMIN", "4", ADMIN_GRANTS)).andExpect(status().isOk());
        verify(directory).updateProfile(eq(21L), eq("Renamed"), any(), eq(7L), eq("admin@school.example"));
        mvc.perform(as(post("/api/v1/users/21/password-reset").contentType(MediaType.APPLICATION_JSON)
                .content("{\"password\":\"Another!Pass2026\"}"), "ADMIN", "4", ADMIN_GRANTS)).andExpect(status().isNoContent());
        verify(directory).resetPassword(eq(21L), eq("Another!Pass2026"), eq(7L), any());
        mvc.perform(as(post("/api/v1/users/21/disable"), "ADMIN", "4", ADMIN_GRANTS)).andExpect(status().isNoContent());
        verify(directory).disableUser(eq(21L), eq(7L), any());
        mvc.perform(as(post("/api/v1/users/21/enable"), "SCHOOL_ADMIN", "4", ADMIN_GRANTS)).andExpect(status().isNoContent());
        verify(directory).enableUser(eq(21L), eq(7L), any());
    }

    @Test
    void staffCannotAdministerAccounts() throws Exception {
        for (String role : List.of("TEACHER", "ACCOUNTANT", "VIEWER", "OPERATIONS")) {
            mvc.perform(as(post("/api/v1/users/21/disable"), role, "4", ADMIN_GRANTS)).andExpect(status().isForbidden());
        }
        verify(directory, never()).disableUser(anyLong(), any(), any());
    }

    @Test
    void permissionsOfAnAccountOutsideTheCallersSchoolAreNotFound() throws Exception {
        when(rbac.userBelongsToSchool(9L, 4L)).thenReturn(false);
        when(rbac.userBelongsToSchool(21L, 4L)).thenReturn(true);
        when(rbac.effectivePermissions(eq(21L), eq(4L), any())).thenReturn(List.of("attendance:read"));
        mvc.perform(as(get("/api/v1/rbac/users/9/permissions"), "ADMIN", "4", ADMIN_GRANTS)).andExpect(status().isNotFound());
        verify(rbac, never()).effectivePermissions(eq(9L), any(), any());
        mvc.perform(as(get("/api/v1/rbac/users/21/permissions"), "ADMIN", "4", ADMIN_GRANTS)).andExpect(status().isOk());
    }
}
