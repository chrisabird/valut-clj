(ns vault.notes-web.interface
  "This brick's interface. `module` is the declaration the system installs;
   the `db` fns are the notes read and write, for a base that queries them
   itself. Each forwards to the brick's own code."
  (:require [vault.notes-web.db.notes :as notes]
            [vault.notes-web.module :as mod]))

(def module
  "The notes module declaration, checked against `vault.module.core/Module`."
  mod/module)

(def list-notes notes/list-notes)

(def find-note notes/find-note)

(def create-note! notes/create-note!)

(def update-note! notes/update-note!)

(def delete-note! notes/delete-note!)