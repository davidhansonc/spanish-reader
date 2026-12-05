# Spanish Reader

An Android reader for public domain Spanish literature from
[Project Gutenberg](https://www.gutenberg.org). Browse by author → work → chapter, then read.
Built on the same skeleton as [greek-reader](https://github.com/davidhansonc/greek-reader).

## Layout

```
pipeline/      Python: Project Gutenberg → spanish.db (SQLite); see pipeline/README.md
  fetch.py         download the catalog and each Spanish book's RDF + HTML into corpora/gutenberg/ (exit 10 = new books)
  parse_html.py    split one book into chapters (with parts) and paragraphs
  build_db.py      build spanish.db; applies corrections.json
  test_books.py    structure checks on Quijote, Lazarillo, Marianela
  overrides.yaml   title and name fixes, exclusions
  corrections.json text fixes found while reading
  corrections_tool.py  merge app exports, list fixes, write errata text
  check_report.py  CI guard: fail if the library shrank
  make_manifest.py write manifest.json for the app's updater
corpora/       downloaded books (git-ignored)
app/           Android app (Kotlin, Jetpack Compose), package app.spanishreader
.github/workflows/
  android.yml          builds a debug APK on every push
  build-library.yml    monthly (and on pipeline changes): fetch, test, rebuild spanish.db, publish it
LICENSES/TEXTS.md      where the texts come from
```

## Build the database

```bash
cd pipeline
python3 -m venv ../.venv && source ../.venv/bin/activate
pip install -r requirements.txt
python fetch.py --ids 2000 320 17340       # a few books (quick dev build)
python test_books.py
python build_db.py --only 2000 320 17340
python fetch.py                            # every Spanish text (slow on purpose: 2 s between requests)
python build_db.py
```

By default the database is written to `app/src/main/assets/spanish.db`. A database
in assets is copied into the app on first launch, which is handy for a small
dev build. The full database is meant to be downloaded by the app instead.

## Database schema (v1)

| table | columns |
|---|---|
| `authors` | `id, pg_agent, name, name_inverted, birth, death, sort_key` |
| `works` | `id, author_id, pg_id, title, subtitle, other_authors, subjects, issued, heading_mode, chars, collection, sort_key` (collection `library` or `learners`) |
| `chapters` | `id, work_id, ref, part, label, title, ord` |
| `paragraphs` | `id, chapter_id, n, kind, text` (kind `p` prose, `v` verse, `h` subheading) |
| `meta` | `built_at, schema_version, corpus_versions` |

Row ids change on every rebuild. Anything saved in the app (reading position,
last chapter, corrections) is keyed by work key `gutenberg:<pg_id>` + chapter ref +
paragraph number `n`. Chapter refs are the chapter's position in the work ("1", "2", ...),
so a change to how a book is split can move saved positions; corrections then show as stale.

## Fixing errors in the texts

1. **In the app:** select the wrong text (within one paragraph), choose **Fix**, type the
   correction, and pick a kind. The fix shows right away with a light tint. It is saved on
   the phone and laid over spanish.db, so it survives library updates.
2. **Export:** Settings → Text corrections → **Save file**, then get `corrections.json` onto
   your computer.
3. **Merge into the repo:**
   ```bash
   cd pipeline
   python corrections_tool.py merge ~/Downloads/corrections.json
   git add corrections.json && git commit -m "Text corrections" && git push
   ```
   The push triggers *Build library*, which bakes the fixes into the published spanish.db.
4. **Report upstream:** `python corrections_tool.py issues` prints tables to send to
   Project Gutenberg's errata address.

## Selection tools

Select text in the reader for **Translate**, **Parse** or **Define**. They call the
Anthropic Messages API with your own API key (Settings), using the model you pick there.

## Library downloads

The app reads `libraryManifestUrl` from `gradle.properties` (CI passes this repository's
own release URL). While the repository is private, enter a GitHub token in the app
(on the first-run screen or in Settings → Library downloads): a fine-grained token
limited to this repository with read-only Contents access. The app then fetches the
release files through the GitHub API. A public repository needs no token.
