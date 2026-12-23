package com.custoking.ims.operationsservice.application.orderworkflow.rules;

/**
 * The engine's two execution privileges, not authenticated primary roles. SUPERADMIN is the existing-order authority
 * shared by both platform roles; setup uses the primary role and its separate grant. School administrators never see one; they keep only the order status view
 * (design D42). "Operator" covers school-wide and item-scoped operators alike: their scope is checked by
 * {@code OrderAccess}, and whether they are the assignee of a stage is checked by the service.
 */
public enum Role { OPERATOR, SUPERADMIN }
