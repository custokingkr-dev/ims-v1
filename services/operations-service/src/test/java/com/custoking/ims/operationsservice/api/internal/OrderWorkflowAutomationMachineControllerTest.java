package com.custoking.ims.operationsservice.api.internal;

import com.custoking.ims.operationsservice.application.*;
import org.junit.jupiter.api.*;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import java.time.Instant;
import java.util.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class OrderWorkflowAutomationMachineControllerTest {
    WorkflowDesignWrites designs;OrderAutomationPolicy policy;WorkflowAutomationDeadlines deadlines;MockMvc mvc;
    @BeforeEach void setup(){designs=mock(WorkflowDesignWrites.class);policy=mock(OrderAutomationPolicy.class);deadlines=mock(WorkflowAutomationDeadlines.class);mvc=MockMvcBuilders.standaloneSetup(new OrderWorkflowAutomationMachineController(designs,policy,deadlines)).build();}
    @Test void reserveCarriesStableRequestAndWorkflowRevision()throws Exception{
        UUID id=UUID.randomUUID(),revision=UUID.randomUUID();when(designs.reserve("CK-1",id,10,"OPERATIONS",revision)).thenReturn(new OrderWorkflowService.DesignFileAccess(true,null));
        mvc.perform(put("/api/v1/internal/order-workflows/CK-1/design-writes/"+id).contentType("application/json").content("{\"userId\":10,\"role\":\"OPERATIONS\",\"workflowRevision\":\""+revision+"\"}"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.allowed").value(true));verify(designs).reserve("CK-1",id,10,"OPERATIONS",revision);
    }
    @Test void finishAndRefreshUseTheExactMachinePaths()throws Exception{
        UUID id=UUID.randomUUID();mvc.perform(post("/api/v1/internal/order-workflows/CK-1/design-writes/"+id+"/finish").contentType("application/json").content("{\"state\":\"COMMITTED\",\"generation\":8}"))
            .andExpect(status().isNoContent());verify(designs).finish("CK-1",id,"COMMITTED",8);
        mvc.perform(post("/api/v1/internal/order-workflows/CK-1/automation-refresh")).andExpect(status().isNoContent());verify(deadlines).refresh("CK-1");
    }
    @Test void policyCarriesOriginalOccurrenceAndSchoolScope()throws Exception{
        Instant at=Instant.parse("2026-12-15T00:00:00Z");when(policy.resolve("CK-1",at,"ORDER_PLACED",7)).thenReturn(new OrderAutomationPolicy.Policy("CK-1",7,"FLIERS","FE-1","School","flier","ORDER_DETAILS","2026-12-17","Asia/Kolkata",List.of(new OrderAutomationPolicy.Recipient("SCHOOL","SCHOOL",null,true))));
        mvc.perform(post("/api/v1/internal/order-workflows/CK-1/automation-policy").contentType("application/json").content("{\"occurredAt\":\"2026-12-15T00:00:00Z\",\"eventType\":\"ORDER_PLACED\",\"schoolId\":7}"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.completionDate").value("2026-12-17")).andExpect(jsonPath("$.recipients[0].identityEligible").value(true));verify(policy).resolve("CK-1",at,"ORDER_PLACED",7);
    }
    @Test void sourceRefreshCarriesOriginalDurableVersionAndTimestamp()throws Exception{
        Instant changedAt=Instant.parse("2026-12-15T00:00:00Z");
        mvc.perform(post("/api/v1/internal/order-workflows/CK-1/automation-refresh").contentType("application/json").content("{\"sourceVersion\":17,\"changedAt\":\"2026-12-15T00:00:00Z\"}"))
            .andExpect(status().isNoContent());verify(deadlines).refresh("CK-1",17,changedAt);verify(deadlines,never()).refresh("CK-1");
    }
    @Test void partialSourceRefreshCannotFallBackToAnUntimedHint()throws Exception{
        mvc.perform(post("/api/v1/internal/order-workflows/CK-1/automation-refresh").contentType("application/json").content("{\"sourceVersion\":17}"))
            .andExpect(status().isBadRequest());
        mvc.perform(post("/api/v1/internal/order-workflows/CK-1/automation-refresh").contentType("application/json").content("{\"changedAt\":\"2026-12-15T00:00:00Z\"}"))
            .andExpect(status().isBadRequest());verifyNoInteractions(deadlines);
    }
    @Test void missingRequiredProtocolFieldsAreBadRequests()throws Exception{
        mvc.perform(put("/api/v1/internal/order-workflows/CK-1/design-writes/"+UUID.randomUUID()).contentType("application/json").content("{}"))
            .andExpect(status().isBadRequest());
        mvc.perform(post("/api/v1/internal/order-workflows/CK-1/design-writes/"+UUID.randomUUID()+"/finish").contentType("application/json").content("{}"))
            .andExpect(status().isBadRequest());
        verifyNoInteractions(designs);
    }
}
