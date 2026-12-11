(ns user
  "The dev REPL. Start it with `mise run dev` (a watcher calls `reset!` on save)
   or `mise run dev:web` and connect to port 7001.

   `(go)` starts the system, `(stop)` stops it, and `(reset)` does both with
   the namespaces you have changed reloaded between - the whole edit loop.

   `vault-reset!` is the same thing under a name the watcher can call over
   nREPL. It ignores the port argument it is given: the watcher already
   connected to the REPL it means to talk to, so there is nothing here to
   connect to. It is not called `reset!`, because that name is
   `clojure.core/reset!` and shadowing it in a namespace that also reloads
   code is a bad time."
  (:require [next.jdbc :as jdbc]
            [reloaded.repl :as repl]
            [vault.config.interface :as config]
            [vault.db.components.db :as db-components]
            [vault.db.interface :as db]
            [vault.web.system :as web-system]))

(repl/set-init! #(web-system/new-system))

(defn migrate!
  "Applies every pending migration to the dev database, on its own connection.
   `mise run dev` runs it before the JVM starts; this is for by hand."
  []
  (let [cfg     (config/load-config)
        jdbc-url (get-in cfg [:db :jdbc-url])
        ;; sqlite-jdbc silently opens an in-memory database when the URL's
        ;; parent directory does not exist; create it so the migration lands.
        _       (db-components/ensure-parent-dir! jdbc-url)
        conn    (jdbc/get-connection jdbc-url)]
    (try
      (db/migrate! conn)
      (finally (.close conn)))))

(defn vault-reset!
  "Reloads the changed namespaces and restarts the system. Called over the
   nREPL port by `mise run dev`'s watcher; safe to call by hand too.

   `port` is accepted and ignored - the caller has already connected to the
   REPL it means to talk to."
  ([] (repl/reset))
  ([_port] (repl/reset)))