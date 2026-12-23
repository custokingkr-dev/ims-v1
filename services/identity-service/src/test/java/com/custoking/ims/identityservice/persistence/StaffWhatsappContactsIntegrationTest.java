package com.custoking.ims.identityservice.persistence;

import com.custoking.ims.identityservice.security.TenantContext;
import com.custoking.ims.identityservice.security.TenantContextFilter;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.UUID;

import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** Real migrated owner database and HTTP boundary; no provider or credentials are used. */
@SpringBootTest(properties = {
        "app.jwt-secret=integration-test-jwt-secret-AAAABBBBCCCC1234",
        "identity.introspection-token=it-token",
        "identity.tenant-school.base-url=http://localhost:19999",
        "identity.tenant-school.token=it-ts-token"
})
@org.springframework.test.annotation.DirtiesContext(classMode = org.springframework.test.annotation.DirtiesContext.ClassMode.AFTER_CLASS)
@Testcontainers(disabledWithoutDocker = true)
@Transactional
class StaffWhatsappContactsIntegrationTest {
    @Container static final PostgreSQLContainer<?> PG = new PostgreSQLContainer<>("postgres:16")
            .withUsername("owner").withPassword("owner");
    @DynamicPropertySource static void datasource(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url", PG::getJdbcUrl);
        r.add("spring.datasource.username", PG::getUsername);
        r.add("spring.datasource.password", PG::getPassword);
        r.add("spring.flyway.url", PG::getJdbcUrl);
        r.add("spring.flyway.user", PG::getUsername);
        r.add("spring.flyway.password", PG::getPassword);
    }
    @Autowired WebApplicationContext context;
    @Autowired JdbcClient jdbc;
    MockMvc mvc;
    @BeforeEach void http() { mvc = MockMvcBuilders.webAppContextSetup(context).addFilters(new TenantContextFilter()).build(); }
    @AfterEach void clear() { TenantContext.clear(); }

    @Test void ownContactStartsDisabledWithoutExposingAuthenticationFields() throws Exception {
        long user = user("OPERATIONS");
        mvc.perform(as(get("/api/v1/users/me/whatsapp-contact"), user, "OPERATIONS"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.userId").value(user))
                .andExpect(jsonPath("$.enabled").value(false)).andExpect(jsonPath("$.version").value(0))
                .andExpect(jsonPath("$.phone").isEmpty()).andExpect(jsonPath("$.email").doesNotExist())
                .andExpect(jsonPath("$.passwordHash").doesNotExist());
    }

    @Test void audienceSummaryCountsOnlyActiveConsentingPrimaryOperatorSuperadmins() throws Exception {
        long actor=user("OPERATOR_SUPERADMIN"), active=user("OPERATOR_SUPERADMIN"), expired=user("OPERATOR_SUPERADMIN"), operator=user("OPERATIONS");
        assign(active,"OPERATOR_SUPERADMIN",null,null);assign(expired,"OPERATOR_SUPERADMIN",null,null);
        for(long id:new long[]{active,expired,operator}) mvc.perform(as(put("/api/v1/users/me/whatsapp-contact"),id,id==operator?"OPERATIONS":"OPERATOR_SUPERADMIN")
                .content(body("+919876543210",true,0,true))).andExpect(status().isOk());
        jdbc.sql("UPDATE identity.user_role_assignments SET valid_until=now()-interval '1 hour' WHERE user_id=:id").param("id",expired).update();
        mvc.perform(as(get("/api/v1/users/whatsapp-contacts/summary"),actor,"OPERATOR_SUPERADMIN"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.activeOptedInOperatorSuperadminCount").value(1))
                .andExpect(jsonPath("$.phone").doesNotExist());
        mvc.perform(as(get("/api/v1/users/whatsapp-contacts/summary"),operator,"OPERATIONS")).andExpect(status().isForbidden());
        mvc.perform(as(get("/api/v1/users/whatsapp-contacts/summary"),user("SUPERADMIN"),"SUPERADMIN")).andExpect(status().isForbidden());
    }

    @Test void consentedInternationalContactIsSavedWithoutChangingCredentials() throws Exception {
        long user = user("OPERATIONS");
        mvc.perform(as(put("/api/v1/users/me/whatsapp-contact"), user, "OPERATIONS")
                        .content(body("+91 98765 43210", true, 0, true)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.phone").value("+919876543210"))
                .andExpect(jsonPath("$.enabled").value(true)).andExpect(jsonPath("$.version").value(1))
                .andExpect(jsonPath("$.consentedAt").isNotEmpty());
        org.assertj.core.api.Assertions.assertThat(jdbc.sql("SELECT password_hash FROM identity.app_users WHERE id=:id")
                .param("id", user).query(String.class).single()).isEqualTo("not-a-usable-password-hash");
    }

    @Test void staleWriteCannotReplaceTheSavedContact() throws Exception {
        long user = user("OPERATIONS");
        mvc.perform(as(put("/api/v1/users/me/whatsapp-contact"), user, "OPERATIONS")
                .content(body("+919876543210", true, 0, true))).andExpect(status().isOk());
        mvc.perform(as(put("/api/v1/users/me/whatsapp-contact"), user, "OPERATIONS")
                .content(body("+919876543211", true, 0, true))).andExpect(status().isConflict());
        mvc.perform(as(get("/api/v1/users/me/whatsapp-contact"), user, "OPERATIONS"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.phone").value("+919876543210"));
    }

    @Test void enablingOrReplacingAnEnabledDestinationRequiresExplicitConsent() throws Exception {
        long user = user("OPERATIONS");
        mvc.perform(as(put("/api/v1/users/me/whatsapp-contact"), user, "OPERATIONS")
                .content(body("+919876543210", true, 0, false))).andExpect(status().isBadRequest());
    }

    @Test void localOrMalformedNumbersCannotBeEnabled() throws Exception {
        long user = user("OPERATIONS");
        for (String phone : new String[]{"9876543210", "+0000000000", "+91abc9876543210", "+1234567890123456"}) {
            mvc.perform(as(put("/api/v1/users/me/whatsapp-contact"), user, "OPERATIONS")
                    .content(body(phone, true, 0, true))).andExpect(status().isBadRequest());
        }
    }

    @Test void staffMayOptOutWithoutRepeatingConsent() throws Exception {
        long user = user("OPERATIONS");
        mvc.perform(as(put("/api/v1/users/me/whatsapp-contact"), user, "OPERATIONS")
                .content(body("+919876543210", true, 0, true))).andExpect(status().isOk());
        mvc.perform(as(put("/api/v1/users/me/whatsapp-contact"), user, "OPERATIONS")
                .content(body("+919876543210", false, 1, false)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.enabled").value(false))
                .andExpect(jsonPath("$.version").value(2));
    }

    @Test void changingAnEnabledNumberRequiresFreshConsentAndMissingVersionRequiresReread() throws Exception {
        long user = user("OPERATIONS");
        mvc.perform(as(put("/api/v1/users/me/whatsapp-contact"), user, "OPERATIONS")
                .content(body("+919876543210", true, 0, true))).andExpect(status().isOk());
        mvc.perform(as(put("/api/v1/users/me/whatsapp-contact"), user, "OPERATIONS")
                .content(body("+919876543211", true, 1, false))).andExpect(status().isBadRequest());
        mvc.perform(as(put("/api/v1/users/me/whatsapp-contact"), user, "OPERATIONS")
                .content("{\"phone\":\"+919876543210\",\"enabled\":false}"))
                .andExpect(status().isPreconditionRequired());
    }

    @Test void managerListingContainsOrdinaryOperatorsAndSelfButNoOtherPlatformPhone() throws Exception {
        long actor = user("OPERATOR_SUPERADMIN"), other = user("OPERATOR_SUPERADMIN");
        long operator = user("OPERATIONS");
        mvc.perform(as(get("/api/v1/users/whatsapp-contacts?limit=200"), actor, "OPERATOR_SUPERADMIN"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.userId == "+actor+")]", hasSize(1)))
                .andExpect(jsonPath("$[?(@.userId == "+operator+")]", hasSize(1)))
                .andExpect(jsonPath("$[?(@.userId == "+other+")]", hasSize(0)));
    }

    @Test
    @Transactional(propagation=org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED)
    void concurrentFirstUpdatesHaveOneWinnerAndOneConflict() throws Exception {
        long user = user("OPERATIONS");
        var pool = java.util.concurrent.Executors.newFixedThreadPool(2);
        var ready = new java.util.concurrent.CountDownLatch(2);
        var start = new java.util.concurrent.CountDownLatch(1);
        try {
            java.util.List<java.util.concurrent.Future<Integer>> results = new java.util.ArrayList<>();
            for (String phone : new String[]{"+919876543210", "+919876543211"}) {
                results.add(pool.submit(() -> {
                    ready.countDown();
                    if (!start.await(10, java.util.concurrent.TimeUnit.SECONDS)) throw new IllegalStateException("start timeout");
                    return mvc.perform(as(put("/api/v1/users/me/whatsapp-contact"), user, "OPERATIONS")
                            .content(body(phone, true, 0, true))).andReturn().getResponse().getStatus();
                }));
            }
            org.assertj.core.api.Assertions.assertThat(ready.await(10,java.util.concurrent.TimeUnit.SECONDS)).isTrue();
            start.countDown();
            org.assertj.core.api.Assertions.assertThat(java.util.List.of(results.get(0).get(15,java.util.concurrent.TimeUnit.SECONDS),
                    results.get(1).get(15,java.util.concurrent.TimeUnit.SECONDS))).containsExactlyInAnyOrder(200,409);
        } finally {
            start.countDown();pool.shutdownNow();
            jdbc.sql("DELETE FROM identity.app_users WHERE id=:id").param("id",user).update();
        }
    }

    @Test void ordinaryOperatorCannotManageOtherStaff() throws Exception {
        long actor = user("OPERATIONS"), target = user("OPERATIONS");
        mvc.perform(as(put("/api/v1/users/whatsapp-contacts/"+target), actor, "OPERATIONS")
                .content(body("+919876543210", true, 0, true))).andExpect(status().isForbidden());
        mvc.perform(as(get("/api/v1/users/whatsapp-contacts"), actor, "OPERATIONS")).andExpect(status().isForbidden());
    }

    @Test void operatorSuperadminMayMaintainAnOrdinaryOperatorsContact() throws Exception {
        long actor = user("OPERATOR_SUPERADMIN"), target = user("OPERATIONS");
        mvc.perform(as(put("/api/v1/users/whatsapp-contacts/"+target), actor, "OPERATOR_SUPERADMIN")
                .content(body("+919876543210", true, 0, true)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.userId").value(target));
    }

    @Test void anotherOperatorSuperadminAndThePrimarySuperadminRemainProtected() throws Exception {
        long actor = user("OPERATOR_SUPERADMIN");
        for (String role : new String[]{"OPERATOR_SUPERADMIN", "SUPERADMIN"}) {
            long target = user(role);
            mvc.perform(as(put("/api/v1/users/whatsapp-contacts/"+target), actor, "OPERATOR_SUPERADMIN")
                    .content(body("+919876543210", true, 0, true))).andExpect(status().isForbidden());
        }
        long root = user("SUPERADMIN");
        mvc.perform(as(get("/api/v1/users/me/whatsapp-contact"), root, "SUPERADMIN")).andExpect(status().isForbidden());
    }

    @Test void internalRecipientsUseCurrentAssignmentsAndIncludeMissingContactCandidates() throws Exception {
        long operator = user("OPERATIONS"), osa = user("OPERATOR_SUPERADMIN");
        assign(operator, "OPERATIONS", 4001L, "TIES");
        assign(osa, "OPERATOR_SUPERADMIN", null, null);
        mvc.perform(post("/api/v1/internal/operator-directory/whatsapp-recipients")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"schoolId\":4001,\"catalogCategory\":\"TIES\",\"operatorUserId\":"+operator+"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$", hasSize(2)))
                .andExpect(jsonPath("$[?(@.userId == "+operator+")].enabled").value(org.hamcrest.Matchers.contains(false)))
                .andExpect(jsonPath("$[?(@.userId == "+osa+")].enabled").value(org.hamcrest.Matchers.contains(false)));
        jdbc.sql("UPDATE identity.user_role_assignments SET revoked_at=now(), active=false WHERE user_id=:id")
                .param("id", operator).update();
        mvc.perform(post("/api/v1/internal/operator-directory/whatsapp-recipients")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"schoolId\":4001,\"catalogCategory\":\"TIES\",\"operatorUserId\":"+operator+"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].userId").value(osa));
    }

    @Test void malformedInternalCategoryIsAClientError() throws Exception {
        mvc.perform(post("/api/v1/internal/operator-directory/whatsapp-recipients")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"schoolId\":4001,\"catalogCategory\":\"bad category\",\"operatorUserId\":null}"))
                .andExpect(status().isBadRequest());
    }

    private MockHttpServletRequestBuilder as(MockHttpServletRequestBuilder request, long user, String role) {
        return request.header("X-Identity-Service-Token", "it-token")
                .header("X-Authenticated-User-Id", Long.toString(user)).header("X-Authenticated-Role", role)
                .header("X-Authenticated-Permissions", "user:read,user:update,operator:read,notification:read")
                .contentType(MediaType.APPLICATION_JSON);
    }
    private static String body(String phone, boolean enabled, long version, boolean consent) {
        return "{\"phone\":\""+phone+"\",\"enabled\":"+enabled+",\"expectedVersion\":"+version+",\"consentConfirmed\":"+consent+"}";
    }
    private long user(String role) {
        return jdbc.sql("""
                INSERT INTO identity.app_users(full_name,email,password_hash,role,created_at)
                VALUES ('Fixture Staff',:email,'not-a-usable-password-hash',:role,now()) RETURNING id
                """).param("email", UUID.randomUUID()+"@example.test").param("role",role).query(Long.class).single();
    }
    private void assign(long user, String role, Long school, String category) {
        jdbc.sql("""
                INSERT INTO identity.user_role_assignments(user_id,role_id,school_id,catalog_category,active)
                SELECT :user,id,:school,:category,true FROM identity.roles WHERE upper(name)=:role
                """).param("user",user).param("school",school).param("category",category).param("role",role).update();
    }
}
