package com.custoking.ims.identityservice.security;

import java.util.Locale;
import java.util.Set;

/**
 * School Admins create and manage the logins of their own school's Accountants, Teachers and
 * Viewers (owner decision 2026-12-24). Every other account, including other School Admins and
 * Operators, stays with the Operator Superadmin.
 */
public final class SchoolStaffAccounts {

    /** The roles a School Admin may create, edit, reset, disable and enable. */
    public static final Set<String> STAFF_ROLES = Set.of("ACCOUNTANT", "TEACHER", "VIEWER");

    private SchoolStaffAccounts() {}

    public static boolean isStaffRole(String role) {
        return role != null && STAFF_ROLES.contains(role.trim().toUpperCase(Locale.ROOT));
    }

    /** ADMIN and the older SCHOOL_ADMIN carry the same school administration grants. */
    public static boolean isSchoolAdmin(String role) {
        return "ADMIN".equalsIgnoreCase(role) || "SCHOOL_ADMIN".equalsIgnoreCase(role);
    }
}
