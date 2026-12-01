-- Prices are no longer projected locally: placement asks odds-service for the current price
-- (see PriceSource and "Bug 3" in docs/HOW_IT_WORKS.md). V1 stays untouched, as Flyway requires;
-- schema changes always go forward in a new migration.
DROP TABLE selection_price;
