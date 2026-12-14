(ns vault.vault-web.views.set-detail
  "One set's page: the stats, the three filter controls with their counts, the
   card table, and the pager.

   The filters are the screen's reason for existing: two independent axes
   (collected, playable) that combine, plus the useful ranking whose cutoff is
   a third choice. Every choice is carried on every link - `link-params` - so
   paging and clicking a chip never silently drops the others."
  (:require [clojure.string :as str]
            [vault.page-shell.interface :as page-shell]
            [vault.vault-web.views.cards :as cards]
            [vault.web_ui.interface :as views]))

(defn- set-url
  "One set-page URL: the path, `params` as a query string, `overrides` applied
   on top. Every filter link on the page is this, so a choice never drops the
   others - the rule `link-params` exists for."
  [set-code params overrides]
  (let [merged (merge params overrides)
        qs     (str/join "&" (map (fn [[k v]] (str (name k) "=" v)) merged))]
    (str "/app/set/" set-code (when (seq qs) (str "?" qs)))))

(defn- set-icon
  "The set's icon beside the heading, when there is one."
  [set-info]
  (when-let [icon (:icon-svg-uri set-info)]
    [:img {:src icon :alt "" :class "w-8 h-8 inline-block align-middle mr-2"}]))

(defn- stat-block
  "The stat blocks: 'Left to collect' over the rarity breakdown, and 'Value'
   over the two valuations. Takes only the two it renders."
  [{:keys [stats set-code]}]
  [:section {:class "grid md:grid-cols-2 gap-4 mb-6"}
   (views/panel {:title "Left to collect"}
    (if (pos? (or (:missing stats) 0))
      [:div {:class "space-y-2"}
       (for [r (:rarities stats)]
         [:div {:class (str "flex items-center gap-2 " (when (zero? (or (:missing r) 0)) "opacity-40"))}
          (views/rarity-chip (:rarity r))
          [:span {:class "font-bold tabular-nums w-12 text-right"} (:missing r)]
          [:span {:class "text-xs text-base-content/70"}
           (:rarity r) [:span {:class "text-base-content/50"} " of " (:total r)]]])]
      [:p {:class "text-sm text-success"}
       "Set complete — all " (:cards stats) " cards collected."]))
   (views/panel {:title "Value"}
    [:div {:class "space-y-3"}
     [:div
      [:span {:class "text-xl font-bold text-success tabular-nums"} (views/eur (:owned-value stats))]
      [:div {:class "text-xs text-base-content/70 mt-0.5"}
       "owned · " (:owned stats) " card" (when (not= 1 (:owned stats)) "s")
       (when (pos? (or (:owned-unpriced stats) 0))
         [:span {:class "text-warning"
                 :title (str (:owned-unpriced stats) " owned cards have no Cardmarket price")}
          " · " (:owned-unpriced stats) " unpriced"])]]
     [:div
      [:span {:class "text-xl font-bold tabular-nums"} (views/eur (:missing-value stats))]
      [:div {:class "text-xs text-base-content/70 mt-0.5"}
       "still to collect · " (:missing stats) " card" (when (not= 1 (:missing stats)) "s")
       (when (pos? (or (:missing-unpriced stats) 0))
         [:span {:class "text-warning"
                 :title (str (:missing-unpriced stats) " missing cards have no Cardmarket price")}
          " · " (:missing-unpriced stats) " unpriced"])]]]
    (when (pos? (or (:missing stats) 0))
      [:div {:class "mt-4"}
       ;; A plain link, not `views/button`: the want list downloads, and the
       ;; download attribute is the control's own - the button component
       ;; would only pass it through.
       [:a {:href (str "/app/set/" set-code "/wants.txt")
            :class "btn btn-sm btn-outline"
            :download true}
        "Download want list"]
       [:span {:class "text-xs text-base-content/60 ml-2"}
        (:missing stats) " cards · Cardmarket import format"]])
    [:p {:class "text-xs text-base-content/60 mt-3"}
     "One copy per card. Owned counts a card once you hold a collection copy in either finish, priced as foil if you have one; still to collect uses the regular price."])])

(defn- filter-label
  "One filter row's leading word. `title` explains a row the words alone do
   not - the useful ranking is the one that needs it."
  [label title]
  [:span {:class "text-xs uppercase tracking-wide text-base-content/60 w-28"
          :title title}
   label])

(defn- choice-row
  "One filter axis as a joined row of choices: the leading word, then each
   choice with the count clicking it would show, as the library's `join`.
   `items` are the library's join items - `{:label :href :count :active?}` -
   so each caller says what a choice links to and this draws the row."
  [label title items]
  [:div {:class "flex items-center gap-3 flex-wrap"}
   (filter-label label title)
   (views/join (map (fn [item] (assoc item :size :xs)) items))])

(defn- filter-row
  "One axis's three choices, each with the count clicking it would show.
   `axis` is the keyword - :collection or :play - the one shape `filters`,
   `counts` and the link params all carry the axis in, so the row reads the
   current choice and the chip counts the same way as everywhere else on the
   page."
  [label axis counts link-params set-code]
  (choice-row label nil
    (for [[key choice] [["all" "All"] ["owned" "Owned"] ["missing" "Missing"]]]
      {:label choice
       :href (set-url set-code link-params {axis key})
       :count (get (axis counts) key 0)
       :active? (= key (axis link-params))})))

(defn- useful-row
  "The third, independent filter: off plus the three cutoffs, one control.
   Takes the map it was always written for; `set-page` builds it below. Its
   choices are not one axis - 'All' drops the filter entirely, the cutoffs
   carry it - so each choice's link is built here."
  [{:keys [link-params useful-on top useful-counts useful-fractions set-code]}]
  (let [off (dissoc link-params :useful)]
    (choice-row "Useful" "Cards ranking near the top of their own rarity within this set"
      (concat
       [{:label "All"
         :href (set-url set-code off {})
         :count (get useful-counts "all" 0)
         :active? (not useful-on)}]
       (for [[key frac] (sort-by (fn [[k _]] k) useful-fractions)]
         {:label (str "Top " (Math/round (* 100 frac)) "%")
          :href (set-url set-code off {:top key :useful "1"})
          :count (get useful-counts key 0)
          :active? (and useful-on (= top key))})))))

(defn- baselines-note
  "What the useful filter did, per rarity. A quantile always returns its
   slice, so the cutoff and the group size are what say whether the slice
   means anything."
  [{:keys [stats baselines]}]
  [:p {:class "text-xs text-base-content/60 mb-4"}
   "Useful ranks each card against the others of its rarity "
   [:em "in this set"]
   ", by Cardmarket regular price — treatments collapsed to the cheapest printing, basic lands and unpriced cards excluded."
   (for [r (:rarities stats)
         :let [g (get baselines (:rarity r))]
         :when g]
     [:span {:key (:rarity r) :class "ml-2"}
      (:rarity r) ": "
      (if-let [threshold (:threshold g)]
        (str "≥ " (views/eur threshold) " of " (:n g))
        (str "not ranked, only " (:n g) " priced"))])])

(defn set-page
  "The set page: stats, the three filters, the fine print, the card table, and
   the pager."
  [{:keys [user set-code set-info filters link-params counts stats baselines
           useful-on useful-counts top useful-fractions page pages
           cards next-url]}]
  (page-shell/page
   {:title (or (:name set-info) (str/upper-case set-code))
    :user user
    :active-path (str "/app/set/" set-code)}
   [:div
    ;; The heading carries the set's icon beside its name, which is why it is
    ;; not a `page-header`: the icon has no home in that component.
    [:h1 {:class "font-heading text-2xl font-bold tracking-tight mb-4"}
     (set-icon set-info)
     (or (:name set-info) (str/upper-case set-code))
     [:span {:class "font-mono text-sm text-base-content/60 ml-2"}
      (str/upper-case set-code)]]
    (stat-block {:stats stats :set-code set-code})
    [:div {:class "space-y-2 mb-4"}
     (filter-row "In collection" :collection counts link-params set-code)
     (filter-row "In play" :play counts link-params set-code)
     (useful-row {:link-params link-params :useful-on useful-on :top top
                  :useful-counts useful-counts :useful-fractions useful-fractions
                  :set-code set-code})
     (when (> pages 1)
       [:span {:class "text-xs text-base-content/60"} "page " page " of " pages])]
    (baselines-note {:stats stats :baselines baselines})
    (when (empty? cards)
      (cond
        (and (= "missing" (:collection filters)) (zero? (get-in counts [:collection :missing])))
        [:p {:class "text-sm text-success mb-4"} "You have every card in this set."]
        (and (= "missing" (:play filters)) (zero? (get-in counts [:play :missing])))
        [:p {:class "text-sm text-success mb-4"} "Every card in this set has a playable copy."]
        useful-on
        [:p {:class "text-sm text-base-content/70 mb-4"}
         "No card in this set ranks that highly — its rarities may be too small to rank, or nothing clears the cutoff."]))
    ;; The table posts each row's save back to this page, filters and all.
    (cards/card-table {:show-set? false :show-useful? true} cards (or next-url ""))
    (when (> pages 1)
      [:div {:class "flex items-center justify-center gap-4 mt-4"}
       (when (> page 1)
         (views/button {:href (set-url set-code link-params {:page (dec page)})
                        :size :sm :variant :ghost}
           "‹ Prev"))
       [:span {:class "text-sm text-base-content/70"} page " / " pages]
       (when (< page pages)
         (views/button {:href (set-url set-code link-params {:page (inc page)})
                        :size :sm :variant :ghost}
           "Next ›"))])]))