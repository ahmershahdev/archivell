ALTER TABLE accounts ADD COLUMN expires_at timestamptz;
ALTER TABLE accounts ADD CONSTRAINT administrators_do_not_expire CHECK (role <> 'ADMIN' OR expires_at IS NULL);
