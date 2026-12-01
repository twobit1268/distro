CREATE TABLE account (
    user_id    VARCHAR(64)    PRIMARY KEY,
    balance    NUMERIC(14, 2) NOT NULL,
    currency   VARCHAR(8)     NOT NULL DEFAULT 'FUN',   -- play money only
    created_at TIMESTAMPTZ    NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ    NOT NULL DEFAULT now(),
    -- Defence in depth: even a logic bug cannot drive a balance negative.
    CONSTRAINT balance_not_negative CHECK (balance >= 0)
);

-- Append-only ledger. The balance column is a cached sum of these rows; the ledger is the truth.
CREATE TABLE ledger_entry (
    id            BIGSERIAL      PRIMARY KEY,
    user_id       VARCHAR(64)    NOT NULL REFERENCES account (user_id),
    entry_type    VARCHAR(20)    NOT NULL CHECK (entry_type IN ('INITIAL_GRANT', 'STAKE', 'PAYOUT')),
    amount        NUMERIC(14, 2) NOT NULL,
    reference_id  VARCHAR(80)    NOT NULL,
    balance_after NUMERIC(14, 2) NOT NULL,
    created_at    TIMESTAMPTZ    NOT NULL DEFAULT now(),
    -- One stake and at most one payout per bet, ever. This is what makes retries safe.
    CONSTRAINT ledger_once_per_reference UNIQUE (reference_id, entry_type)
);
CREATE INDEX ledger_user_idx ON ledger_entry (user_id, id DESC);

CREATE TABLE outbox_event (
    id           BIGSERIAL    PRIMARY KEY,
    event_id     UUID         NOT NULL UNIQUE,
    topic        VARCHAR(100) NOT NULL,
    message_key  VARCHAR(100) NOT NULL,
    payload      TEXT         NOT NULL,
    created_at   TIMESTAMPTZ  NOT NULL DEFAULT now(),
    published_at TIMESTAMPTZ
);
CREATE INDEX outbox_unpublished_idx ON outbox_event (id) WHERE published_at IS NULL;

CREATE TABLE processed_event (
    event_id     UUID         NOT NULL,
    consumer     VARCHAR(100) NOT NULL,
    processed_at TIMESTAMPTZ  NOT NULL DEFAULT now(),
    PRIMARY KEY (event_id, consumer)
);
