-- Fictional fixtures. Team names are invented; no real leagues, clubs or players.
INSERT INTO market (id, name, sport, starts_at) VALUES
    ('m-1001', 'Harbor City FC vs Ironvale United', 'Football',   now() + interval '2 hours'),
    ('m-1002', 'Northgate Rovers vs Redmoor Athletic', 'Football', now() + interval '3 hours'),
    ('m-2001', 'Summit Hawks vs Canyon Coyotes', 'Basketball',     now() + interval '4 hours'),
    ('m-2002', 'Lakeside Lynx vs Prairie Bison', 'Basketball',     now() + interval '5 hours'),
    ('m-3001', 'A. Marlow vs J. Okafor', 'Tennis',                 now() + interval '6 hours'),
    ('m-3002', 'R. Castell vs T. Lindqvist', 'Tennis',             now() + interval '7 hours');

INSERT INTO selection (id, market_id, name, price, display_order) VALUES
    ('s-1001-home', 'm-1001', 'Harbor City FC',    2.10, 1),
    ('s-1001-draw', 'm-1001', 'Draw',              3.40, 2),
    ('s-1001-away', 'm-1001', 'Ironvale United',   3.60, 3),
    ('s-1002-home', 'm-1002', 'Northgate Rovers',  1.85, 1),
    ('s-1002-draw', 'm-1002', 'Draw',              3.60, 2),
    ('s-1002-away', 'm-1002', 'Redmoor Athletic',  4.20, 3),
    ('s-2001-home', 'm-2001', 'Summit Hawks',      1.65, 1),
    ('s-2001-away', 'm-2001', 'Canyon Coyotes',    2.30, 2),
    ('s-2002-home', 'm-2002', 'Lakeside Lynx',     1.95, 1),
    ('s-2002-away', 'm-2002', 'Prairie Bison',     1.90, 2),
    ('s-3001-p1',   'm-3001', 'A. Marlow',         1.50, 1),
    ('s-3001-p2',   'm-3001', 'J. Okafor',         2.60, 2),
    ('s-3002-p1',   'm-3002', 'R. Castell',        2.05, 1),
    ('s-3002-p2',   'm-3002', 'T. Lindqvist',      1.80, 2);

-- Seed prices go through the same pipe as live changes: one odds.changed per selection, written to
-- the outbox. bet-service builds its price projection purely from this topic, so without these
-- rows it would know nothing about prices that never moved.
WITH seeded AS (
    SELECT gen_random_uuid() AS event_id, s.* FROM selection s
)
INSERT INTO outbox_event (event_id, topic, message_key, payload)
SELECT event_id,
       'odds.changed',
       market_id,
       json_build_object(
           'eventId', event_id,
           'occurredAt', to_char(now() AT TIME ZONE 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS"Z"'),
           'marketId', market_id,
           'selectionId', id,
           'previousPrice', NULL,
           'price', price,
           'version', version
       )::text
FROM seeded;
