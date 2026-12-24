-- Token counts only, never text: what the cost per rescue is worked out from.
CREATE TABLE model_usage (
    id                bigserial PRIMARY KEY,
    model             text        NOT NULL,
    prompt_tokens     integer     NOT NULL,
    completion_tokens integer     NOT NULL,
    at                timestamptz NOT NULL DEFAULT now()
);

-- A customer asked for something this brand does not let the agent do.
ALTER TABLE conversations ADD COLUMN needs_human boolean NOT NULL DEFAULT false;
