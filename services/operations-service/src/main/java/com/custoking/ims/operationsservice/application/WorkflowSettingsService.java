package com.custoking.ims.operationsservice.application;

import com.custoking.ims.operationsservice.application.orderworkflow.rules.WorkflowRuleViolation;
import com.custoking.ims.operationsservice.persistence.GroupLinkChangeRepository;
import com.custoking.ims.operationsservice.persistence.GroupLinkChangeRepository.Source;
import com.custoking.ims.operationsservice.persistence.GroupLinkChangeRepository.Target;
import com.custoking.ims.operationsservice.persistence.WorkflowSettingsRepository;
import com.custoking.ims.operationsservice.persistence.WorkflowSettingsRepository.Setting;
import com.custoking.ims.operationsservice.security.TenantContext;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.time.OffsetDateTime;

/**
 * The order workflow's global settings (design D34, §4.7 Groups tab). Today that is one link: the internal approval
 * group every order shows on its approval stages, unless the order's school keeps its own {@code INTERNAL_APPROVAL}
 * group. Superadmin sets it; anyone who works orders may read it. Every change is logged in the group link change log.
 * The system only opens the link; it sends nothing.
 */
@Service
public class WorkflowSettingsService {
    private final WorkflowSettingsRepository repo;
    private final GroupLinkChangeRepository changes;
    private final TransactionTemplate tx;

    public WorkflowSettingsService(WorkflowSettingsRepository repo, GroupLinkChangeRepository changes, TransactionTemplate tx) {
        this.repo = repo;
        this.changes = changes;
        this.tx = tx;
    }

    /**
     * The global internal approval group.
     *
     * @param inviteUrl the {@code https://chat.whatsapp.com/...} invite, or null when none is set
     * @param updatedAt when it was last set, or null when none is set
     * @param updatedBy who last set it, or null when none is set
     */
    public record InternalApprovalGroupView(String inviteUrl, OffsetDateTime updatedAt, Long updatedBy) {
        static InternalApprovalGroupView of(Setting setting) {
            return setting == null ? new InternalApprovalGroupView(null, null, null)
                    : new InternalApprovalGroupView(setting.value(), setting.updatedAt(), setting.updatedBy());
        }
    }

    /** Raw configuration for Operator Superadmin with the setup grant; order views resolve their own link. */
    public InternalApprovalGroupView internalApprovalGroup() {
        OrderWorkflowAccess.requireSetup();
        return InternalApprovalGroupView.of(repo.setting(WorkflowSettingsRepository.INTERNAL_APPROVAL_GROUP_URL).orElse(null));
    }

    /**
     * Superadmin only. A blank or null link removes the group; saving the link already saved changes nothing.
     *
     * @throws WorkflowRuleViolation {@code INVALID_INVITE} (400) for anything but a WhatsApp group invite
     */
    public InternalApprovalGroupView setInternalApprovalGroup(String inviteUrl) {
        TenantContext ctx = TenantContext.get();
        if (ctx.userId() == null) throw forbidden("Authenticated user required");
        OrderWorkflowAccess.requireSetup();
        String clean = GroupLinkService.canonicalInvite(inviteUrl);
        long userId = ctx.userId();
        return tx.execute(status -> {
            changes.lockLinks();
            String before = repo.setting(WorkflowSettingsRepository.INTERNAL_APPROVAL_GROUP_URL).map(Setting::value).orElse(null);
            if (changes.record(Target.globalInternalApproval(), before, clean, Source.SETUP, null)) {
                if (clean == null) repo.deleteSetting(WorkflowSettingsRepository.INTERNAL_APPROVAL_GROUP_URL);
                else repo.upsertSetting(WorkflowSettingsRepository.INTERNAL_APPROVAL_GROUP_URL, clean, userId);
            }
            return InternalApprovalGroupView.of(repo.setting(WorkflowSettingsRepository.INTERNAL_APPROVAL_GROUP_URL).orElse(null));
        });
    }

    private static ResponseStatusException forbidden(String message) {
        return new ResponseStatusException(HttpStatus.FORBIDDEN, message);
    }
}
