package com.custoking.ims.platformservice.application.telegram;

import java.time.Instant;
import java.util.Set;
import java.util.UUID;

public final class Telegram {
    private Telegram() { }
    public record Actor(long userId,String role) {
        public Actor {if(userId<=0||!Set.of("OPERATIONS","OPERATOR_SUPERADMIN").contains(role==null?"":role))throw new IllegalArgumentException("Operational actor required");}
        public boolean admin(){return role.equals("OPERATOR_SUPERADMIN");}
    }
    public record Settings(String mode,long version,Long botId,String username,String fingerprint,UUID activationId,Instant liveSince,
                           int dailyLimit,long pollOffset,UUID pollToken,Instant pollUntil,String lastFailure,String credentialSource,String secretVersion) {
        public Settings(String mode,long version,Long botId,String username,String fingerprint,UUID activationId,Instant liveSince,
                        int dailyLimit,long pollOffset,UUID pollToken,Instant pollUntil,String lastFailure) {
            this(mode,version,botId,username,fingerprint,activationId,liveSince,dailyLimit,pollOffset,pollToken,pollUntil,lastFailure,"LEGACY",null);
        }
    }
    public record Destination(UUID id,String chatId,long botId,String kind,String bindingType,Long subjectId,String label,String chatTitle,
                              Long schoolId,Long vendorId,boolean active,long bindingVersion,long version,long createdBy) { }
    public record Message(UUID id,long sequence,long actorId,String actorRole,UUID requestId,UUID destinationId,String chatId,long destinationVersion,
                          String text,Instant dueAt,String state,String mode,UUID activationId,long botId,UUID eventId,String orderId,String bindings,
                          long version,UUID claimToken,Instant claimUntil,int attempts,Instant nextAttemptAt,String reason,Long telegramMessageId,
                          Instant createdAt,Instant updatedAt) { }
    public record Attempt(UUID id,UUID messageId,String chatId,String text,long botId,int number) { }
    public record LinkSpec(String kind,String bindingType,Long subjectId,String subjectRole,String label,Long schoolId,Long vendorId) { }
    public record Link(UUID id,long botId,LinkSpec spec,long issuedBy,String issuerRole,Instant expiresAt) { }
    public record DateClaim(com.custoking.ims.platformservice.application.whatsapp.OperationalWhatsapp.DateAlertEvent event,String mode,UUID activationId,Long botId,UUID token) { }
    public record DateBinding(UUID destinationId,long version,String key) { }
    public record DateMessageStatus(UUID id,java.util.List<String> recipientKeys,String state,String reason,int attempts,Instant updatedAt) { }
    public record DateStatus(UUID eventId,String orderId,String recordedMode,String status,String reason,java.util.List<DateMessageStatus> messages) { }
}
