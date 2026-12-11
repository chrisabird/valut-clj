(ns vault.db.readers
  "Every read/write-path helper the query modules need, required from one
   place, before the first query. Require this, not the namespaces under it."
  (:require [vault.db.json]))