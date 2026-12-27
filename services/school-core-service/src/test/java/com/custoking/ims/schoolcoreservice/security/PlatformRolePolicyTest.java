package com.custoking.ims.schoolcoreservice.security;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import static org.assertj.core.api.Assertions.*;

class PlatformRolePolicyTest {
    @Test void orderExportsAndLineDesignUploadsAreNarrowExecutionPaths() {
        for(String prefix:java.util.List.of("catalog","supply")) {
            String base="/api/v1/"+prefix+"/orders/CK-1";
            assertThat(PlatformRolePolicy.allows("GET",base+"/export")).isTrue();
            assertThat(PlatformRolePolicy.allows("POST",base+"/lines/11111111-1111-4111-8111-111111111111/design")).isTrue();
            assertThat(PlatformRolePolicy.allows("POST",base+"/design-revisions")).isTrue();
            assertThat(PlatformRolePolicy.allows("POST",base+"/export")).isFalse();
            assertThat(PlatformRolePolicy.allows("DELETE",base+"/design-revisions")).isFalse();
            assertThat(PlatformRolePolicy.allows("POST",base+"/design-revisions/1")).isFalse();
            assertThat(PlatformRolePolicy.allows("DELETE",base+"/lines/11111111-1111-4111-8111-111111111111/design")).isFalse();
        }
    }
    @Test void superadminMayReadAndShareQuotationButCannotSaveIt() {
        for (String prefix : java.util.List.of("catalog", "supply")) {
            String base = "/api/v1/" + prefix + "/orders/CK-1/quotation";
            assertThat(PlatformRolePolicy.allows("GET", base)).isTrue();
            assertThat(PlatformRolePolicy.allows("PUT", base)).isFalse();
            assertThat(PlatformRolePolicy.allows("GET", base + "/download")).isTrue();
            for (String action : new String[]{"send", "reopen", "accept"}) assertThat(PlatformRolePolicy.allows("POST", base + "/" + action)).as(action).isTrue();
            assertThat(PlatformRolePolicy.allows("DELETE", base)).isFalse();
            assertThat(PlatformRolePolicy.allows("POST", base)).isFalse();
            assertThat(PlatformRolePolicy.allows("POST", base + "/download")).isFalse();
            assertThat(PlatformRolePolicy.allows("GET", base + "/send")).isFalse();
            assertThat(PlatformRolePolicy.allows("POST", base + "/send/extra")).isFalse();
        }
    }
    /** Invoices are Operator Superadmin's alone: issue, download, list, statistics, payment status and seller details. */
    @Test void superadminIsDeniedEveryInvoiceAndSellerPath() throws Exception {
        for (String prefix : java.util.List.of("catalog", "supply")) {
            String order = "/api/v1/" + prefix + "/orders/CK-1";
            for (String method : new String[]{"GET", "POST", "PUT", "PATCH", "DELETE"}) {
                assertThat(PlatformRolePolicy.allows(method, order + "/quotation/invoice")).as(method + " issue").isFalse();
                assertThat(PlatformRolePolicy.allows(method, order + "/invoice/download")).as(method + " download").isFalse();
                assertThat(PlatformRolePolicy.allows(method, order + "/invoice")).as(method + " invoice").isFalse();
            }
            // The quotation paths beside them stay open.
            assertThat(PlatformRolePolicy.allows("GET", order + "/quotation")).isTrue();
            assertThat(PlatformRolePolicy.allows("POST", order + "/quotation/accept")).isTrue();
            assertThat(PlatformRolePolicy.allows("GET", order + "/quotation/download")).isTrue();
        }
        for (String path : new String[]{"/api/v1/supply/order-invoices", "/api/v1/supply/order-invoices/stats",
                "/api/v1/supply/order-invoices/11111111-1111-4111-8111-111111111111/payment-status", "/api/v1/supply/invoice-seller-profile"}) {
            for (String method : new String[]{"GET", "POST", "PUT", "PATCH", "DELETE"}) {
                assertThat(PlatformRolePolicy.allows(method, path)).as(method + " " + path).isFalse();
            }
        }
        assertThat(PlatformRolePolicy.permits("invoice:create")).isFalse();
        assertThat(PlatformRolePolicy.permits("invoice:read")).isFalse();
        // Before the controller: even a session holding invoice:create is turned away.
        for (String[] action : new String[][]{{"POST", "/api/v1/supply/orders/CK-1/quotation/invoice"},
                {"GET", "/api/v1/supply/orders/CK-1/invoice/download"}, {"GET", "/api/v1/supply/order-invoices"},
                {"PUT", "/api/v1/supply/invoice-seller-profile"}}) {
            var request = new MockHttpServletRequest(action[0], action[1]);
            request.addHeader("X-Authenticated-Role", "SUPERADMIN");
            request.addHeader("X-Authenticated-User-Id", "7");
            request.addHeader("X-Authenticated-Permissions", SuperadminOrderTestPermissions.CSV + ",invoice:create,invoice:read");
            var response = new MockHttpServletResponse();
            var called = new AtomicBoolean();
            new TenantContextFilter().doFilter(request, response, (req, res) -> called.set(true));
            assertThat(response.getStatus()).as(action[1]).isEqualTo(403);
            assertThat(called).as(action[1]).isFalse();
        }
    }
    @Test void superadminStillDeniedBilling() {
        assertThat(PlatformRolePolicy.allows("GET", "/api/v1/sa/invoices")).isFalse();
        assertThat(PlatformRolePolicy.allows("POST", "/api/v1/billing/invoices")).isFalse();
    }
    @AfterEach void clear() { TenantContext.clear(); }

    @Test void removedAdministrationIsDeniedBeforeTheControllerDespiteStalePermissions() throws Exception {
        for (String path : new String[]{"/api/v1/student-photo-imports", "/api/v1/students/export/context",
                "/api/v1/sa/schools/12", "/api/v1/supply/product-catalog/admin/categories", "/api/v1/schools"}) {
            var request = new MockHttpServletRequest("GET", path);
            request.addHeader("X-Authenticated-Role", "SUPERADMIN");
            request.addHeader("X-Authenticated-User-Id", "7");
            request.addHeader("X-Authenticated-Permissions", "platform:admin,school:read,student:photo-import,student:export,catalog:manage");
            var response = new MockHttpServletResponse();
            var called = new AtomicBoolean();
            new TenantContextFilter().doFilter(request, response, (req, res) -> called.set(true));
            assertThat(response.getStatus()).as(path).isEqualTo(403);
            assertThat(called).isFalse();
        }
    }

    @Test void theRetainedOrderActionsAreAvailableButCreatingANewOrderIsNot() throws Exception {
        for (String[] action : new String[][]{{"GET", "/api/v1/catalog/orders/page"},
                {"GET", "/api/v1/supply/orders/CK-3/tracker-summary"},
                {"POST", "/api/v1/catalog/orders/CK-3/superadmin-approve"},
                {"POST", "/api/v1/catalog/orders/CK-3/assets"},
                {"POST", "/api/v1/catalog/orders/CK-3/design-revisions"},
                {"PUT", "/api/v1/supply/orders/CK-3/quote"},
                {"PATCH", "/api/v1/sa/orders/CK-7/status"}}) {
            var request = new MockHttpServletRequest(action[0], action[1]);
            request.addHeader("X-Authenticated-Role", "SUPERADMIN");
            request.addHeader("X-Authenticated-Permissions", SuperadminOrderTestPermissions.CSV);
            var called = new AtomicBoolean();
            new TenantContextFilter().doFilter(request, new MockHttpServletResponse(), (req, res) -> called.set(true));
            assertThat(called).as(action[1]).isTrue();
        }
        var request = new MockHttpServletRequest("POST", "/api/v1/catalog/orders");
        request.addHeader("X-Authenticated-Role", "SUPERADMIN");
        var response = new MockHttpServletResponse();
        new TenantContextFilter().doFilter(request, response, (req, res) -> fail("creation reached controller"));
        assertThat(response.getStatus()).isEqualTo(403);
    }

    @Test void operatorSuperadminHasPlatformScopeWithoutBecomingASuperadminOrPermissionBypass() {
        TenantContext.set(new TenantContext(9L, "ops@example.test", "OPERATOR_SUPERADMIN", null, null,
                Set.of(), Set.of("order:read", "student:export")));
        assertThat(TenantContext.get().isSuperAdmin()).isFalse();
        assertThat(TenantScope.resolvePlatformReadScope(12L)).isEqualTo(12L);
        assertThatCode(() -> TenantScope.requireOperationsOrSuperAdmin()).doesNotThrowAnyException();
        assertThatThrownBy(() -> TenantScope.requirePermission("student:delete"))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
    }

    @Test void staleSuperadminStudentPermissionsCannotPassAnInternalPermissionCheck() {
        TenantContext.set(new TenantContext(7L, "sa@example.test", "SUPERADMIN", null, null,
                Set.of(), Set.of("student:export")));
        assertThatThrownBy(() -> TenantScope.requirePermission("student:export"))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
    }

    @Test void bothPlatformRolesRequireCurrentGrantsWithinTheSuperadminOrderCeiling() {
        for (String role : new String[]{"SUPERADMIN", "OPERATOR_SUPERADMIN"}) {
            TenantContext.set(new TenantContext(7L, "reader@example.test", role, null, null,
                    Set.of(), Set.of("order:read")));
            assertThatCode(() -> TenantScope.requirePermission("order:read")).doesNotThrowAnyException();
            for (String permission : new String[]{"order:approve", "catalog:quote", "notebook-tracker:act"}) {
                assertThatThrownBy(() -> TenantScope.requirePermission(permission)).as(role + " " + permission)
                        .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
                assertThatThrownBy(() -> TenantScope.requireAnyPermission(permission)).as(role + " any " + permission)
                        .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
            }
            TenantContext.set(new TenantContext(7L, "ungranted@example.test", role, null, null));
            assertThatThrownBy(() -> TenantScope.requirePermission("order:read")).as(role + " missing read grant")
                    .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
        }
    }
}
