(ns vault.web_ui.views.navigation
  "Breadcrumbs, the top bar and its dropdown, and the drawer the signed-in
   shell is built on."
  (:require [clojure.string :as str]))

(defn breadcrumbs
  "The path to a page below a nav destination, starting at that destination:
   each of `items`, `{:label :href}`, the last with no `:href`. A page the nav
   links to has none."
  [items]
  (when (seq items)
    [:div {:class "breadcrumbs text-sm mb-4"}
     [:ul
      (for [[i item] (map vector (range) items)]
        [:li
         (if (:href item)
           [:a {:href (:href item)} (:label item)]
           [:span (:label item)])
         (when (< i (dec (count items)))
           [:span {:aria-hidden "true"} "/"])])]]))

(defn navbar
  "The top bar, in DaisyUI's navbar shape: `navbar-start` carries the brand,
   `navbar-center` the screen's middle (a search box, say) and `navbar-end`
   its right (a menu, an avatar). Each of `:start`, `:center` and `:end` is
   the content of its zone, in a vector or a form."
  [{:keys [start center end class]}]
  [:div {:class (str/join " " (remove nil?
                                      ["navbar bg-base-100 shadow-sm px-6 gap-3" class]))}
   ;; Each zone's content goes straight in as the zone div's children. No
   ;; fragment wrapper: hiccup2 has no fragment tag, so (into [:<>] content)
   ;; here drew a literal `<<>>` element around it.
   (when (seq start)
     [:div {:class "navbar-start"} (remove nil? start)])
   (when (seq center)
     [:div {:class "navbar-center w-full max-w-xs"} (remove nil? center)])
   (when (seq end)
     [:div {:class "navbar-end gap-3"} (remove nil? end)])])

(defn dropdown-menu
  "DaisyUI's dropdown, as a `<details>`/`<summary>` pair so it opens with no
   JavaScript: `:label` is the summary's accessible name and, when the
   summary is not an avatar, its text (drawn as a ghost button), `:items`
   are `{:label :href}` or `[label href]` pairs. `:align` `:start` opens
   the menu to the summary's left. `:avatar` is the avatar's initial - the
   summary is drawn as a circular avatar carrying it instead of text.
   `content` replaces `:items` when given."
  [{:keys [label items align avatar]} & content]
  [:div {:class (str "dropdown " (if (= :start align) "dropdown-start" "dropdown-end"))}
   [:details
    [:summary {:class (if avatar "btn btn-ghost btn-circle h-10 w-10 p-0"
                          "btn btn-ghost btn-sm")
               :aria-label label}
     (if avatar
       [:div {:class "avatar"}
        [:div {:class "w-10 rounded-full bg-primary text-primary-content flex items-center justify-center font-medium"}
         avatar]]
       label)]
    [:ul {:tabindex "0"
          :class "dropdown-content menu menu-sm bg-base-100 shadow w-56 rounded-box"}
     ;; The custom content goes straight in as the ul's children. No fragment
     ;; wrapper: hiccup2 has no fragment tag, so (into [:<>] content) here
     ;; drew a literal `<<>>` element around it.
     (if (seq content)
       (remove nil? content)
       (for [item items]
         (let [[l href] (if (vector? item) item [(:label item) (:href item)])]
           ^{:key l}
           [:li [:a {:href href} l]])))]]])

(defn- item-label
  "One menu item's label and address, from a `{:label :href}` map or a
   `[label href]` pair. Both shapes exist because the dropdown's items are
   maps and the sidebar's are pairs."
  [item]
  (if (vector? item) item [(:label item) (:href item)]))

(defn menu
  "DaisyUI's `menu`: a list of items - `{:label :href}` maps or `[label href]`
   pairs - each an `li` with a link. `:size` `:sm` or `:xs` sets the item
   size; `:vertical?` is the default direction. `:class` adds extra classes."
  [{:keys [items size vertical? class]}]
  [:ul {:class (str/join " " (remove nil?
                                     ["menu"
                                      (case size
                                        :sm "menu-sm"
                                        :xs "menu-xs"
                                        nil)
                                      (when vertical? "menu-vertical")
                                      class]))}
   (for [item items]
     (let [[label href] (item-label item)]
       ^{:key label}
       [:li [:a {:href href} label]]))])

(defn drawer
  "DaisyUI's drawer, the signed-in shell's frame: `:side` is the rail (a
   `sidebar`, say), `:content` the page beside it. `:open?` keeps the rail
   visible from `lg`."
  [{:keys [side content open? class]}]
  [:div {:class (str/join " " (remove nil?
                                      ["drawer"
                                       (when open? "lg:drawer-open")
                                       class]))}
   side
   ;; The content goes straight in as the drawer-content div's children. No
   ;; fragment wrapper: hiccup2 has no fragment tag, so (into [:<>] content)
   ;; here drew a literal `<<>>` element around it.
   [:div {:class "drawer-content"}
    (remove nil? content)]])

(defn sidebar
  "The drawer's rail: a `drawer-side` panel carrying a header (`:brand`, in
   `:header-class`'s padding) and the nav content below it. `:class` adds
   extra classes to the panel."
  [{:keys [brand content class]}]
  [:div {:class (str/join " " (remove nil?
                                      ["drawer-side border-r border-base-300 bg-base-100 w-64"
                                       class]))}
   ;; The brand and the content go straight in as the aside's children. No
   ;; fragment wrapper: hiccup2 has no fragment tag, so (into [:<>] content)
   ;; here drew a literal `<<>>` element around it.
   [:aside {:class "flex h-full flex-col"}
    (when (seq brand)
      [:div {:class "p-4"} (remove nil? brand)])
    (remove nil? content)]])

(defn nav-row
  "One drawer nav row: `{:label :href :active?}`. The current row is a 2px
   `primary` rule over a `base-200` fill; the rest hover into it."
  [{:keys [label href active?]}]
  [:a {:href href
       :aria-current (when active? "page")
       :class (str "relative flex items-center gap-3 border-l-2 rounded-field py-2 pl-3 pr-3 text-sm transition-colors "
                   (if active?
                     "border-primary bg-base-200 font-medium text-base-content"
                     "border-transparent text-base-content/70 hover:bg-base-200 hover:text-base-content"))}
   label])
