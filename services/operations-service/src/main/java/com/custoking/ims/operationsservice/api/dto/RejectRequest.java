package com.custoking.ims.operationsservice.api.dto;

import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * The controller accepts the legacy actor fields and attributes the rejection to the
 * authenticated caller. Unified decisions send the reporting stage as a write precondition.
 */
public record RejectRequest(
        String rejectedBy,
        String actorName,
        @Size(max = 2000, message = "reason must be 2000 characters or fewer")
        String reason,
        @Size(max = 2000, message = "rejectedReason must be 2000 characters or fewer")
        String rejectedReason,
        @Pattern(regexp = "AWAITING_BURSAR|AWAITING_PRINCIPAL|APPROVED")
        String expectedStatus
) {}
