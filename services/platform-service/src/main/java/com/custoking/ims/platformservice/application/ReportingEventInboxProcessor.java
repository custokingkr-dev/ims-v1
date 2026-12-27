package com.custoking.ims.platformservice.application;

import com.custoking.ims.platformservice.application.projection.ReportingEventProjector;
import com.custoking.ims.platformservice.observability.TraceContextBridge;
import com.custoking.ims.platformservice.persistence.ReportingCommandRepository;
import com.custoking.ims.platformservice.persistence.ReportingEventInboxRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

@Component
@ConditionalOnProperty(prefix = "reporting.event-projection", name = "enabled", havingValue = "true", matchIfMissing = true)
public class ReportingEventInboxProcessor {

    private static final String SOURCE_TYPE = "EVENT_INBOX";
    // These owner events and the delivery certification need only a durable reporting receipt.
    // See docs/codebase/background.md for their owner reads and companion projections.
    private static final Set<String> INBOX_ONLY = Set.of(
            "student.guardian.upserted.v1", "student.guardian.unlinked.v1", "student.consent.recorded.v1",
            "student.photo-imported.v1", "student.photo-recovered.v1",
            "student.photo-import.cancelled.v1", "student.photo-import.completed.v1",
            "catalog.annual-plan-confirmed.v1", "catalog-configuration.changed.v1", "catalog-order.quoted.v1", "catalog-order.quotation-accepted.v1",
            "catalog-order.invoice-issued.v1",
            "billing.payment-recorded.v1", "certification.async-drain.v1");

    private final ReportingEventInboxRepository inbox;
    private final ReportingCommandRepository commands;
    private final Map<String, ReportingEventProjector> projectorsByEventType;
    private final Set<String> classifiedTypes;
    private final TraceContextBridge traceContextBridge;
    private final int batchSize;
    private TransactionTemplate transaction;

    public ReportingEventInboxProcessor(
            ReportingEventInboxRepository inbox,
            ReportingCommandRepository commands,
            List<ReportingEventProjector> projectors,
            int batchSize) {
        this(inbox, commands, projectors, TraceContextBridge.noop(), batchSize);
    }

    public ReportingEventInboxProcessor(
            ReportingEventInboxRepository inbox,
            ReportingCommandRepository commands,
            List<ReportingEventProjector> projectors,
            TraceContextBridge traceContextBridge,
            @Value("${reporting.event-projection.batch-size:50}") int batchSize) {
        this.inbox = inbox;
        this.commands = commands;
        this.projectorsByEventType = indexByEventType(projectors);
        Set<String> types = new HashSet<>(INBOX_ONLY);
        types.addAll(projectorsByEventType.keySet());
        this.classifiedTypes = Set.copyOf(types);
        this.traceContextBridge = traceContextBridge;
        this.batchSize = batchSize;
    }

    @Autowired
    public ReportingEventInboxProcessor(ReportingEventInboxRepository inbox, ReportingCommandRepository commands,
            List<ReportingEventProjector> projectors, TraceContextBridge traceContextBridge,
            @Value("${reporting.event-projection.batch-size:50}") int batchSize,
            PlatformTransactionManager transactionManager) {
        this(inbox, commands, projectors, traceContextBridge, batchSize);
        this.transaction = new TransactionTemplate(transactionManager);
        this.transaction.setTimeout(30);
    }

    private static Map<String, ReportingEventProjector> indexByEventType(List<ReportingEventProjector> projectors) {
        Map<String, ReportingEventProjector> index = new HashMap<>();
        for (ReportingEventProjector projector : projectors) {
            for (String eventType : projector.handledEventTypes()) {
                if (INBOX_ONLY.contains(eventType)) {
                    throw new IllegalStateException("Reporting event is both projected and inbox-only: " + eventType);
                }
                ReportingEventProjector existing = index.put(eventType, projector);
                if (existing != null && existing != projector) {
                    throw new IllegalStateException("Multiple ReportingEventProjector beans claim event type '"
                            + eventType + "': " + existing.getClass().getName() + " and " + projector.getClass().getName());
                }
            }
        }
        return index;
    }

    @Scheduled(fixedDelayString = "${reporting.event-projection.fixed-delay-ms:10000}")
    public void runScheduled() {
        processBatch();
    }

    public int processBatch() {
        int processed = 0;
        for (var event : inbox.findReceivedForProjection(batchSize, classifiedTypes)) {
            try {
                boolean completed = traceContextBridge.callInSpan(
                        "reporting.project " + safe(event.eventType(), "event"),
                        event.traceParent(),
                        event.traceState(),
                        () -> {
                            if (transaction == null) return processOne(event); // Direct test construction only.
                            return transaction.execute(status -> {
                                inbox.lockForProcessing(event.eventId());
                                return processOne(event);
                            });
                        });
                if (completed) processed++;
            } catch (RuntimeException ex) {
                inbox.markFailed(event.eventId(), "PROJECTION_ATTEMPT_FAILED");
            }
        }
        return processed;
    }

    private boolean processOne(ReportingEventInboxRepository.ReportingEventInboxProjectionRow event) {
        if (!classifiedTypes.contains(event.eventType())) {
            inbox.awaitEventType(event.eventId());
            return false;
        }
        ReportingEventProjector projector = projectorsByEventType.get(event.eventType());
        if (projector != null && projector.feedWorthy()
                && !commands.feedSourceExists(SOURCE_TYPE, event.eventId())) {
            commands.recordProjectedFeed(toFeedCommand(event));
        }
        if (projector != null) {
            projector.project(event);
        }
        inbox.markProcessed(event.eventId());
        return true;
    }

    private ReportingCommandRepository.ProjectedFeedCommand toFeedCommand(
            ReportingEventInboxRepository.ReportingEventInboxProjectionRow event) {
        String eventType = safe(event.eventType(), "event.received.v1");
        String aggregateType = safe(event.aggregateType(), "Entity");
        String aggregateId = safe(event.aggregateId(), "unknown");
        OffsetDateTime createdAt = event.occurredAt() != null ? event.occurredAt() : event.receivedAt();
        return new ReportingCommandRepository.ProjectedFeedCommand(
                event.schoolId(),
                moduleFor(eventType),
                eventType,
                titleFor(eventType),
                "Received " + eventType + " for " + aggregateType + " " + aggregateId,
                "info",
                aggregateType,
                aggregateId,
                event.actorUserId(),
                createdAt,
                SOURCE_TYPE,
                event.eventId()
        );
    }

    private String moduleFor(String eventType) {
        String domain = eventType == null ? "" : eventType.split("\\.", 2)[0].toLowerCase(Locale.ROOT);
        return switch (domain) {
            case "fees", "billing", "payments" -> "finance";
            case "attendance" -> "attendance";
            case "supply" -> "supply";
            case "firefighting" -> "firefighting";
            case "workflow" -> "workflow";
            case "students", "student" -> "students";
            case "schools", "school" -> "schools";
            case "identity", "auth" -> "identity";
            default -> "system";
        };
    }

    private String titleFor(String eventType) {
        String core = eventType == null ? "Event Received" : eventType;
        int versionStart = core.lastIndexOf(".v");
        if (versionStart > 0 && versionStart < core.length() - 2 && Character.isDigit(core.charAt(versionStart + 2))) {
            core = core.substring(0, versionStart);
        }
        int firstDot = core.indexOf('.');
        if (firstDot >= 0 && firstDot < core.length() - 1) {
            core = core.substring(firstDot + 1);
        }
        String[] tokens = core.replace('-', '.').replace('_', '.').split("\\.");
        StringBuilder title = new StringBuilder();
        for (String token : tokens) {
            if (token.isBlank()) continue;
            if (!title.isEmpty()) title.append(' ');
            title.append(Character.toUpperCase(token.charAt(0)));
            if (token.length() > 1) {
                title.append(token.substring(1).toLowerCase(Locale.ROOT));
            }
        }
        return title.isEmpty() ? "Event Received" : title.toString();
    }

    private String safe(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value;
    }
}
