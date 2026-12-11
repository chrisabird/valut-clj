(ns vault.scryfall.interface
  "This brick's interface. Each var forwards to the brick's own code."
  (:require [vault.scryfall.components.import :as import]))

(def bulk-source import/bulk-source)

(def stream-cards import/stream-cards)

(def import-sets! import/import-sets!)

(def import-cards! import/import-cards!)

(def refresh! import/refresh!)