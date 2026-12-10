package com.custoking.ims.identityservice.api;

import com.custoking.ims.identityservice.persistence.UserDirectoryReadRepository;
import com.custoking.ims.identityservice.security.TenantContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class UserDirectoryValidationTest {

    private static final String VALID_TOKEN = "identity-token";

    UserDirectoryReadRepository users;
    MockMvc mvc;

    @BeforeEach
    void setUp() {
        // These tests assert request-mapping/response behavior, not authorization; the caller
        // is set to OPERATOR_SUPERADMIN so the (separately tested) requireOperatorSuperAdmin() gate is satisfied.
        TenantContext.set(new TenantContext(7L, "authenticated-admin@custoking.com", "OPERATOR_SUPERADMIN", null, null, java.util.Set.of("workspace:access","user:read","user:create","user:update","user:disable","user:reset_password","role:read","role:create","role:update","role:assign","role:revoke","permission:read","audit:read","operator:read")));
        users = mock(UserDirectoryReadRepository.class);
        UserDirectoryController controller = new UserDirectoryController(users, VALID_TOKEN);
        mvc = MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new ValidationExceptionHandler())
                .build();
    }

    @AfterEach
    void cleanup() {
        TenantContext.clear();
    }

    @Test
    void resetPassword_shortPassword_returns400() throws Exception {
        mvc.perform(post("/api/v1/users/9/password-reset")
                        .header("X-Identity-Service-Token", VALID_TOKEN)
                        .contentType("application/json")
                        .content("{\"password\":\"x\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Validation failed"))
                .andExpect(jsonPath("$.fieldErrors.password").exists());
        verify(users, never()).resetPassword(anyLong(), any(), any(), any());
    }

    @Test
    void resetPassword_valid_callsRepositoryWithAuthenticatedActorIgnoringClientSuppliedFields() throws Exception {
        mvc.perform(post("/api/v1/users/9/password-reset")
                        .header("X-Identity-Service-Token", VALID_TOKEN)
                        .contentType("application/json")
                        .content("{\"password\":\"longenough\",\"actorId\":1,\"actorEmail\":\"spoofed@custoking.com\"}"))
                .andExpect(status().isNoContent());
        verify(users).resetPassword(eq(9L), eq("longenough"), eq(7L), eq("authenticated-admin@custoking.com"));
    }
}
