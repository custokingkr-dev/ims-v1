-- Independent Telegram owner state. No token or raw registration secret is stored here.
CREATE TABLE notification.telegram_settings (
 singleton smallint PRIMARY KEY CHECK(singleton=1),
 mode varchar(12) NOT NULL DEFAULT 'DISABLED' CHECK(mode IN ('DISABLED','DRY_RUN','LIVE')),
 daily_limit integer NOT NULL DEFAULT 100 CHECK(daily_limit BETWEEN 1 AND 10000),
 version bigint NOT NULL DEFAULT 0,
 bot_id bigint CHECK(bot_id>0),username varchar(64),token_fingerprint char(64),
 activation_id uuid,live_since timestamptz,last_failure varchar(64),
 poll_offset bigint NOT NULL DEFAULT 0 CHECK(poll_offset>=0),poll_token uuid,poll_until timestamptz,
 CHECK(mode<>'LIVE' OR (bot_id IS NOT NULL AND activation_id IS NOT NULL AND live_since IS NOT NULL AND token_fingerprint IS NOT NULL))
);
INSERT INTO notification.telegram_settings(singleton) VALUES(1);
CREATE TABLE notification.telegram_destinations (
 id uuid PRIMARY KEY,chat_id bigint NOT NULL CHECK(chat_id<>0),bot_id bigint NOT NULL CHECK(bot_id>0),
 kind varchar(12) NOT NULL CHECK(kind IN ('GROUP','PERSON')),
 binding_type varchar(12) NOT NULL CHECK(binding_type IN ('GROUP','STAFF','SCHOOL','CONTACT')),
 subject_id bigint CHECK(subject_id>0),label varchar(120) NOT NULL,chat_title varchar(255) NOT NULL,
 school_id bigint CHECK(school_id>0),vendor_id bigint CHECK(vendor_id>0),
 active boolean NOT NULL DEFAULT false,binding_version bigint NOT NULL DEFAULT 0,version bigint NOT NULL DEFAULT 0,
 created_by bigint NOT NULL,created_at timestamptz NOT NULL,updated_at timestamptz NOT NULL,
 CHECK((kind='GROUP' AND chat_id<0 AND binding_type='GROUP' AND subject_id IS NULL)
    OR (kind='PERSON' AND chat_id>0 AND binding_type IN ('STAFF','SCHOOL','CONTACT'))),
 CHECK((binding_type IN ('STAFF','SCHOOL') AND subject_id IS NOT NULL) OR (binding_type IN ('GROUP','CONTACT') AND subject_id IS NULL)),
 CHECK(binding_type<>'SCHOOL' OR (school_id IS NOT NULL AND school_id=subject_id))
);
CREATE UNIQUE INDEX telegram_destination_identity ON notification.telegram_destinations(bot_id,chat_id,binding_type,coalesce(subject_id,0));
CREATE UNIQUE INDEX telegram_active_subject ON notification.telegram_destinations(binding_type,subject_id) WHERE active AND binding_type IN ('STAFF','SCHOOL');
CREATE TABLE notification.telegram_grants (
 destination_id uuid NOT NULL REFERENCES notification.telegram_destinations(id),user_id bigint NOT NULL CHECK(user_id>0),
 PRIMARY KEY(destination_id,user_id)
);
CREATE TABLE notification.telegram_links (
 id uuid PRIMARY KEY,secret_hash char(64) NOT NULL UNIQUE,bot_id bigint NOT NULL,
 kind varchar(12) NOT NULL CHECK(kind IN ('GROUP','PERSON')),
 binding_type varchar(12) NOT NULL CHECK(binding_type IN ('GROUP','STAFF','SCHOOL','CONTACT')),
 subject_id bigint,subject_role varchar(32),label varchar(120) NOT NULL,school_id bigint,vendor_id bigint,
 issued_by bigint NOT NULL,issuer_role varchar(32) NOT NULL,expires_at timestamptz NOT NULL,created_at timestamptz NOT NULL,
 consumed_at timestamptz,consumed_update_id bigint
);
CREATE TABLE notification.telegram_updates (
 bot_id bigint NOT NULL,update_id bigint NOT NULL CHECK(update_id>=0),outcome varchar(64) NOT NULL,
 processed_at timestamptz NOT NULL,PRIMARY KEY(bot_id,update_id)
);
CREATE TABLE notification.telegram_messages (
 id uuid PRIMARY KEY,sequence bigint GENERATED ALWAYS AS IDENTITY UNIQUE,
 actor_id bigint NOT NULL,actor_role varchar(32) NOT NULL CHECK(actor_role IN ('OPERATIONS','OPERATOR_SUPERADMIN','SYSTEM')),
 request_id uuid NOT NULL,fingerprint char(64) NOT NULL,
 destination_id uuid NOT NULL REFERENCES notification.telegram_destinations(id),chat_id bigint NOT NULL,
 destination_version bigint NOT NULL,bot_id bigint NOT NULL,
 text varchar(4096) NOT NULL CHECK(length(btrim(text))>0),due_at timestamptz NOT NULL,
 state varchar(24) NOT NULL CHECK(state IN ('DRAFT','SCHEDULED','QUEUED','CLAIMED','SUBMITTING','SENT','DRY_RUN','PAUSED','REJECTED','UNKNOWN','CANCELLED','SUPPRESSED')),
 mode varchar(12) NOT NULL CHECK(mode IN ('DISABLED','DRY_RUN','LIVE')),activation_id uuid,
 event_id uuid,order_id varchar(255),bindings jsonb NOT NULL DEFAULT '[]'::jsonb,
 version bigint NOT NULL DEFAULT 0,claim_token uuid,claim_until timestamptz,
 attempts integer NOT NULL DEFAULT 0 CHECK(attempts>=0),next_attempt_at timestamptz NOT NULL,
 reason varchar(64),telegram_message_id bigint,
 created_at timestamptz NOT NULL,updated_at timestamptz NOT NULL,
 UNIQUE(actor_id,request_id)
);
CREATE UNIQUE INDEX telegram_one_date_chat ON notification.telegram_messages(event_id,chat_id) WHERE event_id IS NOT NULL;
CREATE INDEX telegram_due_messages ON notification.telegram_messages(next_attempt_at,sequence) WHERE state IN ('QUEUED','SCHEDULED','CLAIMED','SUBMITTING');
CREATE INDEX telegram_own_history ON notification.telegram_messages(actor_id,sequence DESC);
CREATE INDEX telegram_order_history ON notification.telegram_messages(order_id,sequence DESC) WHERE order_id IS NOT NULL;
CREATE TABLE notification.telegram_attempts (
 id uuid PRIMARY KEY,message_id uuid NOT NULL REFERENCES notification.telegram_messages(id),number integer NOT NULL,
 state varchar(20) NOT NULL CHECK(state IN ('SUBMITTING','SENT','UNKNOWN','REJECTED','RATE_LIMIT')),
 telegram_message_id bigint,reason varchar(64),started_at timestamptz NOT NULL,finished_at timestamptz,
 UNIQUE(message_id,number)
);
CREATE TABLE notification.telegram_usage(day date PRIMARY KEY,attempts integer NOT NULL DEFAULT 0 CHECK(attempts>=0));
CREATE TABLE notification.telegram_rates(scope varchar(100) PRIMARY KEY,next_at timestamptz NOT NULL);
CREATE TABLE notification.telegram_date_events (
 event_id uuid PRIMARY KEY,fingerprint char(64) NOT NULL,order_id varchar(255) NOT NULL,
 school_id bigint NOT NULL,category_code varchar(60) NOT NULL,step_order integer NOT NULL,step_title varchar(255) NOT NULL,
 step_version bigint NOT NULL,old_date varchar(10),new_date varchar(10),actor_id bigint NOT NULL,occurred_at timestamptz NOT NULL,
 mode varchar(12) NOT NULL,activation_id uuid,bot_id bigint,
 state varchar(20) NOT NULL CHECK(state IN ('QUEUED','CLAIMED','PREPARED','SUPPRESSED','DRY_RUN','PAUSED')),
 claim_token uuid,claim_until timestamptz,next_attempt_at timestamptz NOT NULL,reason varchar(64),
 created_at timestamptz NOT NULL,updated_at timestamptz NOT NULL
);
CREATE TABLE notification.telegram_audit (
 id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,actor_id bigint,action varchar(64) NOT NULL,
 entity_id varchar(255),created_at timestamptz NOT NULL
);
DO $$ DECLARE name text; BEGIN
 FOREACH name IN ARRAY ARRAY['telegram_settings','telegram_destinations','telegram_grants','telegram_links','telegram_updates','telegram_messages','telegram_attempts','telegram_usage','telegram_rates','telegram_date_events','telegram_audit'] LOOP
  EXECUTE format('ALTER TABLE notification.%I ENABLE ROW LEVEL SECURITY',name);
  EXECUTE format('ALTER TABLE notification.%I FORCE ROW LEVEL SECURITY',name);
  EXECUTE format('CREATE POLICY telegram_owner ON notification.%I USING(current_setting(''app.bypass_rls'',true)=''on'') WITH CHECK(current_setting(''app.bypass_rls'',true)=''on'')',name);
  IF EXISTS(SELECT 1 FROM pg_roles WHERE rolname='app_rt') THEN
   EXECUTE format('REVOKE ALL ON notification.%I FROM app_rt',name);
   EXECUTE format('GRANT SELECT ON notification.%I TO app_rt',name);
  END IF;
 END LOOP;
 IF EXISTS(SELECT 1 FROM pg_roles WHERE rolname='app_rt') THEN
  GRANT INSERT ON notification.telegram_destinations,notification.telegram_grants,notification.telegram_links,notification.telegram_updates,
    notification.telegram_messages,notification.telegram_attempts,notification.telegram_usage,notification.telegram_rates,notification.telegram_date_events,notification.telegram_audit TO app_rt;
  GRANT DELETE ON notification.telegram_grants TO app_rt;
  GRANT USAGE,SELECT ON SEQUENCE notification.telegram_messages_sequence_seq,notification.telegram_audit_id_seq TO app_rt;
  GRANT UPDATE(mode,daily_limit,version,bot_id,username,token_fingerprint,activation_id,live_since,last_failure,poll_offset,poll_token,poll_until) ON notification.telegram_settings TO app_rt;
  GRANT UPDATE(label,school_id,vendor_id,active,binding_version,version,chat_title,updated_at) ON notification.telegram_destinations TO app_rt;
  GRANT UPDATE(consumed_at,consumed_update_id) ON notification.telegram_links TO app_rt;
  GRANT UPDATE(destination_id,chat_id,destination_version,bot_id,text,due_at,state,mode,activation_id,version,claim_token,claim_until,attempts,next_attempt_at,reason,telegram_message_id,updated_at) ON notification.telegram_messages TO app_rt;
  GRANT UPDATE(state,telegram_message_id,reason,finished_at) ON notification.telegram_attempts TO app_rt;
  GRANT UPDATE(attempts) ON notification.telegram_usage TO app_rt;
  GRANT UPDATE(next_at) ON notification.telegram_rates TO app_rt;
  GRANT UPDATE(state,claim_token,claim_until,next_attempt_at,reason,updated_at) ON notification.telegram_date_events TO app_rt;
 END IF;
END $$;

-- The shared queue permits manual draft edits, but a system date message keeps its original facts.
CREATE FUNCTION notification.preserve_telegram_date_message() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
 IF OLD.event_id IS NOT NULL AND ROW(NEW.destination_id,NEW.chat_id,NEW.destination_version,NEW.bot_id,NEW.text,NEW.due_at,NEW.mode,NEW.activation_id,NEW.bindings)
   IS DISTINCT FROM ROW(OLD.destination_id,OLD.chat_id,OLD.destination_version,OLD.bot_id,OLD.text,OLD.due_at,OLD.mode,OLD.activation_id,OLD.bindings) THEN
  RAISE EXCEPTION USING ERRCODE='23514',MESSAGE='Fixed Telegram date-message facts cannot be changed';
 END IF;
 RETURN NEW;
END $$;
CREATE TRIGGER preserve_telegram_date_message BEFORE UPDATE ON notification.telegram_messages
 FOR EACH ROW EXECUTE FUNCTION notification.preserve_telegram_date_message();
