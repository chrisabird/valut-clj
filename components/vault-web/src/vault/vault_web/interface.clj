(ns vault.vault-web.interface
  "This brick's interface. `module` is the declaration the system installs;
   the rest are the handlers a base could mount itself. Each forwards to the
   brick's own code."
  (:require [vault.vault-web.handlers.decks :as decks]
            [vault.vault-web.handlers.holding :as holding]
            [vault.vault-web.handlers.misc :as misc]
            [vault.vault-web.handlers.screens :as screens]
            [vault.vault-web.module :as mod]
            [vault.vault-web.updater :as updater]))

(def module
  "The vault module declaration, checked against `vault.module.core/Module`."
  mod/module)

;; The read screens.
(def index-handler screens/index-handler)
(def sets-handler screens/sets-handler)
(def set-handler screens/set-handler)
(def wants-handler screens/wants-handler)
(def search-handler screens/search-handler)
(def card-handler screens/card-handler)

;; The two holding saves.
(def holding-form-handler holding/form-handler)
(def holding-api-handler holding/api-handler)

;; The deck screens and their mutations.
(def decks-handler decks/decks-handler)
(def create-deck-handler decks/create-handler)
(def deck-handler decks/deck-handler)
(def update-deck-handler decks/update-handler)
(def delete-deck-handler decks/delete-handler)
(def add-deck-card-handler decks/add-card-handler)
(def edit-deck-card-handler decks/edit-card-handler)

;; The sell screen, the update screen, and the stats screen.
(def sell-handler misc/sell-handler)
(def update-handler misc/update-handler)
(def start-update-handler misc/start-update-handler)
(def stats-handler misc/stats-handler)

;; The one-time legacy migration screen.
(def migrate-legacy-handler misc/migrate-legacy-handler)

;; The background job's state, for a base that shows progress elsewhere.
(def updater-status updater/status)
(def updater-start updater/start)