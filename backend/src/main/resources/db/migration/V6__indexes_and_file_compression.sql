CREATE INDEX login_sessions_account ON login_sessions (username);
CREATE INDEX document_access_account ON document_access (username);
CREATE INDEX documents_owner_recent ON documents (owner, updated_at DESC, id) WHERE NOT deleted;
CREATE INDEX documents_format_recent ON documents (lower(format), updated_at DESC, id) WHERE NOT deleted;
CREATE INDEX documents_created ON documents (created_at) WHERE NOT deleted;

ALTER TABLE file_objects ALTER COLUMN content SET COMPRESSION lz4;
