(ns vault.web.handlers.access
  "The sign-in and sign-out pages and handlers. The skeleton's one user is
   `demo@vault.test` / `vault`; a real system reads its users from a table."
  (:require [vault.page-shell.interface :as page-shell]
            [vault.session.interface :as session]
            [vault.web-request.interface :as web-request]
            [vault.web_ui.interface :as views]))

(defn- sign-in-page
  "The sign-in card: the email and password fields, and the error of a
   refused sign-in."
  [{:keys [error values]}]
  (page-shell/page
   {:title "Sign in"}
   [:div {:class "card bg-base-100 shadow w-full max-w-sm mx-auto"}
    [:div {:class "card-body"}
     [:h1 {:class "card-title justify-center"} "Sign in"]
     (when error
       (views/alert {:level :error} error))
     [:form {:method "post" :action "/sign-in"}
      (views/text-field {:label "Email" :name "email" :type "email"
                         :value (:email values) :required? true})
      [:div {:class "mt-3"}
       (views/text-field {:label "Password" :name "password" :type "password"
                          :required? true})]
      [:div {:class "mt-6"}
       [:button {:type "submit" :class "btn btn-primary w-full"} "Sign in"]]]
     [:p {:class "text-xs text-base-content/70 text-center mt-4"}
      "The skeleton signs in as demo@vault.test with the password vault."]]]))

(defn sign-in-page-handler
  "Renders the sign-in page. A signed-in visitor goes to the dashboard."
  [request]
  (if (session/signed-in? request)
    {:status  302
     :headers {"Location" "/dashboard"}
     :body    ""}
    (web-request/html (sign-in-page {}))))

(defn sign-in-handler
  "Checks the posted pair and writes the user into the session. A refused
   sign-in re-renders the page with the error and the email kept."
  [request]
  (let [email    (web-request/trimmed (:form-params request) "email")
        password (web-request/trimmed (:form-params request) "password")
        user     (session/authenticate email password)]
    (if user
      {:status  302
       :headers {"Location" "/dashboard"}
       :body    ""
       :session {:user user}}
      (web-request/html
       (sign-in-page {:error  "That email and password do not match."
                      :values {:email email}})))))

(defn sign-out-handler
  "Clears the session and goes to the sign-in page."
  [_request]
  {:status  302
   :headers {"Location" "/sign-in"}
   :body    ""
   :session nil})