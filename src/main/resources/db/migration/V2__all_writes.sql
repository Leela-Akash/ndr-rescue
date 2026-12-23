-- Which TMS write a decision is, so a retry goes to the same endpoint.
ALTER TABLE decisions ADD COLUMN kind text NOT NULL DEFAULT 'REATTEMPT';

-- The question waiting for an answer (or a half-given address), the last confirmed write,
-- and the language to reply in.
ALTER TABLE conversations
    ADD COLUMN lang      text NOT NULL DEFAULT 'EN',
    ADD COLUMN ask_kind  text,
    ADD COLUMN ask_body  text,
    ADD COLUMN done_kind text,
    ADD COLUMN done_body text;

CREATE INDEX decisions_by_shipment ON decisions (key_hash, awb);
