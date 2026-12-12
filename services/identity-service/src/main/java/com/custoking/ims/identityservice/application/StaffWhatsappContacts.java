package com.custoking.ims.identityservice.application;

import com.custoking.ims.identityservice.persistence.OperatorDirectoryRepository;
import com.custoking.ims.identityservice.persistence.StaffWhatsappContactRepository;
import com.custoking.ims.identityservice.persistence.StaffWhatsappContactRepository.Contact;
import com.custoking.ims.identityservice.security.TenantContext;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;

@Service
public class StaffWhatsappContacts {
    private final StaffWhatsappContactRepository contacts;
    private final OperatorDirectoryRepository operators;
    public StaffWhatsappContacts(StaffWhatsappContactRepository contacts, OperatorDirectoryRepository operators) {
        this.contacts=contacts; this.operators=operators;
    }
    public record Change(String phone, Boolean enabled, Long expectedVersion, Boolean consentConfirmed) { }
    public record Summary(long activeOptedInOperatorSuperadminCount) { }
    public Summary summary() {
        requireManager("notification:read");
        return new Summary(contacts.activeOptedInOperatorSuperadminCount());
    }
    public Contact own() {
        TenantContext actor=requireStaff();
        Contact current=active(actor.userId());
        if (!current.role().equalsIgnoreCase(actor.role())) throw forbidden();
        return current;
    }
    public List<Contact> managed(int limit) {
        TenantContext actor=requireManager("user:read");
        return contacts.managed(actor.userId(), Math.max(1,Math.min(200,limit)));
    }
    @Transactional
    public Contact updateOwn(Change change) { return update(requireStaff().userId(),change,false); }
    @Transactional
    public Contact updateManaged(long target, Change change) {
        requireManager("user:update");
        return update(target,change,true);
    }
    private Contact update(long target, Change change, boolean managed) {
        TenantContext actor=requireStaff();
        if (!contacts.lock(target)) throw new ResponseStatusException(HttpStatus.NOT_FOUND,"Staff account not found");
        Contact before=active(target);
        if (managed && target!=actor.userId() && !"OPERATIONS".equalsIgnoreCase(before.role())) throw forbidden();
        if (!managed && (target!=actor.userId() || !before.role().equalsIgnoreCase(actor.role()))) throw forbidden();
        if (!staffRole(before.role())) throw forbidden();
        if (change==null || change.enabled()==null) throw bad("enabled is required");
        if (change.expectedVersion()==null) throw new ResponseStatusException(HttpStatus.PRECONDITION_REQUIRED,"Read the current contact and supply expectedVersion");
        if (change.expectedVersion()!=before.version()) throw new ResponseStatusException(HttpStatus.CONFLICT,"Contact changed; reread it before saving");
        String phone=phone(change.phone());
        boolean changed=!Objects.equals(phone,before.phone()) || change.enabled()!=before.enabled();
        if (change.enabled() && phone==null) throw bad("An international WhatsApp number is required");
        if (change.enabled() && changed && !Boolean.TRUE.equals(change.consentConfirmed()))
            throw bad("Confirm agreement to receive order notifications on this number");
        return changed ? contacts.save(target,phone,change.enabled(),before.version()+1,actor.userId()) : before;
    }
    /** Machine-only caller resolves current identity roles/scopes; missing preferences remain explicit candidates. */
    @Transactional(readOnly=true)
    public List<Contact> recipients(long schoolId, String category, Long operatorUserId) {
        String code=CatalogScope.normalize(category);
        if (schoolId<=0 || code==null || operatorUserId!=null && operatorUserId<=0) throw bad("A school, category and valid optional Operator id are required");
        LinkedHashSet<Long> ids=new LinkedHashSet<>();
        if (operatorUserId!=null && operators.eligible(operatorUserId,schoolId,code)) ids.add(operatorUserId);
        ids.addAll(contacts.activeOperatorSuperadmins());
        if (ids.size()>200) throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,"Too many operational recipients; review active assignments");
        List<Contact> result=new ArrayList<>();
        for (Long id:ids) contacts.find(id).filter(c->staffRole(c.role())).ifPresent(result::add);
        return List.copyOf(result);
    }
    private Contact active(long userId) {
        return contacts.find(userId).orElseThrow(()->new ResponseStatusException(HttpStatus.NOT_FOUND,"Staff account not found"));
    }
    private static TenantContext requireStaff() {
        TenantContext actor=TenantContext.get();
        if (actor.userId()==null || actor.userId()<=0 || !staffRole(actor.role())) throw forbidden();
        return actor;
    }
    private static TenantContext requireManager(String permission) {
        TenantContext actor=requireStaff();
        if (!actor.isOperatorSuperAdmin() || !actor.hasPermission(permission)) throw forbidden();
        return actor;
    }
    private static boolean staffRole(String role) { return "OPERATIONS".equalsIgnoreCase(role) || "OPERATOR_SUPERADMIN".equalsIgnoreCase(role); }
    static String phone(String value) {
        if (value==null || value.isBlank()) return null;
        if (value.length()>40 || !value.matches("[+0-9 ()\\-]+")) throw bad("Use an international number, for example +919876543210");
        String normalized=value.replaceAll("[ ()\\-]","");
        if (!normalized.matches("\\+[1-9][0-9]{7,14}")) throw bad("Use an international number, for example +919876543210");
        return normalized;
    }
    private static ResponseStatusException forbidden() { return new ResponseStatusException(HttpStatus.FORBIDDEN,"This staff WhatsApp contact is not available to this account"); }
    private static ResponseStatusException bad(String message) { return new ResponseStatusException(HttpStatus.BAD_REQUEST,message); }
}
