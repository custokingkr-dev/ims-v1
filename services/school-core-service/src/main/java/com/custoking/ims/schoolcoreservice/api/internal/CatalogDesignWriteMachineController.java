package com.custoking.ims.schoolcoreservice.api.internal;

import com.custoking.ims.schoolcoreservice.persistence.CatalogOrderFormService;
import org.springframework.web.bind.annotation.*;
import java.util.UUID;

/** Cloud Run IAM and signed Operations peer only; user-facing order scope is never bypassed by this route. */
@RestController
@RequestMapping("/api/v1/internal/catalog/orders")
public class CatalogDesignWriteMachineController {
    private final CatalogOrderFormService forms;
    public CatalogDesignWriteMachineController(CatalogOrderFormService forms){this.forms=forms;}
    @PostMapping("/{orderId}/design-writes/{requestId}/resolve")
    public CatalogOrderFormService.DesignWriteResolution resolve(@PathVariable String orderId,@PathVariable UUID requestId) {
        return forms.resolveDesignWrite(orderId,requestId);
    }
}
