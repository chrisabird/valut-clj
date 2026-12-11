(ns vault.vault-web.module
  "The vault module: what `vault.web.system` installs and what the router
   lists. Its `:routes` is a function of the `db` datasource answering reitit
   route data; its `:nav` is the sidebar rows it adds. The shape is checked
   against `vault.module.core/Module` when the system installs it.

   The module is the collection itself, so its nav carries the way in: the
   collection's own tables live on the dashboard, and the rows below lead to
   the screens that are not. A set's or a deck's page sits under its row's
   address, and the shell knows those rows mark themselves on a prefix - a
   module's declaration carries no such flag, so the rule lives with the
   addresses, not here."
  (:require [vault.vault-web.handlers.decks :as decks]
            [vault.vault-web.handlers.holding :as holding]
            [vault.vault-web.handlers.misc :as misc]
            [vault.vault-web.handlers.screens :as screens]))

(def module
  {:key    :vault
   :name   "Vault"
   :nav    [{:label "Collection"    :href "/dashboard"}
            {:label "All Sets"      :href "/app/sets"}
            {:label "Search"        :href "/app/search"}
            {:label "Decks"         :href "/app/decks"}
            {:label "Worth Selling" :href "/app/sell"}
            {:label "Update"        :href "/app/update"}
            {:label "Stats"         :href "/app/stats"}]
   :routes (fn [db]
             [["/app/sets"
               {:get (screens/sets-handler db)}]

              ;; One set's page, and its want list as a file download.
              ["/app/set/:code"
               {:get (screens/set-handler db)}]

              ["/app/set/:code/wants.txt"
               {:get (screens/wants-handler db)}]

              ["/app/search"
               {:get (screens/search-handler db)}]

              ;; One printing's page, and the no-JavaScript holding save.
              ;; The JSON save the tick lists use is a path of its own.
              ["/app/card/:id"
               {:get (screens/card-handler db)}]

              ["/app/card/:id/holding"
               {:post (holding/form-handler db)}]

              ["/app/api/holding"
               {:post (holding/api-handler db)}]

              ;; The sell screen: the one question that crosses every set at
              ;; once, so it has no set in its path.
              ["/app/sell"
               {:get (misc/sell-handler db)}]

              ;; The update screen and its start.
              ["/app/update"
               {:get  (misc/update-handler db)
                :post (misc/start-update-handler db)}]

              ;; The stats screen: the database report, read-only.
              ["/app/stats"
               {:get (misc/stats-handler db)}]

              ;; The one-time legacy migration: the form and its two actions.
              ;; The target is the app's own database, never a form field.
              ["/app/migrate-legacy"
               {:get  (misc/migrate-legacy-handler db)
                :post (misc/migrate-legacy-handler db)}]

              ;; The two deck screens: the list and its create, one deck and
              ;; its mutations.
              ["/app/decks"
               {:get  (decks/decks-handler db)
                :post (decks/create-handler db)}]

              ["/app/deck/:id"
               {:get  (decks/deck-handler db)
                :post (decks/update-handler db)}]

              ["/app/deck/:id/delete"
               {:post (decks/delete-handler db)}]

              ["/app/deck/:id/cards"
               {:post (decks/add-card-handler db)}]

              ["/app/deck/:id/cards/:id2"
               {:post (decks/edit-card-handler db)}]])})