-- School Admins create and manage Accountant, Teacher and Viewer logins for their own school
-- (owner decision 2026-12-24). The identity service limits them to those three roles, in their own
-- school; Operator Superadmins keep every school role. V4 never granted School Admins any user:*
-- permission, though existing databases carried some through the legacy RBAC copy in V1.
INSERT INTO identity.role_permissions (role_id, permission_id)
SELECT r.id, p.id
FROM identity.roles r CROSS JOIN identity.permissions p
WHERE r.name IN ('ADMIN', 'SCHOOL_ADMIN')
  AND p.code IN ('user:read', 'user:create', 'user:update', 'user:disable', 'user:reset_password')
ON CONFLICT DO NOTHING;
