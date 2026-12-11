(ns vault.db.users
  "The users table: the reads and the one write the account bootstrap needs.
   The schema lives in the create-users migration; this namespace is its only
   door.

   `create-user!` takes a password-hash and stores it as given - it never
   sees or produces a plaintext password's hash itself. The PBKDF2 helpers
   that mint such a string (and verify one) live in `vault.db.password`,
   and the caller - the sign-in and sign-up handlers, through `authenticate`
   - is where the two meet.

   Every user this namespace hands out is a map with :id, :email and :name
   and nothing else: a session user rides in a signed cookie that a client
   can read, so the hash never leaves this namespace's queries."
  (:require [clojure.string :as str]
            [next.jdbc :as jdbc]
            [next.jdbc.result-set :as rs]
            [vault.db.password :as pw]))

(defn find-user-by-email
  "The user with `email`, or nil. Emails are stored lower-cased, and the
   column is COLLATE NOCASE, so the lookup is case-insensitive whatever
   case the caller passes."
  [db email]
  (when (seq email)
    (jdbc/execute-one!
     db
     ["SELECT id, email, name FROM users WHERE email = ?"
      (str/lower-case (str/trim email))]
     {:builder-fn rs/as-unqualified-kebab-maps})))

(defn create-user!
  "Inserts one user and returns it - {:id :email :name}, no hash. The
   password-hash is stored as given; minting one is the caller's job.
   The email is stored trimmed and lower-cased, and the table's UNIQUE
   index is the backstop against a second account for the same address."
  [db {:keys [email name password-hash]}]
  (let [id (str (java.util.UUID/randomUUID))]
    (jdbc/execute!
     db
     ["INSERT INTO users (id, email, name, password_hash) VALUES (?, ?, ?, ?)"
      id (str/lower-case (str/trim email)) name password-hash]
     {:builder-fn rs/as-unqualified-kebab-maps})
    {:id id
     :email (str/lower-case (str/trim email))
     :name name}))

(defn authenticate
  "The user whose email is `email` and whose stored hash verifies against
   `password`, or nil. The hash comes back to the caller as part of the row
   this reads, but the user this returns carries only :id, :email and :name
   - the hash never rides out of the db brick.

   An unknown email verifies nothing and returns nil, the same answer as a
   wrong password: the page must not be able to tell which half of the pair
   was wrong."
  [db email password]
  (when (and (string? email) (string? password))
    (let [email (str/lower-case (str/trim email))]
      (when (seq email)
        (let [row (jdbc/execute-one!
                   db
                   ["SELECT id, email, name, password_hash FROM users WHERE email = ?" email]
                   {:builder-fn rs/as-unqualified-kebab-maps})]
          (when (and row (pw/verify-password password (:password-hash row)))
            (select-keys row [:id :email :name])))))))

(defn any-users?
  "Whether the users table holds anyone - the question that decides whether
   the app offers a sign-up card or only a sign-in card."
  [db]
  (boolean (jdbc/execute-one! db ["SELECT 1 FROM users LIMIT 1"])))
