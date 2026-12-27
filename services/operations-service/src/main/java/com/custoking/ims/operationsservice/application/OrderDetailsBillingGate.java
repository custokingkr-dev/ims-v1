package com.custoking.ims.operationsservice.application;

import com.custoking.ims.operationsservice.infrastructure.CatalogOrderGateway;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** Checks the durable invoice share recorded by the Catalogue owner. */
final class OrderDetailsBillingGate {
    private OrderDetailsBillingGate() { }

    static CatalogOrderGateway.QuotationStatus read(CatalogOrderGateway catalog, String orderId) {
        try {
            return catalog.quotationStatus(orderId);
        } catch (IllegalStateException unavailable) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "Invoice sharing status is unavailable. Try again.", unavailable);
        }
    }

    static int requireInvoiceSent(CatalogOrderGateway.QuotationStatus billing) {
        if (billing == null || !billing.orderDetailsBilling() || !billing.invoiceSent()
                || billing.orderedCount() == null || billing.orderedCount() <= 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Record the invoice PDF as sent in WhatsApp before completing Order Details");
        }
        return billing.orderedCount();
    }
}
