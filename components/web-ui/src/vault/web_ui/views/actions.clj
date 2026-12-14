(ns vault.web_ui.views.actions
  "Buttons, links and joined filter items, drawn as DaisyUI's `btn`, `link`
   and `join`."
  (:require [clojure.string :as str]))

(defn- button-sizes [size]
  (case size
    :form "w-full"
    :row  "btn-xs"
    :xs   "btn-xs"
    :sm   "btn-sm"
    nil))

(defn- button-colour
  [{:keys [variant destructive]}]
  (cond
    destructive "btn-error"
    (= :primary variant) "btn-primary"
    (= :outline variant) "btn-outline"
    (= :error variant) "btn-error"
    (= :link variant) "btn-link btn-ghost"
    (= :ghost variant) "btn-ghost"
    :else nil))

(defn button-attrs
  "The attrs of a `button` or a link from its `opts`."
  [{:keys [size disabled active? block? href class icon] :as opts}]
  (let [link?   (some? href)
        classes (->> ["btn"
                      (button-sizes size)
                      (button-colour opts)
                      (when icon "btn-square")
                      (when active? "btn-active")
                      (when block? "w-full")
                      (when (and link? disabled) "btn-disabled")
                      class]
                     (remove nil?)
                     (str/join " "))
        attrs   (assoc (dissoc opts
                               :variant :size :icon :destructive :disabled
                               :active? :block?)
                       :class classes)]
    (cond
      (not disabled) attrs
      link?          (-> attrs (dissoc :href) (assoc :aria-disabled "true"))
      :else          (assoc attrs :disabled true))))

(defn button
  "A button or a link. `:variant` is `:primary`, `:secondary` (the default),
   `:outline`, `:error`, `:link` or `:ghost`. `:href` draws a link.
   `:destructive`, `:disabled` and `:active?` set states; `:block?` stretches
   the button to the width of its container; sizes `:xs` and `:sm` (as well as
   the older `:row` and `:form`). `content` is the label or markup inside."
  [opts & content]
  (let [tag (if (:href opts) :a :button)]
    (into [tag (button-attrs opts)]
          (remove nil?)
          content)))

(defn link
  "An inline link. `:hover?` adds `link-hover`, `:bold?` sets `font-medium`,
   and any other `:attrs` (or top-level opts) land on the element."
  [opts & content]
  (let [attrs   (dissoc opts :hover? :bold?)
        classes (str/join " " (remove nil?
                                      ["link"
                                       (when (:hover? opts) "link-hover")
                                       (when (:bold? opts) "font-medium")
                                       (:class attrs)]))]
    (into [:a (merge (dissoc attrs :class) {:class classes})]
          (remove nil?)
          content)))

(defn- join-classes
  [{:keys [size active?]}]
  (str/join " " (remove nil?
                        ["join-item btn"
                         (case size
                           :xs "btn-xs"
                           :sm "btn-sm"
                           nil)
                         (when active? "btn-active")])))

(defn join
  "A row of joined filter choices, as DaisyUI's `join`. Each of `items` is
   `{:label :href :size :active? :count}`, the count drawn dimmed after the
   label. The current choice carries `:active? true`. Nil with no items."
  [items]
  (when (seq items)
    [:div {:class "join"}
     (for [{:keys [label href size active? count] :as item} items]
       ^{:key label}
       (if href
         [:a {:href href :class (join-classes item)}
          label
          (when (some? count)
            [:span {:class "text-base-content/60 ml-1"} count])]
         [:button {:type "button"
                   :disabled (when-not active? true)
                   :class (join-classes (assoc item :size size))}
          label
          (when (some? count)
            [:span {:class "text-base-content/60 ml-1"} count])]))]))
