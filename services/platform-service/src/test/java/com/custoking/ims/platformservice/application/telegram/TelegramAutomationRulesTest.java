package com.custoking.ims.platformservice.application.telegram;

import com.custoking.ims.platformservice.application.telegram.TelegramAutomation.*;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;
import java.time.Instant;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class TelegramAutomationRulesTest {
    Instant at=Instant.parse("2026-12-15T06:00:00Z");
    Change change(String template){return scoped("ORDER",false,template);}
    Change scoped(String scope,boolean admins,String template){return new Change(UUID.randomUUID(),null,"Fourth image","OPERATIONS_IMAGE_UPLOADED",4,scope,admins,List.of(),List.of(),List.of(),List.of("OPERATOR"),"https://ims.example.test",template,0,true,"DRY_RUN");}
    Event image(String role,long ops,long all){return new Event(UUID.randomUUID(),"OPERATIONS_IMAGE_UPLOADED","ORDER-1",1,"FLEX","FLX-1","School","Flex",at.plusSeconds(1),77L,role,4,ops,all,"2","new.png",null,"Asia/Kolkata",null,null);}
    Event subItem(String role,long order,Long ops,Long all){return new Event(UUID.randomUUID(),"OPERATIONS_IMAGE_UPLOADED","ORDER-1",1,"FLEX","FLX-1","School","Flex",at.plusSeconds(1),77L,role,4,order,order,ops==null?null:"Sub Item 2","new.png",null,"Asia/Kolkata",ops,all);}
    Rule published(Change c){return TelegramAutomationRules.rule(UUID.randomUUID(),1,at,at,TelegramAutomationRules.validate(c));}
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
        var admin=new Change(c.requestId(),null,c.name(),c.trigger(),4,"ORDER",true,c.categoryCodes(),c.schoolIds(),c.destinationIds(),c.recipientRoles(),c.portalOrigin(),c.template(),0,true,"DRY_RUN");
        var inclusive=TelegramAutomationRules.rule(rule.id(),3,at,at,admin);assertTrue(TelegramAutomationRules.matches(inclusive,image("OPERATOR_SUPERADMIN",2,4)));assertFalse(TelegramAutomationRules.matches(inclusive,image("OPERATIONS",4,6)));
        var historical=TelegramAutomationRules.rule(rule.id(),2,at,at.plusSeconds(2),c);assertFalse(TelegramAutomationRules.matches(historical,image("OPERATIONS",4,4)));
    }
    @Test void subItemScopeCountsThatSubItemAndNeverSharedArtwork(){
        var rule=published(scoped("SUB_ITEM",false,"{sub_item} upload {upload_number}"));
        assertTrue(TelegramAutomationRules.matches(rule,subItem("OPERATIONS",9,4L,5L)));
        assertFalse(TelegramAutomationRules.matches(rule,subItem("OPERATIONS",4,2L,2L)));
        assertFalse(TelegramAutomationRules.matches(rule,subItem("OPERATIONS",10,5L,6L)));
        assertFalse(TelegramAutomationRules.matches(rule,subItem("OPERATIONS",4,null,null)));
        assertFalse(TelegramAutomationRules.matches(rule,subItem("OPERATOR_SUPERADMIN",9,4L,5L)));
        assertEquals("Sub Item 2 upload 4",TelegramAutomationRules.render(rule,subItem("OPERATIONS",9,4L,5L),policy()));
        var admins=published(scoped("SUB_ITEM",true,"{sub_item} upload {upload_number}"));
        assertTrue(TelegramAutomationRules.matches(admins,subItem("OPERATOR_SUPERADMIN",9,3L,4L)));
        assertFalse(TelegramAutomationRules.matches(admins,subItem("OPERATIONS",9,4L,5L)));
        assertEquals("Sub Item 2 upload 4",TelegramAutomationRules.render(admins,subItem("OPERATOR_SUPERADMIN",9,3L,4L),policy()));
    }
    @Test void missingScopeStaysOrderWideAndUnknownScopeIsRefused(){
        assertEquals("ORDER",TelegramAutomationRules.validate(scoped(null,false,"Upload")).uploadScope());
        assertThrows(ResponseStatusException.class,()->TelegramAutomationRules.validate(scoped("LINE",false,"Upload")));
        var placed=new Change(UUID.randomUUID(),null,"Placed","ORDER_PLACED",4,"SUB_ITEM",false,List.of(),List.of(),List.of(),List.of("OPERATOR"),"https://ims.example.test","Placed",0,true,"DRY_RUN");
        assertNull(TelegramAutomationRules.validate(placed).uploadScope());
        // A version published before the scope existed has no such field in its stored definition.
        var json=new tools.jackson.databind.ObjectMapper();var stored=(tools.jackson.databind.node.ObjectNode)json.valueToTree(published(change("Upload")));stored.remove("uploadScope");
        var older=json.treeToValue(stored,Rule.class);assertNull(older.uploadScope());
        assertTrue(TelegramAutomationRules.matches(older,subItem("OPERATIONS",4,1L,1L)));assertFalse(TelegramAutomationRules.matches(older,subItem("OPERATIONS",9,4L,4L)));
    }
    @Test void eventsWithoutSubItemNumbersKeepTheirCapturedJson(){
        var json=new tools.jackson.databind.ObjectMapper().writeValueAsString(image("OPERATIONS",4,4));
        assertFalse(json.contains("subItemUploadNumber"),json);assertTrue(json.contains("\"completionDate\":null"),json);
        assertThrows(ResponseStatusException.class,()->TelegramAutomationRules.validate(subItem("OPERATIONS",4,4L,null)));
        TelegramAutomationRules.validate(subItem("OPERATOR_SUPERADMIN",4,0L,1L));
    }
    @Test void refusesStaleOverdueDateAndIdentityKeyMismatch(){
        var event=new Event(UUID.randomUUID(),"ESTIMATED_COMPLETION_OVERDUE","ORDER-1",1,"FLEX",null,null,null,at,null,null,1,null,null,null,null,"2026-12-14","Asia/Kolkata",null,null);
        assertFalse(TelegramAutomationRules.eligible(event,policy()));
        assertEquals(Set.of("SCHOOL"),TelegramAutomationRules.keys(new Policy("ORDER-1",1,"FLEX",null,null,null,"PLACED",null,null,List.of(new Recipient("OPERATOR:77","OPERATOR",78L,true),new Recipient("SCHOOL","SCHOOL",null,true),new Recipient("OPERATOR_SUPERADMIN:99","OPERATOR_SUPERADMIN",99L,false)))));
    }
    @Test void renderedFieldsAreLiteralAndLinkAndTextAreRetained(){
        var rule=TelegramAutomationRules.rule(UUID.randomUUID(),1,at,at,change("{school_name} {order_number} Sub Item {sub_item} upload {upload_number}: {filename}\n{order_link}"));
        assertEquals("School FLX-1 Sub Item 2 upload 4: new.png\nhttps://ims.example.test/dashboard?panel=nb-work&order=ORDER-1",TelegramAutomationRules.render(rule,image("OPERATIONS",4,6),policy()));
    }
}
