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
  build_vocab.py   word list and word counts for Anki cards (app/src/main/assets/vocab.tsv)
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
last chapter, bookmarks) is keyed by work key `gutenberg:<pg_id>` + chapter ref +
paragraph number `n`. Chapter refs are the chapter's position in the work ("1", "2", ...),
so a change to how a book is split can move saved positions.

## Reference panel and selection tools

The book icon in the reader's top bar opens the **Reference** panel, as in the Greek reader.
It works offline, with no AI: for each word it shows the lemma and the grammatical form
(*dijo* → *decir*, preterite, 3rd person singular; *dímelo* → *di* + *me* + *lo*; old
spellings like *dixo* or *fué* through their modern form) and the Wiktionary entry. While
it is open, tap any word in the text to look it up, or type a word in its box. Tap a lemma
to look it up (← goes back). The panel sits over the bottom of the text; drag its handle to
resize it (far down closes). It needs `dictionary.db`, downloaded once (about 30 MB) from the
panel itself or from About.

Tap a word in the text for a small card with its meaning and its parsing in that place
(`data/TapGloss.kt` picks the reading from the words around it, and says "possibly" when it
is a close call). Tap the card for the full entry in the Reference panel; tap the word again
or anywhere else to close it. Settings turns the card off. To give another screen the same,
put its text in a `WordTapArea` with `TapText` (`ui/WordTap.kt`).

Select text for **Look up** (opens the panel with the selection), **Translate**, **Simplify**
(the passage again in easier present-day Spanish), **Parse** or **Define**; the panel's buttons also hand the word to the AI. Other apps' text actions
(Google Translate and the like) follow in the menu, as in the standard selection menu.

In the simpler text, tap a word for the same card as in the book; the card opens the word's
Reference entries in the sheet, and ← returns to the passage.

Translate, Simplify, Parse and Define call the Anthropic Messages API with your own API key
(Settings), using the model you pick there.

## Reference section

**Reference** on the home screen (in the list, or the book icon in the top bar) opens the dictionaries and thesauruses
on a screen of their own: type a Spanish or English word (suggestions appear as you type), and tap any synonym or
lemma to go on to it; Back returns. The reader's panel has the same tabs:

| tab | source |
|---|---|
| English | Wiktionary, with parsing |
| Español | Wikcionario: definitions in Spanish, examples, etymology |
| Academia 1899 | the Academy's *Diccionario de la lengua castellana*, 13th edition, for older words and senses; OCR text, with a link to the scanned page |
| Thesaurus | OpenThesaurus-es, Spanish WordNet (synonyms, opposites, broader and narrower words by meaning), and the synonyms in Wikcionario and Wiktionary |
| Online | the word in the Academy's current and historical dictionaries, WordReference, Wikcionario and Wiktionary, in the browser |

Look up more than one word, in Spanish or English, and **Google Translate**'s translation comes first in
every tab (for English, the words under it are those of the Spanish translation). It tells the language by itself; a button
turns the direction round. It uses the Cloud Translation API with your own Google Cloud key (Settings; Google's
free allowance is 500,000 characters a month). Without a key, a button opens the phrase in Google Translate.

Type an **English** word (house, went) to get the Spanish words for it, the most usual first; tap one for its
entries. This works offline, from Wiktionary's definitions. A typed word that is Spanish too (red, once) shows its Spanish entries, with
a card above them for the English word. `pipeline/english_index.py` makes the tables for it when the dictionary is built.

All but Online and Google Translate work offline. An inflected word is looked up under its lemma. They are part of
`dictionary.db` (about 30 MB to download): `pipeline/fetch_reference.py` downloads pinned versions of
the sources and `pipeline/build_reference.py` adds them as the tables `sources` and `articles`
(described in its header). The app treats those tables as optional, so an older `dictionary.db` keeps working
and the tabs that need them offer the update.

## Anki cards

Cards go to [AnkiDroid](https://github.com/ankidroid/Anki-Android), as in the Greek Bible app. The
first time, Android asks to let this app add them.

- **Anki word** (selection menu, in books and news), or **+ Anki** in the Reference panel: one word. A card for the word as
  it stands in the text (its sentence, what it means there, its parsing) and one for the dictionary form,
  both shown to edit first. With an API key the AI translates the word in its sentence; without
  one the dictionary's meaning is filled in.
- **Words to Anki** (⋮ in the reader): the words of a chapter or the whole book, as dictionary forms or as
  the forms in the text, limited to those used at least and at most so many times in the library or in the
  book. Words that already have a card are left out.

Each note makes two cards, Spanish to English and English to Spanish, of the note type "Spanish Reader word",
which the app makes. The deck is remembered for each book, or one for every book. The reference on a card is a
link (`spanishreader://open?work=gutenberg:2000&ch=2&n=5`) that opens the passage in the app; Back returns to Anki.

`app/src/main/assets/vocab.tsv` says which dictionary word each form belongs to and how often each word is used
in the library. It is built by hand from the two released databases, and only needs rebuilding when the library
changes a good deal:

```bash
python pipeline/build_vocab.py spanish.db dictionary.db --out app/src/main/assets/vocab.tsv
```

## Offline dictionary

`pipeline/build_dict.py` builds `dictionary.db` from Wiktionary's Spanish entries as
extracted by [doozan/spanish_data](https://github.com/doozan/spanish_data) (CC BY-SA):
headwords with senses, gender and etymology, plus every inflected form with its lemma.
`pipeline/es_morph.py` names each verb form's tense and person by conjugating the lemma
(regular endings, spelling and stem changes, a table of irregular verbs) and keeping
the forms Wiktionary lists. The Build dictionary workflow publishes it monthly to the
`library` release as `dictionary.db.gz` + `dictionary-manifest.json`.

## E-ink mode

Settings → **E-ink mode** gives the app a look for black and white e-ink screens, matched to Ministry Player's:
black on white (even when the phone is in dark mode), outlines and underlines in place of shading and color, and no
animations or shadows. It is off by default and kept on the device only. `ui/EInk.kt` has the colors and the helpers
that new screens should use (`MainButton`, `AppMenu`, `eInkBorder`, `shadow`, `linkSpan`, `Busy`, `AppSheet`).

## Library downloads

The app reads `libraryManifestUrl` from `gradle.properties` (CI passes this repository's
own release URL). While the repository is private, enter a GitHub token in the app
(on the first-run screen or in Settings → GitHub): a fine-grained token limited to this
repository with Contents access (read-only is enough for downloads; read and write also
syncs bookmarks). The app then fetches the
release files through the GitHub API. A public repository needs no token.

## News

The News entry on the home screen lists recent articles in Spanish by day, with filters by topic:
International, Europe, United States, Latin America, Politics and society, Economy, Science and
technology, Health, Environment, Culture and education. A menu narrows it to one source.

The five sources offer whole articles under Creative Commons licenses: Democracy Now! en Español,
Pressenza, The Conversation, Global Voices and Agencia SINC (`NEWS_SOURCES` in `data/NewsFeed.kt`;
add a site there and raise `VERSION` in `data/NewsStore.kt`). Topics come from the section feed an
article is in, the site's own labels, and the countries named in its title (`data/NewsTopics.kt`).
Democracy Now! has no feed of its written news, so its daily headlines page is read instead
(`data/DemocracyNow.kt`).

Articles open in the reader's type with the Reference panel and the selection tools. The phone
fetches the news itself, every morning around 6 and when the app is opened with news over 6 hours
old, and keeps the latest 200 articles of each site for reading offline. No GitHub token is needed.

## Bookmarks

The bookmark icon in the reader's top bar marks the paragraph at the top of the screen (tap
again to remove; Undo on the snackbar). Bookmarks are listed on the home screen; tap one to
open the book there, × to remove it. They are kept on the phone and, with a GitHub token that
has Contents: read and write on this repository, in `bookmarks.json` at the top of the repo
(one bookmark per line; each change is a commit marked `[skip ci]`), so a new install gets
them back. A newer copy in the repo replaces the phone's when the phone has nothing unsaved.

## Keys backup file

Settings → Backup file saves the Anthropic API key, model and GitHub token to a JSON file on
the phone (e.g. Documents), and keeps it up to date when they change. After a reinstall, use
Restore (on the first-run screen or in Settings). Restore also reads the Greek reader's file.
