(ns vault.web_ui.views.forms
  "Form fields, in DaisyUI's `label` + `input` shape. Every field takes a
   `:name`, and `:value` pre-fills it - a re-render after a refused write
   keeps what the person typed."
  (:require [clojure.string :as str]))

(defn field
  "A labelled field. `:label` is the word above it, `:hint` the sentence under
   it, `:error` the sentence in its error colour. `input` is the control's
   attrs merged with `:name`, `:value` and `:class`."
  [{:keys [label hint error name value type placeholder required?]} input-attrs & content]
  [:div {:class "w-full"}
   (when label
     [:label {:class "label py-1"}
      label
      (when required? [:span {:class "text-error ml-0.5"} "*"])])
   [:input (cond-> (merge {:type (or type "text")
                           :name name
                           :class (str "input w-full"
                                       (when error " input-error"))}
                          input-attrs)
             (some? value) (assoc :value value)
             placeholder   (assoc :placeholder placeholder)
             required?     (assoc :required true))]
   (when error
     [:label {:class "label py-1 text-error"} error])
   (when hint
     [:label {:class "label py-1 text-base-content/70"} hint])
   (when (seq content)
     ;; The content goes straight in as the div's children. No fragment
     ;; wrapper: hiccup2 has no fragment tag, so (into [:<>] content) here
     ;; drew a literal `<<>>` element around it.
     [:div {:class "mt-1"}
      content])])

(defn input
  "A bare input, for the inline filter controls a toolbar or table carries:
   `:size` `:sm` or `:xs`, `:width` a Tailwind width (`:sm` is `w-24`), and
   `:class` any extra class. The type defaults to `text`; every other opt -
   `:type`, `:name`, `:value`, `:placeholder` - goes straight on the element."
  [{:keys [size width class] :as opts}]
  [:input (merge (dissoc opts :size :width :class)
                 {:type  (or (:type opts) "text")
                  :class (str/join " " (remove nil?
                                               ["input"
                                                (case size
                                                  :sm "input-sm"
                                                  :xs "input-xs"
                                                  nil)
                                                (case width
                                                  :sm "w-24"
                                                  :md "w-44"
                                                  :lg "w-56"
                                                  nil)
                                                class]))})])

(defn text-field
  "A one-line field."
  [opts]
  (field opts {}))

(defn textarea-field
  "A multi-line field: `:rows` sets its height, `:value` its content."
  [{:keys [rows] :as opts}]
  [:div {:class "w-full"}
   (when (:label opts)
     [:label {:class "label py-1"} (:label opts)])
   ;; A textarea's text is its element's content, not an attribute, so the
   ;; value is a child of the vector, not an attribute of it. `h/html` escapes
   ;; it, so a body cannot inject markup.
   ;;
   ;; The `when` is `into`'s second argument, outside the element vector. Put
   ;; it inside and its own vector becomes the child, which hiccup renders as a
   ;; tag: `<First line></First line>`.
   (into [:textarea (cond-> {:name  (:name opts)
                             :rows  (or rows 4)
                             :class (str "textarea w-full"
                                         (when (:error opts) " textarea-error"))})]
         (when (some? (:value opts))
           [(str (:value opts))]))
   (when (:error opts)
     [:label {:class "label py-1 text-error"} (:error opts)])
   (when (:hint opts)
     [:label {:class "label py-1 text-base-content/70"} (:hint opts)])])

(defn select-field
  "A select field. `:options` is a sequence of `[value label]` pairs, or of
   bare values; `:value` selects one."
  [{:keys [label name options value error hint]}]
  [:div {:class "w-full"}
   (when label
     [:label {:class "label py-1"} label])
   [:select {:name name
             :class (str "select w-full"
                         (when error " select-error"))}
    (for [option options]
      (let [[v l] (if (vector? option) option [option option])]
        [:option (cond-> {:value v} (= v value) (assoc :selected true)) l]))]
   (when error
     [:label {:class "label py-1 text-error"} error])
   (when hint
     [:label {:class "label py-1 text-base-content/70"} hint])])

(defn checkbox-field
  "A labelled checkbox: the box first, then the word beside it, so the whole
   label is the click target. `:size` `:sm` (the default) or `:xs`; `:block?`
   lays the label out `justify-start gap-3` for a full-width form row rather
   than a filter toolbar's `cursor-pointer gap-2`; `:hint` the small dimmed
   sentence after the label. `:value` is what the box submits (default `\"1\"`)."
  [{:keys [name label size block? hint value checked attrs]}]
  [:label {:class (str "label "
                       (if block? "cursor-pointer justify-start gap-3"
                                   "cursor-pointer gap-2"))}
   ;; The extra attrs land on the box, not on the label: a stray class or id
   ;; belongs to the control, and the label keeps only its layout classes.
   [:input (merge (dissoc attrs :class)
                  {:type "checkbox"
                   :name name
                   :value (or value "1")
                   :class (str "checkbox "
                               (case size
                                 :xs "checkbox-xs"
                                 "checkbox-sm"))
                   :checked (boolean checked)})]
   [:span label]
   (when hint
     [:span {:class "text-sm text-base-content/70"} hint])])

(defn tick-pair
  "One tickbox with its hidden `0`, as the vector pair the card table and the
   card page hold in a cell: the checkbox first, then the hidden `0`, both
   submitted with the row so the tick's presence or absence decides without
   JavaScript. `:form` associates both with a named form, so one form can
   save many rows. `:class` adds an extra class to the box; `:data-role`
   defaults to `:name`.

   The classes and the order of the two inputs are a correctness rule, not a
   style - the no-JS contract depends on them, so this returns a pair, not a
   fragment that hides the order."
  [{:keys [name label checked form class data-role]}]
  [[:input (cond-> {:type       "checkbox"
                    :class      (str "tickbox checkbox checkbox-sm"
                                     (when class (str " " class)))
                    :name       name
                    :value      "1"
                    :data-role  (or data-role name)
                    :aria-label label
                    :checked    (boolean checked)}
             form (assoc :form form))]
   [:input (cond-> {:type  "hidden"
                    :name  name
                    :value "0"}
             form (assoc :form form))]])

(defn form-actions
  "A form's submit row: its submit button and a cancel link."
  ([label] (form-actions {} label))
  ([{:keys [cancel-label cancel-href secondary-label secondary-href]} label]
   [:div {:class "flex items-center gap-3 pt-2"}
    [:button {:type "submit" :class "btn btn-primary"} label]
    (when secondary-label
      [:a {:href secondary-href :class "btn btn-ghost"} secondary-label])
    (when cancel-label
      [:a {:href cancel-href :class "btn btn-ghost"} cancel-label])]))
