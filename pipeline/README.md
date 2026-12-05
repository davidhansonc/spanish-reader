# Pipeline: Project Gutenberg → spanish.db

Modeled on greek-reader's `pipeline/` (fetch → parse → build_db → SQLite).

```sh
pip install -r requirements.txt
python fetch.py                      # catalog + every Spanish-only text (slow: 2 s between requests)
python fetch.py --ids 2000 320 17340 # or just a few books
python build_db.py --out spanish.db --fts
python test_books.py                 # structure checks on Quijote, Lazarillo, Marianela
python -m unittest discover -s tests   # offline checks on small HTML fixtures (CI runs these)
```

- **fetch.py** reads `pg_catalog.csv`, keeps `Type=Text` and `Language=es`, and saves
  `pg<N>.rdf` + `pg<N>-images.html` per book in `../corpora/gutenberg/<N>/`. Exit 10 when
  something new was downloaded (for a scheduled rebuild, like greek-reader's `fetch.sh`).
  `--from-gitenberg DIR` copies GITenberg clones instead, for offline work.
- **parse_html.py** splits a book into chapters and paragraphs. Chapters come from h1–h6
  headings when the book has them, otherwise from paragraphs that read as headings
  ("Tratado Primero", "Capítulo IV", "Prólogo", "XII"). Shallower headings become parts
  (Quijote's two parts, Nazarín's five). Licence, tables of contents, transcriber's notes,
  title pages and publisher's back matter are dropped. Verse keeps its line breaks.
- **build_db.py** writes `authors / works / chapters / paragraphs / meta`. Metadata comes from
  the RDF; `overrides.yaml` fixes titles and names and excludes books.

## Schema (v1)

| table | key columns |
|---|---|
| authors | pg_agent (Gutenberg agent id), name ("Benito Pérez Galdós"), name_inverted, birth, death |
| works | pg_id, author_id, title, subtitle, other_authors, subjects, issued, heading_mode, chars |
| chapters | work_id, ref ("1", "2"…), part, label ("Capítulo II"), title ("Que trata de…"), ord |
| paragraphs | chapter_id, n (1-based), kind (`p` prose, `v` verse, `h` subheading), text |

Save reading positions as `pg_id + chapter ref + paragraph n`; row ids change per build.

## Also here

- **corrections_tool.py** merges text fixes exported from the app into `corrections.json`;
  build_db.py applies them, keyed by `gutenberg:<pg_id>` + chapter ref + paragraph n.
- **check_report.py** stops CI publishing a library that shrank (compares build reports).
- **make_manifest.py** writes the `manifest.json` the app checks for updates.

## Known gaps

- Footnote markers ("[1]") and note paragraphs are left in the text for now.
- Bilingual books (`es; en`) are skipped.
- Only works first written in Spanish: translations (a translator in the RDF, "Translations
  into Spanish" or other-literature subjects, ancient authors) and readers for learners are
  left out and listed under `not_original` in build_report.json. Fix misses in overrides.yaml.
