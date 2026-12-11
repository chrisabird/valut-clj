;; This brick's interface. Each var forwards to the brick's own code.
(ns vault.config.interface
  (:require [vault.config.core :as core]))

(defn production?
  "Truthy in a production environment. `:env` is a label the deployment writes."
  [config]
  (core/production? config))

(defn load-config
  "Load config.edn from the classpath, resolving #env and #or tags via aero."
  []
  (core/load-config))