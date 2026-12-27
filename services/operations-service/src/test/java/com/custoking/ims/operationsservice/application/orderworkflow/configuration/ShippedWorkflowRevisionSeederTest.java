package com.custoking.ims.operationsservice.application.orderworkflow.configuration;

import com.custoking.ims.operationsservice.application.WorkflowBootstrapSeeder;
import com.custoking.ims.operationsservice.persistence.WorkflowConfigurationRepository;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.core.annotation.AnnotationAwareOrderComparator;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import java.util.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.mockito.Mockito.mock;

class ShippedWorkflowRevisionSeederTest {
    final ApplicationContextRunner context=new ApplicationContextRunner()
            .withBean(WorkflowConfigurationRepository.class,()->mock(WorkflowConfigurationRepository.class))
            .withBean(TransactionTemplate.class,()->new TransactionTemplate(mock(PlatformTransactionManager.class)))
            .withUserConfiguration(ShippedWorkflowRevisionSeeder.class);

    @Test void shipsUnlessSwitchedOff(){
        context.run(c->assertThat(c).hasNotFailed().hasSingleBean(ShippedWorkflowRevisionSeeder.class));
        context.withPropertyValues("workflow.shipped-revisions.enabled=true").run(c->assertThat(c).hasSingleBean(ShippedWorkflowRevisionSeeder.class));
        context.withPropertyValues("workflow.shipped-revisions.enabled=false").run(c->assertThat(c).hasNotFailed().doesNotHaveBean(ShippedWorkflowRevisionSeeder.class));
    }

    /** Publication initialises timings from the built-in revision, which a fresh database only has after bootstrap. */
    @Test void runsAfterBuiltinRevisionsAreSeeded(){
        var runners=new ArrayList<Object>(List.of(new ShippedWorkflowRevisionSeeder(null,null),new WorkflowBootstrapSeeder(null,null)));
        AnnotationAwareOrderComparator.sort(runners);
        assertInstanceOf(WorkflowBootstrapSeeder.class,runners.getFirst());
    }
}
