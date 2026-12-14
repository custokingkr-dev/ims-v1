package com.custoking.ims.platformservice.application.telegram;

import com.custoking.ims.platformservice.application.telegram.TelegramAutomation.*;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;
import java.time.Instant;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class TelegramAutomationRulesTest {
    Instant at=Instant.parse("2026-12-15T06:00:00Z");
    Change change(String template){return new Change(UUID.randomUUID(),null,"Fourth image","OPERATIONS_IMAGE_UPLOADED",4,false,List.of(),List.of(),List.of(),List.of("OPERATOR"),"https://ims.example.test",template,0,true,"DRY_RUN");}
    Event image(String role,long ops,long all){return new Event(UUID.randomUUID(),"OPERATIONS_IMAGE_UPLOADED","ORDER-1",1,"FLEX","FLX-1","School","Flex",at.plusSeconds(1),77L,role,4,ops,all,"2","new.png",null,"Asia/Kolkata");}
    Policy policy(){return new Policy("ORDER-1",1,"FLEX","FLX-1","School","Flex","PLACED",null,"Asia/Kolkata",List.of(new Recipient("OPERATOR:77","OPERATOR",77L,true)));}
    @Test void validatesTriggerSpecificPlainTextAndRejectsUnknownOrOversizedFields(){
        assertNotNull(TelegramAutomationRules.validate(change("{school_name}: {upload_number} {order_link}")));
        assertThrows(ResponseStatusException.class,()->TelegramAutomationRules.validate(change("{token}")));
        assertThrows(ResponseStatusException.class,()->TelegramAutomationRules.validate(change("{{order_number}}")));
        var rule=TelegramAutomationRules.rule(UUID.randomUUID(),1,at,at,change("x".repeat(4090)+"{school_name}"));
        assertThrows(ResponseStatusException.class,()->TelegramAutomationRules.render(rule,image("OPERATIONS",4,4),new Policy("ORDER-1",1,"FLEX","FLX-1","Long school name","Flex","PLACED",null,"Asia/Kolkata",List.of())));
    }
    @Test void countsExactFutureOrdinalWithIndependentAdminCounter(){
        var c=TelegramAutomationRules.validate(change("Upload {upload_number}"));var rule=TelegramAutomationRules.rule(UUID.randomUUID(),2,at,at,c);
        assertTrue(TelegramAutomationRules.matches(rule,image("OPERATIONS",4,6)));assertFalse(TelegramAutomationRules.matches(rule,image("OPERATIONS",5,7)));assertFalse(TelegramAutomationRules.matches(rule,image("OPERATOR_SUPERADMIN",4,6)));
        var admin=new Change(c.requestId(),null,c.name(),c.trigger(),4,true,c.categoryCodes(),c.schoolIds(),c.destinationIds(),c.recipientRoles(),c.portalOrigin(),c.template(),0,true,"DRY_RUN");
        var inclusive=TelegramAutomationRules.rule(rule.id(),3,at,at,admin);assertTrue(TelegramAutomationRules.matches(inclusive,image("OPERATOR_SUPERADMIN",2,4)));assertFalse(TelegramAutomationRules.matches(inclusive,image("OPERATIONS",4,6)));
        var historical=TelegramAutomationRules.rule(rule.id(),2,at,at.plusSeconds(2),c);assertFalse(TelegramAutomationRules.matches(historical,image("OPERATIONS",4,4)));
    }
    @Test void refusesStaleOverdueDateAndIdentityKeyMismatch(){
        var event=new Event(UUID.randomUUID(),"ESTIMATED_COMPLETION_OVERDUE","ORDER-1",1,"FLEX",null,null,null,at,null,null,1,null,null,null,null,"2026-12-14","Asia/Kolkata");
        assertFalse(TelegramAutomationRules.eligible(event,policy()));
        assertEquals(Set.of("SCHOOL"),TelegramAutomationRules.keys(new Policy("ORDER-1",1,"FLEX",null,null,null,"PLACED",null,null,List.of(new Recipient("OPERATOR:77","OPERATOR",78L,true),new Recipient("SCHOOL","SCHOOL",null,true),new Recipient("OPERATOR_SUPERADMIN:99","OPERATOR_SUPERADMIN",99L,false)))));
    }
    @Test void renderedFieldsAreLiteralAndLinkAndTextAreRetained(){
        var rule=TelegramAutomationRules.rule(UUID.randomUUID(),1,at,at,change("{school_name} {order_number} Sub Item {sub_item} upload {upload_number}: {filename}\n{order_link}"));
        assertEquals("School FLX-1 Sub Item 2 upload 4: new.png\nhttps://ims.example.test/dashboard?panel=nb-work&order=ORDER-1",TelegramAutomationRules.render(rule,image("OPERATIONS",4,6),policy()));
    }
}
