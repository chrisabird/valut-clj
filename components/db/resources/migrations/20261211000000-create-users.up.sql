-- The users table: the accounts that may sign in, one row per person.
-- The id is a UUID minted by the application (java.util.UUID/randomUUID),
-- as the notes table's is. The email is stored lower-cased by the query
-- layer and COLLATE NOCASE, so the UNIQUE index refuses a second account
-- for the same address whatever its case. The password column holds a
-- PBKDF2 hash string, never the password itself.
CREATE TABLE users
(
    id            TEXT NOT NULL PRIMARY KEY,
    email         TEXT NOT NULL COLLATE NOCASE UNIQUE,
    name          TEXT NOT NULL,
    password_hash TEXT NOT NULL,
    created_at    TEXT NOT NULL DEFAULT (datetime('now'))
);
