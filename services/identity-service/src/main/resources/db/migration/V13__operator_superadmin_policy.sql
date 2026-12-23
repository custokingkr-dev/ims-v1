-- Explicit platform operation grants; this migration never creates or promotes an account.
INSERT INTO identity.roles (name, description, created_at)
VALUES ('OPERATOR_SUPERADMIN', 'Platform operational administration', now())
ON CONFLICT (name) DO UPDATE SET description=EXCLUDED.description;
INSERT INTO identity.permissions (code, description, created_at) VALUES
 ('workflow:setup', 'Administer workflow templates, settings and operational directories', now()),
 ('operator:read', 'Read minimal operator assignments for existing order workflows', now())
ON CONFLICT (code) DO UPDATE SET description=EXCLUDED.description;

DELETE FROM identity.role_permissions WHERE role_id IN
 (SELECT id FROM identity.roles WHERE name IN ('SUPERADMIN','OPERATOR_SUPERADMIN'));
WITH grants(role_name, permission_code) AS (VALUES
 ('SUPERADMIN', 'workspace:access'),
 ('SUPERADMIN', 'school:read'),
 ('SUPERADMIN', 'operator:read'),
 ('SUPERADMIN', 'order:read'),
 ('SUPERADMIN', 'order:update'),
 ('SUPERADMIN', 'order:approve'),
 ('SUPERADMIN', 'order:fulfill'),
 ('SUPERADMIN', 'order:reject'),
 ('SUPERADMIN', 'catalog:quote'),
 ('SUPERADMIN', 'notebook-tracker:read'),
 ('SUPERADMIN', 'notebook-tracker:act'),
 ('OPERATOR_SUPERADMIN', 'attendance:manage'),
 ('OPERATOR_SUPERADMIN', 'attendance:read'),
 ('OPERATOR_SUPERADMIN', 'audit:read'),
 ('OPERATOR_SUPERADMIN', 'catalog:manage'),
 ('OPERATOR_SUPERADMIN', 'catalog:quote'),
 ('OPERATOR_SUPERADMIN', 'customer:create'),
 ('OPERATOR_SUPERADMIN', 'customer:read'),
 ('OPERATOR_SUPERADMIN', 'fee:assign'),
 ('OPERATOR_SUPERADMIN', 'fee:collect'),
 ('OPERATOR_SUPERADMIN', 'fee:read'),
 ('OPERATOR_SUPERADMIN', 'fee:reverse'),
 ('OPERATOR_SUPERADMIN', 'fee_structure:manage'),
 ('OPERATOR_SUPERADMIN', 'fee_structure:read'),
 ('OPERATOR_SUPERADMIN', 'firefighting:approve'),
 ('OPERATOR_SUPERADMIN', 'firefighting:create'),
 ('OPERATOR_SUPERADMIN', 'firefighting:fulfill'),
 ('OPERATOR_SUPERADMIN', 'firefighting:read'),
 ('OPERATOR_SUPERADMIN', 'firefighting:update'),
 ('OPERATOR_SUPERADMIN', 'invoice:cancel'),
 ('OPERATOR_SUPERADMIN', 'invoice:create'),
 ('OPERATOR_SUPERADMIN', 'invoice:read'),
 ('OPERATOR_SUPERADMIN', 'notebook-tracker:act'),
 ('OPERATOR_SUPERADMIN', 'notebook-tracker:read'),
 ('OPERATOR_SUPERADMIN', 'notification:read'),
 ('OPERATOR_SUPERADMIN', 'notification:send'),
 ('OPERATOR_SUPERADMIN', 'operator:read'),
 ('OPERATOR_SUPERADMIN', 'order:approve'),
 ('OPERATOR_SUPERADMIN', 'order:create'),
 ('OPERATOR_SUPERADMIN', 'order:fulfill'),
 ('OPERATOR_SUPERADMIN', 'order:read'),
 ('OPERATOR_SUPERADMIN', 'order:reject'),
 ('OPERATOR_SUPERADMIN', 'order:update'),
 ('OPERATOR_SUPERADMIN', 'payment:create'),
 ('OPERATOR_SUPERADMIN', 'payment:read'),
 ('OPERATOR_SUPERADMIN', 'payment:reconcile'),
 ('OPERATOR_SUPERADMIN', 'permission:assign'),
 ('OPERATOR_SUPERADMIN', 'permission:read'),
 ('OPERATOR_SUPERADMIN', 'permission:revoke'),
 ('OPERATOR_SUPERADMIN', 'plan:manage'),
 ('OPERATOR_SUPERADMIN', 'plan:read'),
 ('OPERATOR_SUPERADMIN', 'report:read'),
 ('OPERATOR_SUPERADMIN', 'role:assign'),
 ('OPERATOR_SUPERADMIN', 'role:create'),
 ('OPERATOR_SUPERADMIN', 'role:disable'),
 ('OPERATOR_SUPERADMIN', 'role:read'),
 ('OPERATOR_SUPERADMIN', 'role:revoke'),
 ('OPERATOR_SUPERADMIN', 'role:update'),
 ('OPERATOR_SUPERADMIN', 'school:admin_manage'),
 ('OPERATOR_SUPERADMIN', 'school:create'),
 ('OPERATOR_SUPERADMIN', 'school:read'),
 ('OPERATOR_SUPERADMIN', 'school:suspend'),
 ('OPERATOR_SUPERADMIN', 'school:update'),
 ('OPERATOR_SUPERADMIN', 'staff:manage'),
 ('OPERATOR_SUPERADMIN', 'staff:read'),
 ('OPERATOR_SUPERADMIN', 'student:create'),
 ('OPERATOR_SUPERADMIN', 'student:delete'),
 ('OPERATOR_SUPERADMIN', 'student:export'),
 ('OPERATOR_SUPERADMIN', 'student:import'),
 ('OPERATOR_SUPERADMIN', 'student:photo-import'),
 ('OPERATOR_SUPERADMIN', 'student:read'),
 ('OPERATOR_SUPERADMIN', 'student:update'),
 ('OPERATOR_SUPERADMIN', 'system:actuator'),
 ('OPERATOR_SUPERADMIN', 'timetable:manage'),
 ('OPERATOR_SUPERADMIN', 'timetable:read'),
 ('OPERATOR_SUPERADMIN', 'user:create'),
 ('OPERATOR_SUPERADMIN', 'user:disable'),
 ('OPERATOR_SUPERADMIN', 'user:manage'),
 ('OPERATOR_SUPERADMIN', 'user:read'),
 ('OPERATOR_SUPERADMIN', 'user:reset_password'),
 ('OPERATOR_SUPERADMIN', 'user:update'),
 ('OPERATOR_SUPERADMIN', 'workflow:act'),
 ('OPERATOR_SUPERADMIN', 'workflow:read'),
 ('OPERATOR_SUPERADMIN', 'workflow:setup'),
 ('OPERATOR_SUPERADMIN', 'workspace:access'),
 ('OPERATOR_SUPERADMIN', 'zone:assign_school'),
 ('OPERATOR_SUPERADMIN', 'zone:manage'),
 ('OPERATOR_SUPERADMIN', 'zone:read')
)
INSERT INTO identity.role_permissions (role_id, permission_id)
SELECT r.id,p.id FROM grants g JOIN identity.roles r ON r.name=g.role_name
JOIN identity.permissions p ON p.code=g.permission_code;
DELETE FROM identity.role_permissions rp USING identity.roles r, identity.permissions p
WHERE rp.role_id=r.id AND rp.permission_id=p.id AND r.name='OPERATIONS'
 AND p.code IN ('student:photo-import','student:export','workflow:setup');

-- Platform assignments cannot masquerade as school/zone roles, including through generic RBAC writes.
CREATE FUNCTION identity.check_platform_role_scope() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
 IF NEW.active=true AND NEW.revoked_at IS NULL
    AND (NEW.school_id IS NOT NULL OR NEW.zone_id IS NOT NULL OR NEW.catalog_category IS NOT NULL)
    AND EXISTS (SELECT 1 FROM identity.roles WHERE id=NEW.role_id AND UPPER(name) IN ('SUPERADMIN','OPERATOR_SUPERADMIN'))
 THEN RAISE EXCEPTION 'platform roles require platform scope' USING ERRCODE='23514'; END IF;
 RETURN NEW;
END $$;
CREATE TRIGGER trg_identity_platform_role_scope BEFORE INSERT OR UPDATE ON identity.user_role_assignments
FOR EACH ROW EXECUTE FUNCTION identity.check_platform_role_scope();
