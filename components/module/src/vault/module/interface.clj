;; This brick's interface. Each var forwards to the brick's own code.
(ns vault.module.interface
  (:require [vault.module.core :as core]))

(defn install!
  "Installs `declared`, or clears the modules when nil."
  [declared]
  (core/install! declared))

(def modules core/modules)

(defn nav-entries
  "Every installed module's `:nav` rows, in the order the modules are listed."
  []
  (core/nav-entries))