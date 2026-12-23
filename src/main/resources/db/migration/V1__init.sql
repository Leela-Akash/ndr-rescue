-- One chat with one customer about one shipment.
CREATE TABLE conversations (
    id           uuid PRIMARY KEY,
    key_hash     text        NOT NULL,   -- which TMS tenant; never the key itself
    key_enc      text        NOT NULL,   -- TMS key, AES-GCM, needed for later writes
    awb          text        NOT NULL,
    brand        text        NOT NULL,
    reason_code  text        NOT NULL,
    draft_date   date,                   -- what the customer has told us so far
    draft_slot   text,
    booked_date  date,                   -- what the TMS has confirmed
    booked_slot  text,
    opted_out    boolean     NOT NULL DEFAULT false,
    created_at   timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE messages (
    id              bigserial PRIMARY KEY,
    conversation_id uuid        NOT NULL,
    direction       text        NOT NULL,   -- IN or OUT
    body            text        NOT NULL,
    at              timestamptz NOT NULL DEFAULT now()
);

-- One row per customer decision. The id is the Idempotency-Key.
CREATE TABLE decisions (
    id              uuid PRIMARY KEY,
    conversation_id uuid        NOT NULL,
    key_hash        text        NOT NULL,
    awb             text        NOT NULL,
    body            text        NOT NULL,   -- exact request, replayed byte for byte
    status          text        NOT NULL,   -- PENDING, UNKNOWN, SUCCEEDED, FAILED
    created_at      timestamptz NOT NULL DEFAULT now(),
    updated_at      timestamptz NOT NULL DEFAULT now()
);

-- At most one unfinished write per shipment, so an old retry can never overwrite a newer choice.
CREATE UNIQUE INDEX one_unsettled_decision ON decisions (key_hash, awb)
    WHERE status IN ('PENDING', 'UNKNOWN');

-- Per-shipment timeline.
CREATE TABLE events (
    id       bigserial PRIMARY KEY,
    key_hash text        NOT NULL,
    awb      text        NOT NULL,
    type     text        NOT NULL,
    detail   text        NOT NULL,
    at       timestamptz NOT NULL DEFAULT now()
);
