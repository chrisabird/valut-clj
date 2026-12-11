(ns vault.config.core
  "Reads the config. `load-config` reads config.edn from the classpath,
   resolving `#env` and `#or` through aero, so every environment keeps one
   file and overrides come from variables."
  (:require [aero.core :as aero]
            [clojure.java.io :as io]))

(defn production?
  "Truthy in a production environment. `:env` is a label the deployment writes."
  [config]
  (#{"prod" "production"} (some-> (:env config) name)))

(defn load-config
  "Load config.edn from the classpath, resolving #env and #or tags via aero."
  []
  (aero/read-config (io/resource "config.edn")))