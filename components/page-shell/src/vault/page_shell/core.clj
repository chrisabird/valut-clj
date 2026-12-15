(ns vault.page-shell.core
  "The page shell: the page, the sidebar and the toast slot. Every screen is
   a `page` with content inside it; the signed-out pages sit in a centred
   card instead. The nav rows are the shell's own plus each installed
   module's, so the shell requires `vault.module` and no module."
  (:require [clojure.string :as str]
            [hiccup2.core :as h]
            [vault.module.interface :as module]
            [vault.web_ui.interface :as views]))

(def ^:dynamic *build-id*
  "This build's id, bound per request from config by `vault.web.router`. nil on a
   local run, and then no static link carries a version."
  nil)

(defn with-build-id
  "Calls `f` with no arguments, with `*build-id*` bound to `build-id`, and returns
   what `f` returned."
  [build-id f]
  (binding [*build-id* build-id]
    (f)))

(defn- static-href
  "`path` under `/static/<build id>` when there is a build id, so a CDN cache
   stores the URL with this build's id until the next release."
  [path]
  (if *build-id*
    (str "/static/" *build-id* path)
    path))

(defn- brand-mark
  "Vault's name, linked home."
  []
  [:a {:href "/" :class "flex items-center gap-2"}
   [:span {:class "font-heading font-bold text-lg tracking-tight"} "Vault"]])

(defn- nav-row
  "One sidebar row. The current row is a 2px `primary` rule over a `base-200`
   fill. `active?` marks it."
  [{:keys [label href active?]}]
  [:a {:href href
       :aria-current (when active? "page")
       :class (str "relative flex items-center gap-3 border-l-2 rounded-field py-2 pl-3 pr-3 text-sm transition-colors "
                   (if active?
                     "border-primary bg-base-200 font-medium text-base-content"
                     "border-transparent text-base-content/70 hover:bg-base-200 hover:text-base-content"))}
   label])

(def ^:private prefix-nav-hrefs
  "The nav rows whose screen is a tree rather than a page: a set's page sits
   under the sets row's address, a deck's page under the decks row's. Those
   rows mark themselves on the path's prefix; every other row marks itself
   exactly. A list of addresses rather than a flag on each module's row,
   because a module's declaration is a checked shape and does not carry
   rendering rules - the rule belongs with the addresses it is about."
  #{"/dashboard" "/app/sets" "/app/decks"})

(defn- active?
  "Whether `active-path` is on this nav row's screen."
  [href active-path]
  (when active-path
    (if (contains? prefix-nav-hrefs href)
      (or (= active-path href)
          (.startsWith ^String active-path (str href "/")))
      (= active-path href))))

(defn- sidebar-nav
  "The nav rows: the shell's own, then each installed module's."
  [active-path module-nav]
  [:nav {:id "sidebar-nav" :aria-label "Main" :class "flex-1 overflow-y-auto px-2 py-3"}
   [:div {:class "space-y-0.5"}
    (nav-row {:label "Dashboard" :href "/dashboard" :active? (active? "/dashboard" active-path)})
    (for [row module-nav]
      (nav-row (assoc row :active? (active? (:href row) active-path))))]])

(defn- user-initial
  "The initial the avatar circle carries: the first letter of the user's
   name, or of the email when there is no name."
  [user]
  (let [s (or (not-empty (:name user)) (not-empty (:email user)))]
    (if s (str/upper-case (subs s 0 1)) "?")))

(defn- navbar
  "The top bar, in DaisyUI's navbar shape: `navbar-start` carries the brand,
   `navbar-center` the search box that submits to the search screen, and
   `navbar-end` the user's account menu - a dropdown whose summary is a
   circular avatar carrying the user's initial. The menu holds the user's
   email as a header, the link to the Scryfall update screen, and the
   sign-out form. The search box is the way into the search screen from any
   page; it is a plain GET form, so it works with no JavaScript. The menu
   is DaisyUI's dropdown - a `<details>`/`<summary>` pair, so it opens with
   no JavaScript either, and the sign-out is a plain POST form, so it signs
   out without JavaScript too."
  [user]
  (let [email (:email user)
        initial (user-initial user)
        menu-items (list [:li [:div {:class "menu-title px-4 py-2"} [:span {:class "text-xs text-base-content/60"} email]]]
                         [:li [:a {:href "/app/update"} "Card Data"]]
                         [:li {:class "mt-2 border-t border-base-300 pt-2"} [:form {:method "post" :action "/sign-out"} [:button {:type "submit" :class "btn btn-ghost btn-sm w-full justify-start"} "Log out"]]])]
    [:div {:class "navbar bg-base-100 shadow-sm px-6 gap-3"}
     [:div {:class "navbar-start"}
      (brand-mark)]
     [:div {:class "navbar-center w-full max-w-xs"}
      [:form {:method "get" :action "/app/search" :role "search" :class "w-full"}
       [:input {:type "search" :name "q" :placeholder "Search cards…"
                :class "input input-sm w-full"}]]]
     [:div {:class "navbar-end gap-3"}
      (views/dropdown-menu {:label email :avatar initial}
       menu-items)]]))

(defn- toast-slot
  "The toast slot: empty on a plain page, holding a success toast when the
   page renders one. `views/toast` writes into it out of band, so a fragment
   can raise a toast without the shell rendering it."
  [toast]
  [:div {:id "toast-slot"}
   (when toast
     (views/toast :success toast))])

(defn- js-class-script
  "The inline script that marks the document as running JavaScript, before
   first paint. The stylesheet hides the no-JS save button under `html.js`,
   so setting the class here - rather than from `vault.js` at the end of the
   body - keeps the button from ever flashing into view. The same script the
   original's base.html carried."
  []
  [:script "document.documentElement.className = 'js';"])

(defn page
  "Base HTML layout. Opts: `:title`, `:user` (the session user map),
   `:active-path` (the current URI, which marks the nav row), `:toast` (a
   message the page opens with, rendered into the toast slot as an
   out-of-band swap), and `:head` (a collection of maps, each one element
   for `<head>`: a `{:kind :refresh}` asks for the meta refresh - its
   `:seconds` the interval, 3 when it is not there - which is what a
   screen polling a background job needs). `content` is the screen,
   inside `<main>."
  [{:keys [title user active-path toast head]} & content]
  ;; The doctype is written by hand. Hiccup 2 has no doctype of its own - its
  ;; `:mode` only decides how a tag is rendered - and a page without one runs in
  ;; quirks mode, where the browser's box model is not the one the CSS assumes.
  (str
   "<!DOCTYPE html>\n"
   (h/html
    {:mode :html}
    [:html {:lang "en" :data-theme "vault"}
     [:head
      ;; The `js` class, before first paint - see `js-class-script`.
      (js-class-script)
      [:meta {:charset "utf-8"}]
      [:meta {:name "viewport" :content "width=device-width, initial-scale=1"}]
      [:meta {:name "htmx-config" :content "{\"historyCacheSize\":0}"}]
      [:title (str (when title (str title " - ")) "Vault")]
      [:link {:rel "icon" :type "image/svg+xml" :href (static-href "/img/favicon.svg")}]
      ;; Tailwind 4 + DaisyUI 5 + the custom theme (local build)
      [:link {:rel "stylesheet" :type "text/css" :href (static-href "/css/app.css")}]
      ;; htmx
      [:script {:src (static-href "/vendor/htmx/htmx.min.js") :defer true}]
      ;; Alpine
      [:script {:src (static-href "/vendor/alpinejs/cdn.min.js") :defer true}]
      ;; The screen's own head elements, spliced in as siblings rather than
      ;; nested. The splice has to be literal: hiccup 2 compiles a content
      ;; position whose value is not a literal vector to `(render-html value)`,
      ;; and `render-html` escapes any object to its string - so a vector
      ;; bound to a local, however the binding was made, renders as its
      ;; printed form, `meta{:http-equiv ...}`, rather than as markup. A
      ;; literal element vector compiles to markup directly, so the head
      ;; elements are written out here, one per kind of element the screen
      ;; can ask for: a meta refresh while a background job runs, the
      ;; update screen's only head element today.
      (when (some #{:refresh} (map :kind head))
        [:meta {:http-equiv "refresh" :content (str (or (some :seconds head) 3))}])]
     [:body {:class "min-h-screen bg-base-200"}
      ;; The card table's behaviour: hover previews and tick-to-own, plus the
      ;; preview popover it positions. Deferred so the DOM is ready; the
      ;; no-JS path does not need either.
      [:script {:src (static-href "/js/vault.js") :defer true}]
      (toast-slot toast)
      (if user
        ;; DaisyUI's drawer: the rail always open from `lg`, the page beside it.
        [:div {:class "drawer lg:drawer-open"}
         [:div {:class "drawer-side border-r border-base-300 bg-base-100 w-64"}
          [:aside {:class "flex h-full flex-col"}
           [:div {:class "p-4"} (brand-mark)]
           (sidebar-nav active-path (module/nav-entries))]]
         [:div {:class "drawer-content"}
          (navbar user)
          [:main {:id "main" :tabindex "-1" :class "p-6"}
           [:div {:class "max-w-6xl mx-auto"}
            content]]]]
        ;; Unauthenticated (sign-in and friends): a centred column, no shell.
        [:main {:id "main" :tabindex "-1"
                :class "container mx-auto flex min-h-screen flex-col items-center justify-center gap-6 p-6"}
         (brand-mark)
         content])]
     ;; The hover preview popover, outside the drawer so the scrolling table
     ;; panel cannot clip it. The script shows and positions it.
     [:div {:id "preview" :hidden true}
      [:img {:alt ""}]]])))

(defn not-found-page
  "The whole page for a record or an address Vault cannot find: the shell,
   `breadcrumbs` and an `empty-state` in a card. `title` names the page;
   `back` is the way back, a `{:crumb :label :href}` map or a vector of
   them. The default title says the page cannot be found, so a caller that
   passes nothing still gets a page that says so."
  [{:keys [title user active-path description back]}]
  (let [headline (or title "Vault cannot find this page")
        back-items (cond
                     (map? back) [(select-keys back [:label :href])]
                     (seq back)  (mapv select-keys back [:label :href])
                     :else       nil)]
    (page
     {:title headline
      :user  user
      :active-path active-path}
     (views/breadcrumbs back-items)
     [:div {:class "card bg-base-100 shadow border border-base-300"}
      [:div {:class "card-body"}
       (views/page-header {:title headline})
       (views/empty-state
        {:title         "Vault cannot find this page"
         :description   (or description
                            "The page may have moved, or the address may be mistyped.")
         :action-label  (:label back)
         :action-url    (:href back)})]])))
