# Spanish Reader

An Android reader for public domain Spanish literature from
[Project Gutenberg](https://www.gutenberg.org). Browse by author → work → chapter, then read.
Built on the same skeleton as [greek-reader](https://github.com/davidhansonc/greek-reader).

## Layout

```
pipeline/      Python: Project Gutenberg → spanish.db (SQLite); see pipeline/README.md
  fetch.py         download the catalog and each Spanish book's RDF + HTML into corpora/gutenberg/ (exit 10 = new books)
  parse_html.py    split one book into chapters (with parts) and paragraphs
  build_db.py      build spanish.db
  test_books.py    structure checks on Quijote, Lazarillo, Marianela
  overrides.yaml   title and name fixes, exclusions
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
last chapter) is keyed by work key `gutenberg:<pg_id>` + chapter ref +
paragraph number `n`. Chapter refs are the chapter's position in the work ("1", "2", ...),
so a change to how a book is split can move saved positions.

## Selection tools

Select text in the reader for **Dictionary**, **Parsing** or **AI**.

**Dictionary** and **Parsing** work offline, with no AI (one sheet, two tabs): for each selected word it shows the lemma and the
grammatical form (*dijo* → *decir*, preterite indicative, 3rd person singular; *dímelo* → *di* + *me* +
*lo*; old spellings like *dixo* or *fué* through their modern form) and the Wiktionary
entry, with a Parsing box that lists every reading of the word (verbs: tense, mood,
person, number; nouns and adjectives: gender, number; pronouns: person, number, case).
The book icon in the top bar (home screen and reader) opens the same sheet with a search
field, to look up any word. It needs `dictionary.db`, downloaded once (about 14 MB) from
the sheet itself or from About. Tap a lemma to look it up; the sheet's buttons hand the
word to the AI.

**AI** opens Define, Translate and Explain tabs, which call the Anthropic Messages API with your own API key
(Settings), using the model you pick there.

## Offline dictionary

`pipeline/build_dict.py` builds `dictionary.db` from Wiktionary's Spanish entries as
extracted by [doozan/spanish_data](https://github.com/doozan/spanish_data) (CC BY-SA):
headwords with senses, gender and etymology, plus every inflected form with its lemma.
`pipeline/es_morph.py` names each verb form's tense and person by conjugating the lemma
(regular endings, spelling and stem changes, a table of irregular verbs) and keeping
the forms Wiktionary lists. The Build dictionary workflow publishes it monthly to the
`library` release as `dictionary.db.gz` + `dictionary-manifest.json`.

## Library downloads

The app reads `libraryManifestUrl` from `gradle.properties` (CI passes this repository's
own release URL). While the repository is private, enter a GitHub token in the app
(on the first-run screen or in Settings → Library downloads): a fine-grained token
limited to this repository with read-only Contents access. The app then fetches the
release files through the GitHub API. A public repository needs no token.

## Keys backup file

Settings → Backup file saves the Anthropic API key, model and GitHub token to a JSON file on
the phone (e.g. Documents), and keeps it up to date when they change. After a reinstall, use
Restore (on the first-run screen or in Settings). Restore also reads the Greek reader's file.
