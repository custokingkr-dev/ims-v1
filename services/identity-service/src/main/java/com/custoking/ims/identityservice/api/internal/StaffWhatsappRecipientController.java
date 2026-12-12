package com.custoking.ims.identityservice.api.internal;

import com.custoking.ims.identityservice.application.StaffWhatsappContacts;
import com.custoking.ims.identityservice.persistence.StaffWhatsappContactRepository.Contact;
import org.springframework.web.bind.annotation.*;
import java.util.List;

/** Cloud Run IAM and MachineCallerFilter admit only Operations for this exact route; never a public directory. */
@RestController
@RequestMapping("/api/v1/internal/operator-directory")
public class StaffWhatsappRecipientController {
    private final StaffWhatsappContacts contacts;
    public StaffWhatsappRecipientController(StaffWhatsappContacts contacts) {this.contacts=contacts;}
    public record Request(long schoolId,String catalogCategory,Long operatorUserId) { }
    @PostMapping("/whatsapp-recipients")
    public List<Contact> recipients(@RequestBody Request request) {
        return contacts.recipients(request.schoolId(),request.catalogCategory(),request.operatorUserId());
    }
}
