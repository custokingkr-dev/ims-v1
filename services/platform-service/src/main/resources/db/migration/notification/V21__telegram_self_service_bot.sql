-- Exact Secret Manager version only. The token is never stored in PostgreSQL.
ALTER TABLE notification.telegram_settings
 ADD COLUMN credential_source varchar(16) NOT NULL DEFAULT 'LEGACY' CHECK(credential_source IN ('LEGACY','MANAGED','DISCONNECTED')),
 ADD COLUMN secret_version varchar(512),
 ADD CONSTRAINT telegram_managed_secret_version CHECK(
   (credential_source='MANAGED' AND secret_version IS NOT NULL AND secret_version ~ '^projects/[a-z0-9-]{6,63}/secrets/[A-Za-z0-9_-]{1,255}/versions/[1-9][0-9]{0,18}$')
   OR (credential_source<>'MANAGED' AND secret_version IS NULL));
DO $$ BEGIN
 IF EXISTS(SELECT 1 FROM pg_roles WHERE rolname='app_rt') THEN
  GRANT UPDATE(credential_source,secret_version) ON notification.telegram_settings TO app_rt;
 END IF;
END $$;
