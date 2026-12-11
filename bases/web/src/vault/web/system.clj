(ns vault.web.system
  "The web system: the config, the installed modules, the database pool and
   the HTTP server. `new-system` builds it; the dev REPL and `-main` both
   start it through `com.stuartsierra.component`.

   The modules are installed into `vault.module` before the system map is
   built, because the router and the page shell read them from there at
   request time. `manifest` is the list a build serves."
  (:require [com.stuartsierra.component :as component]
            [vault.config.interface :as config]
            [vault.db.interface :as db]
            [vault.http.interface :as http]
            [vault.module.interface :as module]
            [vault.notes-web.interface :as notes-web]
            [vault.vault-web.interface :as vault-web]
            [vault.web.router :as router]))

(def manifest
  "Each module this build serves. The router lists each one's routes, and the
   page shell lists each one's nav rows. The vault module is the collection
   itself; the notes module hangs off it, as the original's screens did."
  [vault-web/module notes-web/module])

(defn new-system
  "The web system from `config`, with the modules of `manifest` installed.
   With no config, `vault.config.interface/load-config` reads it."
  ([]
   (new-system (config/load-config)))
  ([config]
   (module/install! manifest)
   (component/system-map
    :config      config
    ;; The migrator runs before the HTTP server binds: it opens its own
    ;; connection, creates the parent directory when it is missing, and
    ;; applies every pending migration, so a first-run container serves a
    ;; migrated database with no separate `clojure -M:migrate` step.
    :migrator    (component/using (db/new-migrator)
                                  {:config :config})
    :db          (component/using (db/new-database)
                                  {:config :config})
    :http-server (component/using (http/new-http-server router/handler)
                                  {:config   :config
                                   :db       :db
                                   :migrator :migrator}))))