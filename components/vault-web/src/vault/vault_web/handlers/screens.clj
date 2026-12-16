(ns vault.vault-web.handlers.screens
  "The read screens: the dashboard, the browse-sets and set pages, search,
   and one printing's page.

   Each takes the `db` datasource from the system and answers with a page.
   Every screen reads its query string through the vocabulary and the
   `web-request` readers, so an unrecognised choice widens the screen rather
   than breaking it - the rule the original's routes followed."
  (:require [next.jdbc :as jdbc]
            [clojure.string :as str]
            [next.jdbc.result-set :as rs]
            [ring.util.response :as resp]
            [vault.db.queries :as q]
            [vault.vault-web.vocabulary :as vocab]
            [vault.vault-web.views.card :as card-views]
            [vault.vault-web.views.index :as index-views]
            [vault.vault-web.views.search :as search-views]
            [vault.vault-web.views.set-detail :as set-detail-views]
            [vault.vault-web.views.sets :as sets-views]
            [vault.web-request.interface :as web-request]))

(defn- user-of
  [request]
  (web-request/session-user request))

(def ^:private kebab
  "Plain kebab-case keys, the reading every queries row comes back as."
  rs/as-unqualified-kebab-maps)

(defn- set-info
  "One set's header row - its name and icon - or nil, read with the same
   kebab-case builder the queries rows use, so the page reads one shape."
  [db set-code]
  (first (jdbc/execute! db [(str "SELECT code, name, icon_svg_uri"
                              " FROM sets WHERE code = ?") set-code]
                     {:builder-fn kebab})))

(defn- set-code-of
  "A set's code off the path, as a plain string. Reitit hands path params as
   keywords; everything downstream - the queries, the response header, the
   views - reads the code as text, so it is coerced to one here once rather
   than defended against at each read."
  [request]
  (some-> (get-in request [:path-params :code]) str))

(defn- card-id-of
  "A printing's id off the path, as a plain string. Same coercion as
   `set-code-of`: the id is a Scryfall UUID the queries bind verbatim."
  [request]
  (some-> (get-in request [:path-params :id]) str))

(defn- set-filters-of
  "The set page's two-axis filters, read off the query string: each axis all,
   owned or missing, anything unrecognised dropped to all. Older link shapes
   (`?owned=1`, `?show=<choice>`) still mean the collection axis, but only
   when the current parameter is absent, so a real choice is never
   overridden."
  [params]
  (let [legacy (when-not (web-request/first-value params "collection")
                 (let [owned (web-request/first-value params "owned")
                       show  (web-request/first-value params "show")]
                   (cond (= "1" owned) "owned" (seq show) show)))]
    ;; The axes are plain strings ("collection" "play"), read off the URL as
    ;; strings; the map they come back in is keyed by keyword, because that is
    ;; the shape every consumer reads - the query layer's :collection/:play
    ;; arguments and the views' link-params - and (name axis) was never needed.
    (into {}
          (for [axis vocab/filter-axes]
            [(keyword axis)
             (let [choice (or (when (= "collection" axis) legacy)
                              (web-request/first-value params axis))]
               (if (contains? vocab/set-filters choice) choice "all"))]))))

(defn index-handler
  "The dashboard: the tiles, and the two My Sets tables - the sets you have
   collected in, and the ones you hold playable copies of. Both tables read
   the same shelf from two questions.

   This is the app's dashboard: the vault module owns it and `vault.web.router`
   mounts it at /dashboard (behind the session guard the base's dashboard
   carried) in place of the skeleton's notes page."
  [db]
  (fn [request]
    (web-request/html
     (index-views/index-page
      {:user            (user-of request)
       :summary         (q/collection-summary db)
       :collection-sets (q/sets-holding db :collection)
       :play-sets       (q/sets-holding db :play)
       :toast           (web-request/saved-toast request)}))))

(defn sets-handler
  "The browse screen: every set newest first, with the name/code filter and
   the owned-only checkbox kept in the form."
  [db]
  (fn [request]
    (let [params     (web-request/params-of request)
          search     (web-request/trimmed params "q")
          owned-only (= "1" (web-request/first-value params "owned"))
          rows       (q/all-sets db (or search ""))]
      (web-request/html
       (sets-views/sets-page
        {:user       (user-of request)
         :sets       (if owned-only (filterv :distinct-owned rows) rows)
         :search     search
         :owned-only owned-only})))))

(defn set-handler
  "One set's page: the stats, the two-axis filters with their counts, the
   useful ranking, and the paginated card table.

   The useful filter's cutoff is a vocabulary member like every other choice:
   a `top` it does not know drops to the default rather than reaching a
   query. The per-cutoff chip counts each need their own baselines - a
   grouped read of one set - and the multiple beside a card is worked out
   over the page that was returned, not in SQL."
  [db]
  (fn [request]
    (let [params   (web-request/params-of request)
          set-code (set-code-of request)
          filters (set-filters-of params)
          top     (let [t (web-request/first-value params "top")]
                    (if (contains? vocab/useful-fractions t) t vocab/useful-default))
          baselines (q/set-useful-baselines db set-code top)
          useful-on (= "1" (web-request/first-value params "useful"))
          scope   (when useful-on baselines)
          total   (q/count-cards-in-set db set-code
                                        (:collection filters) (:play filters) scope)
          pages   (max 1 (int (Math/ceil (/ (double total) vocab/page-size))))
          page    (min (max 1 (web-request/parse-int (web-request/first-value params "page") 1))
                       pages)
          cards   (q/annotate-useful!
                   (q/cards-in-set db set-code
                                   (:collection filters) (:play filters)
                                   scope vocab/page-size (inc (* (dec page) vocab/page-size)))
                   baselines)
          set-info (set-info db set-code)
          ;; One count per choice on the control, each within the filters in
          ;; force, so every number is what clicking it would actually show.
          useful-counts (into {"all" (q/count-cards-in-set db set-code
                                                           (:collection filters) (:play filters) nil)}
                              (for [key (keys vocab/useful-fractions)]
                                [key (q/count-cards-in-set
                                      db set-code
                                      (:collection filters) (:play filters)
                                      (if (= key top) baselines
                                          (q/set-useful-baselines db set-code key)))]))
          ;; Carried on every link so a choice survives paging and the other
          ;; filters; keyword-keyed throughout, the same shape `filters` and
          ;; `counts` carry the axis in.
          link-params (cond-> (merge filters {:top top})
                        useful-on (assoc :useful "1"))]
      (web-request/html
       (set-detail-views/set-page
        {:user            (user-of request)
         :set-code        set-code
         :set-info        set-info
         :filters         filters
         :link-params     link-params
         :counts          (q/set-filter-counts db set-code
                                               (:collection filters) (:play filters) scope)
         :stats           (q/set-stats db set-code)
         :baselines       baselines
         :useful-on       useful-on
         :useful-counts   useful-counts
         :top             top
         :useful-fractions vocab/useful-fractions
         :page            page
         :pages           pages
         :total           total
         :cards           cards
         :next-url        (web-request/full-uri request)})))))

(defn wants-handler
  "The set's missing cards as a Cardmarket wants-list import file.

   Cardmarket's importer reads one card per line as
   `[quantity] [name] [(version)] [(expansion)]` and matches on the printed
   name, so the file carries no header or comment lines - anything it cannot
   parse comes back flagged rather than ignored."
  [db]
  (fn [request]
    (let [set-code (set-code-of request)
          wants    (q/want-list db set-code)
          body     (str/join "" (for [w wants]
                                  (str (:quantity w) " " (:name w) " (" (:set-name w) ")\n")))]
      {:status  200
       :headers {"Content-Type"        "text/plain; charset=utf-8"
                 "Content-Disposition" (str "attachment; filename=\"" set-code "-wants.txt\"")}
       :body    body})))

(defn search-filters-of
  "The search page's filters, read off the query string: set and type
   trimmed (blank means absent, and neither is vocabulary-validated), the
   colours split on comma, trimmed and upper-cased, narrowed to the
   vocabulary's letters and deduped first-seen, the rarity a vocabulary
   member or nil for any, and the page clamped into [1 pages] so a junk or
   out-of-range `page` still lands on a real page. An unrecognised choice
   widens the screen rather than breaking it, like every other control here."
  [params pages]
  (let [letters (set vocab/color-letters)
        colors  (when-let [raw (web-request/first-value params "colors")]
                  (->> (str/split raw #",")
                       (map (comp str/upper-case str/trim))
                       (filter letters)
                       distinct
                       vec))
        rarity  (let [r (web-request/first-value params "rarity")]
                  (when (contains? (set vocab/search-rarities) r) r))]
    {:set-code (web-request/trimmed params "set")
     :type     (web-request/trimmed params "type")
     :colors   (or colors [])
     :rarity   rarity
     :page     (min (max 1 (web-request/parse-int (web-request/first-value params "page") 1))
                    (max 1 pages))}))

(defn search-handler
  "The search screen: the term box and, when there is a term, the filtered,
   paginated card table. An empty term shows nothing to search yet.

   The filters and the page come off the query string through
   `search-filters-of`. The count query answers how many pages there are --
   it ignores the page, so the nominal parse is enough to ask it -- and the
   filters are parsed once more against the real page count, so :page lands
   clamped into [1 pages]. Junk parameters widen the screen rather than
   breaking it, like every other control here."
  [db]
  (fn [request]
    (let [params (web-request/params-of request)
          term   (web-request/trimmed params "q")]
      (if (seq term)
        (let [nominal (search-filters-of params 1)
              total   (q/count-search-cards db term nominal)
              pages   (max 1 (int (Math/ceil (/ (double total) vocab/search-page-size))))
              filters (search-filters-of params pages)
              cards   (q/search-cards db term
                                      (assoc filters
                                             :limit  vocab/search-page-size
                                             :offset (* (dec (:page filters))
                                                        vocab/search-page-size)))]
          (web-request/html
           (search-views/search-page
            {:user    (user-of request)
             :term    term
             :cards   cards
             :filters filters
             :page    (:page filters)
             :pages   pages
             :total   total})))
        (web-request/html
         (search-views/search-page
          {:user    (user-of request)
           :term    term
           :cards   nil
           :filters nil
           :page    1
           :pages   1
           :total   0}))))))

(defn card-handler
  "One printing's page: the art, the details, the counts and grades form,
   and the decks holding it. An unknown printing redirects home."
  [db]
  (fn [request]
    (let [card-id (card-id-of request)
          card    (q/card-by-id db card-id)]
      (if (nil? card)
        (resp/redirect "/dashboard")
        (web-request/html
         (card-views/card-page
          {:user  (user-of request)
           :card  card
           :notes (:notes (first (jdbc/execute! db ["SELECT notes FROM holdings WHERE card_id = ?" card-id])))
           :decks (q/decks-using db card-id)}))))))