CREATE TABLE market (
    id                   VARCHAR(40)  PRIMARY KEY,
    name                 VARCHAR(200) NOT NULL,
    sport                VARCHAR(40)  NOT NULL,
    starts_at            TIMESTAMPTZ  NOT NULL,
    status               VARCHAR(20)  NOT NULL DEFAULT 'OPEN' CHECK (status IN ('OPEN', 'SETTLED')),
    winning_selection_id VARCHAR(40)
);

CREATE TABLE selection (
    id            VARCHAR(40)   PRIMARY KEY,
    market_id     VARCHAR(40)   NOT NULL REFERENCES market (id),
    name          VARCHAR(200)  NOT NULL,
    price         NUMERIC(8, 2) NOT NULL CHECK (price >= 1.01),
    version       BIGINT        NOT NULL DEFAULT 1,
    display_order INT           NOT NULL DEFAULT 0
);
CREATE INDEX selection_market_idx ON selection (market_id);

-- Transactional outbox (see platform-common OutboxWriter / OutboxRelay).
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

-- Idempotent-consumer table. odds-service consumes nothing today; kept so every service has the
-- same messaging tables and platform-common needs no special cases.
CREATE TABLE processed_event (
    event_id     UUID         NOT NULL,
    consumer     VARCHAR(100) NOT NULL,
    processed_at TIMESTAMPTZ  NOT NULL DEFAULT now(),
    PRIMARY KEY (event_id, consumer)
);
