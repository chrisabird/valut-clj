(ns vault.vault-web.views.search
  "The search screen: the term box, the filter bar, and - when there is a
   term - the count, the filtered card table, and the pager. Every filter
   choice rides on every link, so paging and clicking a chip never silently
   drops the others."
  (:require [clojure.string :as str]
            [vault.page-shell.interface :as page-shell]
            [vault.vault-web.vocabulary :as vocab]
            [vault.vault-web.views.cards :as cards]
            [vault.web_ui.interface :as views]))

(defn- filter-params
  "The term and the filters as query params - the choices in force, minus the
   empties - for every link on the page, so a choice never drops the others.
   The colours ride as one comma-joined param, the shape the handler's
   `search-filters-of` splits back apart."
  [term filters]
  (into {}
        (keep (fn [[k v]] (when-not (or (nil? v) (= "" v)) [k v])))
        {:q      term
         :set    (:set-code filters)
         :type   (:type filters)
         :colors (when-let [cs (:colors filters)]
                   (when (seq cs) (str/join "," cs)))
         :rarity (:rarity filters)}))

(defn- search-url
  "One search URL: `/app/search` with `params` as a query string, `overrides`
   applied on top. Every link on the page is this."
  [params overrides]
  (let [merged (merge params overrides)
        qs     (str/join "&"
                         (keep (fn [[k v]]
                                 (when (not (or (nil? v) (= "" v)))
                                   (str (name k) "=" v)))
                               (seq merged)))]
    (str "/app/search" (when (seq qs) (str "?" qs)))))

(defn- color-chip
  "One colour's chip: the letter, active when it is in force. Clicking
   toggles it and carries every other choice, so the chips compose. A link
   rather than a checkbox: the form's readers take one value per name, and
   the comma-joined link is the shape `search-filters-of` splits back apart."
  [term filters letter]
  (let [on     (contains? (set (:colors filters)) letter)
        colors (if on (vec (remove #{letter} (:colors filters)))
                   (conj (vec (:colors filters)) letter))]
    [:a {:href  (search-url (filter-params term filters)
                            {:colors (str/join "," colors)})
         :class (str "btn btn-xs " (when on "btn-active"))}
     letter]))

(defn search-page
  "The search screen: the term box, the filter bar, and - when there is a
   term - the count, the filtered card table, and the pager.

   `filters`, `page`, `pages` and `total` come from the handler; every one
   has a safe default, so a caller that passes only the old keys still gets
   a page: no filters in force, page 1 of 1, and the count read off the
   cards it was given."
  [{:keys [user term cards filters page pages total]
    :or   {page 1}}]
  (let [filters (or filters {})
        pages   (or pages 1)
        total   (or total (count cards))]
    (page-shell/page
     {:title "Search" :user user :active-path "/app/search"}
     (views/page-header {:title    "Search"
                         :subtitle "Find a printing by name."})
     [:div {:class "space-y-4"}
      [:form {:method "get" :action "/app/search"
              :class "flex flex-wrap items-center gap-3"}
       (views/input {:type "search" :name "q" :value (or term "")
                     :placeholder "Card name…" :autofocus true
                     :size :sm :class "w-64"})
       ;; The set filter is a plain text input: the handler passes no set
       ;; list to choose from, so the screen asks for a code rather than
       ;; guessing one.
       (views/input {:type "text" :name "set"
                     :value (or (:set-code filters) "")
                     :placeholder "Set" :size :sm :class "w-24"})
       (views/input {:type "text" :name "type"
                     :value (or (:type filters) "")
                     :placeholder "Type" :size :sm :class "w-32"})
       [:label {:class "flex items-center gap-2 text-sm"}
        "Rarity"
        [:select {:name "rarity" :class "select select-sm"}
         [:option {:value ""} "any"]
         (for [r vocab/search-rarities]
           [:option {:value r :selected (= r (:rarity filters))} r])]]
       (views/button {:type "submit" :size :sm :variant :primary} "Search")]
      ;; The colours are links, not checkboxes, for the reason `color-chip`
      ;; gives: one value per name is all the readers take, and a chip link
      ;; composes with the other choices by carrying them.
      [:div {:class "flex items-center gap-2"}
       [:span {:class "text-sm text-base-content/60"} "Colours"]
       (for [letter vocab/color-letters]
         (color-chip term filters letter))]
      (when (seq term)
        [:span {:class "text-sm text-base-content/60"}
         total " match" (when (not= 1 total) "es")])
      (if (seq term)
        (if (seq cards)
          (cards/card-table {:show-set? true} cards "")
          [:p {:class "text-sm text-base-content/70"}
           "No printings match — try widening the filters."])
        [:p {:class "text-sm text-base-content/70"}
         "Type a card name to find printings to add."])
      (when (> pages 1)
        [:div {:class "flex items-center justify-center gap-4 mt-4"}
         (when (> page 1)
           (views/button {:href (search-url (filter-params term filters)
                                            {:page (dec page)})
                          :size :sm :variant :ghost}
             "‹ Prev"))
         [:span {:class "text-sm text-base-content/70"} page " / " pages]
         (when (< page pages)
           (views/button {:href (search-url (filter-params term filters)
                                            {:page (inc page)})
                          :size :sm :variant :ghost}
             "Next ›"))])])))
