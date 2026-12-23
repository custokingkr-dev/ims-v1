package com.custoking.ims.operationsservice.application.orderworkflow.configuration;

import java.util.UUID;

/** Request confirmation, never authority. The owner compares it under the order lock before mutation. */
public final class WorkflowRevisionContext {
    private static final ThreadLocal<UUID> EXPECTED=new ThreadLocal<>();
    private WorkflowRevisionContext() { }
    public static UUID get(){return EXPECTED.get();}
    public static void set(UUID revision){EXPECTED.set(revision);}
    public static void clear(){EXPECTED.remove();}
}
