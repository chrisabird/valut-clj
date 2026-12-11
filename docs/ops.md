# Operations: config, dev loop, and the CLI

## Environment mapping (I2)

vault-clj keeps the original's single-config-file model: everything comes from
`components/config/resources/config.edn`, and every value is overridable from
the environment through aero's `#env` tag. The original vault's variables map
onto these names:

| Original (Python)        | vault-clj               | What it configures                          |
|--------------------------|-------------------------|---------------------------------------------|
| `VAULT_DB`               | `DB_URL`                | The database file (a `jdbc:sqlite:` URL)    |
| *(none - SQLite default)*| `TEST_DB_URL`           | The test database; never the dev one        |
| `VAULT_SECRET_KEY`       | `SESSION_SECRET`        | Session cookie secret (vault-clj has login) |
| `VAULT_DEBUG`            | *(removed - see below)* | Flask debugger; not ported (Do NOT #6)      |
| `VAULT_HOST`             | *(none - loopback)*     | The Jetty server binds `0.0.0.0` by default |
| `VAULT_PORT`             | `WEB_PORT`              | The HTTP port; default 8080                 |
| *(none)*                 | `SESSION_MAX_AGE`       | Session lifetime in seconds (default 8h)    |
| *(none)*                 | `SESSION_SECURE`        | Secure-cookie flag for HTTPS deployments    |
| *(none)*                 | `BUILD_ID`              | Version tag on static asset URLs            |
| *(none)*                 | `DB_POOL_SIZE`          | HikariCP pool size (default 5)              |

`VAULT_DEBUG`'s equivalent does not exist and will not: Flask's debugger is
arbitrary code execution behind a flag (Do NOT migrate #6). vault-clj's dev
loop is the nREPL + `vault-reset!` workflow below, which is the sanctioned
way to run code while developing.

Defaults live in `config.edn`; production overrides are environment variables,
so one image runs everywhere.

## Dev entry point (I3)

`mise run dev` is the whole edit loop in one terminal: web UI on 8080, an
nREPL on 7001, the CSS rebuilt on save, and `(reset)` called for you via
watchexec. `mise run dev:web` runs the web UI alone on the same ports.

The reset path is `user/vault-reset!` (`projects/web/dev/user.clj`), which is
`reloaded.repl/reset`: it stops the system, reloads changed namespaces, and
starts a fresh `vault.web.system/new-system`. That rebuilds **all three**
pieces - config (read fresh from `config.edn`/env), the database pool (a new
HikariCP over the configured `DB_URL`), and the web server - so a config or
component change is live after a save, no JVM restart. Verified against the
component graph: `new-system` takes `config` as its first input and both
`:db` and `:http-server` are `component/using` it, so a reset re-reads config
by construction.

`user/migrate!` applies pending migrations by hand; `mise run dev` runs
`mise run migrate` before the JVM starts, so the app never runs behind a
schema it has not seen.

## CLI entry points

Run from `projects/web`:

| Command                                    | What it does                                  | mise task          |
|--------------------------------------------|-----------------------------------------------|--------------------|
| `clojure -M:migrate`                       | Apply pending migrations, exit                | `mise run migrate` |
| `clojure -M:stats`                         | Database size, counts, timestamps (I1)        | `mise run stats`   |
| `clojure -M:migrate-vault --check <db>`    | Report legacy compatibility, write nothing    | `mise run db:check-legacy` (escape hatch) |
| `clojure -M:migrate-vault <old> <new>`     | Copy a legacy vault.db into a migrated target | `mise run db:migrate-legacy` (escape hatch) |
| `clojure -M -m vault.web.main`             | Run the web service                           | `mise run dev`     |
| `clojure -M:import`                        | Full Scryfall import                          | `mise run import`  |
| `clojure -M:import --prices-only`          | Refresh prices only                           | `mise run prices`  |

The import CLI (`vault.vault-web.cli`, flags `--prices-only` and
`--skip-sets`) lives in the vault-web brick and runs from this same project;
there is no separate import project.

## Legacy data migration (A7)

The original vault is already SQLite with the same six tables, so migrating a
user's existing `vault.db` is verification + copy, not conversion.

**The primary path is the screen**: sign in and open `/app/migrate-legacy`
(under the same guard as every `/app` screen). The form takes one field -
the path to the legacy `vault.db` - and offers two actions:

- **Check** runs the compatibility verification read-only: the verdict, what
  is missing per table, and every present table's row count. It writes
  nothing.
- **Migrate** copies the rows into the app's own database. It is destructive
  and overwrites the target, so the form makes you tick an explicit
  confirmation first; the POST is refused without it. Every refusal - no
  path, a path that is not a readable file, a missing confirmation, an
  incompatible source - comes back as an inline error on the page, never a
  stack trace.

The target is always the app's own configured database; the form never
accepts one.

The command line remains as an operator escape hatch:

1. `clojure -M:migrate-vault --check /path/to/vault.db` - reports compatibility
   and row counts. Exit code 1 when incompatible; nothing is written.
2. Create the target and migrate it: point `DB_URL` at a fresh file and run
   `clojure -M:migrate`.
3. `clojure -M:migrate-vault /old/vault.db /new/vault.db` - copies every row
   in foreign-key order (cards, sets, decks, holdings, deck_cards, meta)
   inside one transaction, with `INSERT OR REPLACE`, so an interrupted run
   converges on re-run. Columns are matched by name, never position - the old
   database stores holdings' notes before its condition columns and that
   difference is irrelevant.
4. Point `DB_URL` at the target and run the app.

Holdings survive because card ids are Scryfall printing UUIDs, stable across
both versions. What is deliberately NOT copied: the legacy `notes` table (the
old app's per-card notes live there) - it is not part of the six-table schema;
a future importer can read it from the source file if needed.

Verified end to end against the real `/workspace/vault/data/vault.db`
(103,063 cards, 1,047 sets, 1,716 holdings): compatible, and the copy lands
row-for-row.
