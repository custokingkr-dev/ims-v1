package com.custoking.ims.operationsservice.api;

import com.custoking.ims.operationsservice.application.ProductionExecutionService;
import org.junit.jupiter.api.*;
import org.springframework.test.web.servlet.*;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class ProductionExecutionControllerTest {
    MockMvc mvc;ProductionExecutionService service;
    @BeforeEach void setup(){service=mock(ProductionExecutionService.class);mvc=MockMvcBuilders.standaloneSetup(new ProductionExecutionController(service,"secret")).build();}
    @Test void allProductionRoutesRequireTheExistingScopedGatewayToken()throws Exception{
        mvc.perform(get("/api/v1/workflows/production-orders")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/workflows/production-templates")).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/v1/workflows/production-orders/A/tracks/STANDARD/stages/ORDER_DETAILS/actions").contentType("application/json").content("{\"action\":\"SAVE\",\"expectedVersion\":0,\"requestId\":\"fa0da774-919c-4ea6-ae9a-95250fb6b6cc\"}")).andExpect(status().isUnauthorized());verifyNoInteractions(service);
    }
    @Test void mutationMustCarryExplicitVersionEvenAtVersionZero()throws Exception{
        mvc.perform(post("/api/v1/workflows/production-orders/A/tracks/STANDARD/stages/ORDER_DETAILS/actions").header("X-Workflow-Service-Token","secret").contentType("application/json").content("{\"action\":\"SAVE\",\"requestId\":\"fa0da774-919c-4ea6-ae9a-95250fb6b6cc\"}")).andExpect(status().isBadRequest());verifyNoInteractions(service);
    }
}
