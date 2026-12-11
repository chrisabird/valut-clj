(ns vault.db.json
  "The JSON read and write helpers. SQLite stores JSON in TEXT columns, and
   next.jdbc hands a TEXT column back as a plain String - indistinguishable
   from any other text, with no column type to extend `ReadableColumn` on.
   So the query modules parse and write JSON themselves, through the two
   functions here.

   **Object keys stay strings**, because a JSON column here can hold
   user-supplied keys and keywordizing unbounded input mints keywords that do
   not survive a `pr-str`/`read` round-trip.

   Loaded through `vault.db.readers`, not by name."
  (:require [jsonista.core :as json]))

(defn parse-json
  "A JSON TEXT column as Clojure data. `nil` stays `nil`; a blank or
   malformed value throws - the schema's `DEFAULT '{}'` means a stored
   column is always valid JSON."
  [s]
  (when s
    (json/read-value s)))

(defn write-json
  "Clojure data as JSON text, for a TEXT JSON column."
  [m]
  (json/write-value-as-string m))