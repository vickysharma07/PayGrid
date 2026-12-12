CREATE TABLE merchants(id text PRIMARY KEY, name text NOT NULL, fee_bps int NOT NULL DEFAULT 200 CHECK (fee_bps BETWEEN 0 AND 10000),
  providers text NOT NULL DEFAULT 'NOVA,VERTEX,ATLAS', w_success int NOT NULL DEFAULT 60, w_fee int NOT NULL DEFAULT 25,
  w_latency int NOT NULL DEFAULT 15, created_at timestamptz NOT NULL DEFAULT now());
CREATE TABLE users(id uuid PRIMARY KEY, merchant_id text REFERENCES merchants, email text UNIQUE NOT NULL,
  password_hash text NOT NULL, role text NOT NULL CHECK (role IN ('MERCHANT','ADMIN')));
CREATE TABLE sessions(token_hash text PRIMARY KEY, user_id uuid NOT NULL REFERENCES users, expires_at timestamptz NOT NULL);
CREATE TABLE api_keys(id uuid PRIMARY KEY, merchant_id text NOT NULL REFERENCES merchants,
  type text NOT NULL CHECK (type IN ('SECRET','PUBLISHABLE')), prefix text NOT NULL, key_hash text UNIQUE NOT NULL,
  scopes text NOT NULL, created_at timestamptz NOT NULL DEFAULT now(), revoked_at timestamptz);
CREATE TABLE payments(id text PRIMARY KEY, merchant_id text NOT NULL REFERENCES merchants, order_id text NOT NULL,
  amount_minor bigint NOT NULL CHECK (amount_minor > 0), currency text NOT NULL, payment_method text NOT NULL,
  status text NOT NULL CHECK (status IN ('CREATED','PROCESSING','PENDING_VERIFICATION','SUCCEEDED','FAILED','BLOCKED','REVIEW_REQUIRED','CANCELLED')),
  version bigint NOT NULL DEFAULT 0, provider text, provider_reference text, instrument_hash text, instrument_last4 text,
  failure_code text, risk_override boolean NOT NULL DEFAULT false, fee_minor bigint NOT NULL DEFAULT 0,
  refunded_minor bigint NOT NULL DEFAULT 0 CHECK (refunded_minor BETWEEN 0 AND amount_minor),
  expires_at timestamptz NOT NULL, created_at timestamptz NOT NULL DEFAULT now(), updated_at timestamptz NOT NULL DEFAULT now());
CREATE INDEX payments_merchant ON payments(merchant_id, created_at DESC);
CREATE INDEX payments_status ON payments(status, updated_at);
CREATE INDEX payments_reference ON payments(provider_reference);
CREATE TABLE payment_attempts(reference text PRIMARY KEY, payment_id text NOT NULL REFERENCES payments, provider text NOT NULL,
  status text NOT NULL, error text, latency_ms bigint, created_at timestamptz NOT NULL DEFAULT now());
CREATE TABLE payment_events(id bigserial PRIMARY KEY, payment_id text NOT NULL REFERENCES payments, type text NOT NULL,
  detail text, created_at timestamptz NOT NULL DEFAULT now());
CREATE TABLE idempotency_records(merchant_id text NOT NULL, operation text NOT NULL, idem_key text NOT NULL,
  request_hash text NOT NULL, resource_id text NOT NULL, created_at timestamptz NOT NULL DEFAULT now(),
  PRIMARY KEY (merchant_id, operation, idem_key));
CREATE TABLE refunds(id text PRIMARY KEY, merchant_id text NOT NULL REFERENCES merchants, payment_id text NOT NULL REFERENCES payments,
  amount_minor bigint NOT NULL CHECK (amount_minor > 0), fee_minor bigint NOT NULL, currency text NOT NULL,
  status text NOT NULL CHECK (status IN ('PENDING','SUCCEEDED','FAILED','UNKNOWN')), provider text NOT NULL,
  reference text UNIQUE NOT NULL, failure_code text, created_at timestamptz NOT NULL DEFAULT now(), updated_at timestamptz NOT NULL DEFAULT now());
CREATE TABLE journals(id uuid PRIMARY KEY, merchant_id text NOT NULL REFERENCES merchants, source_type text NOT NULL,
  source_id text NOT NULL, created_at timestamptz NOT NULL DEFAULT now(), UNIQUE (source_type, source_id));
CREATE TABLE ledger_entries(id bigserial PRIMARY KEY, journal_id uuid NOT NULL REFERENCES journals,
  account text NOT NULL CHECK (account IN ('PROCESSOR_CLEARING','MERCHANT_PAYABLE','FEE_REVENUE')),
  direction text NOT NULL CHECK (direction IN ('D','C')), amount_minor bigint NOT NULL CHECK (amount_minor > 0), currency text NOT NULL);
CREATE INDEX entries_journal ON ledger_entries(journal_id);
CREATE TABLE settlements(id text PRIMARY KEY, merchant_id text NOT NULL REFERENCES merchants, amount_minor bigint NOT NULL,
  currency text NOT NULL, created_at timestamptz NOT NULL DEFAULT now());
CREATE TABLE reconciliation_runs(id text PRIMARY KEY, checked int NOT NULL, mismatches int NOT NULL,
  created_at timestamptz NOT NULL DEFAULT now());
CREATE TABLE reconciliation_items(id bigserial PRIMARY KEY, run_id text NOT NULL REFERENCES reconciliation_runs,
  reference text NOT NULL, issue text NOT NULL, expected text, actual text, resolved_by text, resolution_note text, resolved_at timestamptz);
CREATE TABLE risk_decisions(id bigserial PRIMARY KEY, payment_id text NOT NULL REFERENCES payments, merchant_id text NOT NULL,
  decision text NOT NULL, reasons text NOT NULL, instrument_hash text, device_id text, created_at timestamptz NOT NULL DEFAULT now());
CREATE INDEX risk_velocity ON risk_decisions(instrument_hash, created_at);
CREATE TABLE webhook_endpoints(id text PRIMARY KEY, merchant_id text NOT NULL REFERENCES merchants, url text NOT NULL,
  secret text NOT NULL, created_at timestamptz NOT NULL DEFAULT now(), UNIQUE (merchant_id, url));
CREATE TABLE outbox_events(id text PRIMARY KEY, merchant_id text NOT NULL, type text NOT NULL, payload text NOT NULL,
  created_at timestamptz NOT NULL DEFAULT now(), published_at timestamptz);
CREATE INDEX outbox_unpublished ON outbox_events(created_at) WHERE published_at IS NULL;
CREATE TABLE webhook_deliveries(id bigserial PRIMARY KEY, event_id text NOT NULL REFERENCES outbox_events,
  endpoint_id text NOT NULL REFERENCES webhook_endpoints, status text NOT NULL DEFAULT 'PENDING', attempts int NOT NULL DEFAULT 0,
  response_code int, last_error text, next_attempt_at timestamptz NOT NULL DEFAULT now(), UNIQUE (event_id, endpoint_id));
CREATE TABLE audit_logs(id bigserial PRIMARY KEY, actor text NOT NULL, action text NOT NULL, detail text,
  created_at timestamptz NOT NULL DEFAULT now());

CREATE FUNCTION forbid_change() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN RAISE EXCEPTION 'posted ledger rows are immutable'; END $$;
CREATE TRIGGER journals_immutable BEFORE UPDATE OR DELETE ON journals FOR EACH ROW EXECUTE FUNCTION forbid_change();
CREATE TRIGGER entries_immutable BEFORE UPDATE OR DELETE ON ledger_entries FOR EACH ROW EXECUTE FUNCTION forbid_change();
CREATE FUNCTION check_balanced() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
  IF EXISTS (SELECT 1 FROM ledger_entries WHERE journal_id = NEW.journal_id GROUP BY currency
             HAVING SUM(CASE direction WHEN 'D' THEN amount_minor ELSE -amount_minor END) <> 0)
  THEN RAISE EXCEPTION 'journal % is not balanced', NEW.journal_id; END IF;
  RETURN NULL;
END $$;
CREATE CONSTRAINT TRIGGER entries_balanced AFTER INSERT ON ledger_entries
  DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION check_balanced();
