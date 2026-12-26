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
| works | pg_id, author_id, title, subtitle, other_authors, subjects, issued, heading_mode, chars, collection (`library` / `learners`) |
| chapters | work_id, ref ("1", "2"…), part, label ("Capítulo II"), title ("Que trata de…"), ord |
| paragraphs | chapter_id, n (1-based), kind (`p` prose, `v` verse, `h` subheading), text |

Save reading positions as `pg_id + chapter ref + paragraph n`; row ids change per build.

## Dictionary: Wiktionary → dictionary.db

```sh
git clone --depth 1 https://github.com/doozan/spanish_data ../corpora/spanish_data
python build_dict.py ../corpora/spanish_data --out dictionary.db   # about 30 s, 44 MB
python dict_lookup.py dictionary.db dijo dixo dímelo               # look words up as the app does
```

- **build_dict.py** reads `es-en.data` (headwords, senses) and `es_allforms.csv` (form → lemma),
  adds `dict_extra.data` (a few words the extract lacks, such as the preposition *a*), and
  writes `entries / forms / tagsets / meta`. Verb forms with attached pronouns (*dámelo*) are
  left out when the bare form is listed; the app splits them off.
- **es_morph.py** names each verb form's slot (tense, mood, person) by conjugating the lemma,
  trying each stem-change pattern and keeping the one that explains most listed forms
  (99.7% of Wiktionary's verb forms placed). Also `fold()`, the lookup key (lower case, no
  accents, ñ kept), and the clitic splitter; `app/.../data/Dictionary.kt` copies both.
- **dict_lookup.py** is the reference lookup; `Dictionary.kt` follows the same steps.

## Reference section: the other dictionaries and thesauruses

```sh
python fetch_reference.py                    # pinned sources into ../corpora/reference (90 MB)
python build_reference.py dictionary.db      # adds them to a built dictionary.db, about 2 min, 95 MB in all
```

- **fetch_reference.py** lists each source's address and checksum. Wikcionario is the Internet
  Archive's copy of the May 2022 dump: to move to a newer one, change both and check the templates.
- **build_reference.py** writes `sources` and `articles` (one JSON body per word, part of speech and
  source; shapes in its header). The Academy's 1899 dictionary is the hard one: its OCR text is cut
  into entries where a headword keeps the alphabetical order of the time (*ch* and *ll* after *c*
  and *l*), and headwords the OCR misread are corrected to a known word that fits between their
  neighbours. About one common word in ten is still missing, mostly run into the entry before it
  (*nombre* in *nombrar*).

## Also here

- **check_report.py** stops CI publishing a library that shrank (compares build reports).
- **make_manifest.py** writes the `manifest.json` the app checks for updates.

## Known gaps

- Footnote markers ("[1]") and note paragraphs are left in the text for now.
- Two collections (`works.collection`): `library`, only works first written in Spanish, and
  `learners`, readers and school editions for Spanish learners (found from "Spanish language --
  Readers/Textbooks..." subjects and titles like "... with notes and vocabulary").
  Translations (a translator in the RDF, "Translations into Spanish" or other-literature
  subjects, ancient authors) are left out of the library and listed under `not_original` in
  build_report.json. Bilingual (`es; en`) books are kept only as learner books.
  Fix misses in overrides.yaml (`keep_works`, `exclude_works`, `learners`, `library`).
- Learner books' English notes and vocabulary are kept as chapters; their front pages are
  less tidy than the literature's.
