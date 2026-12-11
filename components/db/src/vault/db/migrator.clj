(ns vault.db.migrator
  "Applies migrations. `migrate!` takes a connection and runs Migratus on it;
   the `Migrator` component opens its own connection from the config's `:db`
   and calls it, so a fresh database needs no separate migrate step before the
   tests or the app can start.

   The migration files live in this brick's `resources/migrations`, and
   Migratus records what it has run in `schema_migrations`."
  (:require [com.stuartsierra.component :as component]
            [migratus.core :as migratus]
            [next.jdbc :as jdbc]
            [vault.db.components.db :as db-components]))

(def ^:private migration-dir
  "The classpath directory the migration files live in."
  "migrations")

(defn- migratus-config
  "The Migratus config for `conn`. `:managed-connection? true` lets Migratus
   borrow the connection without closing one it does not own."
  [conn]
  ;; `:command-separator ";"` makes Migratus split each file on `;` and
  ;; drop blank chunks, instead of its `--;;` convention. The convention is
  ;; fragile here: Migratus 1.6.7 strips `--` comments but keeps the
  ;; newlines they sat on, and a chunk of nothing but newlines is not
  ;; `empty?` to it - sqlite-jdbc 3.54 then finalizes the batch statement
  ;; mid-run and every migration after that file fails. Splitting on `;`
  ;; makes the comment chunk blank and dropped, and a `--;;` line inside a
  ;; file splits harmlessly at its `;`.
  {:store             :database
   :migration-dir     migration-dir
   :command-separator ";"
   :db                {:connection conn :managed-connection? true}})

(defn migrate!
  "Applies every pending migration to `conn`. Idempotent: a database with
   nothing pending is a no-op."
  [conn]
  (migratus/migrate (migratus-config conn)))

(defrecord Migrator [config datasource]
  component/Lifecycle

  (start [this]
    (if datasource
      this
      (let [{:keys [jdbc-url]} (:db config)
            ;; sqlite-jdbc silently opens an in-memory database when the URL's
            ;; parent directory does not exist - the migration would then run
            ;; on nothing and vanish. Make the directory first.
            _ (db-components/ensure-parent-dir! jdbc-url)
            conn (jdbc/get-connection jdbc-url)]
        (migrate! conn)
        (assoc this :datasource conn))))

  (stop [this]
    (when datasource
      (.close datasource))
    (assoc this :datasource nil)))

(defn new-migrator
  "The `:migrator` component. It takes `{:config :config}` and migrates the
   database of `(:db config)` on start."
  []
  (map->Migrator {}))