package com.custoking.ims.operationsservice.application.orderworkflow.template;

import com.custoking.ims.operationsservice.application.orderworkflow.rules.Role;

/**
 * A stage's sign-off (design D20): the QC reviewer sign-off, the consignment sign-off and the internal team approval.
 * Recording it is an authenticated platform-order action; the owner additionally checks current permissions and primary
 * role (notebook QC requires Operator Superadmin). It records who and when, and becomes void when stage data changes.
 *
 * @param label  the button label, for example "Record reviewer sign-off"
 * @param role   normalized engine category, always {@link Role#SUPERADMIN}; both platform primary roles map to it.
 *               Actual authority comes from the owner's primary-role checks and the response's canSignOff capability.
 * @param banner the amber banner shown until the sign-off exists, or null
 */
public record SignOffSpec(String label, Role role, String banner) {

    public SignOffSpec {
        if (label == null || label.isBlank()) throw new IllegalArgumentException("A sign-off needs a label");
        if (role != Role.SUPERADMIN) throw new IllegalArgumentException("Only superadmin records sign-offs");
    }
}
