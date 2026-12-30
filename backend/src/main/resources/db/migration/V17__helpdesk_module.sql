CREATE TABLE erp_help_faq (
    id         BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    question   VARCHAR(300) NOT NULL,
    answer     TEXT NOT NULL,
    published  BOOLEAN NOT NULL DEFAULT FALSE,
    created_by UUID REFERENCES users (id) ON DELETE SET NULL,
    updated_by UUID REFERENCES users (id) ON DELETE SET NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE UNIQUE INDEX idx_erp_help_faq_question ON erp_help_faq (lower(question));

CREATE TABLE erp_help_request (
    id          BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    owner_id    UUID NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    subject     VARCHAR(200) NOT NULL,
    description TEXT NOT NULL,
    status      VARCHAR(20) NOT NULL DEFAULT 'OPEN'
                CHECK (status IN ('OPEN', 'IN_PROGRESS', 'RESOLVED', 'CLOSED')),
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at  TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX idx_erp_help_request_owner ON erp_help_request (owner_id, created_at DESC);
CREATE INDEX idx_erp_help_request_status ON erp_help_request (status, created_at DESC);

INSERT INTO erp_help_faq (question, answer, published)
SELECT 'How do I report a portal issue?',
       'Open Help & Support, enter a subject and description, then submit a support request.',
       TRUE
WHERE NOT EXISTS (
    SELECT 1 FROM erp_help_faq WHERE lower(question) = lower('How do I report a portal issue?')
);
