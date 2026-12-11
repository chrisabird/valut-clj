(ns vault.web.handlers.access
  "The sign-in, sign-up and sign-out handlers. There is no skeleton user any
   more: the pair is checked against the users table, through the datasource
   the factory shape receives, and a sign-in writes the row's identity -
   never its hash - into the session.

   The first-run bootstrap: while the users table is empty the sign-in page
   renders the sign-up card instead of the sign-in card, and POST /sign-up
   creates the first account and signs it straight in. The check runs again
   inside the POST, because two sign-ups can race past the GET; the table's
   UNIQUE index is the backstop either way."
  (:require [vault.db.interface :as db]
            [vault.page-shell.interface :as page-shell]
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
       [:button {:type "submit" :class "btn btn-primary w-full"} "Sign in"]]]]]))

(defn- sign-up-page
  "The sign-up card: name, email and password, and the error of a refused
   sign-up. Shown in place of the sign-in card while no account exists."
  [{:keys [error values]}]
  (page-shell/page
   {:title "Create your account"}
   [:div {:class "card bg-base-100 shadow w-full max-w-sm mx-auto"}
    [:div {:class "card-body"}
     [:h1 {:class "card-title justify-center"} "Create your account"]
     [:p {:class "text-sm text-base-content/70"}
      "This is the first account - it opens the vault."]
     (when error
       (views/alert {:level :error} error))
     [:form {:method "post" :action "/sign-up"}
      (views/text-field {:label "Name" :name "name"
                         :value (:name values) :required? true})
      [:div {:class "mt-3"}
       (views/text-field {:label "Email" :name "email" :type "email"
                          :value (:email values) :required? true})]
      [:div {:class "mt-3"}
       (views/text-field {:label "Password" :name "password" :type "password"
                          :required? true})]
      [:div {:class "mt-6"}
       [:button {:type "submit" :class "btn btn-primary w-full"}
        "Create account"]]]]]))

(defn sign-in-page-handler
  "Renders the sign-in page - or the sign-up card while no account exists.
   A signed-in visitor goes to the dashboard."
  [db]
  (fn [request]
    (cond
      (session/signed-in? request)
      {:status  302
       :headers {"Location" "/dashboard"}
       :body    ""}

      (db/any-users? db)
      (web-request/html (sign-in-page {}))

      :else
      (web-request/html (sign-up-page {})))))

(defn sign-in-handler
  "Checks the posted pair against the users table and writes the user into
   the session. A refused sign-in re-renders the page with the error and the
   email kept."
  [db]
  (fn [request]
    (let [email    (web-request/trimmed (:form-params request) "email")
          password (web-request/trimmed (:form-params request) "password")
          user     (when (and email password)
                     (db/authenticate db email password))]
      (if user
        {:status  302
         :headers {"Location" "/dashboard"}
         :body    ""
         :session {:user user}}
        (web-request/html
         (sign-in-page {:error  "That email and password do not match."
                        :values {:email email}}))))))

(defn sign-up-page-handler
  "The sign-up page. It exists only while no account does: once one exists
   the page is a redirect to the sign-in."
  [db]
  (fn [request]
    (cond
      (session/signed-in? request)
      {:status  302
       :headers {"Location" "/dashboard"}
       :body    ""}

      (db/any-users? db)
      {:status  302
       :headers {"Location" "/sign-in"}
       :body    ""}

      :else
      (web-request/html (sign-up-page {})))))

(defn sign-up-handler
  "Creates the account and signs it straight in.

   The table is re-checked inside the POST, not only on the page: two
   sign-ups that raced past the GET must not both become accounts. The
   UNIQUE index is the backstop - a lost race is caught and answered with
   the same page an invalid sign-up gets, never a second user."
  [db]
  (fn [request]
    (let [name     (web-request/trimmed (:form-params request) "name")
          email    (web-request/trimmed (:form-params request) "email")
          password (web-request/trimmed (:form-params request) "password")]
      (cond
        (session/signed-in? request)
        {:status  302
         :headers {"Location" "/dashboard"}
         :body    ""}

        (db/any-users? db)
        {:status  302
         :headers {"Location" "/sign-in"}
         :body    ""}

        (or (not name) (not email) (not password))
        (web-request/html
         (sign-up-page {:error  "Name, email and password are all required."
                        :values {:name name :email email}}))

        :else
        (let [hash (db/hash-password password)]
          (try
            (let [user (db/create-user! db {:email         email
                                            :name          name
                                            :password-hash hash})]
              {:status  302
               :headers {"Location" "/dashboard"}
               :body    ""
               :session {:user user}})
            (catch Exception e
              ;; The UNIQUE index refused it: someone else's sign-up won the
              ;; race, or the address is taken. Not a second account.
              (when (not (re-find #"UNIQUE" (str (or (.getMessage e) ""))))
                (throw e))
              (web-request/html
               (sign-up-page {:error  "That email is already registered."
                              :values {:name name :email email}})))))))))

(defn sign-out-handler
  "Clears the session and goes to the sign-in page."
  [_db]
  (fn [_request]
    {:status  302
     :headers {"Location" "/sign-in"}
     :body    ""
     :session nil}))
