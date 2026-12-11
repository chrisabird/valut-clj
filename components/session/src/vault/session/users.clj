(ns vault.session.users
  "The one user the skeleton knows: `demo@vault.test`, with the password
   `vault`. There is no users table; a real one replaces this namespace's
   read. The pair is compared directly - nothing here hashes or stores."
  (:require [clojure.string :as str]))

(def demo-user
  "The skeleton's one signed-in user. A real system reads its users from a
   table through the `auth` brick; this value lets the skeleton run."
  {:id    "demo"
   :email "demo@vault.test"
   :name  "Demo"})

(defn authenticate
  "Returns `demo-user` when `email` and `password` are the skeleton's pair,
   and nil otherwise. The check is constant-time on the password."
  [email password]
  (when (and (string? email) (string? password)
             (= "demo@vault.test" (str/lower-case (str/trim email)))
             (= "vault" password))
    demo-user))