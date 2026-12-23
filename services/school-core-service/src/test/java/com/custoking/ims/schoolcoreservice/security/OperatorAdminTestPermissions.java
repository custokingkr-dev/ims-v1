package com.custoking.ims.schoolcoreservice.security;

/** Explicit permission fixture for the operational administrator; negative tests supply their own restricted grants. */
public final class OperatorAdminTestPermissions {
    private OperatorAdminTestPermissions() { }
    public static final String CSV = "attendance:manage,attendance:read,audit:read,catalog:manage,catalog:quote,customer:create,customer:read,fee:assign,fee:collect,fee:read,fee:reverse,fee_structure:manage,fee_structure:read,firefighting:approve,firefighting:create,firefighting:fulfill,firefighting:read,firefighting:update,invoice:cancel,invoice:create,invoice:read,notebook-tracker:act,notebook-tracker:read,notification:read,notification:send,operator:read,order:approve,order:create,order:fulfill,order:read,order:reject,order:update,payment:create,payment:read,payment:reconcile,permission:assign,permission:read,permission:revoke,plan:manage,plan:read,report:read,role:assign,role:create,role:disable,role:read,role:revoke,role:update,school:admin_manage,school:create,school:read,school:suspend,school:update,staff:manage,staff:read,student:create,student:delete,student:export,student:import,student:photo-import,student:read,student:update,system:actuator,timetable:manage,timetable:read,user:create,user:disable,user:manage,user:read,user:reset_password,user:update,workflow:act,workflow:read,workflow:setup,workspace:access,zone:assign_school,zone:manage,zone:read";
    public static final java.util.Set<String> ALL = java.util.Set.of(CSV.split(","));
}
