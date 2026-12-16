-- AWARDS_V1 is a separate canonical execution group; legacy unique trackers remain intact.
SET LOCAL app.bypass_rls='on';
SET LOCAL app.production_execution='v1';
CREATE TABLE workflow.workflow_production_profiles (
  profile_key VARCHAR(40) NOT NULL, school_id BIGINT NOT NULL DEFAULT 0 CHECK(school_id>=0),
  version BIGINT NOT NULL CHECK(version>=0), revision_id UUID NOT NULL UNIQUE,
  effective_at TIMESTAMPTZ NOT NULL, document JSONB NOT NULL CHECK(jsonb_typeof(document)='object'),
  request_id UUID UNIQUE, request_identity TEXT, PRIMARY KEY(profile_key,school_id,version)
);
CREATE TABLE workflow.workflow_production_orders (
  order_id VARCHAR(255) PRIMARY KEY,school_id BIGINT NOT NULL CHECK(school_id>0),category_code VARCHAR(40) NOT NULL CHECK(category_code IN ('MEDALS','TROPHIES','TIES')),
  placed_at TIMESTAMPTZ NOT NULL,version BIGINT NOT NULL DEFAULT 0 CHECK(version>=0),document JSONB NOT NULL CHECK(jsonb_typeof(document)='object'),
  updated_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp()
);
CREATE INDEX workflow_production_orders_school ON workflow.workflow_production_orders(school_id,category_code,placed_at DESC);
ALTER TABLE workflow.workflow_production_orders ENABLE ROW LEVEL SECURITY;
ALTER TABLE workflow.workflow_production_orders FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON workflow.workflow_production_orders USING (
 school_id=nullif(current_setting('app.current_school_id',true),'')::bigint OR current_setting('app.bypass_rls',true)='on'
 OR school_id=ANY(string_to_array(nullif(current_setting('app.operator_schools',true),''),',')::bigint[])
) WITH CHECK (
 school_id=nullif(current_setting('app.current_school_id',true),'')::bigint OR current_setting('app.bypass_rls',true)='on'
 OR school_id=ANY(string_to_array(nullif(current_setting('app.operator_schools',true),''),',')::bigint[])
);
ALTER TABLE workflow.workflow_production_profiles ENABLE ROW LEVEL SECURITY;
ALTER TABLE workflow.workflow_production_profiles FORCE ROW LEVEL SECURITY;
CREATE POLICY profile_read ON workflow.workflow_production_profiles FOR SELECT USING (school_id=0 OR current_setting('app.bypass_rls',true)='on' OR school_id=nullif(current_setting('app.current_school_id',true),'')::bigint);
CREATE POLICY profile_insert ON workflow.workflow_production_profiles FOR INSERT WITH CHECK(current_setting('app.bypass_rls',true)='on' AND current_setting('app.production_execution',true)='v1');
CREATE FUNCTION workflow.production_execution_fence() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN
 IF current_setting('app.production_execution',true) IS DISTINCT FROM 'v1' THEN RAISE EXCEPTION 'Production execution aware writer required' USING ERRCODE='55000'; END IF;
 IF TG_OP='UPDATE' AND (NEW.order_id,NEW.school_id,NEW.category_code,NEW.placed_at,NEW.document->'facts') IS DISTINCT FROM (OLD.order_id,OLD.school_id,OLD.category_code,OLD.placed_at,OLD.document->'facts') THEN RAISE EXCEPTION 'Production composition is immutable' USING ERRCODE='55000'; END IF;
 IF TG_OP='INSERT' AND EXISTS(SELECT 1 FROM workflow.workflow_notebook_trackers WHERE order_id=NEW.order_id) THEN RAISE EXCEPTION 'Legacy execution requires reviewed migration' USING ERRCODE='55000'; END IF;
 RETURN NEW;
END $$;
CREATE TRIGGER production_execution_fence BEFORE INSERT OR UPDATE ON workflow.workflow_production_orders FOR EACH ROW EXECUTE FUNCTION workflow.production_execution_fence();
CREATE FUNCTION workflow.production_legacy_fence() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN
 IF EXISTS(SELECT 1 FROM workflow.workflow_production_orders WHERE order_id=NEW.order_id) THEN RAISE EXCEPTION 'Canonical order already has production execution' USING ERRCODE='55000'; END IF; RETURN NEW;
END $$;
CREATE TRIGGER production_legacy_fence BEFORE INSERT ON workflow.workflow_notebook_trackers FOR EACH ROW EXECUTE FUNCTION workflow.production_legacy_fence();
ALTER TABLE workflow.workflow_tracker_status_outbox ADD COLUMN production_step JSONB;
CREATE FUNCTION workflow.production_status_fence() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN
 IF OLD.production_step IS NOT NULL AND current_setting('app.production_execution',true) IS DISTINCT FROM 'v1' THEN RAISE EXCEPTION 'Production aware relay required' USING ERRCODE='55000'; END IF;
 IF TG_OP='DELETE' THEN RETURN OLD; END IF; RETURN NEW;
END $$;
CREATE TRIGGER production_status_fence BEFORE UPDATE OR DELETE ON workflow.workflow_tracker_status_outbox FOR EACH ROW EXECUTE FUNCTION workflow.production_status_fence();
DO $$ BEGIN
 IF EXISTS(SELECT 1 FROM pg_roles WHERE rolname='app_rt') THEN
  REVOKE ALL ON workflow.workflow_production_profiles,workflow.workflow_production_orders FROM app_rt;
  GRANT SELECT,INSERT ON workflow.workflow_production_profiles TO app_rt;
  GRANT SELECT,INSERT ON workflow.workflow_production_orders TO app_rt;
  GRANT UPDATE(version,document,updated_at) ON workflow.workflow_production_orders TO app_rt;
  GRANT UPDATE(production_step) ON workflow.workflow_tracker_status_outbox TO app_rt;
 END IF;
END $$;
