package com.custoking.ims.operationsservice.application;

import com.custoking.ims.operationsservice.application.orderworkflow.rules.Role;
import com.custoking.ims.operationsservice.application.orderworkflow.rules.WorkflowRuleViolation;
import com.custoking.ims.operationsservice.persistence.GroupLinkChangeRepository;
import com.custoking.ims.operationsservice.persistence.WorkflowSettingsRepository;
import com.custoking.ims.operationsservice.security.TenantContext;
import com.custoking.ims.operationsservice.security.TenantScope;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;
import java.util.Set;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class OperatorSuperadminPolicyTest {
    @AfterEach void clear() { TenantContext.clear(); }

    @Test void platformOperatorWorksAnExistingOrderWithoutSchoolAssignments() {
        TenantContext.set(new TenantContext(7L, "ops@x", "OPERATOR_SUPERADMIN", null, null,
                Set.of("notebook-tracker:read", "notebook-tracker:act")));
        assertEquals(Role.SUPERADMIN, assertDoesNotThrow(() -> OrderWorkflowAccess.role(true)));
        assertDoesNotThrow(() -> OrderWorkflowAccess.requireScope(999, "NOTEBOOKS"));
        assertTrue(OrderWorkflowAccess.canAct());
    }

    @Test void newRoleStillRequiresExplicitWorkflowPermission() {
        TenantContext.set(new TenantContext(7L, "ops@x", "OPERATOR_SUPERADMIN", null, null));
        assertThrows(ResponseStatusException.class, () -> OrderWorkflowAccess.role(true));
        assertFalse(OrderWorkflowAccess.canAct());
    }

    @Test void bothPlatformRolesNeedTheCurrentActGrantAndMayKeepReadOnlyAccess() {
        for (String role : Set.of("SUPERADMIN", "OPERATOR_SUPERADMIN")) {
            TenantContext.set(new TenantContext(7L, "staff@x", role, null, null, Set.of("notebook-tracker:read")));
            assertEquals(Role.SUPERADMIN, OrderWorkflowAccess.role(false));
            assertThrows(ResponseStatusException.class, () -> OrderWorkflowAccess.role(true), role);
            assertFalse(OrderWorkflowAccess.canAct(), role);
        }
    }

    @Test void neitherPlatformRoleCanReadWithoutTheCurrentReadGrant() {
        var repo = mock(com.custoking.ims.operationsservice.persistence.OrderWorkflowRepository.class);
        var access = new OrderWorkflowAccess(repo);
        for (String role : Set.of("SUPERADMIN", "OPERATOR_SUPERADMIN")) {
            TenantContext.set(new TenantContext(7L, "staff@x", role, null, null, Set.of("notebook-tracker:act")));
            var denied = assertThrows(ResponseStatusException.class, () -> access.clear("CK-1", false, false));
            assertEquals(403, denied.getStatusCode().value(), role);
        }
        verifyNoInteractions(repo);
    }

    @Test void orderSupportDirectoriesAlsoRequireTheCurrentReadGrant() {
        var settings = mock(WorkflowSettingsRepository.class);
        var vendors = mock(com.custoking.ims.operationsservice.persistence.VendorRepository.class);
        var settingsService = new WorkflowSettingsService(settings, null, null);
        var directory = new VendorDirectoryService(vendors, null, null);
        for (String role : Set.of("SUPERADMIN", "OPERATOR_SUPERADMIN")) {
            TenantContext.set(new TenantContext(7L, "staff@x", role, null, null));
            assertForbidden(settingsService::internalApprovalGroup);
            assertThrows(ResponseStatusException.class, directory::categories, role);
        }
        verifyNoInteractions(settings, vendors);
    }

    @Test void rawSetupReadsAndArchivedVendorsRequireTheSetupRoleAndCurrentGrant() {
        var repo = mock(com.custoking.ims.operationsservice.persistence.OrderWorkflowRepository.class);
        var settings = mock(WorkflowSettingsRepository.class);
        var vendors = mock(com.custoking.ims.operationsservice.persistence.VendorRepository.class);
        var tx = new org.springframework.transaction.support.TransactionTemplate(mock(org.springframework.transaction.PlatformTransactionManager.class));
        var workflows = new OrderWorkflowService(repo, null, null, tx, java.time.Clock.systemUTC(), null, null, null, null, null, null, null, null);
        var groups = new GroupLinkService(settings, vendors, null, null, tx, null);
        var settingsService = new WorkflowSettingsService(settings, null, tx);
        var directory = new VendorDirectoryService(vendors, null, tx);
        for (String role : Set.of("SUPERADMIN", "OPERATOR_SUPERADMIN", "OPERATIONS")) {
            Set<String> grants = role.equals("SUPERADMIN")
                    ? Set.of("notebook-tracker:read", "workflow:setup") : Set.of("notebook-tracker:read");
            TenantContext.set(new TenantContext(7L, "staff@x", role, null, null, grants, Set.of(12L)));
            assertForbidden(() -> workflows.schoolWhatsAppGroupLinks(12L));
            assertForbidden(() -> groups.schoolItemGroupLinks(12L));
            assertForbidden(settingsService::internalApprovalGroup);
            assertForbidden(() -> workflows.timeSlots(12L, "NOTEBOOK_ORDER_TRACKER"));
            assertForbidden(() -> directory.vendors(null, null, true));
        }
        verifyNoInteractions(repo, settings, vendors);
    }

    private static void assertForbidden(org.junit.jupiter.api.function.Executable action) {
        RuntimeException failure = assertThrows(RuntimeException.class, action);
        if (failure instanceof WorkflowRuleViolation rule) assertEquals(403, rule.httpStatus());
        else assertEquals(403, assertInstanceOf(ResponseStatusException.class, failure).getStatusCode().value());
    }

    @Test void staleSuperadminCannotChangeSettingsOrAccessProcurement() {
        TenantContext.set(new TenantContext(7L, "sa@x", "SUPERADMIN", 12L, null,
                Set.of("workflow:setup", "firefighting:read", "firefighting:approve"), Set.of(12L)));
        var settings = mock(WorkflowSettingsRepository.class);
        var changes = mock(GroupLinkChangeRepository.class);
        var transaction = mock(org.springframework.transaction.support.TransactionTemplate.class);
        var service = new WorkflowSettingsService(settings, changes, transaction);
        assertThrows(WorkflowRuleViolation.class, () -> service.setInternalApprovalGroup(null));
        assertThrows(ResponseStatusException.class, () -> TenantScope.requirePermission("firefighting:read"));
        assertThrows(ResponseStatusException.class, () -> TenantScope.requireAnyPermissionIfAuthenticated("firefighting:approve"));
        verifyNoInteractions(settings, changes, transaction);
    }

    @Test void setupRequiresTheNewRoleAndDedicatedGrant() {
        var service = new WorkflowSettingsService(mock(WorkflowSettingsRepository.class), mock(GroupLinkChangeRepository.class), null);
        for (String role : Set.of("OPERATIONS", "OPERATOR_SUPERADMIN")) {
            TenantContext.set(new TenantContext(7L, "ops@x", role, null, null,
                    role.equals("OPERATIONS") ? Set.of("workflow:setup", "notebook-tracker:act") : Set.of("notebook-tracker:act")));
            assertThrows(WorkflowRuleViolation.class, () -> service.setInternalApprovalGroup(null));
        }
    }

    @Test void staleSuperadminCannotReadOrMutateProcurementAliases() {
        TenantContext.set(new TenantContext(7L, "sa@x", "SUPERADMIN", 12L, null,
                Set.of("firefighting:read", "firefighting:create", "firefighting:update", "firefighting:approve")));
        var repo = mock(com.custoking.ims.operationsservice.persistence.FirefightingReadRepository.class);
        var canonical = new com.custoking.ims.operationsservice.api.FirefightingReadController(repo, "token");
        var aliases = new com.custoking.ims.operationsservice.api.compat.FirefightingPublicCompatibilityController(repo, "token");
        assertThrows(ResponseStatusException.class, () -> canonical.requests("token", 12L, null, 100));
        assertThrows(ResponseStatusException.class, () -> aliases.createFromWorkspace("token", java.util.Map.of("schoolId", 12L)));
        assertThrows(ResponseStatusException.class, () -> aliases.markVendorPaid("token", "FF-1", java.util.Map.of("schoolId", 12L)));
        verifyNoInteractions(repo);
    }

    @Test void staleSetupGrantDoesNotOpenVendorOrGroupConfiguration() {
        TenantContext.set(new TenantContext(7L, "sa@x", "SUPERADMIN", null, null,
                Set.of("workflow:setup", "notebook-tracker:read", "notebook-tracker:act")));
        var vendors = mock(com.custoking.ims.operationsservice.persistence.VendorRepository.class);
        var settings = mock(WorkflowSettingsRepository.class);
        var changes = mock(GroupLinkChangeRepository.class);
        var directory = new VendorDirectoryService(vendors, changes, null);
        var groups = new GroupLinkService(settings, vendors, null, null, null, changes);
        assertThrows(WorkflowRuleViolation.class, () -> directory.updateCategory("OFFSET_PRINTERS", new VendorDirectoryService.CategoryChange("Renamed", true, 1)));
        assertThrows(WorkflowRuleViolation.class, () -> groups.setOrderSchoolGroup("CK-1", null));
        assertThrows(WorkflowRuleViolation.class, () -> groups.setSchoolGroupLink(12L, "SCHOOL_GROUP", null));
        assertThrows(WorkflowRuleViolation.class, () -> groups.setSchoolItemGroupLink(12L, "NOTEBOOKS", null));
        assertThrows(WorkflowRuleViolation.class, () -> groups.importGroupLinks(new GroupLinkService.ImportRequest(false, java.util.List.of())));
        verifyNoInteractions(vendors, settings, changes);
    }
}
