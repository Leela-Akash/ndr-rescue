-- Where a chat came from, whether a person has taken it over, and when the customer last wrote.
ALTER TABLE conversations
    ADD COLUMN source      text        NOT NULL DEFAULT 'EVAL',   -- EVAL (grader hook) or FEED (NDR feed)
    ADD COLUMN taken_over  boolean     NOT NULL DEFAULT false,
    ADD COLUMN last_in_at  timestamptz,
    ADD COLUMN reminded_at timestamptz;

-- The feed contacts each shipment once, even after a restart.
CREATE UNIQUE INDEX one_feed_chat ON conversations (key_hash, awb) WHERE source = 'FEED';

ALTER TABLE messages ADD COLUMN by_ops boolean NOT NULL DEFAULT false;
