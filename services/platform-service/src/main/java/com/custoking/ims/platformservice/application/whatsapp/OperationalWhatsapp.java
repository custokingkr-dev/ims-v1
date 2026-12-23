package com.custoking.ims.platformservice.application.whatsapp;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Dedicated operational purpose; these records never stand in for guardian consent or broadcasts. */
public final class OperationalWhatsapp {
    private OperationalWhatsapp() { }
    public enum Mode { DISABLED, DRY_RUN, LIVE }
    public record DateAlertEvent(UUID eventId,String orderId,long schoolId,String categoryCode,int stepOrder,String stepTitle,
                                 long stepVersion,String oldDate,String newDate,long actorId,Instant occurredAt) { }
    public record Recipient(String key,String role,Long userId,String phone,boolean enabled,long contactVersion,String reason,Boolean identityEligible) {
        public Recipient {identityEligible=Boolean.TRUE.equals(identityEligible);}
        /** Existing WhatsApp fixtures/callers do not supply independent Telegram authority. */
        public Recipient(String key,String role,Long userId,String phone,boolean enabled,long contactVersion,String reason){this(key,role,userId,phone,enabled,contactVersion,reason,false);}
    }
    public record DateAlertPolicy(UUID eventId,String orderId,long schoolId,String orderNumber,String schoolName,String actorName,
                                  List<Recipient> recipients,String disposition) { }
    public record Enqueued(UUID eventId,String status) { }
    public record SettingsState(Mode mode,int dailyLimit,long monthlyBudgetUnits,long version,Instant liveSince,UUID activationId,String lastProviderFailure) { }
    public record Usage(int attempts,long reservedUnits) { }
    public record EventClaim(DateAlertEvent event,Mode mode,UUID token) { }
    public record Attempt(UUID attemptId,UUID eventId,String phone,int number,long feeUnits,String accountId,String senderId) { }
    public record Outcome(String kind,String providerId,String reason) { }
    public record RecipientStatus(String key,String role,String state,String maskedPhone,String reason,int attempts,Instant updatedAt) { }
    public record EventStatus(UUID eventId,String orderId,Mode recordedMode,String status,List<RecipientStatus> recipients) { }
    public record RetryResult(UUID eventId,int queued,EventStatus status) { }
}
