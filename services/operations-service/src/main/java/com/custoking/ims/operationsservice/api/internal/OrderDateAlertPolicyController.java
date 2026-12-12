package com.custoking.ims.operationsservice.api.internal;

import com.custoking.ims.operationsservice.application.OrderDateAlertPolicy;
import org.springframework.web.bind.annotation.*;
import java.util.UUID;

/** Exact Platform identity admission is enforced by MachineCallerFilter and Cloud Run IAM. */
@RestController
@RequestMapping("/api/v1/internal/order-workflows")
public class OrderDateAlertPolicyController {
    private final OrderDateAlertPolicy policy;
    public OrderDateAlertPolicyController(OrderDateAlertPolicy policy) {this.policy=policy;}
    @GetMapping("/{orderId}/date-alerts/{eventId}/policy")
    public OrderDateAlertPolicy.Policy policy(@PathVariable String orderId,@PathVariable UUID eventId) {
        return policy.resolve(orderId,eventId);
    }
}
