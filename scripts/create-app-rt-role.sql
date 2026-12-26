-- Idempotent creation of the unprivileged runtime role app_rt and its grants on the twelve service schemas.
-- psql vars:
--   app_rt_password : login password for app_rt        (required)
--   owner           : schema-owning / Flyway role       (required: appuser in prod, postgres in local)
--   set_superuser   : if defined, SET ROLE cloudsqlsuperuser for role creation (prod only)
-- Assumes target schemas already exist; grants apply only to schemas present in pg_namespace.
--
-- A re-run on a migrated database leaves what the migrations set alone:
--   * app_rt gets SELECT, INSERT, UPDATE and DELETE on every relation of the service schemas, except the table-level
--     privileges on the narrowing list below. Those are never granted, so a migration's narrowing survives, and column
--     grants a migration made (for example UPDATE on four columns) stay exactly as they are.
--   * Where a migration grants a listed privilege on some columns, the list names those columns and the script grants
--     them too. The migration grants them only if app_rt exists as it runs, so app_rt created after the migrations
--     (a restore, a cutover onto a migrated database) ends with the same privileges as one created first.
--   * If app_rt already holds a listed privilege at table level (a run of this script before the list existed widened
--     it), the owner's grant is taken back and the owner's column grants of that privilege are given back.
--   * student.students INSERT is a column rule: app_rt gets INSERT on every column but erasure_incarnation, as student
--     V39 grants it. Until V39 has added that column, the table keeps its table-level INSERT, which V39 converts.
--   * It grants only what app_rt does not already hold from the owner, so a re-run on a database that is already right
--     writes no table or sequence ACL at all.
--   * The grants and that repair run in one transaction, so a failure leaves app_rt as it was, never wider. While it
--     runs, each relation whose ACL it changes stays row-locked in pg_class until COMMIT: DDL on that relation (a
--     migration's ALTER TABLE) waits for it. Run it after the migrations, not during them.
--   * The final check reads what app_rt actually holds (any grantor, PUBLIC included) and names what is wrong.
-- The Flyway history tables are on the list: the default privileges below hand them to app_rt when Flyway creates them,
-- and no runtime code reads them (every Flyway run connects as the owner), so a run takes them back.
--
-- The narrowing list needs the TEMP privilege on the database (session temp tables). PUBLIC has it by default and the
-- database owner always has it; without it the script stops at the list, after the role step and before any grant.
--
-- The role step forces LOGIN. On dev, app_rt is retired (NOLOGIN, scripts/security/retire-dev-shared-runtime-role.ps1)
-- and kept only as the ACL template afterMigrate__dedicated_runtime_acl.sql copies; running this script there turns
-- login back on. See docs/MICROSERVICE-APP-RT-PROVISIONING-RUNBOOK.md.
\set ON_ERROR_STOP on

-- Role creation/repair needs CREATEROLE; in prod the connecting appuser elevates via cloudsqlsuperuser.
\if :{?set_superuser}
SET ROLE cloudsqlsuperuser;
\endif

SELECT 'CREATE ROLE app_rt LOGIN NOINHERIT NOCREATEROLE NOCREATEDB NOBYPASSRLS'
WHERE NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname='app_rt')
\gexec

ALTER ROLE app_rt LOGIN NOINHERIT NOCREATEROLE NOCREATEDB NOBYPASSRLS PASSWORD :'app_rt_password';

-- Let the owner/admin SET ROLE app_rt (needed for the audit's live probes). Harmless: app_rt is unprivileged.
GRANT app_rt TO :"owner";

\if :{?set_superuser}
RESET ROLE;
\endif

-- app_rt narrowing list: begin. Keep this block identical in scripts/create-app-rt-role.sql and
-- scripts/audit-app-rt-privileges.sql: the Cloud Run job ships each file on its own, so they cannot share an include,
-- and scripts/tests/create_app_rt_role_migrated_test.py fails when the two copies differ. The check both files run,
-- pg_temp.app_rt_check_narrowing(), is in the block too, so it cannot drift either.
-- One row per relation, with the table-level privileges app_rt must not hold there: a versioned migration took them
-- away once and never runs again, or (the Flyway history tables) nothing at runtime needs them. A relation that does
-- not exist yet is skipped (to_regclass is NULL), so the list is safe before the services migrate. The CHECK
-- constraints reject a misspelt privilege or schema before anything is granted.
CREATE TEMP TABLE app_rt_narrowing (
  relation text NOT NULL CHECK (relation ~ '^[a-z0-9_]+\.[a-z0-9_]+$' AND split_part(relation, '.', 1) IN
    ('identity', 'tenant_school', 'student', 'attendance', 'fee', 'catalog', 'workflow', 'firefighting', 'reporting',
     'notification', 'audit', 'billing')),
  privilege text NOT NULL CHECK (privilege IN ('SELECT', 'INSERT', 'UPDATE', 'DELETE', 'TRUNCATE')),
  reason text NOT NULL,
  PRIMARY KEY (relation, privilege));
INSERT INTO app_rt_narrowing (relation, privilege, reason)
SELECT r.relation, p.privilege, r.reason
FROM (VALUES
  ('catalog.legacy_catalog_migration_map',           'SELECT,INSERT,UPDATE,DELETE',   'catalog V8: owner-operated ledger, no RLS'),
  ('catalog.annual_plan_confirmations',              'UPDATE,DELETE',                 'catalog V24: append-only'),
  ('catalog.order_number_counters',                  'DELETE,TRUNCATE',               'catalog V37: a deleted counter repeats order numbers'),
  ('catalog.invoice_seller_profile',                 'DELETE,TRUNCATE',               'catalog V49: the seller details row is edited, never deleted'),
  ('catalog.order_invoices',                         'DELETE,TRUNCATE',               'catalog V50: an issued tax invoice is never deleted'),
  ('catalog.invoice_number_counters',                'DELETE,TRUNCATE',               'catalog V50: a deleted counter repeats invoice numbers'),
  ('catalog.order_quotations',                       'DELETE,TRUNCATE',               'catalog V50: an invoiced quotation is never deleted'),
  ('catalog.product_order_workflows',                'INSERT,UPDATE,DELETE,TRUNCATE', 'catalog V38: retired, read-only'),
  ('catalog.product_order_workflow_steps',           'INSERT,UPDATE,DELETE,TRUNCATE', 'catalog V38: retired, read-only'),
  ('student.guardian_legacy_parity',                 'SELECT,INSERT,UPDATE,DELETE',   'student V24: owner-only view'),
  ('student.guardian_safe_create_repair_runs',       'SELECT,INSERT,UPDATE,DELETE',   'student V26: owner-only repair evidence'),
  ('student.guardian_safe_create_repair_actions',    'SELECT,INSERT,UPDATE,DELETE',   'student V26: owner-only repair evidence'),
  ('student.erasure_journal_receipts',               'UPDATE,DELETE',                 'student V39: append-only receipts'),
  ('student.students',                               'INSERT',                        'student V39: INSERT on every column but erasure_incarnation'),
  ('tenant_school.photo_cleanup_outbox',             'DELETE',                        'tenant_school V30: a cleanup intent is never deleted'),
  ('firefighting.quotation_documents',               'UPDATE,DELETE',                 'firefighting V12: UPDATE on four columns only'),
  ('firefighting.creation_replays',                  'UPDATE,DELETE',                 'firefighting V13: append-only'),
  ('workflow.workflow_internal_notes',               'UPDATE,DELETE',                 'workflow V11: append-only'),
  ('workflow.workflow_follow_ups',                   'UPDATE,DELETE',                 'workflow V11: append-only'),
  ('catalog.catalog_order_assets', 'UPDATE', 'catalog V46: immutable design history; retirement columns only'),
  ('catalog.design_write_receipts', 'UPDATE,DELETE,TRUNCATE', 'catalog V46: immutable request identity; completion columns only'),
  ('catalog.order_automation_occurrences', 'UPDATE,DELETE,TRUNCATE', 'catalog V46: immutable owner occurrences'),
  ('workflow.workflow_design_writes', 'UPDATE,DELETE,TRUNCATE', 'workflow V39: immutable design reservation; resolution columns only'),
  ('workflow.workflow_production_profiles', 'UPDATE,DELETE,TRUNCATE', 'workflow V40: immutable production profile revisions'),
  ('workflow.workflow_production_orders', 'UPDATE,DELETE,TRUNCATE', 'workflow V40: immutable composition; bounded execution columns only'),
  ('workflow.workflow_automation_deadlines', 'UPDATE,DELETE,TRUNCATE', 'workflow V39: bounded deadline candidate columns'),
  ('workflow.workflow_automation_occurrences', 'UPDATE,DELETE,TRUNCATE', 'workflow V39: immutable overdue occurrence'),
  ('notification.telegram_automation_rules', 'UPDATE,DELETE,TRUNCATE', 'notification V22: immutable rule identity; version pointer only'),
  ('notification.telegram_automation_versions', 'UPDATE,DELETE,TRUNCATE', 'notification V22: immutable rule versions'),
  ('notification.telegram_automation_events', 'UPDATE,DELETE,TRUNCATE', 'notification V22: immutable source events'),
  ('notification.telegram_automation_work', 'UPDATE,DELETE,TRUNCATE', 'notification V22: immutable facts; processing columns only'),
  ('notification.telegram_automation_messages', 'UPDATE,DELETE,TRUNCATE', 'notification V22: immutable message bindings'),
  ('workflow.order_date_alerts', 'UPDATE,DELETE,TRUNCATE', 'workflow V26: immutable date facts; mutable delivery columns only'),
  ('workflow.workflow_sla_date_changes', 'UPDATE,DELETE,TRUNCATE', 'workflow V38: immutable SLA snapshots; bounded resolution columns only'),
  ('workflow.order_school_whatsapp_consent', 'DELETE,TRUNCATE', 'workflow V26: retained consent record'),
  ('workflow.order_date_alert_identities', 'UPDATE,DELETE,TRUNCATE', 'workflow V26: frozen logical recipient identities'),
  ('notification.telegram_settings', 'INSERT,UPDATE,DELETE,TRUNCATE', 'notification V20: bounded Telegram owner ledger'),
  ('notification.telegram_destinations', 'UPDATE,DELETE,TRUNCATE', 'notification V20: bounded Telegram owner ledger'),
  ('notification.telegram_grants', 'UPDATE,TRUNCATE', 'notification V20: bounded Telegram owner ledger'),
  ('notification.telegram_links', 'UPDATE,DELETE,TRUNCATE', 'notification V20: bounded Telegram owner ledger'),
  ('notification.telegram_updates', 'UPDATE,DELETE,TRUNCATE', 'notification V20: bounded Telegram owner ledger'),
  ('notification.telegram_messages', 'UPDATE,DELETE,TRUNCATE', 'notification V20: bounded Telegram owner ledger'),
  ('notification.telegram_attempts', 'UPDATE,DELETE,TRUNCATE', 'notification V20: bounded Telegram owner ledger'),
  ('notification.telegram_usage', 'UPDATE,DELETE,TRUNCATE', 'notification V20: bounded Telegram owner ledger'),
  ('notification.telegram_rates', 'UPDATE,DELETE,TRUNCATE', 'notification V20: bounded Telegram owner ledger'),
  ('notification.telegram_date_events', 'UPDATE,DELETE,TRUNCATE', 'notification V20: bounded Telegram owner ledger'),
  ('notification.telegram_audit', 'UPDATE,DELETE,TRUNCATE', 'notification V20: bounded Telegram owner ledger'),
  ('notification.order_date_alert_settings', 'INSERT,UPDATE,DELETE,TRUNCATE', 'notification V19: singleton; mutable settings columns only'),
  ('notification.order_date_alert_settings_audit', 'UPDATE,DELETE,TRUNCATE', 'notification V19: append-only settings audit'),
  ('notification.order_date_alert_events', 'UPDATE,DELETE,TRUNCATE', 'notification V19: immutable date facts; mutable delivery columns only'),
  ('notification.order_date_alert_recipients', 'UPDATE,DELETE,TRUNCATE', 'notification V19: frozen logical identities; mutable contact state only'),
  ('notification.order_date_alert_usage', 'UPDATE,DELETE,TRUNCATE', 'notification V19: retained bounded-spend counters'),
  ('notification.order_date_alert_attempts', 'UPDATE,DELETE,TRUNCATE', 'notification V19: immutable attempt identity; mutable outcomes only'),
  ('workflow.workflow_call_logs',                    'UPDATE,DELETE,TRUNCATE',        'workflow V20: append-only'),
  ('workflow.workflow_group_link_changes',           'UPDATE,DELETE,TRUNCATE',        'workflow V23: append-only'),
  ('notification.notification_broadcast_recipients', 'UPDATE,DELETE',                 'notification V11: UPDATE on nine columns only'),
  ('notification.broadcast_live_submissions',        'UPDATE,DELETE',                 'notification V12: UPDATE on five columns only'),
  ('notification.broadcast_live_reports',            'UPDATE,DELETE',                 'notification V12: append-only'),
  ('notification.generic_submissions',               'UPDATE,DELETE',                 'notification V15 and V16: UPDATE on five columns only'),
  ('notification.generic_delivery_results',          'INSERT,UPDATE,DELETE',          'notification V17: INSERT on six and UPDATE on two columns only'),
  ('notification.generic_delivery_reports',          'INSERT,UPDATE,DELETE',          'notification V17: INSERT on six columns only'),
  ('notification.generic_unknown_report_assertions', 'INSERT,UPDATE,DELETE',          'notification V18: INSERT on nine columns only'),
  ('reporting.trusted_command_audit',                'UPDATE,DELETE',                 'reporting V32: append-only audit'),
  ('identity.flyway_schema_history',                 'SELECT,INSERT,UPDATE,DELETE',   'Flyway history: owner only'),
  ('tenant_school.flyway_schema_history_tenant_school', 'SELECT,INSERT,UPDATE,DELETE', 'Flyway history: owner only'),
  ('student.flyway_schema_history',                  'SELECT,INSERT,UPDATE,DELETE',   'Flyway history: owner only'),
  ('attendance.flyway_schema_history',               'SELECT,INSERT,UPDATE,DELETE',   'Flyway history: owner only'),
  ('fee.flyway_schema_history',                      'SELECT,INSERT,UPDATE,DELETE',   'Flyway history: owner only'),
  ('catalog.flyway_schema_history',                  'SELECT,INSERT,UPDATE,DELETE',   'Flyway history: owner only'),
  ('workflow.flyway_schema_history',                 'SELECT,INSERT,UPDATE,DELETE',   'Flyway history: owner only'),
  ('firefighting.flyway_schema_history',             'SELECT,INSERT,UPDATE,DELETE',   'Flyway history: owner only'),
  ('reporting.flyway_schema_history',                'SELECT,INSERT,UPDATE,DELETE',   'Flyway history: owner only'),
  ('notification.flyway_schema_history',             'SELECT,INSERT,UPDATE,DELETE',   'Flyway history: owner only'),
  ('audit.flyway_schema_history',                    'SELECT,INSERT,UPDATE,DELETE',   'Flyway history: owner only'),
  ('billing.flyway_schema_history',                  'SELECT,INSERT,UPDATE,DELETE',   'Flyway history: owner only')
) AS r(relation, privileges, reason)
CROSS JOIN LATERAL unnest(string_to_array(r.privileges, ',')) AS p(privilege);
-- Column grants. Where the list bars a table-level privilege, these migrations grant it on the columns named here, but
-- only if app_rt exists as they run (IF EXISTS app_rt). app_rt holds the privilege on these columns: the script grants
-- any it lacks, and the check fails if one is missing. A column a migration has not added yet is skipped.
CREATE TEMP TABLE app_rt_column_grants (
  relation text NOT NULL,
  privilege text NOT NULL CHECK (privilege IN ('SELECT', 'INSERT', 'UPDATE')),
  column_name text NOT NULL CHECK (column_name ~ '^[a-z0-9_]+$'),
  reason text NOT NULL,
  PRIMARY KEY (relation, privilege, column_name),
  FOREIGN KEY (relation, privilege) REFERENCES app_rt_narrowing (relation, privilege));
INSERT INTO app_rt_column_grants (relation, privilege, column_name, reason)
SELECT r.relation, r.privilege, c.column_name, r.reason
FROM (VALUES
  ('catalog.catalog_order_assets', 'UPDATE', 'catalog V46', 'superseded_at,superseded_by,retirement_reason'),
  ('catalog.design_write_receipts', 'UPDATE', 'catalog V46', 'state,asset_id,generation,peer_finished,peer_attempted,peer_next_attempt_at,peer_attempts,finished_at'),
  ('workflow.workflow_design_writes', 'UPDATE', 'workflow V39', 'state,generation,resolve_after,claim_token,claim_until,finished_at'),
  ('workflow.workflow_production_orders', 'UPDATE', 'workflow V40', 'version,document,updated_at'),
  ('workflow.workflow_automation_deadlines', 'UPDATE', 'workflow V39', 'revision,completion_date,time_zone,due_at,initialized,allow_initial_overdue,catalog_source_version,refresh_at,changed_at,claim_token,claim_until'),
  ('notification.telegram_automation_rules', 'UPDATE', 'notification V22', 'version,updated_at'),
  ('notification.telegram_automation_work', 'UPDATE', 'notification V22', 'state,reason,claim_token,claim_until,next_attempt_at,attempts,updated_at'),
  ('workflow.order_date_alerts', 'UPDATE', 'workflow V26',
   'status,attempts,next_attempt_at,claim_until,claim_token,relayed_at,last_error_code,recipients_resolved'),
  ('workflow.workflow_sla_date_changes', 'UPDATE', 'workflow V38',
   'after_slas,status,attempts,next_attempt_at,claim_token,claim_until,reason'),
  ('notification.telegram_settings', 'UPDATE', 'notification V20',
   'mode,daily_limit,version,bot_id,username,token_fingerprint,activation_id,live_since,last_failure,poll_offset,poll_token,poll_until,credential_source,secret_version'),
  ('notification.telegram_destinations', 'UPDATE', 'notification V20',
   'label,school_id,vendor_id,active,binding_version,version,chat_title,updated_at'),
  ('notification.telegram_links', 'UPDATE', 'notification V20',
   'consumed_at,consumed_update_id'),
  ('notification.telegram_messages', 'UPDATE', 'notification V20',
   'destination_id,chat_id,destination_version,bot_id,text,due_at,state,mode,activation_id,version,claim_token,claim_until,attempts,next_attempt_at,reason,telegram_message_id,updated_at'),
  ('notification.telegram_attempts', 'UPDATE', 'notification V20',
   'state,telegram_message_id,reason,finished_at'),
  ('notification.telegram_usage', 'UPDATE', 'notification V20',
   'attempts'),
  ('notification.telegram_rates', 'UPDATE', 'notification V20',
   'next_at'),
  ('notification.telegram_date_events', 'UPDATE', 'notification V20',
   'state,claim_token,claim_until,next_attempt_at,reason,updated_at'),
  ('notification.order_date_alert_settings', 'UPDATE', 'notification V19',
   'mode,daily_limit,monthly_budget_units,version,live_since,activation_id,last_provider_failure'),
  ('notification.order_date_alert_events', 'UPDATE', 'notification V19',
   'state,recipients_prepared,policy_failures,claim_token,claim_until,next_attempt_at,reason,updated_at'),
  ('notification.order_date_alert_recipients', 'UPDATE', 'notification V19',
   'phone,contact_version,state,reason,updated_at'),
  ('notification.order_date_alert_usage', 'UPDATE', 'notification V19',
   'attempts,reserved_units'),
  ('notification.order_date_alert_attempts', 'UPDATE', 'notification V19',
   'state,provider_id,provider_at,reason,fee_released,updated_at'),
  ('firefighting.quotation_documents',               'UPDATE', 'firefighting V12',
   'status,uploaded_at,cleanup_attempts,next_cleanup_at'),
  ('notification.notification_broadcast_recipients', 'UPDATE', 'notification V11',
   'status,reason,attempts,next_attempt_at,last_attempt_at,provider,provider_message_id,dry_run,updated_at'),
  ('notification.broadcast_live_submissions',        'UPDATE', 'notification V12',
   'provider_message_id,submission_status,delivery_status,reason,updated_at'),
  ('notification.generic_submissions',               'UPDATE', 'notification V15',
   'status,updated_at'),
  ('notification.generic_submissions',               'UPDATE', 'notification V16',
   'correlation_id,provider_request_id,reason'),
  ('notification.generic_delivery_results',          'INSERT', 'notification V17',
   'event_id,school_id,request_sha256,correlation_id,provider_request_id,delivery_status'),
  ('notification.generic_delivery_results',          'UPDATE', 'notification V17',
   'delivery_status,updated_at'),
  ('notification.generic_delivery_reports',          'INSERT', 'notification V17',
   'report_sha256,event_id,school_id,evidence_sha256,status,provider_at'),
  ('notification.generic_unknown_report_assertions', 'INSERT', 'notification V18',
   'assertion_sha256,event_id,school_id,request_sha256,correlation_id,claimed_provider_request_id,evidence_sha256,asserted_at,reporter_service_account')
) AS r(relation, privilege, reason, columns)
CROSS JOIN LATERAL unnest(string_to_array(r.columns, ',')) AS c(column_name);
-- Column rules. Where a relation and privilege are named here, app_rt holds that privilege on every other column of the
-- relation, and never on the named columns or at table level (student V39: INSERT on every column but
-- erasure_incarnation).
CREATE TEMP TABLE app_rt_column_narrowing (
  relation text NOT NULL,
  column_name text NOT NULL CHECK (column_name ~ '^[a-z0-9_]+$'),
  privilege text NOT NULL CHECK (privilege IN ('SELECT', 'INSERT', 'UPDATE')),
  reason text NOT NULL,
  PRIMARY KEY (relation, column_name, privilege),
  FOREIGN KEY (relation, privilege) REFERENCES app_rt_narrowing (relation, privilege));
INSERT INTO app_rt_column_narrowing (relation, column_name, privilege, reason) VALUES
  ('student.students', 'erasure_incarnation', 'INSERT', 'student V39: the database generates every incarnation');
-- The rows that apply to this database now: the relation exists and so does every column its column rules name. A
-- column rule's column is added by the migration that narrows the table, in the same transaction, so before it commits
-- the table keeps its table-level privilege. That matters for student V39: it turns app_rt's table-level INSERT into
-- column grants only if app_rt holds it when V39 runs.
CREATE TEMP VIEW app_rt_narrowing_active AS
SELECT a.relation, a.privilege, to_regclass(a.relation) AS rel
FROM app_rt_narrowing a
WHERE to_regclass(a.relation) IS NOT NULL
  AND NOT EXISTS (SELECT 1 FROM app_rt_column_narrowing c
                  WHERE c.relation = a.relation AND c.privilege = a.privilege
                    AND NOT EXISTS (SELECT 1 FROM pg_attribute att
                                    WHERE att.attrelid = to_regclass(c.relation) AND att.attname = c.column_name
                                      AND NOT att.attisdropped));
-- The check: what app_rt can actually do, from any grantor and through PUBLIC, against the rows that apply now. It
-- raises naming relation, privilege and grantor (or the missing column).
CREATE FUNCTION pg_temp.app_rt_check_narrowing() RETURNS void LANGUAGE plpgsql AS $check$
DECLARE
  held text;
BEGIN
  SELECT string_agg(format('%s %s (%s)', a.relation, a.privilege,
           coalesce((SELECT string_agg(format('granted to %s by %s',
                                              CASE WHEN x.grantee = 0 THEN 'PUBLIC' ELSE pg_get_userbyid(x.grantee) END,
                                              pg_get_userbyid(x.grantor)), ', ' ORDER BY x.grantee, x.grantor)
                     FROM pg_class c CROSS JOIN LATERAL aclexplode(c.relacl) x
                     WHERE c.oid = a.rel AND x.privilege_type = a.privilege
                       AND x.grantee IN (0::oid, 'app_rt'::regrole::oid)),
                    'held through a role')), '; ' ORDER BY a.relation, a.privilege)
    INTO held
  FROM app_rt_narrowing_active a
  WHERE has_table_privilege('app_rt', a.rel, a.privilege);
  IF held IS NOT NULL THEN
    RAISE EXCEPTION 'app_rt holds table privileges the narrowing list bars: %', held;
  END IF;
  SELECT string_agg(format('%s.%s %s (%s)', c.relation, c.column_name, c.privilege,
           coalesce((SELECT string_agg(format('column grant to %s by %s',
                                              CASE WHEN x.grantee = 0 THEN 'PUBLIC' ELSE pg_get_userbyid(x.grantee) END,
                                              pg_get_userbyid(x.grantor)), ', ' ORDER BY x.grantee, x.grantor)
                     FROM aclexplode(att.attacl) x
                     WHERE x.privilege_type = c.privilege AND x.grantee IN (0::oid, 'app_rt'::regrole::oid)),
                    'held at table level')), '; ' ORDER BY c.relation, c.column_name)
    INTO held
  FROM app_rt_column_narrowing c
  JOIN pg_attribute att ON att.attrelid = to_regclass(c.relation) AND att.attname = c.column_name AND NOT att.attisdropped
  WHERE has_column_privilege('app_rt', att.attrelid, att.attnum, c.privilege);
  IF held IS NOT NULL THEN
    RAISE EXCEPTION 'app_rt holds column privileges the narrowing list bars: %', held;
  END IF;
  SELECT string_agg(format('%s.%s %s', g.relation, g.column_name, g.privilege), '; '
                    ORDER BY g.relation, g.privilege, g.column_name)
    INTO held
  FROM app_rt_column_grants g
  JOIN pg_attribute att ON att.attrelid = to_regclass(g.relation) AND att.attname = g.column_name
                       AND att.attnum > 0 AND NOT att.attisdropped
  WHERE NOT has_column_privilege('app_rt', att.attrelid, att.attnum, g.privilege);
  IF held IS NOT NULL THEN
    RAISE EXCEPTION 'app_rt lacks column privileges a migration grants it: %', held;
  END IF;
END $check$;
-- app_rt narrowing list: end

-- Everything that grants or takes back runs in one transaction: in prod app_rt is the live role, and a failure part way
-- must not leave it holding more than before.
BEGIN;

-- Grants on existing target schemas (intersection with pg_namespace keeps this re-runnable
-- before all services have migrated, and harmless if a schema is absent).
SELECT format('GRANT USAGE ON SCHEMA %I TO app_rt', n.nspname)
FROM (VALUES ('identity'),('tenant_school'),('student'),('attendance'),('fee'),
             ('catalog'),('workflow'),('firefighting'),('reporting'),
             ('notification'),('audit'),('billing')) AS s(name)
JOIN pg_namespace n ON n.nspname = s.name
\gexec

-- DML on every relation, one GRANT per relation, leaving out the privileges the list bars there and those app_rt already
-- holds from the owner. The relation kinds are the ones GRANT ... ON ALL TABLES IN SCHEMA covers (tables, partitioned
-- tables, views, materialized views, foreign tables). A relation with nothing left to grant gets no GRANT at all.
SELECT format('GRANT %s ON TABLE %I.%I TO app_rt', string_agg(p.privilege, ', ' ORDER BY p.ord), n.nspname, c.relname)
FROM pg_class c
JOIN pg_namespace n ON n.oid = c.relnamespace
JOIN (VALUES ('identity'),('tenant_school'),('student'),('attendance'),('fee'),
             ('catalog'),('workflow'),('firefighting'),('reporting'),
             ('notification'),('audit'),('billing')) AS s(name) ON s.name = n.nspname
CROSS JOIN (VALUES (1, 'SELECT'), (2, 'INSERT'), (3, 'UPDATE'), (4, 'DELETE')) AS p(ord, privilege)
WHERE c.relkind IN ('r', 'p', 'v', 'm', 'f')
  AND NOT EXISTS (SELECT 1 FROM app_rt_narrowing_active a WHERE a.rel = c.oid AND a.privilege = p.privilege)
  AND NOT EXISTS (SELECT 1 FROM aclexplode(c.relacl) x
                  WHERE x.grantee = 'app_rt'::regrole AND x.grantor = c.relowner AND x.privilege_type = p.privilege)
GROUP BY n.nspname, c.relname
ORDER BY n.nspname, c.relname
\gexec

-- No migration narrows a sequence below USAGE and SELECT (fee V10 re-grants exactly these), so every sequence gets both.
SELECT format('GRANT %s ON SEQUENCE %I.%I TO app_rt', string_agg(p.privilege, ', ' ORDER BY p.ord), n.nspname, c.relname)
FROM pg_class c
JOIN pg_namespace n ON n.oid = c.relnamespace
JOIN (VALUES ('identity'),('tenant_school'),('student'),('attendance'),('fee'),
             ('catalog'),('workflow'),('firefighting'),('reporting'),
             ('notification'),('audit'),('billing')) AS s(name) ON s.name = n.nspname
CROSS JOIN (VALUES (1, 'USAGE'), (2, 'SELECT')) AS p(ord, privilege)
WHERE c.relkind = 'S'
  AND NOT EXISTS (SELECT 1 FROM aclexplode(c.relacl) x
                  WHERE x.grantee = 'app_rt'::regrole AND x.grantor = c.relowner AND x.privilege_type = p.privilege)
GROUP BY n.nspname, c.relname
ORDER BY n.nspname, c.relname
\gexec

-- Default privileges so FUTURE owner-created objects auto-grant DML to app_rt. A migration that creates a table app_rt
-- must not write takes the privileges away itself, and that relation then belongs on the narrowing list above.
SELECT format('ALTER DEFAULT PRIVILEGES FOR ROLE %I IN SCHEMA %I GRANT SELECT, INSERT, UPDATE, DELETE ON TABLES TO app_rt', :'owner', n.nspname)
FROM (VALUES ('identity'),('tenant_school'),('student'),('attendance'),('fee'),
             ('catalog'),('workflow'),('firefighting'),('reporting'),
             ('notification'),('audit'),('billing')) AS s(name)
JOIN pg_namespace n ON n.nspname = s.name
\gexec

SELECT format('ALTER DEFAULT PRIVILEGES FOR ROLE %I IN SCHEMA %I GRANT USAGE, SELECT ON SEQUENCES TO app_rt', :'owner', n.nspname)
FROM (VALUES ('identity'),('tenant_school'),('student'),('attendance'),('fee'),
             ('catalog'),('workflow'),('firefighting'),('reporting'),
             ('notification'),('audit'),('billing')) AS s(name)
JOIN pg_namespace n ON n.nspname = s.name
\gexec

-- Repair: take back a listed privilege app_rt holds at table level from the owner (an earlier run of this script granted
-- it, or the default privileges did on a Flyway history table). A table-level REVOKE also revokes that privilege on
-- every column, so the owner's column grants of it are read first and given back unchanged. A grant another role made
-- is left for the final check to name: the owner's REVOKE cannot reach it. Then the column grants and column rules.
DO $narrow$
DECLARE
  n record;
  plain_columns text;
  grantable_columns text;
BEGIN
  FOR n IN
    SELECT a.privilege, c.oid AS rel, c.relowner
    FROM app_rt_narrowing_active a JOIN pg_class c ON c.oid = a.rel
    WHERE EXISTS (SELECT 1 FROM aclexplode(c.relacl) x
                  WHERE x.grantee = 'app_rt'::regrole AND x.grantor = c.relowner AND x.privilege_type = a.privilege)
    ORDER BY a.relation, a.privilege
  LOOP
    SELECT string_agg(quote_ident(att.attname), ', ' ORDER BY att.attnum) FILTER (WHERE NOT x.is_grantable),
           string_agg(quote_ident(att.attname), ', ' ORDER BY att.attnum) FILTER (WHERE x.is_grantable)
      INTO plain_columns, grantable_columns
    FROM pg_attribute att CROSS JOIN LATERAL aclexplode(att.attacl) x
    WHERE att.attrelid = n.rel AND att.attnum > 0 AND NOT att.attisdropped
      AND x.grantee = 'app_rt'::regrole AND x.privilege_type = n.privilege AND x.grantor = n.relowner;
    EXECUTE format('REVOKE %s ON TABLE %s FROM app_rt', n.privilege, n.rel::regclass);
    IF plain_columns IS NOT NULL THEN
      EXECUTE format('GRANT %s (%s) ON TABLE %s TO app_rt', n.privilege, plain_columns, n.rel::regclass);
    END IF;
    IF grantable_columns IS NOT NULL THEN
      EXECUTE format('GRANT %s (%s) ON TABLE %s TO app_rt WITH GRANT OPTION', n.privilege, grantable_columns, n.rel::regclass);
    END IF;
    RAISE NOTICE 'create-app-rt-role: took table-level % on % back from app_rt', n.privilege, n.rel::regclass;
  END LOOP;
  -- Column grants: the columns a migration grants a listed privilege on, where app_rt cannot use them (it was created
  -- after that migration ran, or the grant was revoked since).
  FOR n IN
    SELECT g.privilege, att.attrelid AS rel, string_agg(quote_ident(att.attname), ', ' ORDER BY att.attnum) AS missing
    FROM app_rt_column_grants g
    JOIN pg_attribute att ON att.attrelid = to_regclass(g.relation) AND att.attname = g.column_name
                         AND att.attnum > 0 AND NOT att.attisdropped
    WHERE NOT has_column_privilege('app_rt', att.attrelid, att.attnum, g.privilege)
    GROUP BY g.privilege, att.attrelid
    ORDER BY att.attrelid::regclass::text, g.privilege
  LOOP
    EXECUTE format('GRANT %s (%s) ON TABLE %s TO app_rt', n.privilege, n.missing, n.rel::regclass);
    RAISE NOTICE 'create-app-rt-role: gave app_rt % on %(%), as the migration does', n.privilege, n.rel::regclass, n.missing;
  END LOOP;
  -- Column rules: the privilege on every other column. This is what the narrowing migration grants when app_rt held
  -- the table-level privilege as it ran; a build that ran this script before its schemas existed gave app_rt nothing
  -- then, and gets the same columns here. A column a later migration adds is included, so the invariant test
  -- (create_app_rt_role_migrated_test.py) fails until that migration grants it too or a rule here excludes it.
  FOR n IN
    SELECT a.privilege, a.rel, string_agg(quote_ident(att.attname), ', ' ORDER BY att.attnum) AS allowed
    FROM app_rt_narrowing_active a
    JOIN pg_attribute att ON att.attrelid = a.rel AND att.attnum > 0 AND NOT att.attisdropped
    WHERE EXISTS (SELECT 1 FROM app_rt_column_narrowing c WHERE c.relation = a.relation AND c.privilege = a.privilege)
      AND NOT EXISTS (SELECT 1 FROM app_rt_column_narrowing c
                      WHERE c.relation = a.relation AND c.privilege = a.privilege AND c.column_name = att.attname)
      AND NOT EXISTS (SELECT 1 FROM aclexplode(att.attacl) x
                      WHERE x.grantee = 'app_rt'::regrole AND x.privilege_type = a.privilege
                        AND x.grantor = (SELECT relowner FROM pg_class WHERE oid = a.rel))
    GROUP BY a.privilege, a.rel
  LOOP
    EXECUTE format('GRANT %s (%s) ON TABLE %s TO app_rt', n.privilege, n.allowed, n.rel::regclass);
  END LOOP;
  FOR n IN
    SELECT c.privilege, c.column_name, att.attrelid AS rel
    FROM app_rt_column_narrowing c
    JOIN pg_attribute att ON att.attrelid = to_regclass(c.relation) AND att.attname = c.column_name AND NOT att.attisdropped
    JOIN pg_class k ON k.oid = att.attrelid
    WHERE EXISTS (SELECT 1 FROM aclexplode(att.attacl) x
                  WHERE x.grantee = 'app_rt'::regrole AND x.grantor = k.relowner AND x.privilege_type = c.privilege)
  LOOP
    EXECUTE format('REVOKE %s (%I) ON TABLE %s FROM app_rt', n.privilege, n.column_name, n.rel::regclass);
    RAISE NOTICE 'create-app-rt-role: took % on %.% back from app_rt', n.privilege, n.rel::regclass, n.column_name;
  END LOOP;
END $narrow$;

COMMIT;

-- Final assertions (run as owner; pg catalogs are world-readable). They run after COMMIT on purpose: if a privilege
-- another role granted survives (the owner's REVOKE cannot reach it), the owner's narrowing above is still kept.
DO $$
BEGIN
  IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname='app_rt'
             AND (rolsuper OR rolbypassrls OR rolcreaterole OR rolcreatedb OR rolinherit OR NOT rolcanlogin)) THEN
    RAISE EXCEPTION 'app_rt has forbidden attributes after creation';
  END IF;
  IF EXISTS (
    SELECT 1 FROM pg_auth_members m
    JOIN pg_roles grp ON grp.oid=m.roleid
    JOIN pg_roles mem ON mem.oid=m.member
    WHERE mem.rolname='app_rt' AND grp.rolname='cloudsqlsuperuser'
  ) THEN
    RAISE EXCEPTION 'app_rt must not be a member of cloudsqlsuperuser';
  END IF;
  PERFORM pg_temp.app_rt_check_narrowing();
END$$;

\echo 'create-app-rt-role: role ready'
