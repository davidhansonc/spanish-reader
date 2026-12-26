# The Spanish texts

The app's database is built from Project Gutenberg ebooks (https://www.gutenberg.org)
whose catalog language includes Spanish. Project Gutenberg distributes them as
public domain in the United States. Copyright laws differ elsewhere; check the
laws of your country before using a text outside the US.

The pipeline drops the Project Gutenberg header, footer and license text and splits
each book (HTML edition) into chapters and paragraphs. Because the "Project Gutenberg" trademark
license applies to copies that keep its name and license, the published spanish.db
keeps only the texts themselves and each work's ebook number (works.pg_id, e.g.
2000), and the app says it is not affiliated with Project Gutenberg.

# The dictionary

dictionary.db (the offline Look up) is built from Wiktionary (https://en.wiktionary.org)
Spanish entries, as extracted by github.com/doozan/spanish_data. Wiktionary text is
available under the Creative Commons Attribution-ShareAlike 4.0 license
(https://creativecommons.org/licenses/by-sa/4.0/); the database is a derived work under
the same license. The grammatical analyses (tense, person) are computed by this
project's pipeline/es_morph.py. pipeline/dict_extra.data adds a few entries written
for this project, under the same license.

dictionary.db also holds, in its `articles` table, each kept as its own source:

- **Wikcionario** (https://es.wiktionary.org), dump of 1 May 2022: CC BY-SA 3.0. Converted from
  wikitext and shortened by pipeline/build_reference.py.
- **OpenThesaurus-es**, by Marcelo Garrone and contributors, from LibreOffice's dictionaries
  (https://github.com/LibreOffice/dictionaries, es/th_es_v2.dat): LGPL 2.1. Converted to another format.
- **Spanish WordNet**, from the Multilingual Central Repository 3.0 (Aitor Gonzalez-Agirre, Egoitz Laparra
  and German Rigau, 2012) as packaged by the Open Multilingual Wordnet 1.4: CC BY 3.0.
- **Princeton WordNet 3.0** (English glosses and relations between senses): WordNet 3.0 Copyright 2006
  by Princeton University. All rights reserved. Used under the WordNet license
  (https://wordnet.princeton.edu/license-and-commercial-use), which is provided "as is", without warranties.
- **Real Academia Española, *Diccionario de la lengua castellana*, 13th edition (Madrid, 1899)**: public
  domain; OCR text of the Internet Archive's scan (https://archive.org/details/diccionariodela00acaduoft).

# The news

The app's News section fetches articles from these sites to the phone, for personal reading.
Nothing is republished: no article is stored in this repository or its releases.

| source | license of its own texts |
|---|---|
| Democracy Now! en Español (https://www.democracynow.org/es) | CC BY-NC-ND 3.0 US |
| Pressenza (https://www.pressenza.com/es/) | Creative Commons 4.0 |
| The Conversation (https://theconversation.com/es) | CC BY-ND 4.0 |
| Global Voices (https://es.globalvoices.org) | CC BY 3.0 |
| Agencia SINC (https://www.agenciasinc.es) | Creative Commons 4.0, crediting SINC |

Each article shows its author, source, license and a link to the original. Pictures are left
out, since they often have other terms. SINC also carries some agency (EFE) articles, which its
license may not cover. Publishing the app would need another look at each site's rules (The
Conversation, for one, doesn't allow republishing all its articles systematically).

The app's source code is not covered by this file. Add a LICENSE file at the
repository root for the code.
