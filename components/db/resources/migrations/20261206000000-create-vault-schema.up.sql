-- The vault schema: the six tables ported from the original project's
-- db.py SCHEMA, in SQLite. Card ids are Scryfall printing UUIDs as TEXT,
-- timestamps are SQLite's datetime('now'), at second resolution. Foreign
-- keys are enforced per connection (PRAGMA foreign_keys = ON, set by the
-- db component and by the tests), which is what makes the REFERENCES and
-- ON DELETE CASCADE clauses below real.
--
-- Migratus splits this file on the separator lines below (a line holding
-- two dashes and two semicolons), one statement per chunk; without them
-- the JDBC driver would run only the first CREATE and drop the rest.

CREATE TABLE cards
(
    id               TEXT PRIMARY KEY, -- Scryfall printing UUID
    name             TEXT NOT NULL,
    set_code         TEXT NOT NULL,
    collector_number TEXT NOT NULL,
    image_url        TEXT,             -- resolved: handles double-faced cards
    image_url_small  TEXT,
    mana_cost        TEXT,
    type_line        TEXT,
    colors           TEXT,             -- normalised WUBRG string, '' = colourless
    rarity           TEXT,
    finishes         TEXT,             -- comma-separated: nonfoil, foil, etched
    price_eur        REAL,             -- Cardmarket, non-foil
    price_eur_foil   REAL,             -- Cardmarket, foil
    released_at      TEXT,
    cardmarket_id    INTEGER
);
--;;

CREATE TABLE sets
(
    code         TEXT PRIMARY KEY,
    name         TEXT NOT NULL,
    released_at  TEXT,
    card_count   INTEGER,              -- official size, from Scryfall's /sets
    set_type     TEXT,
    icon_svg_uri TEXT
);
--;;

-- One row per printing owned, holding four independent counts. Quantities
-- rather than booleans: owning 4 Lightning Bolt with 1 in a deck and 3 in a
-- binder is normal, and a card can sit in more than one of the four buckets.
CREATE TABLE holdings
(
    card_id         TEXT PRIMARY KEY REFERENCES cards (id),
    collection      INTEGER NOT NULL DEFAULT 0,
    collection_foil INTEGER NOT NULL DEFAULT 0,
    playable        INTEGER NOT NULL DEFAULT 0,
    playable_foil   INTEGER NOT NULL DEFAULT 0,
    -- Cardmarket's grade for each collection copy, NULL until it is given one.
    -- Plain TEXT, validated in application code (the C14 vocabulary): the
    -- original keeps the rule in one place for the same reason.
    condition       TEXT,
    condition_foil  TEXT,
    notes           TEXT,
    updated_at      TEXT NOT NULL DEFAULT (datetime('now')),
    CHECK (collection >= 0 AND collection_foil >= 0
           AND playable >= 0 AND playable_foil >= 0)
);
--;;

CREATE TABLE meta
(
    key   TEXT PRIMARY KEY,
    value TEXT
);
--;;

-- A deck is a named list of printings drawn from the playable copies. Deck
-- membership does NOT decrement holdings: `playable` says how many copies exist
-- to sleeve, a deck says where they went, and the two are reconciled by
-- comparing them rather than by bookkeeping. Spending the count on insert would
-- mean a deleted deck silently loses cards, and would make brewing a list you
-- cannot yet build impossible.
CREATE TABLE decks
(
    id         INTEGER PRIMARY KEY,
    name       TEXT NOT NULL,
    notes      TEXT,
    created_at TEXT NOT NULL DEFAULT (datetime('now')),
    updated_at TEXT NOT NULL DEFAULT (datetime('now'))
);
--;;

-- One row per printing per section, carrying a quantity: four copies of a card
-- are one row, the same way holdings count copies rather than listing them.
-- Mainboard and sideboard are separate rows for the same printing, because a
-- card is routinely in both and the two counts have to stay distinguishable.
CREATE TABLE deck_cards
(
    deck_id  INTEGER NOT NULL REFERENCES decks (id) ON DELETE CASCADE,
    card_id  TEXT    NOT NULL REFERENCES cards (id),
    section  TEXT    NOT NULL DEFAULT 'main',
    quantity INTEGER NOT NULL DEFAULT 1,
    PRIMARY KEY (deck_id, card_id, section),
    CHECK (quantity > 0),
    CHECK (section IN ('main', 'side'))
);
--;;

-- Unlike the four card indexes (created by vault.db.vault/create-indexes!
-- after a bulk import, which is dramatically slower with them in place), this
-- one lives in the schema: the deck tables are tiny, so it costs nothing to
-- create up front, and the over-allocation check looks up every deck holding
-- one printing on every deck page.
CREATE INDEX idx_deck_cards_card ON deck_cards (card_id);