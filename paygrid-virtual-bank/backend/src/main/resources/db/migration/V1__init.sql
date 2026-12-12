CREATE TABLE users(
  id uuid PRIMARY KEY, email text UNIQUE NOT NULL, password_hash text NOT NULL,
  role text NOT NULL CHECK (role IN ('CUSTOMER','ADMIN')), created_at timestamptz NOT NULL DEFAULT now());
CREATE TABLE sessions(token_hash text PRIMARY KEY, user_id uuid NOT NULL REFERENCES users, expires_at timestamptz NOT NULL);
CREATE TABLE accounts(
  id uuid PRIMARY KEY, account_number text UNIQUE NOT NULL, bank_id text NOT NULL,
  owner_id uuid REFERENCES users, kind text NOT NULL CHECK (kind IN ('CUSTOMER','TREASURY','CLEARING')),
  currency text NOT NULL, balance_minor bigint NOT NULL DEFAULT 0, frozen boolean NOT NULL DEFAULT false,
  approval_hash text, version bigint NOT NULL DEFAULT 0, created_at timestamptz NOT NULL DEFAULT now(),
  CONSTRAINT no_overdraft CHECK (kind = 'TREASURY' OR balance_minor >= 0));
CREATE TABLE bank_operations(
  reference text PRIMARY KEY, type text NOT NULL, bank_id text NOT NULL, outcome text NOT NULL,
  decline_code text, amount_minor bigint NOT NULL DEFAULT 0, currency text NOT NULL DEFAULT 'INR',
  from_account uuid REFERENCES accounts, to_account uuid REFERENCES accounts,
  original_reference text REFERENCES bank_operations, request_hash text,
  created_at timestamptz NOT NULL DEFAULT now());
CREATE INDEX bank_ops_original ON bank_operations(original_reference);
CREATE TABLE journals(id uuid PRIMARY KEY, reference text UNIQUE NOT NULL REFERENCES bank_operations,
  created_at timestamptz NOT NULL DEFAULT now());
CREATE TABLE ledger_entries(id bigserial PRIMARY KEY, journal_id uuid NOT NULL REFERENCES journals,
  account_id uuid NOT NULL REFERENCES accounts, direction text NOT NULL CHECK (direction IN ('D','C')),
  amount_minor bigint NOT NULL CHECK (amount_minor > 0), currency text NOT NULL);
CREATE INDEX entries_account ON ledger_entries(account_id, id);
CREATE INDEX entries_journal ON ledger_entries(journal_id);
CREATE TABLE fault_profiles(bank_id text PRIMARY KEY, mode text NOT NULL DEFAULT 'NONE', delay_ms int NOT NULL DEFAULT 0);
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
