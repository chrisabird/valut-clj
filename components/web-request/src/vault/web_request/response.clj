(ns vault.web-request.response
  "The responses every screen answers with: a redirect that carries what the
   save did, read back as a toast; a refusal as a toast; and the session's
   reads."
  (:require [clojure.string :as str]
            [ring.util.response :as resp]
            [vault.web-request.params :as params]
            [vault.web-request.render :as render]
            [vault.web_ui.interface :as views]))

(defn saved-redirect
  "A redirect to `path` that tells the page there what the save did.
   `outcome` is what it did, such as `:saved` or `:created`. A page reads it
   back with `saved-toast`."
  [path outcome]
  (resp/redirect (str path "?saved=" (name outcome))))

(def saved-outcomes
  "What `?saved=` may say, and the verb each one reads as. `saved-redirect`
   writes these names and `saved-toast` reads them back, so an outcome has to
   be added here to be sayable. The parameter selects from this map and is
   never rendered: an outcome that is not in it shows nothing, so a stale or
   crafted URL cannot put words on the page.

   `:refused` and `:not-saved` are the holding saves': the no-JS path of the
   tick lists reports a save the database refused the same way the rest of the
   app reports one it completed."
  {:saved      "saved."
   :created    "created."
   :updated    "updated."
   :archived   "archived."
   :deleted    "deleted."
   :refused    "not saved."
   :not-saved  "not saved."})

(defn saved-toast
  "The toast for `request`'s `?saved=`. With `noun`, the noun and what the save
   did, such as *Note created.* It never renders the parameter's text."
  ([request] (saved-toast request nil))
  ([request noun]
   (let [outcome (params/trimmed (:query-params request) "saved")
         verb    (when outcome (get saved-outcomes (keyword outcome)))]
     (when verb
       (str (if noun
              (str noun " " verb)
              (str (str/capitalize (name outcome)) " " verb)))))))

(defn refused-toast
  "A refused row action: a 200 that swaps nothing into the row, with `message`
   in an error toast.

   The toast carries `hx-swap-oob`, so htmx writes it into the page's
   `#toast-slot` wherever it is; the body is empty, because there is nothing
   for the row to swap in its place."
  [message]
  (render/html (render/render (views/toast :error message))))

(defn session-user
  "The user in the session of `request`, for a page's header."
  [request]
  (get-in request [:session :user]))