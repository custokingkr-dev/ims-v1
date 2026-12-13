package com.custoking.ims.operationsservice.api;
import com.custoking.ims.operationsservice.application.orderworkflow.configuration.WorkflowRevisionContext;
import jakarta.servlet.ServletException;
import org.junit.jupiter.api.*;
import org.springframework.mock.web.*;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;
class WorkflowRevisionFilterTest {
    final WorkflowRevisionFilter filter=new WorkflowRevisionFilter();
    @AfterEach void clear(){WorkflowRevisionContext.clear();}
    @Test void confirmationIsAvailableDuringTheRequestAndClearedAfterAnException(){
        var id=UUID.randomUUID();var request=new MockHttpServletRequest("POST","/api/v1/workflows/item-orders/CK-1/steps/1/complete");request.addHeader("X-Workflow-Revision",id.toString());
        assertThrows(ServletException.class,()->filter.doFilter(request,new MockHttpServletResponse(),(r,s)->{assertEquals(id,WorkflowRevisionContext.get());throw new ServletException("synthetic");}));assertNull(WorkflowRevisionContext.get());
    }
    @Test void malformedConfirmationNeverReachesTheOwner()throws Exception{
        var request=new MockHttpServletRequest("PUT","/api/v1/workflows/item-orders/CK-1/steps/1/data");request.addHeader("X-Workflow-Revision","not-a-revision");var response=new MockHttpServletResponse();var chain=new MockFilterChain();filter.doFilter(request,response,chain);
        assertEquals(400,response.getStatus());assertNull(chain.getRequest());assertNull(WorkflowRevisionContext.get());
    }
    @Test void readRequestsAndUnrelatedRoutesDoNotUseTheConfirmationHeader()throws Exception{
        for(String[] route:new String[][]{{"GET","/api/v1/workflows/item-orders/CK-1/runtime"},{"POST","/api/v1/unrelated"}}){
            var request=new MockHttpServletRequest(route[0],route[1]);request.addHeader("X-Workflow-Revision","irrelevant");var chain=new MockFilterChain();filter.doFilter(request,new MockHttpServletResponse(),chain);assertNotNull(chain.getRequest());assertNull(WorkflowRevisionContext.get());
        }
    }
}
