(ns vault.db.interface
  "Every db var other bricks may use, through one door. `new-database` and
   `new-migrator` build the components; `migrate!` runs the migrations on a
   connection you hold; `db` reads the datasource out of a running system;
   `get-meta` reads the meta table's freshness timestamps."
  (:require [vault.db.components.db :as db-components]
            [vault.db.migrator :as migrator]
            [vault.db.vault :as vault]))

(def new-database db-components/new-database)

(def new-migrator migrator/new-migrator)

(defn get-meta
  "One value from the meta table - the freshness timestamps the update page
   reads - or `default` when the key is absent. The door the update screen
   reaches the meta table through, so it does not require inside the brick."
  [ds key & [default]]
  (vault/get-meta ds key default))

(defn migrate!
  "Applies every pending migration to `conn`. Idempotent."
  [conn]
  (migrator/migrate! conn))

(defn db
  "The datasource of a running `:db` component."
  [system]
  (:datasource (:db system)))