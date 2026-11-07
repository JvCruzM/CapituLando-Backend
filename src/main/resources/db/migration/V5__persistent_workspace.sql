CREATE TABLE
    workspace_sections (
        id VARCHAR(255) PRIMARY KEY,
        content TEXT NOT NULL,
        revision BIGINT NOT NULL DEFAULT 0 CHECK (revision >= 0)
    );