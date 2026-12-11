(ns vault.notes-web.module
  "The notes module: what `vault.web.system` installs and what the router
   lists. Its `:routes` is a function of the `db` datasource answering reitit
   route data; its `:nav` is the sidebar row it adds. The shape is checked
   against `vault.module.core/Module` when the system installs it."
  (:require [vault.notes-web.handlers.notes :as handlers]))

(def module
  {:key    :notes
   :name   "Notes"
   :nav    [{:label "Notes" :href "/app/notes"}]
   :routes (fn [db]
             [["/app/notes"
               {:get  (handlers/list-handler db)
                :post (handlers/create-handler db)}]

              ["/app/notes/new"
               {:get (handlers/new-handler db)}]

              ;; One path per record: the edit form on GET, the write on POST.
              ["/app/note/:id"
               {:get  (handlers/edit-handler db)
                :post (handlers/update-handler db)}]])})