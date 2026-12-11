(ns vault.db.migrate
  "Standalone CLI entry point for running database migrations.
   Usage: clojure -M:migrate"
  (:require [com.stuartsierra.component :as component]
            [vault.config.interface :as config]
            [vault.db.migrator :as migrator]))

(defn migration-system []
  (let [config (config/load-config)]
    (component/system-map
     :config   config
     :migrator (component/using (migrator/new-migrator)
                                {:config :config}))))

(defn -main [& _args]
  (println "Starting database migrations...")
  (let [system (component/start (migration-system))]
    (component/stop system)
    (println "Migrations completed successfully.")
    (System/exit 0)))