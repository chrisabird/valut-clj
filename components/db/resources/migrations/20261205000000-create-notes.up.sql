-- The notes table: the skeleton's one example record, in SQLite.
-- The id is a UUID minted by the application (java.util.UUID/randomUUID);
-- SQLite has no gen_random_uuid(), so the insert supplies it.
--
-- The separator line below (two dashes and two semicolons on its own) is
-- what tells Migratus where the first statement ends: without it the whole
-- file is one chunk, sqlite-jdbc runs only the first statement, and the
-- CREATE INDEX is silently skipped. Added after the migration had already
-- shipped without one; databases that applied it already keep a notes table
-- with no index and are left alone - no compensation migration.
CREATE TABLE notes
(
    id         TEXT NOT NULL PRIMARY KEY,
    title      TEXT NOT NULL,
    body       TEXT,
    status     TEXT NOT NULL DEFAULT 'draft',
    metadata   TEXT NOT NULL DEFAULT '{}',
    created_at TEXT NOT NULL DEFAULT (datetime('now')),
    updated_at TEXT NOT NULL DEFAULT (datetime('now'))
);
--;;

CREATE INDEX notes_created_at_idx ON notes (created_at DESC);