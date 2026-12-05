# Spanish Reader

An Android reader for public domain Spanish literature from
[Project Gutenberg](https://www.gutenberg.org). Browse by author → work → chapter, then read.
Built on the same skeleton as [greek-reader](https://github.com/davidhansonc/greek-reader).

## Layout

```
pipeline/      Python: Gutenberg plain text → spanish.db (SQLite)
  fetch.py         download the catalog and every Spanish text into corpora/gutenberg/ (exit 10 = changed)
  parse_text.py    split one ebook into chapters and paragraphs
  build_db.py      build spanish.db from the downloaded texts
  overrides.yaml   title, author and form fixes, exclusions
  corrections.json text fixes found while reading (applied by build_db.py)
  corrections_tool.py  merge app exports, list fixes, write errata text
  check_report.py  CI guard: fail if the library shrank
  make_manifest.py write manifest.json for the app's updater
  tests/           offline tests with two tiny fixture books
corpora/       downloaded texts (git-ignored)
app/           Android app (Kotlin, Jetpack Compose), package app.spanishreader
.github/workflows/
  android.yml          builds a debug APK on every push
  pipeline-tests.yml   runs pipeline/tests on pipeline changes
  build-library.yml    monthly (and on pipeline changes): rebuild spanish.db, publish it
LICENSES/TEXTS.md      where the texts come from
```

## Build the database

```bash
cd pipeline
python3 -m venv ../.venv && source ../.venv/bin/activate
pip install -r requirements.txt
python -m unittest discover -s tests       # offline checks
python fetch.py --only 2000 15115          # a couple of books (quick dev build)
python build_db.py --only 2000 15115
python fetch.py                            # every Spanish text, ~900 books, slow on purpose
python build_db.py
```

By default the database is written to `app/src/main/assets/spanish.db`. A database
in assets is copied into the app on first launch, which is handy for a small
dev build. The full database is meant to be downloaded by the app instead.

Quick check of one file:

```bash
python parse_text.py ../corpora/gutenberg/pg2000.txt
```

`fetch.py` waits a second between downloads, as Project Gutenberg asks of automated
clients. Set `GUTENBERG_MIRROR` to use a mirror with the same `/cache/epub/` layout.

## Database schema

| table | columns |
|---|---|
| `authors` | `id, key, name, birth_year, death_year, sort_key` |
| `works` | `id, author_id, key, title, source, form, issued, sort_key` |
| `chapters` | `id, work_id, ref, label, ord` (ref is NULL when a work is a single chapter) |
| `paragraphs` | `id, chapter_id, n, text` |
| `meta` | `built_at, schema_version, corpus_versions` |

`works.key` is `source:id`, e.g. `gutenberg:2000`. `form` is `prose`, `verse` or `drama`.
Verse paragraphs (stanzas) keep their line breaks.

Row ids change on every rebuild. Anything saved in the app (reading position,
last chapter, corrections) is keyed by work key + chapter ref + paragraph number `n`.
Chapter refs are the chapter's position in the work ("1", "2", ...), so a change to
how a book is split can move saved positions; corrections then show as stale.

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
own release URL). The repository must be public for the app to download the release
without a token.
