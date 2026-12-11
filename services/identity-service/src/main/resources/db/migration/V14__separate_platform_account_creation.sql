-- Platform users have independent credentials. Only Superadmin may create an Operator Superadmin.
-- No existing user, password, primary role, assignment or session is changed by this migration.
INSERT INTO identity.permissions (code, description, created_at)
VALUES ('operator-superadmin:create', 'Create a separate Operator Superadmin account', now())
ON CONFLICT (code) DO UPDATE SET description=EXCLUDED.description;

INSERT INTO identity.role_permissions (role_id, permission_id)
SELECT r.id,p.id FROM identity.roles r CROSS JOIN identity.permissions p
WHERE r.name='SUPERADMIN' AND p.code='operator-superadmin:create'
ON CONFLICT DO NOTHING;

DELETE FROM identity.role_permissions rp USING identity.roles r, identity.permissions p
WHERE rp.role_id=r.id AND rp.permission_id=p.id AND r.name <> 'SUPERADMIN'
  AND p.code='operator-superadmin:create';
