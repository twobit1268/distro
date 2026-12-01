CREATE TABLE bet (
    id              UUID          PRIMARY KEY,           -- = client Idempotency-Key
    user_id         VARCHAR(64)   NOT NULL,
    market_id       VARCHAR(40)   NOT NULL,
    selection_id    VARCHAR(40)   NOT NULL,
    stake           NUMERIC(12, 2) NOT NULL CHECK (stake > 0),
    requested_price NUMERIC(8, 2) NOT NULL,
    price           NUMERIC(8, 2) NOT NULL CHECK (price >= 1.01),
    status          VARCHAR(20)   NOT NULL CHECK (status IN ('PENDING', 'ACCEPTED', 'REJECTED', 'WON', 'LOST')),
    reject_reason   VARCHAR(200),
    payout          NUMERIC(14, 2),
    created_at      TIMESTAMPTZ   NOT NULL,
    updated_at      TIMESTAMPTZ   NOT NULL
);
CREATE INDEX bet_user_created_idx ON bet (user_id, created_at DESC);
CREATE INDEX bet_market_status_idx ON bet (market_id, status);

-- Local projection of odds-service data, fed by odds.changed / market.settled.
CREATE TABLE selection_price (
    selection_id VARCHAR(40)   PRIMARY KEY,
    market_id    VARCHAR(40)   NOT NULL,
    price        NUMERIC(8, 2) NOT NULL,
    version      BIGINT        NOT NULL,
    updated_at   TIMESTAMPTZ   NOT NULL DEFAULT now()
);

CREATE TABLE market_state (
    market_id            VARCHAR(40) PRIMARY KEY,
    status               VARCHAR(20) NOT NULL,
    winning_selection_id VARCHAR(40)
);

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
