-- Permission clean-up decided by the owner on 2026-12-24: fix the leaks, drop the dead permissions,
-- keep every grant that works today. Dev and production carried identical extra grants from the
-- legacy RBAC copy in V1, beyond what V4 seeds.

-- 1. Twelve permissions that no service, gateway route or screen checks. Removing the definitions
--    also removes every grant of them (role_permissions cascades), so nothing can be granted that
--    the server never enforces.
DELETE FROM identity.permissions
WHERE code IN (
    'fee:reverse', 'invoice:cancel', 'payment:reconcile', 'permission:assign', 'permission:revoke',
    'report:export', 'role:disable', 'school:admin_manage', 'school:settings:update', 'school:suspend',
    'system:actuator', 'user:manage');

-- 2. report:read loads every school user's workspace (GET /reporting/workspace). V4 never granted it
--    to Operators, Accountants, Teachers or Viewers, so on a fresh database those roles could not open
--    the workspace; existing databases already hold it through the legacy copy. Grant it explicitly.
INSERT INTO identity.role_permissions (role_id, permission_id)
SELECT r.id, p.id
FROM identity.roles r CROSS JOIN identity.permissions p
WHERE r.name IN ('OPERATIONS', 'ACCOUNTANT', 'TEACHER', 'VIEWER') AND p.code = 'report:read'
ON CONFLICT DO NOTHING;

-- 3. Grants that reached sensitive records with no screen behind them:
--    staff:read       HR records, including salary and payroll       (Operators, Viewers)
--    user:read        the school's login accounts and their emails   (Viewers)
--    audit:read       the school's audit log                         (Viewers)
--    permission:read  RBAC detail of other accounts                   (Viewers, School Admins)
--    role:read        the same RBAC detail                            (Viewers)
--    School Admins also lose role:assign, role:create, role:update and role:revoke: every endpoint
--    that checks them also requires an Operator Superadmin, so for School Admins they did nothing.
DELETE FROM identity.role_permissions rp
USING identity.roles r, identity.permissions p
WHERE rp.role_id = r.id
  AND rp.permission_id = p.id
  AND ((r.name = 'VIEWER' AND p.code IN ('staff:read', 'user:read', 'audit:read', 'permission:read', 'role:read'))
    OR (r.name = 'OPERATIONS' AND p.code = 'staff:read')
    OR (r.name IN ('ADMIN', 'SCHOOL_ADMIN')
        AND p.code IN ('permission:read', 'role:assign', 'role:create', 'role:update', 'role:revoke')));
