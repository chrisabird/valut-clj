(ns vault.web_ui.views.detail-parts
  "Cards: a screen's section, a table's box, a record form, and a panel -
   a card with its repeated uppercase heading."
  (:require [clojure.string :as str]))

(def ^:private panel-heading-classes
  "The panel heading's classes, shared by every screen's `panel`. `font-heading`
   is a custom theme token, so it stays as written."
  "font-heading text-sm font-bold uppercase tracking-wide text-base-content/70 mb-3")

(defn card
  "A screen's section, a table's box or a record form. `title` and `subtitle`
   make a heading. `action` is `{label href}`, drawn at the heading's right.
   `error` is an error alert above the content. `flush?` holds a table or a
   strip with no padding. `narrow?` is a form not yet in cards. `:width`
   adds a width class (`:full` is `w-full`, `:narrow` `max-w-sm mx-auto`),
   `:border?` draws the `base-300` border, and `:class` adds any extra class."
  [{:keys [title subtitle action error flush? narrow? width border? class attrs]} & content]
  [:section
   (assoc (merge (dissoc attrs :class)
                 (when class {:class class}))
          :class (cond-> "card bg-base-100 shadow min-w-0"
                   flush?   (str " overflow-clip")
                   narrow?  (str " max-w-2xl")
                   (= :full width)   (str " w-full")
                   (= :narrow width) (str " w-full max-w-sm mx-auto")
                   (= :wide width)   (str " max-w-2xl")
                   border?  (str " border border-base-300")
                   class    (str " " class)
                   (:class attrs) (str " " (:class attrs))))
   (when (or title action)
     [:div {:class "flex items-start justify-between gap-4 px-6 pt-5"}
      [:div
       (when title
        [:h2 {:class "font-heading text-lg font-bold tracking-tight"} title])
       (when subtitle
        [:p {:class "text-sm text-base-content/70 mt-0.5"} subtitle])]
      (when-let [{:keys [label href]} (if (map? action) action nil)]
        [:a {:href href :class "btn btn-primary btn-sm shrink-0"} label])])
   (when error
     [:div {:class "px-6 pt-4"}
      [:div {:class "alert alert-error"} error]])
   (if flush?
     (into [:div] content)
     ;; The content goes straight in as the div's children. hiccup2 has no
     ;; fragment tag: an (into [:<>] content) wrapper here drew a literal
     ;; `<<>>` element around the body.
     [:div {:class "px-6 py-5"}
      content])])

(defn card-title
  "DaisyUI's `card-title`, for a card's own heading (as the centred sign-in
   card's is). `:center?` adds `justify-center`; `:size` `:lg` or `:sm` sets
   its size."
  [{:keys [center? size attrs]} & content]
  (into [:h2 (merge (dissoc attrs :class)
                    {:class (str/join " " (remove nil?
                                                  ["card-title"
                                                   (case size
                                                     :lg "text-2xl"
                                                     :sm "text-base"
                                                     nil)
                                                   (when center? "justify-center")
                                                   (:class attrs)]))})]
        (remove nil?)
        content))

(defn card-body
  "DaisyUI's `card-body`, the padded interior of a card. `:center?` centres
   its content, for the signed-out error card."
  [{:keys [center? attrs]} & content]
  (into [:div (merge (dissoc attrs :class)
                     {:class (str/join " " (remove nil?
                                                   ["card-body"
                                                    (when center? "items-center text-center")
                                                    (:class attrs)]))})]
        (remove nil?)
        content))

(defn card-actions
  "DaisyUI's `card-actions`, a card's row of actions. `:justify` `:end` or
   `:center` positions them; `:class` adds any extra class."
  [{:keys [justify attrs]} & content]
  (into [:div (merge (dissoc attrs :class)
                     {:class (str/join " " (remove nil?
                                                   ["card-actions"
                                                    (case justify
                                                      :end "justify-end"
                                                      :center "justify-center"
                                                      nil)
                                                    (:class attrs)]))})]
        (remove nil?)
        content))

(defn panel
  "A card with a heading: `card bg-base-100 shadow p-5` (plus width and
   `:class` extras) wrapping the repeated uppercase `h3` and the body
   `content`. `:width` `:wide` (or `:narrow?`) gives `max-w-2xl`;
   `:border?` draws the `base-300` border."
  [{:keys [title width narrow? border? class attrs]} & content]
  [:div {:class (str/join " " (remove nil?
                                        [(str "card bg-base-100 shadow p-5"
                                              (when (or (= :wide width) narrow?)
                                                " max-w-2xl")
                                              (when (= :full width) " w-full")
                                              (when border? " border border-base-300")
                                              class
                                              (:class attrs))]))}
   (when (some? title)
     [:h3 {:class panel-heading-classes} title])
   ;; The content goes straight in as the panel's children. No fragment
   ;; wrapper: hiccup2 has no fragment tag, so (into [:<>] content) here
   ;; drew a literal `<<>>` element around the body.
   (remove nil? content)])
