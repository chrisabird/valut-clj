(ns vault.module.core
  "The installed modules. A module is a brick that declares a map this
   namespace checks, and the system installs the listed modules at start.
   Shared code reaches a module only through these lookups.

   A module's declaration is a map of:

     :key      the module's own keyword, e.g. :notes
     :name     the word the shell shows, e.g. \"Notes\"
     :nav      the sidebar rows it adds, a vector of {:label :href :icon}
     :routes   `(fn [config] ...)` answering reitit route data

   This namespace requires no module."
  (:require [malli.core :as m]
            [malli.error :as me]))

(def Module
  "The closed map a module declares."
  [:map {:closed true}
   [:key      :keyword]
   [:name     string?]
   [:nav      [:vector [:map {:closed true}
                        [:label string?]
                        [:href  string?]
                        [:icon  {:optional true} keyword?]]]]
   [:routes   fn?]])

(defonce installed (atom nil))

(defn- check!
  "Throws unless `module` matches `Module`, naming the module and what differs."
  [module]
  (when-let [explanation (m/explain Module module)]
    (throw (ex-info (str "The module " (pr-str (:key module))
                         " declares itself in a shape the platform does not accept")
                    {:type   :modules/invalid-module
                     :module (:key module)
                     :errors (me/humanize explanation)}))))

(defn install!
  "Installs `declared`, a sequence of module declarations, or clears them when
   nil. Returns the modules it replaced."
  [declared]
  (run! check! declared)
  (first (reset-vals! installed declared)))

(defn modules
  "The installed modules, or nil."
  []
  @installed)

(defn nav-entries
  "Every installed module's `:nav` rows, in the order the modules are listed."
  []
  (mapcat :nav (or @installed [])))