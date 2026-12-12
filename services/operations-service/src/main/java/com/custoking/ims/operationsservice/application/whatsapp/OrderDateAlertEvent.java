package com.custoking.ims.operationsservice.application.whatsapp;

import java.time.Instant;
import java.util.UUID;

/** Immutable committed date facts; no destination or arbitrary message body crosses the peer command. */
public record OrderDateAlertEvent(UUID eventId, String orderId, long schoolId, String categoryCode,
                                 int stepOrder, String stepTitle, long stepVersion, String oldDate,
                                 String newDate, long actorId, Instant occurredAt) { }
