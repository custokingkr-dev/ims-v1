CREATE TABLE workflow.workflow_creation_receipts (
    id UUID PRIMARY KEY REFERENCES workflow.workflow_config_drafts(id), actor_id BIGINT NOT NULL,
    request_hash VARCHAR(64) NOT NULL CHECK(length(request_hash)=64), created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp()
);
ALTER TABLE workflow.workflow_creation_receipts ENABLE ROW LEVEL SECURITY;
ALTER TABLE workflow.workflow_creation_receipts FORCE ROW LEVEL SECURITY;
CREATE POLICY setup_read ON workflow.workflow_creation_receipts FOR SELECT USING(
    current_setting('app.workflow_configuration',true)='v1' AND current_setting('app.bypass_rls',true)='on');
CREATE POLICY setup_insert ON workflow.workflow_creation_receipts FOR INSERT WITH CHECK(
    current_setting('app.workflow_configuration',true)='v1' AND current_setting('app.bypass_rls',true)='on');
DO $$ BEGIN IF EXISTS(SELECT 1 FROM pg_roles WHERE rolname='app_rt') THEN
    GRANT SELECT,INSERT ON workflow.workflow_creation_receipts TO app_rt;
END IF; END $$;
