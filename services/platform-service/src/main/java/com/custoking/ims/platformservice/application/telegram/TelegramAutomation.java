package com.custoking.ims.platformservice.application.telegram;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Typed, immutable owner occurrences. Reporting order snapshots are deliberately not accepted. */
public final class TelegramAutomation {
    public static final String PREVIEW_NOT_READY = "ORDER_PREVIEW_NOT_READY";
    private TelegramAutomation() { }
    /** {@code uploadScope} is ORDER or SUB_ITEM for image rules. Versions published before it existed read as null, which is ORDER. */
    public record Change(UUID requestId,Long expectedVersion,String name,String trigger,Integer nthUpload,String uploadScope,Boolean includeAdmins,
                         List<String> categoryCodes,List<Long> schoolIds,List<UUID> destinationIds,List<String> recipientRoles,
                         String portalOrigin,String template,Integer delayMinutes,Boolean enabled,String mode) { }
    public record Rule(UUID id,String name,String trigger,Integer nthUpload,String uploadScope,boolean includeAdmins,List<String> categoryCodes,
                       List<Long> schoolIds,List<UUID> destinationIds,List<String> recipientRoles,String portalOrigin,String template,int delayMinutes,
                       boolean enabled,String mode,long version,Instant createdAt,Instant updatedAt) { }
    /** The Sub Item numbers are absent for shared artwork and older events; omitting nulls keeps an event's captured fingerprint. */
    public record Event(UUID eventId,String eventType,String orderId,long schoolId,String categoryCode,String orderNumber,
                        String schoolName,String itemLabel,Instant occurredAt,Long actorId,String actorRole,long sourceVersion,
                        Long uploadNumber,Long uploadNumberWithAdmins,String subItem,String filename,String completionDate,String timeZone,
                        @JsonInclude(JsonInclude.Include.NON_NULL) Long subItemUploadNumber,
                        @JsonInclude(JsonInclude.Include.NON_NULL) Long subItemUploadNumberWithAdmins) { }
    public record Recipient(String key,String role,Long userId,boolean identityEligible) { }
    public record Policy(String orderId,long schoolId,String categoryCode,String orderNumber,String schoolName,String itemLabel,
                         String status,String completionDate,String timeZone,List<Recipient> recipients) { }
    public record Work(UUID id,Event event,Rule rule,String mode,UUID activationId,Long botId,Instant dueAt,UUID token) { }
    public record Target(String key,String label,boolean eligible,String reason) { }
    public record PreviewRequest(Change rule,String orderId) { }
    public record Preview(String text,List<Target> recipients,Instant dueAt,String trackingBoundary) { }
    public record Delivery(UUID id,UUID destinationId,List<String> recipientKeys,String text,String state,String reason,int attempts) { }
    public record Occurrence(UUID id,UUID eventId,String orderId,String trigger,long ruleVersion,Instant dueAt,String state,String reason,List<Delivery> messages) { }
    public record History(List<Rule> versions,List<Occurrence> occurrences) { }
}
