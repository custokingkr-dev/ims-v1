package com.custoking.ims.operationsservice.api;

import com.custoking.ims.operationsservice.application.OrderDetailsBillingEnrollment;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Map;
import java.util.Objects;

@RestController
@RequestMapping("/api/v1/workflows/order-details-billing")
public class OrderDetailsBillingEnrollmentController {
    private final OrderDetailsBillingEnrollment enrollment;
    private final String token;

    public OrderDetailsBillingEnrollmentController(OrderDetailsBillingEnrollment enrollment,
                                                   @Value("${workflow.read-token:}") String token) {
        this.enrollment = enrollment;
        this.token = token == null ? "" : token.trim();
    }

    @GetMapping("/{orderId}/enrollment")
    public OrderDetailsBillingEnrollment.Preview preview(
            @RequestHeader(value = "X-Workflow-Service-Token", required = false) String supplied,
            @PathVariable String orderId) {
        requireToken(supplied, "workflow:setup");
        return enrollment.preview(orderId);
    }

    @PostMapping("/{orderId}/enrollment")
    public OrderDetailsBillingEnrollment.Preview apply(
            @RequestHeader(value = "X-Workflow-Service-Token", required = false) String supplied,
            @PathVariable String orderId, @RequestBody OrderDetailsBillingEnrollment.Approval approval) {
        requireToken(supplied, "workflow:setup");
        return enrollment.apply(orderId, approval);
    }

    private void requireToken(String supplied, String scope) {
        if (token.isEmpty() || supplied == null
                || !MessageDigest.isEqual(token.getBytes(StandardCharsets.UTF_8), supplied.getBytes(StandardCharsets.UTF_8))) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid workflow service token");
        }
        com.custoking.ims.operationsservice.security.TenantScope.requirePermission(scope);
    }

    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<Map<String, String>> refused(ResponseStatusException failure) {
        return ResponseEntity.status(failure.getStatusCode()).body(Map.of("message", Objects.toString(failure.getReason(), "Request refused")));
    }
}
