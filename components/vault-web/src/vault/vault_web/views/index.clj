(ns vault.vault-web.views.index
  "The dashboard: the collection's headline tiles and the two My Sets tables."
  (:require [clojure.string :as str]
            [vault.page-shell.interface :as page-shell]
            [vault.web_ui.interface :as views]))

(defn- tile
  "One headline number over its label. `hi?` marks the collection's value."
  [{:keys [value label hi?]}]
  [:div {:class (str "rounded-box border p-4 "
                     (if hi? "border-primary bg-primary/5" "border-base-300 bg-base-100"))}
   [:div {:class (str "text-xl font-bold tabular-nums " (when hi? "text-primary"))}
    value]
   [:div {:class "text-xs text-base-content/70 mt-1"} label]])

(defn- thousands
  "A count with thousands separated, the way the original formats its tiles.
   Digits are walked right to left and a comma is inserted before every third
   digit from the right, so 1000 reads `1,000` and not `100,0`."
  [n]
  (if (nil? n)
    "—"
    (loop [[digit & more] (reverse (seq (str n))) out (transient []) seen 0]
      (if (nil? digit)
        (str/join (reverse (persistent! out)))
        (let [out (if (and (pos? seen) (zero? (mod seen 3)))
                    (conj! out \,)
                    out)]
          (recur more (conj! out digit) (inc seen)))))))

(defn- set-row
  "One set's row in either My Sets table. `progress?` adds the completion bar
   and the printings-in-this-database column: a collection is asked to be
   complete, a play list is never trying to be."
  [{:keys [set-code set-name icon-svg-uri released-at set-total total-cards
           collection-cards playable-cards value unpriced-cards] :as s}
   owned-label progress?]
  [:tr
   [:td {:class "w-8"}
    (when icon-svg-uri [:img {:src icon-svg-uri :alt "" :class "w-4 h-4"}])]
   [:td {} [:a {:href (str "/app/set/" set-code) :class "link link-hover font-medium"} set-name]]
   [:td {:class "text-center font-mono text-xs"} (str/upper-case set-code)]
   [:td {:class "text-center font-mono text-xs"}
    (let [d (str (or released-at ""))] (subs d 0 (min 4 (count d))))]
   [:td {:class "text-right tabular-nums" :title (str owned-label " printings, either finish")}
    (or (:distinct-owned s) 0)]
   (when progress?
     ;; A list, not a vector: hiccup reads a vector as one malformed element,
     ;; so the two cells must be a sequence of forms - the same reason the
     ;; thead's two progress headers are a list.
     (list [:td {:class "text-right tabular-nums" :title "Printings of this set in the database"}
            (or set-total "—")]
           [:td {}
            (views/progress-bar (:distinct-owned s) set-total)]))
   [:td {:class "text-right tabular-nums"} (or total-cards 0)]
   [:td {:class "text-right tabular-nums"} (or collection-cards 0)]
   [:td {:class "text-right tabular-nums"} (or playable-cards 0)]
   [:td {:class "text-right tabular-nums"}
    [:span {:class "vault-value"} (views/eur value)]
    (when (pos? (or unpriced-cards 0))
      [:span {:class "text-warning ml-1"
              :title (str unpriced-cards " owned copies here have no Cardmarket price")} "*"])]])

(defn- set-table
  "One My Sets table. `owned-label` says which claim made a set appear; the
   copies columns describe the whole set either way, so a number means the
   same thing in both tables."
  [sets owned-label progress?]
  [:div {:class "overflow-x-auto rounded-box border border-base-300"}
   [:table {:class "table table-sm whitespace-nowrap"}
    [:thead
     [:tr
      [:th {} ""]
      [:th {} "Set"]
      [:th {:class "text-center"} "Code"]
      [:th {:class "text-center"} "Released"]
      [:th {:class "text-right"
            :title (str owned-label " printings, either finish")} owned-label]
      (when progress?
        ;; A list, not a vector: hiccup reads a vector as one malformed
        ;; element, so two sibling cells must be a sequence of forms.
        (list [:th {:class "text-right" :title "Printings of this set in the database"} "Cards"]
              [:th {} "Progress"]))
      [:th {:class "text-right"} "Copies"]
      [:th {:class "text-right"} "Coll."]
      [:th {:class "text-right"} "Play"]
      [:th {:class "text-right"} "Value"]]]
    [:tbody
     (map (fn [s] (set-row s owned-label progress?)) sets)]]])

(defn index-page
  "The dashboard: the tiles, the unpriced note when there are unpriced copies,
   and the two My Sets tables."
  [{:keys [user summary collection-sets play-sets toast]}]
  (page-shell/page
   {:title "My Sets" :user user :active-path "/dashboard" :toast toast}
   (views/page-header {:title    "My Collection"
                       :subtitle "What you hold, across every set."})
   (let [unpriced (:unpriced-cards summary)]
     [:div {:class "space-y-8"}
      [:div {:class "grid grid-cols-2 md:grid-cols-3 xl:grid-cols-6 gap-3"}
       (tile {:value (thousands (:total-cards summary)) :label "cards owned"})
       (tile {:value (thousands (:distinct-cards summary)) :label "distinct printings"})
       (tile {:value (thousands (:distinct-sets summary)) :label "sets"})
       (tile {:value (thousands (:collection-cards summary)) :label "collection copies"})
       (tile {:value (thousands (:playable-cards summary)) :label "playable copies"})
       (tile {:value (views/eur (:total-value summary)) :label "Cardmarket value" :hi? true})]
      (when (pos? (or unpriced 0))
        [:p {:class "text-sm text-base-content/70"}
         (thousands unpriced) " owned card" (when (not= 1 unpriced) "s")
         " have no published Cardmarket price and contribute nothing to the totals above."])
      [:div
       [:h2 {:class "font-heading text-lg font-bold mb-3"}
        "Collection "
        [:span {:class "text-sm font-normal text-base-content/60"}
         (count collection-sets) (if (= 1 (count collection-sets)) " set" " sets")
         " · release order"]]]
       (if (seq collection-sets)
         (set-table collection-sets "Collected" true)
         [:p {:class "text-sm text-base-content/70"}
          "No collection copies yet. "
          [:a {:href "/app/search" :class "link"} "Search for a card"]
          " or " [:a {:href "/app/sets" :class "link"} "browse sets"]
          " to start adding."])
      [:div
       [:h2 {:class "font-heading text-lg font-bold mb-3"}
        "Playable "
        [:span {:class "text-sm font-normal text-base-content/60"}
         (count play-sets) (if (= 1 (count play-sets)) " set" " sets")
         " · release order"]]]
       (if (seq play-sets)
         (set-table play-sets "Playable" false)
         [:p {:class "text-sm text-base-content/70"}
          "Nothing set aside to play yet. Playable copies are the ones "
          [:a {:href "/app/decks" :class "link"} "decks"]
          " are built from."])])))