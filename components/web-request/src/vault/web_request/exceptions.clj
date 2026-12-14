(ns vault.web-request.exceptions
  "The error page and the alert fragment `vault.http`'s exception middleware
   answers with. A page request gets a full page: an `empty-state` in the
   shell when signed in, in a centred card when not. An htmx request gets an
   alert fragment."
  (:require [vault.page-shell.interface :as page-shell]
            [vault.web-request.render :as render]
            [vault.web_ui.interface :as views]))

(defn- title-for-status [status]
  (case status
    400 "Vault did not accept that request"
    401 "Unauthorized"
    403 "Forbidden"
    404 "Vault cannot find this page"
    409 "Conflict"
    422 "Vault did not accept that request"
    503 "Vault is not available"
    "Vault could not show this page"))

(defn- public-message [status message]
  (if (>= status 500)
    "Vault could not finish that request. Try again in a few minutes."
    (or message (title-for-status status))))

(defn- signed-in? [request]
  (some? (get-in request [:session :user])))

(defn error-page
  "A full error page: an `empty-state` in the shell when signed in, in a
   centred card when not. `message` is the thrown one; a status of 500 or
   more never shows it."
  [request status message]
  (let [title    (title-for-status status)
        sentence (public-message status message)]
    (if (signed-in? request)
      (page-shell/page
       {:title       title
        :user        (get-in request [:session :user])
        :active-path (:uri request)}
       (views/empty-state {:title        title
                           :description  sentence
                           :action-label "Go to the dashboard"
                           :action-url   "/dashboard"}))
      (page-shell/page
       {:title title}
       ;; The centred card, drawn by the library, so it carries the same
       ;; classes as every other card. The signed-out card is one bare
       ;; column: no body padding band, which is what `flush?` holds out.
       (views/card {:width :narrow :flush? true}
        (views/card-body {:center? true}
         (views/card-title {} title)
         [:p {:class "text-sm text-base-content/70"} sentence]
         (views/card-actions {:class "mt-2"}
          (views/button {:href "/sign-in" :variant :primary} "Sign in"))))))))

(defn render-error
  "The answer to an error: the alert fragment for htmx, the error page for a
   page request. This is the `render-error` `vault.http.interface/wrap-exceptions`
   takes."
  [request status message]
  (render/render
   (if (render/htmx-request? request)
     (views/alert {:level :error} (public-message status message))
     (error-page request status message))))