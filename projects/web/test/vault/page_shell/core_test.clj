(ns vault.page-shell.core-test
  "The page shell: what a page's markup says about the build, the session and
   the module it was rendered by."
  (:require [clojure.test :refer [deftest is testing]]
            [vault.module.interface :as module]
            [vault.page-shell.core :as shell]
            [vault.page-shell.interface :as page-shell]))

(defn- page
  "A page rendered with no module installed, so the test asserts on the
   shell's own markup and nothing a module happened to add. The build id is
   bound per call, as the router binds it per request."
  ([opts]
   (page opts nil))
  ([opts build-id]
   (page-shell/with-build-id build-id
     #(shell/page opts))))

(deftest a-page-is-whole-html
  (let [html (page {:title "Dashboard"})]
    (is (re-find #"^<!DOCTYPE html>" html)
        "the page declares its doctype, so the browser is not in quirks mode")
    ;; Hiccup writes attributes in alphabetical order, so the pattern must not
    ;; assume one.
    (is (re-find #"<html [^>]*lang=\"en\"" html))
    (is (re-find #"Dashboard - Vault" html)
        "the title names the page and the product")))

(deftest a-page-without-a-title-is-still-titled
  (is (re-find #"<title>Vault</title>" (page {}))))

(deftest the-theme-is-set-on-the-html-element
  (testing "so the vault theme applies before any CSS loads"
    (is (re-find #"data-theme=\"vault\"" (page {})))))

(deftest a-signed-out-page-has-no-shell
  (testing "the sign-in page is a centred card, not the app"
    (let [html (page {:title "Sign in"})]
      (is (not (re-find #"drawer" html))
          "no drawer without a user")
      (is (not (re-find #"sidebar-nav" html))
          "no nav without a user")
      (is (re-find #"justify-center" html)
          "the content is centred instead"))))

(deftest a-signed-in-page-has-the-shell
  (let [html (page {:title "Dashboard"
                    :user {:email "demo@vault.test"}})]
    (is (re-find #"drawer lg:drawer-open" html)
        "the drawer is the shell")
    (is (re-find #"sidebar-nav" html))
    (is (re-find #"demo@vault.test" html)
        "the navbar names the signed-in user")
    (is (re-find #"id=\"main\"" html)
        "the screen sits in the main landmark")))

(deftest the-navbar-carries-a-search-box
  (testing "the top bar's search box is a way into /app/search from anywhere"
    (let [html (page {:title "Dashboard"
                      :user {:email "demo@vault.test"}})]
      (is (re-find #"action=\"/app/search\"" html)
          "the box submits to the search screen")
      (is (re-find #"name=\"q\"" html)
          "and carries the term under the name the search route reads"))))

(deftest the-navbar-user-menu-holds-email-card-data-and-sign-out
  (testing "the menu is the account's: the email as a header, the link to the
            Scryfall update screen, and the sign-out form"
    (let [html (page {:title "Dashboard"
                      :user {:email "demo@vault.test"}})]
      (is (re-find #"menu-title" html)
          "the email sits in the menu as a title, not a link")
      (is (re-find #"<a [^>]*href=\"/app/update\"[^>]*>Card Data</a>" html)
          "the menu links to the update screen, labelled Card Data")
      (is (re-find #"<form [^>]*action=\"/sign-out\"[^>]*>" html)
          "the sign-out form posts to the sign-out route")
      (is (re-find #"<button [^>]*type=\"submit\"[^>]*>Log out</button>" html)
          "and carries the Log out button"))))

(deftest the-user-menu-is-triggered-by-an-initial-avatar
  (testing "the summary is a round avatar carrying the user's initial"
    (let [html (page {:title "Dashboard"
                      :user {:name "Ada" :email "ada@vault.test"}})]
      (is (re-find #"<summary [^>]*class=\"[^\"]*btn-circle[^\"]*\"[^>]*>" html)
          "the summary is a circle button")
      (is (re-find #"<div [^>]*class=\"avatar\"[^>]*>" html)
          "wrapped as a DaisyUI avatar")
      (is (re-find #"<div [^>]*class=\"[^\"]*w-10 rounded-full bg-primary text-primary-content[^\"]*\"[^>]*>A</div>" html)
          "the circle carries the initial of the name")
      (is (re-find #"<summary [^>]*aria-label=\"ada@vault.test\"[^>]*>" html)
          "named accessibly with the user's email"))))

(deftest the-avatar-initial-falls-back-to-the-email
  (testing "with no name, the initial is the email's first letter"
    (let [html (page {:title "Dashboard"
                      :user {:email "demo@vault.test"}})]
      (is (re-find #">D</div>" html)
          "the circle carries the email's initial"))))

(deftest the-navbar-menu-opens-without-javascript
  (testing "the summary needs a <details> parent, or it opens nothing"
    (let [html (page {:title "Dashboard"
                      :user {:email "demo@vault.test"}})]
      (is (re-find #"<details" html)
          "the menu is a details/summary pair")
      (is (< (.indexOf html "<details") (.indexOf html "<summary"))
          "the details opens before the summary"))))

(deftest the-current-nav-row-is-marked
  (testing "so a person can see where they are"
    (let [html (page {:user {:email "demo@vault.test"}
                      :active-path "/dashboard"})]
      (is (re-find #"aria-current=\"page\"" html)
          "the current row says so to a screen reader"))))

(deftest a-page-without-a-build-id-links-assets-plainly
  (testing "a local run has no build id, and no versioned URL"
    (let [html (page {:title "x"} nil)]
      (is (re-find #"href=\"/css/app\.css\"" html))
      (is (not (re-find #"/static/" html))
          "no static prefix without a build id"))))

(deftest a-page-with-a-build-id-links-versioned-assets
  (testing "so a CDN cache stores the URL until the next release"
    (let [html (page {:title "x"} "abc123")]
      (is (re-find #"href=\"/static/abc123/css/app\.css\"" html))
      (is (re-find #"src=\"/static/abc123/vendor/htmx/htmx\.min\.js\"" html)
          "htmx is served from this build too, never a CDN"))))

(deftest the-build-id-does-not-leak-out-of-its-binding
  (testing "a page rendered after the binding must not carry the old id"
    (page-shell/with-build-id "abc123" (fn [] nil))
    (is (not (re-find #"/static/" (page {:title "x"} nil))))))

(deftest a-toast-opens-in-the-toast-slot
  (let [html (page {:title "x" :toast "Note saved."})]
    (is (re-find #"id=\"toast-slot\"" html))
    (is (re-find #"Note saved\." html)
        "the message is in the slot the fragment swaps into")))

(deftest the-head-refresh-renders-as-a-meta-element
  (testing ":head names elements; the shell must write them as literal
            markup, never as the vector's printed form - a vector in a
            non-literal content position renders through render-html,
            which escapes it to its str, leaking `meta{:http-equiv ...}`
            as page text")
    (let [html (page {:title "Update"
                      :head [{:kind :refresh :seconds 3}]})]
      (is (re-find #"(http-equiv|content)=.refresh.|(http-equiv|content)=.3." html)
          "the refresh is a real meta element, whichever attribute order")
      (is (not (re-find #"meta\{" html))
          "the vector is not rendered as its printed form")))
  (let [html (page {:title "Update" :head [{:kind :refresh}]})]
    (is (re-find #"content=.3." html)
        "the interval falls back to 3 when none is named"))
  (let [html (page {:title "Update"})]
    (is (not (re-find #"refresh" html))
        "a page with no :head carries no refresh meta"))

(deftest a-page-without-a-toast-has-an-empty-slot
  (let [html (page {:title "x"})]
    (is (re-find #"id=\"toast-slot\"" html)
        "the slot is there for a fragment to swap into")
    (is (not (re-find #"alert success" html))
        "but holds nothing on a plain page")))

(deftest the-not-found-page-is-a-page
  (let [html (page-shell/not-found-page {:title "Note"
                                         :user {:email "demo@vault.test"}
                                         :back {:crumb "Notes"
                                                :href "/app/notes"
                                                :label "Back to notes"}})]
    (is (re-find #"Note" html))
    (is (re-find #"drawer" html)
        "a signed-in visitor keeps the shell, so they can carry on")
    (is (re-find #"/app/notes" html)
        "and the way back")))

(deftest the-not-found-page-has-a-title-even-when-given-none
  (is (re-find #"cannot find" (page-shell/not-found-page {}))))

(deftest the-shell-requires-the-module-but-no-module
  (testing "the nav rows come from what is installed, not from a require"
    (is (fn? module/nav-entries)
        "the shell reads the installed modules through this one door")
    (is (string? (page {:user {:email "a@b.test"}}))
        "and renders whatever they say")))