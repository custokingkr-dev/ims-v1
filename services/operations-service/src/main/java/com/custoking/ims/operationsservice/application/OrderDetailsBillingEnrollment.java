package com.custoking.ims.operationsservice.application;

import com.custoking.ims.operationsservice.infrastructure.CatalogOrderGateway;
import com.custoking.ims.operationsservice.security.TenantContext;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/** Reserves the workflow gate before enabling billing in Catalogue. A lost response leaves a retryable reservation. */
@Service
public class OrderDetailsBillingEnrollment {
    private static final Set<String> CATEGORIES = Set.of("NOTEBOOKS", "FLIERS", "FLEX", "BILL_BOOKS", "BILLBOOKS",
            "STANDEES", "CERTIFICATES", "MEDALS", "TROPHIES", "TIES");
    private final OrderWorkflowService workflows;
    private final ProductionExecutionService production;
    private final CatalogOrderGateway catalog;

    public OrderDetailsBillingEnrollment(OrderWorkflowService workflows, ProductionExecutionService production,
                                         CatalogOrderGateway catalog) {
        this.workflows = workflows;
        this.production = production;
        this.catalog = catalog;
    }

    record Workflow(long version, boolean inOrderDetails, String category, boolean reserved) { }
    public record Preview(String orderId, long workflowVersion, Long orderVersion, String quotationStatus,
                          boolean enrolled, boolean reserved, boolean releaseAvailable, List<String> blockers) { }
    public record Approval(long workflowVersion, long orderVersion, Boolean release) {
        public Approval(long workflowVersion, long orderVersion) {
            this(workflowVersion, orderVersion, false);
        }
    }

    public Preview preview(String orderId) {
        OrderWorkflowAccess.requireSetup();
        return preview(orderId, production.exists(orderId));
    }

    public Preview apply(String orderId, Approval approval) {
        OrderWorkflowAccess.requireSetup();
        boolean awards = production.exists(orderId);
        Preview current = preview(orderId, awards);
        if (current.enrolled()) return current;
        if (approval == null || current.orderVersion() == null
                || current.workflowVersion() != approval.workflowVersion() || current.orderVersion() != approval.orderVersion()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Review the current order and workflow before enrolling");
        }
        if (Boolean.TRUE.equals(approval.release())) {
            if (!current.releaseAvailable()) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "The billing reservation cannot be released");
            }
            workflow(orderId, awards, approval.workflowVersion(), true);
            return preview(orderId, awards);
        }
        if (!current.blockers().isEmpty()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Resolve the billing review blockers before enrolling");
        }
        workflow(orderId, awards, approval.workflowVersion(), false);
        try {
            catalog.enrollOrderDetailsBilling(orderId, approval.orderVersion(), TenantContext.get().userId());
        } catch (IllegalStateException unavailable) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "Enrolment is reserved. Refresh the preview to check whether Catalogue received it.", unavailable);
        }
        return preview(orderId, awards);
    }

    private Preview preview(String orderId, boolean awards) {
        Workflow workflow = workflow(orderId, awards, null, false);
        var order = OrderDetailsBillingGate.read(catalog, orderId);
        if (order == null || order.orderVersion() == null || order.categoryCode() == null) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Catalogue billing review is unavailable");
        }
        List<String> blockers = new ArrayList<>();
        if (!workflow.inOrderDetails() || !"ORDER_DETAILS".equals(order.orderStatus())) {
            blockers.add("The order and its workflow must both be in Order Details.");
        }
        if (!CATEGORIES.contains(order.categoryCode()) || !order.categoryCode().equals(workflow.category())) {
            blockers.add("This workflow and order category do not match an eligible billing path.");
        }
        if (!order.orderDetailsBilling() && order.status() != null && !"DRAFT".equals(order.status())) {
            blockers.add("Review the existing quotation first. A numbered invoice cannot be regenerated.");
        }
        // An issued legacy invoice is immutable and makes catalogue enrolment impossible. A partial reservation can be released.
        boolean releaseAvailable = workflow.inOrderDetails() && workflow.reserved() && !order.orderDetailsBilling()
                && "INVOICED".equals(order.status());
        return new Preview(orderId, workflow.version(), order.orderVersion(), order.status(), order.orderDetailsBilling(),
                workflow.reserved(), releaseAvailable, List.copyOf(blockers));
    }

    private Workflow workflow(String orderId, boolean awards, Long reserveVersion, boolean release) {
        return awards ? production.billingEnrollment(orderId, reserveVersion, release)
                : workflows.billingEnrollment(orderId, reserveVersion, release);
    }
}
