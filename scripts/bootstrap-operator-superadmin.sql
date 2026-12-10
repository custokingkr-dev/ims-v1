\set ON_ERROR_STOP on
BEGIN;
SET LOCAL lock_timeout = '5s';
SET LOCAL statement_timeout = '30s';
-- Serialize the bounded identity transition with provisioning, role assignment and session issuance.
LOCK TABLE identity.app_users, identity.user_role_assignments, identity.auth_sessions IN SHARE ROW EXCLUSIVE MODE;
CREATE TEMP TABLE bootstrap_input ON COMMIT DROP AS SELECT
    :'target_user_id'::bigint AS target_id, lower(trim(:'target_email')) AS email,
    :'expected_role'::text AS expected_role, :'expected_assignment_id'::bigint AS assignment_id,
    :'expected_credential_version'::bigint AS credential_version,
    :'actor_user_id'::bigint AS actor_id, trim(:'reason') AS reason;
DO $$
DECLARE i record; account_count integer; assignment_count integer;
BEGIN
 SELECT * INTO STRICT i FROM bootstrap_input;
 IF i.expected_role <> 'SUPERADMIN' OR i.target_id <= 0 OR i.assignment_id <= 0 OR i.actor_id <= 0
    OR length(i.reason) < 5 OR length(i.reason) > 1000
 THEN RAISE EXCEPTION 'exact account preconditions: valid explicit IDs, SUPERADMIN expectation and reason required'; END IF;
 SELECT count(*) INTO account_count FROM identity.app_users WHERE id=i.target_id AND lower(email)=i.email
   AND role=i.expected_role AND credential_version=i.credential_version AND deleted_at IS NULL
   AND branch_id IS NULL AND zone_id IS NULL;
 IF account_count <> 1 OR (SELECT count(*) FROM identity.app_users WHERE lower(email)=i.email) <> 1
 THEN RAISE EXCEPTION 'exact account preconditions: email, id, active state, role, tenant or credential version mismatch'; END IF;
 IF NOT EXISTS (SELECT 1 FROM identity.app_users WHERE id=i.actor_id AND deleted_at IS NULL)
 THEN RAISE EXCEPTION 'exact account preconditions: actor must identify an active account'; END IF;
 IF NOT EXISTS (SELECT 1 FROM identity.roles WHERE name='OPERATOR_SUPERADMIN')
 THEN RAISE EXCEPTION 'V13 role migration is required before bootstrap'; END IF;
 SELECT count(*) INTO assignment_count FROM identity.user_role_assignments
 WHERE user_id=i.target_id AND active=true AND revoked_at IS NULL;
 IF assignment_count <> 1 OR NOT EXISTS (
   SELECT 1 FROM identity.user_role_assignments a JOIN identity.roles r ON r.id=a.role_id
   WHERE a.id=i.assignment_id AND a.user_id=i.target_id AND r.name=i.expected_role
     AND a.active=true AND a.revoked_at IS NULL AND a.school_id IS NULL AND a.zone_id IS NULL AND a.catalog_category IS NULL
     AND (a.valid_from IS NULL OR a.valid_from <= now()) AND (a.valid_until IS NULL OR a.valid_until > now()))
 THEN RAISE EXCEPTION 'exact account preconditions: one matching active global assignment required; extra assignments refused'; END IF;
END $$;
SELECT json_build_object('mode', CASE WHEN :'apply'::boolean THEN 'apply' ELSE 'dry-run' END,
 'userId', i.target_id, 'email', i.email, 'fromRole', i.expected_role, 'toRole', 'OPERATOR_SUPERADMIN',
 'revokeAssignmentId', i.assignment_id, 'createAssignment', 'OPERATOR_SUPERADMIN/platform',
 'sessionsToRevoke', (SELECT count(*) FROM identity.auth_sessions WHERE user_id=i.target_id),
 'credentialVersionBefore', i.credential_version, 'credentialVersionAfter', i.credential_version+1,
 'actorUserId', i.actor_id, 'reason', i.reason) AS proposed_change FROM bootstrap_input i;
\if :apply
UPDATE identity.user_role_assignments a SET active=false, revoked_at=now(), revoked_by=i.actor_id
 FROM bootstrap_input i WHERE a.id=i.assignment_id;
UPDATE identity.app_users u SET role='OPERATOR_SUPERADMIN', credential_version=u.credential_version+1,
 branch_id=NULL, branch_name=NULL, zone_id=NULL, zone_name=NULL FROM bootstrap_input i WHERE u.id=i.target_id;
INSERT INTO identity.user_role_assignments (user_id,role_id,assigned_by,assigned_at,valid_from,active)
 SELECT i.target_id,r.id,i.actor_id,now(),now(),true FROM bootstrap_input i CROSS JOIN identity.roles r WHERE r.name='OPERATOR_SUPERADMIN';
DELETE FROM identity.auth_sessions s USING bootstrap_input i WHERE s.user_id=i.target_id;
INSERT INTO identity.rbac_audit_log (event_type,actor_user_id,target_user_id,role_name,old_value,new_value,created_at)
 SELECT 'OPERATOR_SUPERADMIN_BOOTSTRAPPED',i.actor_id,i.target_id,'OPERATOR_SUPERADMIN',i.expected_role,
 json_build_object('reason',i.reason,'assignmentId',i.assignment_id,'email',i.email)::text,now() FROM bootstrap_input i;
COMMIT;
\else
ROLLBACK;
\endif
