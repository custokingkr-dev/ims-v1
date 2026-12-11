-- Category maintenance is independent of workflow setup and vendor maintenance.
-- Existing accounts, credentials, assignments and sessions are unchanged.
INSERT INTO identity.permissions (code, description, created_at)
VALUES ('vendor-category:manage', 'Create and edit vendor categories', now())
ON CONFLICT (code) DO UPDATE SET description=EXCLUDED.description;

INSERT INTO identity.role_permissions (role_id, permission_id)
SELECT r.id,p.id FROM identity.roles r CROSS JOIN identity.permissions p
WHERE r.name IN ('SUPERADMIN','OPERATOR_SUPERADMIN') AND p.code='vendor-category:manage'
ON CONFLICT DO NOTHING;

DELETE FROM identity.role_permissions rp USING identity.roles r, identity.permissions p
WHERE rp.role_id=r.id AND rp.permission_id=p.id AND r.name NOT IN ('SUPERADMIN','OPERATOR_SUPERADMIN')
  AND p.code='vendor-category:manage';
