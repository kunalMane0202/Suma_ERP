CREATE TABLE project_intelligence_budget_versions (
    id         UUID PRIMARY KEY,
    project_id UUID NOT NULL REFERENCES projects (id) ON DELETE CASCADE,
    version    INTEGER NOT NULL CHECK (version > 0),
    created_by UUID REFERENCES users (id) ON DELETE SET NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    budget_data JSONB NOT NULL,
    UNIQUE (project_id, version)
);
CREATE INDEX idx_project_intelligence_budget_history
    ON project_intelligence_budget_versions (project_id, version DESC);
