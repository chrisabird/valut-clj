(ns vault.page-shell.interface
  "Every page-shell var other bricks may use, through one door: the page, the
   not-found page, and the build id the static links carry."
  (:require [vault.page-shell.core :as core]))

(defn not-found-page
  "The whole page for a record or an address Vault cannot find: the shell,
   `breadcrumbs` and an `empty-state` in a card. `title` names the page."
  [{:keys [user active-path title description back]}]
  (core/not-found-page {:user        user
                        :active-path active-path
                        :title       title
                        :description description
                        :back        back}))

(defn page
  "Base HTML layout: the shell, the sidebar, and the screen's `content`.
   Opts: `:title`, `:user`, `:active-path`, `:toast`."
  [opts & content]
  (apply core/page opts content))

(defn with-build-id
  "Calls `f` with no arguments, with `*build-id*` bound to `build-id`."
  [build-id f]
  (core/with-build-id build-id f))