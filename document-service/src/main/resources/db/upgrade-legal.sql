CREATE TABLE IF NOT EXISTS legal_publication_lock (
    id INTEGER PRIMARY KEY CHECK (id = 1)
);

INSERT INTO legal_publication_lock (id)
SELECT 1 WHERE NOT EXISTS (SELECT 1 FROM legal_publication_lock WHERE id = 1);

CREATE TABLE IF NOT EXISTS legal_document_versions (
    id VARCHAR(36) PRIMARY KEY,
    document_type VARCHAR(32) NOT NULL,
    version VARCHAR(40) NOT NULL,
    locale VARCHAR(16) NOT NULL,
    content_hash VARCHAR(64) NOT NULL,
    content TEXT NOT NULL,
    status VARCHAR(16) NOT NULL CHECK (status IN ('DRAFT', 'PUBLISHED', 'SUPERSEDED', 'WITHDRAWN')),
    published_at TIMESTAMP WITH TIME ZONE,
    effective_at TIMESTAMP WITH TIME ZONE,
    requires_acceptance BOOLEAN NOT NULL,
    approval_reference VARCHAR(200),
    UNIQUE (document_type, version, locale),
    CHECK (status = 'DRAFT' OR
        (published_at IS NOT NULL AND effective_at IS NOT NULL AND approval_reference IS NOT NULL)),
    CHECK (NOT requires_acceptance OR document_type = 'TERMS_OF_USE'),
    CHECK (effective_at >= published_at)
);

CREATE INDEX IF NOT EXISTS legal_versions_current
    ON legal_document_versions (document_type, status, effective_at);

CREATE TABLE IF NOT EXISTS user_legal_acceptances (
    user_id VARCHAR(36) NOT NULL,
    legal_document_version_id VARCHAR(36) NOT NULL REFERENCES legal_document_versions(id),
    accepted_at TIMESTAMP WITH TIME ZONE NOT NULL,
    acceptance_channel VARCHAR(24) NOT NULL,
    PRIMARY KEY (user_id, legal_document_version_id)
);
