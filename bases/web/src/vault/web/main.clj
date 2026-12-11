(ns vault.web.main
  "The web service's entry point: `clojure -M -m vault.web.main`, and what a
   container runs.

   The system starts, a shutdown hook stops it, and the thread parks. The hook
   matters more than it looks: without it a SIGTERM kills the JVM mid-request
   and the database pool is never closed."
  (:gen-class)
  (:require [com.stuartsierra.component :as component]
            [vault.web.system :as system]))

(defn -main
  "Starts the web system and blocks until the process is asked to stop."
  [& _args]
  (let [system  (component/start (system/new-system))
        stopping (volatile! false)]
    (.addShutdownHook (Runtime/getRuntime)
                      (doto (Thread.
                              ^Runnable
                              (fn []
                                (when (compare-and-set! stopping false true)
                                  (println "Vault web stopping...")
                                  (component/stop system))))
                        (.setName "vault-web-shutdown")))
    (println "Vault web is up. Press Ctrl-C to stop.")
    ;; Park this thread. Nothing else keeps the JVM alive once Jetty's acceptor
    ;; threads are daemon, and a JVM that exits takes the pool with it.
    @(promise)))