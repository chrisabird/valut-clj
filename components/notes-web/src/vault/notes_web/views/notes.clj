(ns vault.notes-web.views.notes
  "The notes screens: the list, and the create and edit form."
  (:require [clojure.string :as str]
            [vault.page-shell.interface :as page-shell]
            [vault.web_ui.interface :as views]))

(def ^:private list-path "/app/notes")

(def ^:private preview-length 80)

(defn- body-preview
  "The first `preview-length` characters of a note's body, with an ellipsis
   when it ran over. A note may have no body at all, and then there is
   nothing to preview."
  [body]
  (when-let [s (some-> body str str/trim not-empty)]
    (if (> (count s) preview-length)
      (str (subs s 0 preview-length) "…")
      s)))

(defn- note-row [note]
  (views/table-row {}
   (views/cell {}
    [:a {:href (str "/app/note/" (:note/id note) "/edit")}
     (:note/title note)])
   (views/cell {:muted? true}
    (or (body-preview (:note/body note)) "—"))
   (views/cell {:mono? true}
    (str (:note/created_at note)))
   (views/cell {:align :end}
    (views/button {:href (str "/app/note/" (:note/id note) "/edit")
                   :size :xs :variant :ghost}
      "Edit"))))

(defn list-page
  "Every note, newest first, with the create action at the right."
  [{:keys [user notes toast]}]
  (page-shell/page
   {:title "Notes" :user user :active-path list-path :toast toast}
   (views/page-header {:title        "Notes"
                       :subtitle     "Everything you have written down."
                       :action-label "New note"
                       :action-url   (str list-path "/new")})
   (if (seq notes)
     (views/card {:flush? true}
      (views/table
       {:columns [{:label "Title"}
                  {:label "Body"}
                  {:label "Created"}
                  {:label "" :align :end}]
        :rows    (map note-row notes)
        :label   "Notes"
        :id      "notes-table"}))
     (views/empty-state {:title        "No notes yet"
                         :description  "Write your first note."
                         :action-label "New note"
                         :action-url   (str list-path "/new")}))))

(defn- note-form
  "The create and edit form: `title` and `body`, with `error` and `values`
   for a refused write."
  [{:keys [user note error values action-label action-url cancel-url]}]
  (let [v (merge {:title (:note/title note)
                  :body  (:note/body note)}
                 values)]
    (page-shell/page
     {:title (if (:note/id note) "Edit note" "New note")
      :user  user
      :active-path list-path}
     (views/page-header {:title (if (:note/id note) "Edit note" "New note")})
     (views/card {:narrow? true}
      [:form {:method "post" :action action-url}
       (views/text-field {:label "Title" :name "title" :value (:title v)
                          :required? true :error (:title error)})
       [:div {:class "mt-4"}
        (views/textarea-field {:label "Body" :name "body" :value (:body v) :rows 8})]
       [:div {:class "mt-6"}
        (views/form-actions {:cancel-label "Cancel" :cancel-href cancel-url}
                            action-label)]]))))

(defn new-page
  "The create form."
  [{:keys [user error values]}]
  (note-form {:user user :error error :values values
              :action-label "Create note"
              :action-url list-path
              :cancel-url list-path}))

(defn edit-page
  "The edit form, with the note's current values."
  [{:keys [user note error values]}]
  (note-form {:user user :note note :error error
              :values (merge {:title (:note/title note) :body (:note/body note)} values)
              :action-label "Save note"
              :action-url (str "/app/note/" (:note/id note))
              :cancel-url list-path}))