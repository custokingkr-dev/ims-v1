package com.custoking.ims.operationsservice.application;

import com.custoking.ims.operationsservice.application.orderworkflow.configuration.WorkflowConfigurationCompiler;
import com.custoking.ims.operationsservice.persistence.WorkflowConfigurationRepository;
import org.springframework.boot.*;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/** Readiness follows successful initialization; there is no startup peer dependency. */
@Component
@Order(WorkflowBootstrapSeeder.ORDER)
public class WorkflowBootstrapSeeder implements ApplicationRunner {
    /** Runners that publish configured revisions run after this one: publication reads the built-in revisions. */
    public static final int ORDER=0;
    private final WorkflowConfigurationRepository repo;private final TransactionTemplate tx;
    public WorkflowBootstrapSeeder(WorkflowConfigurationRepository repo,TransactionTemplate tx){this.repo=repo;this.tx=tx;}
    @Override public void run(ApplicationArguments args){tx.executeWithoutResult(x->repo.bootstrap(new WorkflowConfigurationCompiler()));}
}
