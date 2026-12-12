package com.custoking.ims.platformservice.api.internal;

import com.custoking.ims.platformservice.application.whatsapp.OperationalWhatsapp.*;
import com.custoking.ims.platformservice.application.whatsapp.OperationalWhatsappCommands;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import java.util.*;

/** Cloud Run IAM and MachineCallerFilter use a dedicated Operations-only allowlist, independent of generic guardian delivery. */
@RestController
@RequestMapping("/api/v1/internal/notifications/order-date-alerts")
public class OrderDateAlertCommandController {
    public record StatusBatch(String orderId,List<UUID> eventIds) { }
    public record RetryCommand(String orderId) { }
    private final OperationalWhatsappCommands commands;
    public OrderDateAlertCommandController(OperationalWhatsappCommands commands) {this.commands=commands;}
    @PostMapping
    public ResponseEntity<Enqueued> enqueue(@RequestBody(required=false) DateAlertEvent event) {return ResponseEntity.accepted().body(commands.enqueue(event));}
    @PostMapping("/status")
    public List<EventStatus> statuses(@RequestBody(required=false) StatusBatch request) {
        if(request==null) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Order and event ids are required");
        return commands.statuses(request.orderId(),request.eventIds());
    }
    @GetMapping("/{eventId}")
    public EventStatus status(@PathVariable UUID eventId,@RequestParam String orderId) {return commands.statuses(orderId,List.of(eventId)).getFirst();}
    @PostMapping("/{eventId}/retry")
    public RetryResult retry(@PathVariable UUID eventId,@RequestBody(required=false) RetryCommand request) {
        if(request==null) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Order id is required");
        return commands.retry(eventId,request.orderId());
    }
}
