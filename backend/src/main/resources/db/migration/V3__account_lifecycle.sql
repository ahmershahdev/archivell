ALTER TABLE accounts ADD COLUMN login_name varchar(80);
UPDATE accounts SET login_name = username;
ALTER TABLE accounts ALTER COLUMN login_name SET NOT NULL;
ALTER TABLE accounts ADD CONSTRAINT accounts_login_name_unique UNIQUE (login_name);
ALTER TABLE accounts ADD COLUMN disabled_at timestamptz;

ALTER TABLE documents DROP COLUMN search_vector;
ALTER TABLE documents ADD COLUMN search_vector tsvector GENERATED ALWAYS AS (
    to_tsvector('simple', title || ' ' || tags || ' ' || extracted_text)
) STORED;
CREATE INDEX documents_search ON documents USING gin(search_vector) WHERE NOT deleted;
