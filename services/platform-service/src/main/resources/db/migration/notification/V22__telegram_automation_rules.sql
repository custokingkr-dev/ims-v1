-- Explicit source facts and immutable rule publications; no historical upsert inference or replay.
CREATE TABLE notification.telegram_automation_rules (
 id uuid PRIMARY KEY, actor_id bigint NOT NULL CHECK(actor_id>0),request_id uuid NOT NULL,
 request_fingerprint char(64) NOT NULL,version bigint NOT NULL CHECK(version>0),
 created_at timestamptz NOT NULL,updated_at timestamptz NOT NULL,UNIQUE(actor_id,request_id)
);
CREATE TABLE notification.telegram_automation_versions (
 rule_id uuid NOT NULL REFERENCES notification.telegram_automation_rules(id),version bigint NOT NULL,
 actor_id bigint NOT NULL CHECK(actor_id>0),definition jsonb NOT NULL,created_at timestamptz NOT NULL,
 PRIMARY KEY(rule_id,version)
);
CREATE TABLE notification.telegram_automation_events (
 event_id uuid PRIMARY KEY,fingerprint char(64) NOT NULL,order_id varchar(255) NOT NULL,
 event_type varchar(48) NOT NULL,source_version bigint NOT NULL CHECK(source_version>=0),
 occurred_at timestamptz NOT NULL,payload jsonb NOT NULL,created_at timestamptz NOT NULL,
 UNIQUE(order_id,event_type,source_version)
);
CREATE UNIQUE INDEX telegram_automation_first_lifecycle ON notification.telegram_automation_events(order_id,event_type)
 WHERE event_type IN ('ORDER_PLACED','ORDER_COMPLETED');
CREATE INDEX telegram_automation_source_order ON notification.telegram_automation_events(order_id,occurred_at,source_version,event_id);
CREATE TABLE notification.telegram_automation_work (
 id uuid PRIMARY KEY,event_id uuid NOT NULL REFERENCES notification.telegram_automation_events(event_id),
 rule_id uuid NOT NULL,rule_version bigint NOT NULL,FOREIGN KEY(rule_id,rule_version) REFERENCES notification.telegram_automation_versions(rule_id,version),
 mode varchar(12) NOT NULL CHECK(mode IN ('DISABLED','DRY_RUN','LIVE')),activation_id uuid,bot_id bigint,due_at timestamptz NOT NULL,
 state varchar(20) NOT NULL CHECK(state IN ('QUEUED','CLAIMED','PREPARED','SUPPRESSED','PAUSED')),
 reason varchar(64),claim_token uuid,claim_until timestamptz,next_attempt_at timestamptz NOT NULL,
 attempts integer NOT NULL DEFAULT 0,created_at timestamptz NOT NULL,updated_at timestamptz NOT NULL,
 UNIQUE(event_id,rule_id,rule_version)
);
CREATE INDEX telegram_automation_due ON notification.telegram_automation_work(next_attempt_at,created_at)
 WHERE state IN ('QUEUED','CLAIMED');
CREATE INDEX telegram_automation_rule_history ON notification.telegram_automation_work(rule_id,created_at DESC);
CREATE TABLE notification.telegram_automation_messages (
 message_id uuid PRIMARY KEY REFERENCES notification.telegram_messages(id),work_id uuid NOT NULL REFERENCES notification.telegram_automation_work(id)
);
CREATE INDEX telegram_automation_message_work ON notification.telegram_automation_messages(work_id);
CREATE FUNCTION notification.preserve_telegram_automation_fact() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN RAISE EXCEPTION USING ERRCODE='23514',MESSAGE='Telegram automation source facts and published versions are immutable';END $$;
CREATE TRIGGER telegram_automation_versions_immutable BEFORE UPDATE OR DELETE ON notification.telegram_automation_versions
 FOR EACH ROW EXECUTE FUNCTION notification.preserve_telegram_automation_fact();
CREATE TRIGGER telegram_automation_events_immutable BEFORE UPDATE OR DELETE ON notification.telegram_automation_events
 FOR EACH ROW EXECUTE FUNCTION notification.preserve_telegram_automation_fact();
CREATE FUNCTION notification.preserve_telegram_automation_work() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
 IF ROW(NEW.id,NEW.event_id,NEW.rule_id,NEW.rule_version,NEW.mode,NEW.activation_id,NEW.bot_id,NEW.due_at,NEW.created_at)
 IS DISTINCT FROM ROW(OLD.id,OLD.event_id,OLD.rule_id,OLD.rule_version,OLD.mode,OLD.activation_id,OLD.bot_id,OLD.due_at,OLD.created_at) THEN
 RAISE EXCEPTION USING ERRCODE='23514',MESSAGE='Fixed Telegram automation work facts cannot be changed';END IF;
 RETURN NEW;
END $$;
CREATE TRIGGER telegram_automation_work_facts BEFORE UPDATE ON notification.telegram_automation_work
 FOR EACH ROW EXECUTE FUNCTION notification.preserve_telegram_automation_work();
DO $$ DECLARE name text; BEGIN
 FOREACH name IN ARRAY ARRAY['telegram_automation_rules','telegram_automation_versions','telegram_automation_events','telegram_automation_work','telegram_automation_messages'] LOOP
  EXECUTE format('ALTER TABLE notification.%I ENABLE ROW LEVEL SECURITY',name);
  EXECUTE format('ALTER TABLE notification.%I FORCE ROW LEVEL SECURITY',name);
  EXECUTE format('CREATE POLICY telegram_owner ON notification.%I USING(current_setting(''app.bypass_rls'',true)=''on'') WITH CHECK(current_setting(''app.bypass_rls'',true)=''on'')',name);
  IF EXISTS(SELECT 1 FROM pg_roles WHERE rolname='app_rt') THEN
   EXECUTE format('REVOKE ALL ON notification.%I FROM app_rt',name);
   EXECUTE format('GRANT SELECT,INSERT ON notification.%I TO app_rt',name);
  END IF;
 END LOOP;
 IF EXISTS(SELECT 1 FROM pg_roles WHERE rolname='app_rt') THEN
  GRANT UPDATE(version,updated_at) ON notification.telegram_automation_rules TO app_rt;
  GRANT UPDATE(state,reason,claim_token,claim_until,next_attempt_at,attempts,updated_at) ON notification.telegram_automation_work TO app_rt;
 END IF;
END $$;
