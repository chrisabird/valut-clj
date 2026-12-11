(ns vault.db.password-test
  "The PBKDF2 helpers' round-trip: a hash verifies its own password and
   nothing else, the same password hashes to different strings, and a
   malformed hash simply does not verify."
  (:require [clojure.test :refer [deftest is testing]]
            [vault.db.password :as pw]))

(deftest a-hash-round-trips
  (let [hash (pw/hash-password "correct horse battery staple")]
    (is (true? (pw/verify-password "correct horse battery staple" hash)))
    (is (false? (pw/verify-password "Correct horse battery staple" hash))
        "the check is case-sensitive, as a password is")
    (is (false? (pw/verify-password "correct horse battery stapl" hash))
        "one character off is no match")))

(deftest the-salt-is-random-per-hash
  (let [a (pw/hash-password "same password")
        b (pw/hash-password "same password")]
    (is (not= a b)
        "the same password never hashes to the same string")))

(deftest a-malformed-hash-does-not-verify
  (doseq [bad [nil "" "not-a-hash" "12$only-two-parts" "x$eHZ5$$" "0$eHZ5$abc"]]
    (is (false? (pw/verify-password "anything" bad))
        (str "bad hash " (pr-str bad) " verifies nothing"))))

(deftest a-blank-password-is-refused
  (is (thrown? Throwable (pw/hash-password "")))
  (is (thrown? Throwable (pw/hash-password nil))))

(deftest the-stored-form-names-its-iterations
  (let [hash (pw/hash-password "hunter2")]
    (is (re-find #"^120000\$" hash)
        "the iteration count rides in the string, so it can be raised later")))
