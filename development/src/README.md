# development/src

This folder is the source folder of Polylith's development project. It is empty on purpose. Keep it.

- `workspace.edn` declares the development project, with the alias `dev`.
- The `:dev` alias in the root `deps.edn` adds this folder to the classpath. That alias puts each
  brick on one classpath, for a REPL or for clojure-lsp.
- The `poly` tool expects the development project to exist.

Put development-only code here only if it needs every brick. A service's REPL code goes in
`projects/<p>/dev/user.clj`.