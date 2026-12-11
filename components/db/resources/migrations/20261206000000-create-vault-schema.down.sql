-- Everything the vault schema creates, in reverse dependency order. Dropping
-- a table drops its indexes, so the deferred card indexes need no entry.
-- Migratus splits on the separator lines below (two dashes, two semicolons).
DROP TABLE IF EXISTS deck_cards;
--;;
DROP TABLE IF EXISTS holdings;
--;;
DROP TABLE IF EXISTS meta;
--;;
DROP TABLE IF EXISTS decks;
--;;
DROP TABLE IF EXISTS sets;
--;;
DROP TABLE IF EXISTS cards;