package com.custoking.ims.operationsservice.application.orderworkflow.template;

import com.custoking.ims.operationsservice.application.orderworkflow.rules.Role;

/**
 * A stage's sign-off (design D20): the QC reviewer sign-off, the consignment sign-off and the internal team approval.
 * Recording it is an authenticated platform-order action; the owner additionally checks current permissions and primary
 * role (notebook QC requires Operator Superadmin). It records who and when, and becomes void when stage data changes.
 *
 * @param label  the button label, for example "Record reviewer sign-off"
 * @param role   normalized engine category; both platform primary roles map to SUPERADMIN, assigned Operator to OPERATOR.
 *               Actual authority comes from the owner's primary-role checks and the response's canSignOff capability.
 * @param banner the amber banner shown until the sign-off exists, or null
 * @param approverRole exact configured primary role, or null for the existing specialized sign-off behavior
 * @param commentRequired whether a configured approval requires a nonempty comment
 */
public record SignOffSpec(String label, Role role, String banner,
                         @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL) String approverRole,
                         @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_DEFAULT) Boolean commentRequired) {

    public SignOffSpec(String label, Role role, String banner) { this(label,role,banner,null,false); }

    public SignOffSpec {
        commentRequired = Boolean.TRUE.equals(commentRequired);
        if (label == null || label.isBlank()) throw new IllegalArgumentException("A sign-off needs a label");
        if (approverRole == null) {
            if (role != Role.SUPERADMIN || commentRequired) throw new IllegalArgumentException("Legacy sign-off requires SUPERADMIN and no comment rule");
        } else {
            if (!java.util.Set.of("ASSIGNED_OPERATOR","OPERATOR_SUPERADMIN","SUPERADMIN").contains(approverRole))
                throw new IllegalArgumentException("Unknown approverRole");
            Role expected = "ASSIGNED_OPERATOR".equals(approverRole) ? Role.OPERATOR : Role.SUPERADMIN;
            if (role != expected) throw new IllegalArgumentException("role must match approverRole");
        }
    }
}
