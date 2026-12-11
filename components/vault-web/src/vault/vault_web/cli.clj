(ns vault.vault-web.cli
  "The import CLI: `clojure -M:import`, run from projects/web.

   clojure -M:import                  full import: sets, cards, prices, indexes
   clojure -M:import --prices-only    refresh Cardmarket prices only
   clojure -M:import --skip-sets      full import without refreshing the sets

   Mirrors the original's `python -m vault.scryfall` (mise tasks import and
   prices). The import used to live in its own project; the web service
   already carries the pipeline (`vault.vault-web.updater` calls the same
   `vault.scryfall.interface/refresh!`), so the CLI moved here and the app is
   one deployable. It opens one SQLite connection to the configured database
   with the same pragmas the app's connections carry, hands it to
   `vault.scryfall.interface/refresh!`, and exits."
  (:require [next.jdbc :as jdbc]
            [vault.config.interface :as config]
            [vault.db.components.db :as db-components]
            [vault.scryfall.interface :as scryfall]))

(defn -main
  [& args]
  (let [jdbc-url (get-in (config/load-config) [:db :jdbc-url])
        ;; sqlite-jdbc silently opens an in-memory database when the URL's
        ;; parent directory does not exist; create it so the import lands.
        _        (db-components/ensure-parent-dir! jdbc-url)
        conn     (jdbc/get-connection jdbc-url)]
    (try
      ;; Each pragma is its own statement; execute! takes one SQL string per
      ;; call, not a vector of statements.
      (doseq [pragma vault.db.components.db/sqlite-pragmas]
        (jdbc/execute! conn [pragma]))
      (scryfall/refresh!
        {:ds               conn
         :prices-only?     (boolean (some #{"--prices-only"} args))
         :skip-sets?       (boolean (some #{"--skip-sets"} args))})
      (finally (.close conn)))))