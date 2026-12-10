ALTER TABLE documents ADD COLUMN requires_approval boolean NOT NULL DEFAULT false;

ALTER TABLE revisions
    ADD COLUMN review_status varchar(20) NOT NULL DEFAULT 'PUBLISHED'
        CHECK (review_status IN ('PUBLISHED', 'PENDING', 'CHANGES_REQUESTED')),
    ADD COLUMN reviewed_by varchar(80) REFERENCES accounts,
    ADD COLUMN reviewed_at timestamptz,
    ADD COLUMN review_note varchar(1000);

CREATE UNIQUE INDEX revisions_one_pending_per_document ON revisions (document_id) WHERE review_status = 'PENDING';
CREATE INDEX revisions_review_queue ON revisions (created_at, id) WHERE review_status = 'PENDING';
