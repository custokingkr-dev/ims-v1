package com.custoking.ims.identityservice.api;

import com.custoking.ims.identityservice.application.StaffWhatsappContacts;
import com.custoking.ims.identityservice.persistence.StaffWhatsappContactRepository.Contact;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.List;

@RestController
@RequestMapping("/api/v1/users")
public class StaffWhatsappContactController {
    private final StaffWhatsappContacts contacts;
    private final String serviceToken;
    public StaffWhatsappContactController(StaffWhatsappContacts contacts,@Value("${identity.introspection-token:}") String serviceToken) {
        this.contacts=contacts;this.serviceToken=serviceToken==null?"":serviceToken.trim();
    }
    @GetMapping("/me/whatsapp-contact")
    public Contact own(@RequestHeader(value="X-Identity-Service-Token",required=false) String token) { require(token); return contacts.own(); }
    @PutMapping("/me/whatsapp-contact")
    public Contact updateOwn(@RequestHeader(value="X-Identity-Service-Token",required=false) String token,@RequestBody StaffWhatsappContacts.Change change) {
        require(token);return contacts.updateOwn(change);
    }
    @GetMapping("/whatsapp-contacts")
    public List<Contact> list(@RequestHeader(value="X-Identity-Service-Token",required=false) String token,@RequestParam(defaultValue="100") int limit) {
        require(token);return contacts.managed(limit);
    }
    @GetMapping("/whatsapp-contacts/summary")
    public StaffWhatsappContacts.Summary summary(@RequestHeader(value="X-Identity-Service-Token",required=false) String token) {
        require(token);return contacts.summary();
    }
    @PutMapping("/whatsapp-contacts/{userId}")
    public Contact update(@RequestHeader(value="X-Identity-Service-Token",required=false) String token,@PathVariable long userId,@RequestBody StaffWhatsappContacts.Change change) {
        require(token);return contacts.updateManaged(userId,change);
    }
    private void require(String token) {
        if (serviceToken.isBlank() || token==null || !MessageDigest.isEqual(serviceToken.getBytes(StandardCharsets.UTF_8),token.getBytes(StandardCharsets.UTF_8)))
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED,"Invalid identity service token");
    }
}
