(ns vault.db.password
  "Password hashing on the JDK alone: PBKDF2 with HMAC-SHA256, a random
   16-byte salt per password, and 120,000 iterations. No dependency beyond
   java.security.

   The stored form is one string, `iterations$base64-salt$base64-hash`, so
   the iteration count can be raised later and old hashes stay verifiable -
   `verify-password` reads the count from the string, not from a constant.
   Comparison is constant-time (`MessageDigest/isEqual`), so a wrong guess
   costs the same as a right one.

   The work factor is a named constant, not config: a config'd iteration
   count is a config'd mistake waiting to be set to 1."
  (:require [clojure.string :as str])
  (:import (java.security MessageDigest SecureRandom)
           (java.util Base64)
           (javax.crypto SecretKeyFactory)
           (javax.crypto.spec PBEKeySpec)))

(def ^:private iterations 120000)
(def ^:private key-length 256)
(def ^:private salt-length 16)

(def ^:private rng (SecureRandom.))

(defn- b64 [^bytes b]
  (.encodeToString (Base64/getEncoder) b))

(defn- unb64 [^String s]
  (.decode (Base64/getDecoder) s))

(defn- pbkdf2
  "The raw key for `password` under `salt` at `iters`."
  [^String password ^bytes salt iters]
  (let [spec (doto (PBEKeySpec. (.toCharArray password) salt key-length iters))]
    (try
      (.generateSecret (SecretKeyFactory/getInstance "PBKDF2WithHmacSHA256") spec)
      (finally (.clearPassword spec)))))

(defn hash-password
  "A PBKDF2 hash of `password`: `iterations$salt$hash`, base64. The salt is
   random per call, so the same password never hashes to the same string -
   a stolen table of hashes tells an attacker nothing about which accounts
   share a password."
  [password]
  (when (str/blank? password)
    (throw (ex-info "Cannot hash a blank password" {})))
  (let [salt (byte-array salt-length)]
    (.nextBytes rng salt)
    (let [key (.getEncoded (pbkdf2 password salt iterations))]
      (str iterations "$" (b64 salt) "$" (b64 key)))))

(defn verify-password
  "Whether `password` matches a `hash-password` string. Reads the iteration
   count from the stored string, so raising the constant later keeps old
   hashes verifiable. A malformed or missing hash simply does not verify."
  [password hash]
  (boolean
    (when (and password hash)
    (let [parts (str/split hash #"\$")]
      (when (= 3 (count parts))
        (let [[iters-salt-salt _] parts
              iters (try (Integer/parseInt iters-salt-salt) (catch Exception _ nil))]
          (when (pos? (or iters 0))
            (let [expected (unb64 (nth parts 2))
                  actual   (.getEncoded (pbkdf2 password (unb64 (nth parts 1)) iters))]
              (MessageDigest/isEqual expected actual)))))))))
