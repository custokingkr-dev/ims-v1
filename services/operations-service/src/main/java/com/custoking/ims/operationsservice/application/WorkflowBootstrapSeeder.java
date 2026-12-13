package com.custoking.ims.operationsservice.application;

import com.custoking.ims.operationsservice.application.orderworkflow.configuration.WorkflowConfigurationCompiler;
import com.custoking.ims.operationsservice.persistence.WorkflowConfigurationRepository;
import org.springframework.boot.*;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/** Readiness follows successful initialization; there is no startup peer dependency. */
@Component
public class WorkflowBootstrapSeeder implements ApplicationRunner {
    private final WorkflowConfigurationRepository repo;private final TransactionTemplate tx;
    public WorkflowBootstrapSeeder(WorkflowConfigurationRepository repo,TransactionTemplate tx){this.repo=repo;this.tx=tx;}
    @Override public void run(ApplicationArguments args){tx.executeWithoutResult(x->repo.bootstrap(new WorkflowConfigurationCompiler()));}
}
