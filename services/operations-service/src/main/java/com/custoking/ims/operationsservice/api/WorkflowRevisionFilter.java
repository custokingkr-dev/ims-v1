package com.custoking.ims.operationsservice.api;

import com.custoking.ims.operationsservice.application.orderworkflow.configuration.WorkflowRevisionContext;
import jakarta.servlet.*;
import jakarta.servlet.http.*;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import java.io.IOException;
import java.util.*;

@Component
@Order(Ordered.HIGHEST_PRECEDENCE+20)
public class WorkflowRevisionFilter extends OncePerRequestFilter {
    @Override protected boolean shouldNotFilter(HttpServletRequest request){
        return !request.getRequestURI().startsWith("/api/v1/workflows/")||Set.of("GET","HEAD","OPTIONS").contains(request.getMethod());
    }
    @Override protected void doFilterInternal(HttpServletRequest request,HttpServletResponse response,FilterChain chain)throws IOException,ServletException{
        WorkflowRevisionContext.clear();
        try{
            String value=request.getHeader("X-Workflow-Revision");
            if(value!=null){
                try{var id=UUID.fromString(value.strip());if(!id.toString().equalsIgnoreCase(value.strip()))throw new IllegalArgumentException();WorkflowRevisionContext.set(id);}
                catch(IllegalArgumentException invalid){response.setStatus(400);response.setContentType("application/json");response.getWriter().write("{\"message\":\"Invalid workflow revision\"}");return;}
            }
            chain.doFilter(request,response);
        }finally{WorkflowRevisionContext.clear();}
    }
}
