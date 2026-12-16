# Spec: Card search filters + pagination on /app/search

## Goal
The existing `/app/search` screen lets a user search card names and narrow results with set, type, color and rarity filters, paginated 50 cards per page.

## Why
Name search exists but has no narrowing and silently caps at 200 results; collectors need to filter a search down to a set, a card type, a color identity or a rarity, and see every match without truncation.

## Inputs
GET /app/search query params:
- `q` — search term (existing; empty term shows the empty search form, no results).
- `set` — set code (e.g. `lea`); unrecognised codes simply match nothing (a code is not a vocab value).
- `type` — free-text type filter (e.g. `creature`); unrecognised values match nothing.
- `colors` — comma-separated color letters, multi-select, AND semantics (e.g. `g,u` = green AND blue). Valid letters W U B R G; letters outside WUBRG are dropped; `colorless=1`-style opt-in is not built.
- `rarity` — one of `common uncommon rare mythic` (vocab). Unrecognised values widen to "any".
- `page` — integer, clamped to [1, pages]; garbage widens to page 1.

Example: `/app/search?q=lightning&set=lea&type=instant&colors=r&rarity=common&page=2`

## Outputs
HTML search results page: the search box + filter bar, the card table for the current page (shared `card-table` view), a prev/next pager with `page / pages` counter, and a result-count line. Filters survive page changes via link params.

## Behaviour
- Search remains name-only LIKE with the existing ranking (exact → prefix → substring).
- Filters are combined with AND; empty/absent filter means "any" for that axis.
- Color filter: card matches only if its `colors` string contains ALL selected letters; a card with no colors (colorless, `colors = ''`) matches only when zero colors are selected.
- Type filter is a case-insensitive prefix match on `type_line` (same pattern as the existing Basic-land exclusion), so `creature` also matches `Creature — Legendary ...`.
- Result set is paginated at 50 per page via a COUNT query with the same filters + LIMIT/OFFSET; the 200-result cap and its "(capped)" label are removed.
- Unrecognised rarity/type/color values widen or match nothing rather than erroring (existing design rule: an unrecognised choice widens the screen rather than breaking it).
- Filter values are carried across pagination links (q, set, type, colors, rarity).
- Filter options for set dropdown are built from existing set rows; rarity options from the fixed vocabulary; color chips from W U B R G.

## Edge cases
- Empty/whitespace `q`: show the search form, run no query (existing behaviour, kept).
- No results after filtering: empty-state line in place of the table.
- `page` beyond last page: clamped to last page. `page` garbage/negative: page 1.
- `colors` with duplicate or invalid letters: deduped, invalid dropped; `colors=` empty → any.
- `set` code that matches nothing: empty state (not an error).
- Very large result sets: pagination bounds page rendering; no overall cap.

## Errors
- No new failure modes: bad params widen or match nothing; nothing throws on bad input (parse-int-style helpers, vocab validation as on the set page).

## Out of scope
- Full-text search, fuzzy matching, or searching beyond the name column.
- Ownership (collection/play) filters on search results.
- Sorting controls; result ordering stays as today.
- A "colorless" filter option.
- Changes to the set page, sell screen, or any other screen.

## Files touched
- `components/db/src/vault/db/queries.clj` (existing) — filtered+paginated search query and count query
- `components/vault-web/src/vault/vault_web/handlers/screens.clj` (existing) — search-handler param parsing/pagination
- `components/vault-web/src/vault/vault_web/views/search.clj` (existing) — filter bar, pager, result count
- `components/vault-web/src/vault/vault_web/vocabulary.clj` (existing) — search page size (50), rarity vocab
- `components/vault-web/test/.../views_test.clj` or matching query test ns (existing) — new tests

## How we verify
- `clojure -M:test` (Kaocha) green, including new query tests for the filtered/paged search and new view markup tests for the filter bar + pager.
- Manual: `/app/search?q=&set=...&colors=...&page=2` renders filtered page 2 with working prev/next.

## Assumptions
- ASSUMED: type filter is free-text prefix match (no fixed vocabulary) because type_line values are too varied to enumerate safely.
- ASSUMED: search page size is its own constant (50), separate from the set page's `vocab/page-size` (250).
- ASSUMED: colorless cards are excluded whenever any color letters are selected; no explicit colorless option.
- ASSUMED: empty `q` with filters set still shows no results (filters require a term), keeping the screen's meaning as "search results".
